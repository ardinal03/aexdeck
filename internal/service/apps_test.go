package service

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"image/png"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"ubuntu-control-panel/internal/transport"
)

type fakeAppsBackend struct {
	apps           []DiscoveredDesktopApp
	favorites      []string
	favErr         error
	discoverErr    error
	discoverCalls  int
	rasterizeCalls int
	rasterizeFn    func(path string, maxSize int) ([]byte, error)
	launched       []DiscoveredDesktopApp
	launchErr      error
}

func (f *fakeAppsBackend) DiscoverApps(_ context.Context) ([]DiscoveredDesktopApp, error) {
	f.discoverCalls++
	if f.discoverErr != nil {
		return nil, f.discoverErr
	}
	return append([]DiscoveredDesktopApp(nil), f.apps...), nil
}

func (f *fakeAppsBackend) GetGNOMEFavorites(_ context.Context) ([]string, error) {
	if f.favErr != nil {
		return nil, f.favErr
	}
	return append([]string(nil), f.favorites...), nil
}

func (f *fakeAppsBackend) RasterizeIconPNG(_ context.Context, iconPath string, maxSize int) ([]byte, error) {
	f.rasterizeCalls++
	if f.rasterizeFn != nil {
		return f.rasterizeFn(iconPath, maxSize)
	}
	return []byte{0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0x00, 0x01}, nil
}

func (f *fakeAppsBackend) LaunchDesktopApp(_ context.Context, app DiscoveredDesktopApp) error {
	if f.launchErr != nil {
		return f.launchErr
	}
	f.launched = append(f.launched, app)
	return nil
}

func writeTestExecutable(t *testing.T, dir, name string) string {
	t.Helper()
	p := filepath.Join(dir, name)
	if err := os.WriteFile(p, []byte("#!/bin/sh\nexit 0\n"), 0o755); err != nil {
		t.Fatalf("write executable %s: %v", p, err)
	}
	return p
}

func writeTestFile(t *testing.T, path, content string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatalf("mkdir %s: %v", path, err)
	}
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatalf("write %s: %v", path, err)
	}
}

func TestParseDesktopEntryIgnoresDesktopActions(t *testing.T) {
	tmp := t.TempDir()
	path := filepath.Join(tmp, "google-chrome.desktop")
	writeTestFile(t, path, `
[Desktop Entry]
Type=Application
Name=Google Chrome
Comment=Access the Internet
Exec=/usr/bin/google-chrome-stable %U
Icon=google-chrome
Terminal=false
Categories=Network;WebBrowser;

[Desktop Action new-incognito-window]
Name=New Incognito Window
Exec=/usr/bin/google-chrome-stable --incognito
Icon=incognito-icon
`)

	parsed, err := parseDesktopEntryFile(path)
	if err != nil {
		t.Fatalf("parseDesktopEntryFile error: %v", err)
	}
	if !parsed.hasDesktopEntry {
		t.Fatalf("expected hasDesktopEntry=true")
	}
	if parsed.name != "Google Chrome" {
		t.Fatalf("expected Name=Google Chrome, got %q", parsed.name)
	}
	if parsed.execLine != "/usr/bin/google-chrome-stable %U" {
		t.Fatalf("unexpected Exec=%q", parsed.execLine)
	}
	if parsed.icon != "google-chrome" {
		t.Fatalf("unexpected Icon=%q", parsed.icon)
	}
}

func TestExtractExecBinary(t *testing.T) {
	cases := []struct {
		execLine string
		want     string
	}{
		{`"/home/user/Android Studio/bin/studio" %u`, `/home/user/Android Studio/bin/studio`},
		{`/usr/bin/google-chrome-stable %U`, `/usr/bin/google-chrome-stable`},
		{`env FOO=1 BAR=baz /opt/app/run --flag`, `/opt/app/run`},
		{`/usr/bin/env -u VAR ptyxis`, `ptyxis`},
		{`GTK_THEME=Adwaita gnome-calculator`, `gnome-calculator`},
		{`sh -c 'exec /opt/forticlient/gui/FortiClient'`, `sh`},
	}
	for _, tc := range cases {
		if got := extractExecBinary(tc.execLine); got != tc.want {
			t.Errorf("extractExecBinary(%q) = %q, want %q", tc.execLine, got, tc.want)
		}
	}
}

func TestXDGAppsDiscoveryFilteringAndMasking(t *testing.T) {
	tmp := t.TempDir()
	binDir := filepath.Join(tmp, "bin")
	if err := os.MkdirAll(binDir, 0o755); err != nil {
		t.Fatal(err)
	}
	chromeBin := writeTestExecutable(t, binDir, "google-chrome")
	studioBin := writeTestExecutable(t, binDir, "studio")
	ptyxisBin := writeTestExecutable(t, binDir, "ptyxis")
	maskedBin := writeTestExecutable(t, binDir, "masked-app")
	kdeBin := writeTestExecutable(t, binDir, "im-config")
	ibusBin := writeTestExecutable(t, binDir, "ibus-setup")
	ucpBin := writeTestExecutable(t, binDir, "ubuntu-control-panel")
	infoBin := writeTestExecutable(t, binDir, "info")

	localDir := filepath.Join(tmp, "local-apps")
	sysDir := filepath.Join(tmp, "sys-apps")

	// Valid GUI app in local dir
	writeTestFile(t, filepath.Join(localDir, "jetbrains-studio-123.desktop"), `[Desktop Entry]
Type=Application
Name=Android Studio
Exec="`+studioBin+`" %u
Terminal=false
Categories=Development;IDE;
`)

	// Higher-precedence local override masks lower-precedence system app
	writeTestFile(t, filepath.Join(localDir, "masked.desktop"), `[Desktop Entry]
Type=Application
Name=Masked App
Exec=`+maskedBin+`
NoDisplay=true
`)
	writeTestFile(t, filepath.Join(sysDir, "masked.desktop"), `[Desktop Entry]
Type=Application
Name=Masked App
Exec=`+maskedBin+`
`)

	// Valid GUI app in system dir
	writeTestFile(t, filepath.Join(sysDir, "google-chrome.desktop"), `[Desktop Entry]
Type=Application
Name=Google Chrome
Exec=`+chromeBin+` %U
Terminal=false
Categories=Network;WebBrowser;
`)

	// Valid GUI terminal emulator (Terminal=false) must stay included
	writeTestFile(t, filepath.Join(sysDir, "org.gnome.Ptyxis.desktop"), `[Desktop Entry]
Type=Application
Name=Terminal
Exec=`+ptyxisBin+`
Terminal=false
Categories=GNOME;GTK;System;TerminalEmulator;
`)

	// Terminal=true app must be excluded
	writeTestFile(t, filepath.Join(sysDir, "vim.desktop"), `[Desktop Entry]
Type=Application
Name=Vim
Exec=`+infoBin+`
Terminal=true
Categories=Utility;TextEditor;
`)

	// ConsoleOnly app must be excluded even if Terminal=false
	writeTestFile(t, filepath.Join(sysDir, "console-tool.desktop"), `[Desktop Entry]
Type=Application
Name=Console Tool
Exec=`+infoBin+`
Terminal=false
Categories=Utility;ConsoleOnly;
`)

	// Missing Exec binary must be excluded
	writeTestFile(t, filepath.Join(sysDir, "broken.desktop"), `[Desktop Entry]
Type=Application
Name=Uninstalled App
Exec=/nonexistent/path/to/binary %U
Terminal=false
Categories=Utility;
`)

	// Non-GNOME OnlyShowIn must be excluded
	writeTestFile(t, filepath.Join(sysDir, "im-config.desktop"), `[Desktop Entry]
Type=Application
Name=Input Method
Exec=`+kdeBin+`
OnlyShowIn=KDE;LXQt;
Categories=Settings;
`)

	// GNOME in NotShowIn must be excluded
	writeTestFile(t, filepath.Join(sysDir, "org.freedesktop.IBus.Setup.desktop"), `[Desktop Entry]
Type=Application
Name=IBus Preferences
Exec=`+ibusBin+`
NotShowIn=GNOME;Unity;
Categories=Settings;
`)

	// Self-launch entry must be excluded
	writeTestFile(t, filepath.Join(sysDir, "ubuntu-control-panel.desktop"), `[Desktop Entry]
Type=Application
Name=Ubuntu Control Panel
Exec=`+ucpBin+`
Categories=Utility;
`)

	backend := &XDGAppsBackend{
		currentDesktop: "ubuntu:GNOME",
		appDirs: []xdgAppDir{
			{path: localDir, source: "local"},
			{path: sysDir, source: "system"},
		},
		iconBaseDirs: []string{filepath.Join(tmp, "icons")},
		lookPathFn:   func(string) (string, error) { return "", errors.New("not found") },
		runCmdOutputFn: func(_ context.Context, _ string, _ ...string) ([]byte, error) {
			return nil, errors.New("no gsettings in test")
		},
	}

	apps, err := backend.DiscoverApps(context.Background())
	if err != nil {
		t.Fatalf("DiscoverApps failed: %v", err)
	}

	gotIDs := make(map[string]bool)
	for _, a := range apps {
		gotIDs[a.DesktopID] = true
	}

	wantPresent := []string{
		"jetbrains-studio-123.desktop",
		"google-chrome.desktop",
		"org.gnome.Ptyxis.desktop",
	}
	for _, id := range wantPresent {
		if !gotIDs[id] {
			t.Errorf("expected %s to be discovered, got %+v", id, gotIDs)
		}
	}
	if len(apps) != len(wantPresent) {
		t.Fatalf("expected %d usable apps, got %d (%+v)", len(wantPresent), len(apps), gotIDs)
	}
}

func TestClassifyAppCategory(t *testing.T) {
	cases := []struct {
		cats []string
		want string
	}{
		{[]string{"Development", "IDE"}, "dev"},
		{[]string{"GNOME", "GTK", "System", "TerminalEmulator"}, "dev"},
		{[]string{"Network", "WebBrowser"}, "internet"},
		{[]string{"Chat", "Network", "InstantMessaging"}, "internet"},
		{[]string{"GNOME", "GTK", "Settings"}, "system"},
		{[]string{"System"}, "system"},
		{[]string{"GNOME", "GTK", "Utility", "Core", "FileManager"}, "utilities"},
		{[]string{"Utility"}, "utilities"},
		{nil, "utilities"},
	}
	for _, tc := range cases {
		if got := classifyAppCategory(tc.cats); got != tc.want {
			t.Errorf("classifyAppCategory(%v) = %q, want %q", tc.cats, got, tc.want)
		}
	}
}

func TestParseGVariantStringArray(t *testing.T) {
	got := parseGVariantStringArray("['org.gnome.Nautilus.desktop', 'google-chrome.desktop']")
	if len(got) != 2 || got[0] != "org.gnome.Nautilus.desktop" || got[1] != "google-chrome.desktop" {
		t.Fatalf("unexpected parsed favorites: %v", got)
	}
	if empty := parseGVariantStringArray("@as []"); len(empty) != 0 {
		t.Fatalf("expected empty slice for @as [], got %v", empty)
	}
}

func TestRasterizeIconFileToPNGWithSVG(t *testing.T) {
	tmp := t.TempDir()
	svgPath := filepath.Join(tmp, "test-icon.svg")
	svg := `<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
  <rect x="8" y="8" width="112" height="112" rx="24" fill="#E95420"/>
  <circle cx="64" cy="64" r="32" fill="#FFFFFF"/>
</svg>`
	writeTestFile(t, svgPath, svg)

	data, err := rasterizeIconFileToPNG(svgPath, 96)
	if err != nil {
		t.Fatalf("rasterizeIconFileToPNG(svg) failed: %v", err)
	}
	img, err := png.Decode(bytes.NewReader(data))
	if err != nil {
		t.Fatalf("decoded PNG invalid: %v", err)
	}
	b := img.Bounds()
	if b.Dx() <= 0 || b.Dy() <= 0 || b.Dx() > 96 || b.Dy() > 96 {
		t.Fatalf("unexpected PNG bounds: %v", b)
	}
}

func TestResolveIconFilePathThemeChain(t *testing.T) {
	tmp := t.TempDir()
	base := filepath.Join(tmp, "icons")
	writeTestFile(t, filepath.Join(base, "Yaru-blue-dark", "index.theme"), "[Icon Theme]\nInherits=Yaru,hicolor\n")
	writeTestFile(t, filepath.Join(base, "Yaru", "index.theme"), "[Icon Theme]\nInherits=hicolor\n")
	svgFile := filepath.Join(base, "hicolor", "scalable", "apps", "jetbrains-studio.svg")
	writeTestFile(t, svgFile, "<svg/>")

	backend := &XDGAppsBackend{
		iconBaseDirs: []string{base},
		runCmdOutputFn: func(_ context.Context, _ string, _ ...string) ([]byte, error) {
			return []byte("'Yaru-blue-dark'\n"), nil
		},
	}
	chain := backend.buildIconThemeChain(context.Background())
	if len(chain) < 3 || chain[0] != "Yaru-blue-dark" || chain[1] != "Yaru" || chain[2] != "hicolor" {
		t.Fatalf("unexpected theme chain: %v", chain)
	}

	resolved := resolveIconFilePath("jetbrains-studio", chain, []string{base})
	if resolved != svgFile {
		t.Fatalf("resolved=%q, want %q", resolved, svgFile)
	}
}

func TestAppsControllerAllowlistFavoritesIconCacheAndMacroDispatch(t *testing.T) {
	now := time.Unix(1796300400, 0)
	fake := &fakeAppsBackend{
		apps: []DiscoveredDesktopApp{
			{
				DesktopID:       "google-chrome.desktop",
				DesktopFilePath: "/usr/share/applications/google-chrome.desktop",
				Name:            "Google Chrome",
				Comment:         "Access the Internet",
				Categories:      []string{"Network", "WebBrowser"},
				IconID:          "4f8a9c12e3b07d55",
				IconPath:        "/tmp/chrome.png",
				Source:          "system",
			},
			{
				DesktopID:       "org.gnome.Nautilus.desktop",
				DesktopFilePath: "/usr/share/applications/org.gnome.Nautilus.desktop",
				Name:            "Files",
				Categories:      []string{"Utility", "FileManager"},
				IconID:          "1122334455667788",
				IconPath:        "/tmp/files.png",
				Source:          "system",
			},
		},
		favorites: []string{"org.gnome.Nautilus.desktop", "google-chrome.desktop"},
	}

	ctrl := NewAppsController(fake)
	ctrl.nowFn = func() time.Time { return now }

	// 1. apps_list via macro dispatcher
	rawCatalog, err := executeMacroWithServices("apps_list", "apps-list-1", nil, macroControllers{apps: ctrl})
	if err != nil {
		t.Fatalf("apps_list failed: %v", err)
	}
	var catalog transport.AppsCatalogPayload
	if err := json.Unmarshal([]byte(rawCatalog), &catalog); err != nil {
		t.Fatalf("unmarshal catalog: %v", err)
	}
	if !catalog.Available || len(catalog.Apps) != 2 {
		t.Fatalf("unexpected catalog: %+v", catalog)
	}
	// Favorite order preserved: Files (0) before Google Chrome (1)
	if catalog.Apps[0].DesktopID != "org.gnome.Nautilus.desktop" || !catalog.Apps[0].IsFavorite || catalog.Apps[0].FavoriteOrder != 0 {
		t.Fatalf("expected Files first as favorite 0, got %+v", catalog.Apps[0])
	}
	if catalog.Apps[1].DesktopID != "google-chrome.desktop" || catalog.Apps[1].Category != "internet" {
		t.Fatalf("expected Chrome second in internet category, got %+v", catalog.Apps[1])
	}

	// Second apps_list within TTL uses cache
	if _, err := ctrl.GetCatalog(context.Background()); err != nil {
		t.Fatalf("cached GetCatalog failed: %v", err)
	}
	if fake.discoverCalls != 1 {
		t.Fatalf("expected 1 discover call (cached), got %d", fake.discoverCalls)
	}

	// apps_refresh forces rescan
	if _, err := executeMacroWithServices("apps_refresh", "apps-refresh-1", nil, macroControllers{apps: ctrl}); err != nil {
		t.Fatalf("apps_refresh failed: %v", err)
	}
	if fake.discoverCalls != 2 {
		t.Fatalf("expected 2 discover calls after refresh, got %d", fake.discoverCalls)
	}

	// 2. app_get_icon caches PNG base64
	rawIcon, err := executeMacroWithServices("app_get_icon", "app-icon-1", json.RawMessage(`{"icon_id":"4f8a9c12e3b07d55"}`), macroControllers{apps: ctrl})
	if err != nil {
		t.Fatalf("app_get_icon failed: %v", err)
	}
	var iconPayload transport.AppIconPayload
	if err := json.Unmarshal([]byte(rawIcon), &iconPayload); err != nil {
		t.Fatalf("unmarshal icon: %v", err)
	}
	if iconPayload.MimeType != "image/png" {
		t.Fatalf("expected image/png, got %q", iconPayload.MimeType)
	}
	decoded, err := base64.StdEncoding.DecodeString(iconPayload.DataBase64)
	if err != nil || len(decoded) == 0 {
		t.Fatalf("invalid base64 icon: %v", err)
	}
	// Cache hit should avoid second rasterize
	if _, err := ctrl.GetIcon(context.Background(), "4f8a9c12e3b07d55"); err != nil {
		t.Fatalf("cached GetIcon failed: %v", err)
	}
	if fake.rasterizeCalls != 1 {
		t.Fatalf("expected 1 rasterize call (cached), got %d", fake.rasterizeCalls)
	}

	// 3. app_launch rejects traversal, non-desktop IDs, and unknown apps
	for _, bad := range []string{"", "../etc/passwd", "/usr/bin/sh", "evil.sh", "not-installed.desktop"} {
		if _, err := ctrl.Launch(context.Background(), bad); err == nil {
			t.Errorf("expected Launch(%q) to fail", bad)
		}
	}

	// 4. app_launch succeeds for allowlisted app and debounces rapid double tap
	rawLaunch, err := executeMacroWithServices("app_launch", "app-launch-1", json.RawMessage(`{"desktop_id":"google-chrome.desktop"}`), macroControllers{apps: ctrl})
	if err != nil {
		t.Fatalf("app_launch failed: %v", err)
	}
	var launchRes transport.AppLaunchResultPayload
	if err := json.Unmarshal([]byte(rawLaunch), &launchRes); err != nil {
		t.Fatalf("unmarshal launch result: %v", err)
	}
	if !launchRes.Launched || launchRes.Name != "Google Chrome" {
		t.Fatalf("unexpected launch result: %+v", launchRes)
	}
	// Immediate duplicate tap within 500ms should debounce
	if _, err := ctrl.Launch(context.Background(), "google-chrome.desktop"); err != nil {
		t.Fatalf("debounced launch failed: %v", err)
	}
	if len(fake.launched) != 1 {
		t.Fatalf("expected 1 backend launch due to debounce, got %d", len(fake.launched))
	}
	// After debounce window, second launch executes
	now = now.Add(time.Second)
	if _, err := ctrl.Launch(context.Background(), "google-chrome.desktop"); err != nil {
		t.Fatalf("second launch failed: %v", err)
	}
	if len(fake.launched) != 2 {
		t.Fatalf("expected 2 backend launches after debounce, got %d", len(fake.launched))
	}
}

func TestXDGAppsBackendLaunchFallback(t *testing.T) {
	tmp := t.TempDir()
	desktopFile := filepath.Join(tmp, "demo.desktop")
	writeTestFile(t, desktopFile, "[Desktop Entry]\nType=Application\nName=Demo\nExec=/bin/true\n")

	var calledBin string
	var calledArgs []string
	backend := &XDGAppsBackend{
		lookPathFn: func(name string) (string, error) {
			if name == "gio" {
				return "", errors.New("not found")
			}
			if name == "gtk-launch" {
				return "/usr/bin/gtk-launch", nil
			}
			return "", errors.New("not found")
		},
		launchCmdFn: func(bin string, args ...string) error {
			calledBin = bin
			calledArgs = args
			return nil
		},
	}

	err := backend.LaunchDesktopApp(context.Background(), DiscoveredDesktopApp{
		DesktopID:       "demo.desktop",
		DesktopFilePath: desktopFile,
		Name:            "Demo",
	})
	if err != nil {
		t.Fatalf("LaunchDesktopApp fallback failed: %v", err)
	}
	if calledBin != "/usr/bin/gtk-launch" || len(calledArgs) != 2 || calledArgs[0] != "--" || calledArgs[1] != "demo" {
		t.Fatalf("unexpected fallback call: bin=%q args=%v", calledBin, calledArgs)
	}
	if !strings.HasSuffix(desktopFile, ".desktop") {
		t.Fatal("sanity check failed")
	}
}

func TestStartDetachedCommandWithWaitChecksExitCodeAndFallback(t *testing.T) {
	tmp := t.TempDir()
	desktopFile := filepath.Join(tmp, "demo.desktop")
	writeTestFile(t, desktopFile, "[Desktop Entry]\nType=Application\nName=Demo\nExec=/bin/true\n")

	failGio := filepath.Join(tmp, "gio")
	if err := os.WriteFile(failGio, []byte("#!/bin/sh\nexit 1\n"), 0o755); err != nil {
		t.Fatalf("write fake gio: %v", err)
	}
	marker := filepath.Join(tmp, "gtk-launch-ran")
	okGtkLaunch := filepath.Join(tmp, "gtk-launch")
	if err := os.WriteFile(okGtkLaunch, []byte("#!/bin/sh\ntouch "+marker+"\nexit 0\n"), 0o755); err != nil {
		t.Fatalf("write fake gtk-launch: %v", err)
	}

	backend := &XDGAppsBackend{
		lookPathFn: func(name string) (string, error) {
			switch name {
			case "gio":
				return failGio, nil
			case "gtk-launch":
				return okGtkLaunch, nil
			default:
				return "", errors.New("not found")
			}
		},
		launchCmdFn: startDetachedCommand,
	}

	// Non-zero gio exit must propagate error so LaunchDesktopApp falls back to gtk-launch.
	if err := backend.LaunchDesktopApp(context.Background(), DiscoveredDesktopApp{
		DesktopID:       "demo.desktop",
		DesktopFilePath: desktopFile,
		Name:            "Demo",
	}); err != nil {
		t.Fatalf("expected fallback to gtk-launch to succeed, got: %v", err)
	}
	if _, err := os.Stat(marker); err != nil {
		t.Fatalf("expected gtk-launch fallback to execute when gio exited non-zero: %v", err)
	}

	// Long-running wrapper still alive past waitTimeout must return nil promptly and reap asynchronously.
	slowWrapper := filepath.Join(tmp, "slow-gio")
	if err := os.WriteFile(slowWrapper, []byte("#!/bin/sh\nsleep 0.2\nexit 0\n"), 0o755); err != nil {
		t.Fatalf("write slow wrapper: %v", err)
	}
	start := time.Now()
	if err := startDetachedCommandWithWait(slowWrapper, 40*time.Millisecond); err != nil {
		t.Fatalf("expected slow wrapper to return nil after wait timeout, got: %v", err)
	}
	if elapsed := time.Since(start); elapsed > 180*time.Millisecond {
		t.Fatalf("expected return after waitTimeout, took %v", elapsed)
	}
}

func TestIconTraversalDesktopIDAndInputValidation(t *testing.T) {
	for _, badID := range []string{"-evil.desktop", "../etc/passwd.desktop", "foo/bar.desktop", "bad\x00.desktop", "bad\n.desktop"} {
		if isValidDesktopID(badID) {
			t.Fatalf("expected isValidDesktopID(%q) = false", badID)
		}
	}
	if !isValidDesktopID("org.gnome.Terminal.desktop") {
		t.Fatalf("expected valid desktop ID accepted")
	}

	tmp := t.TempDir()
	// Create an index.theme outside base dir that traversal tries to reach.
	outsideThemeDir := filepath.Join(tmp, "outside")
	if err := os.MkdirAll(outsideThemeDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(outsideThemeDir, "index.theme"), []byte("[Icon Theme]\nInherits=hicolor\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	iconsBase := filepath.Join(tmp, "icons")
	if err := os.MkdirAll(iconsBase, 0o755); err != nil {
		t.Fatal(err)
	}
	if got := readThemeInherits("../outside", []string{iconsBase}); len(got) != 0 {
		t.Fatalf("expected theme traversal rejected, got %v", got)
	}
	if got := resolveIconFilePath("../../outside/icon", []string{"hicolor"}, []string{iconsBase}); got != "" {
		t.Fatalf("expected relative icon traversal rejected, got %q", got)
	}

	// Empty and oversized SVG input must be rejected by validateIconInputFile.
	emptyIcon := filepath.Join(tmp, "empty.png")
	if err := os.WriteFile(emptyIcon, nil, 0o600); err != nil {
		t.Fatal(err)
	}
	if err := validateIconInputFile(emptyIcon); err == nil {
		t.Fatalf("expected empty icon file rejected")
	}

	bigSVG := filepath.Join(tmp, "big.svg")
	if err := os.WriteFile(bigSVG, bytes.Repeat([]byte("a"), appIconMaxSVGInputBytes+10), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := validateIconInputFile(bigSVG); err == nil {
		t.Fatalf("expected oversized SVG file rejected")
	}
}
