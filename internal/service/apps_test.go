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

	"aexdeck/internal/transport"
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
	aexdeckBin := writeTestExecutable(t, binDir, "aexdeck")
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
	writeTestFile(t, filepath.Join(sysDir, "aexdeck.desktop"), `[Desktop Entry]
Type=Application
Name=AEXDeck
Exec=`+aexdeckBin+`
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

func TestDBusDesktopTarget(t *testing.T) {
	tests := []struct {
		id       string
		wantBus  string
		wantPath string
		wantOK   bool
	}{
		{
			id:       "org.gnome.Nautilus.desktop",
			wantBus:  "org.gnome.Nautilus",
			wantPath: "/org/gnome/Nautilus",
			wantOK:   true,
		},
		{
			id:       "org.gnome.font-viewer.desktop",
			wantBus:  "org.gnome.font-viewer",
			wantPath: "/org/gnome/font_viewer",
			wantOK:   true,
		},
		{id: "demo.desktop", wantOK: false},
		{id: "123.app.desktop", wantOK: false},
		{id: "org..bad.desktop", wantOK: false},
		{id: "org.gnome.Nautilus", wantOK: false},
	}

	for _, tc := range tests {
		gotBus, gotPath, gotOK := dbusDesktopTarget(tc.id)
		if gotOK != tc.wantOK {
			t.Fatalf("dbusDesktopTarget(%q) ok=%v, want %v", tc.id, gotOK, tc.wantOK)
		}
		if !tc.wantOK {
			continue
		}
		if gotBus != tc.wantBus || string(gotPath) != tc.wantPath {
			t.Fatalf("dbusDesktopTarget(%q) = (%q, %q), want (%q, %q)", tc.id, gotBus, gotPath, tc.wantBus, tc.wantPath)
		}
	}
}

func TestDiscoverAppsPreservesDBusActivatable(t *testing.T) {
	tmp := t.TempDir()
	appsDir := filepath.Join(tmp, "applications")
	if err := os.MkdirAll(appsDir, 0o755); err != nil {
		t.Fatal(err)
	}

	writeTestFile(t, filepath.Join(appsDir, "org.gnome.Files.desktop"),
		"[Desktop Entry]\nType=Application\nName=Files\nDBusActivatable=true\n")
	writeTestFile(t, filepath.Join(appsDir, "plain-app.desktop"),
		"[Desktop Entry]\nType=Application\nName=Plain App\nExec=/bin/true\n")

	backend := &XDGAppsBackend{
		currentDesktop: "GNOME",
		appDirs:        []xdgAppDir{{path: appsDir, source: "system"}},
		iconBaseDirs:   []string{filepath.Join(tmp, "icons")},
		lookPathFn: func(name string) (string, error) {
			return "", errors.New("not found")
		},
		runCmdOutputFn: func(context.Context, string, ...string) ([]byte, error) {
			return nil, errors.New("unavailable")
		},
	}

	discovered, err := backend.DiscoverApps(context.Background())
	if err != nil {
		t.Fatalf("DiscoverApps failed: %v", err)
	}
	byID := make(map[string]DiscoveredDesktopApp, len(discovered))
	for _, app := range discovered {
		byID[app.DesktopID] = app
	}
	if !byID["org.gnome.Files.desktop"].DBusActivatable {
		t.Fatalf("expected org.gnome.Files.desktop DBusActivatable=true")
	}
	if byID["plain-app.desktop"].DBusActivatable {
		t.Fatalf("expected plain-app.desktop DBusActivatable=false")
	}
}

func TestLaunchDesktopAppDBusActivatableFirstAndFallback(t *testing.T) {
	tmp := t.TempDir()
	desktopFile := filepath.Join(tmp, "org.gnome.Nautilus.desktop")
	writeTestFile(t, desktopFile, "[Desktop Entry]\nType=Application\nName=Files\nExec=/bin/true\nDBusActivatable=true\n")

	// 1. DBusActivatable=true + succeeding dbusActivateFn skips gio/gtk-launch.
	var dbusCalls []string
	var cmdCalls []string
	backend := &XDGAppsBackend{
		lookPathFn: func(name string) (string, error) {
			return "/usr/bin/" + name, nil
		},
		launchCmdFn: func(bin string, args ...string) error {
			cmdCalls = append(cmdCalls, bin)
			return nil
		},
		dbusActivateFn: func(_ context.Context, desktopID string) error {
			dbusCalls = append(dbusCalls, desktopID)
			return nil
		},
	}

	app := DiscoveredDesktopApp{
		DesktopID:       "org.gnome.Nautilus.desktop",
		DesktopFilePath: desktopFile,
		Name:            "Files",
		DBusActivatable: true,
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected D-Bus launch to succeed, got: %v", err)
	}
	if len(dbusCalls) != 1 || dbusCalls[0] != "org.gnome.Nautilus.desktop" {
		t.Fatalf("unexpected dbusCalls: %v", dbusCalls)
	}
	if len(cmdCalls) != 0 {
		t.Fatalf("expected gio/gtk-launch skipped when D-Bus succeeded, got: %v", cmdCalls)
	}

	// 2. DBusActivatable=true + failing dbusActivateFn falls back to gio -> gtk-launch.
	cmdCalls = nil
	backend.dbusActivateFn = func(context.Context, string) error {
		return errors.New("dbus unavailable")
	}
	backend.launchCmdFn = func(bin string, args ...string) error {
		cmdCalls = append(cmdCalls, bin)
		if strings.HasSuffix(bin, "gio") {
			return errors.New("gio failed")
		}
		return nil
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected fallback to gtk-launch to succeed, got: %v", err)
	}
	if len(cmdCalls) != 2 || cmdCalls[0] != "/usr/bin/gio" || cmdCalls[1] != "/usr/bin/gtk-launch" {
		t.Fatalf("expected gio then gtk-launch fallback, got: %v", cmdCalls)
	}

	// 3. DBusActivatable=false skips dbusActivateFn and invokes gio directly.
	dbusCalls = nil
	cmdCalls = nil
	backend.dbusActivateFn = func(_ context.Context, desktopID string) error {
		dbusCalls = append(dbusCalls, desktopID)
		return nil
	}
	backend.launchCmdFn = func(bin string, args ...string) error {
		cmdCalls = append(cmdCalls, bin)
		return nil
	}
	app.DBusActivatable = false
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected gio launch to succeed, got: %v", err)
	}
	if len(dbusCalls) != 0 {
		t.Fatalf("expected dbusActivateFn skipped when DBusActivatable=false, got: %v", dbusCalls)
	}
	if len(cmdCalls) != 1 || cmdCalls[0] != "/usr/bin/gio" {
		t.Fatalf("expected gio launch, got: %v", cmdCalls)
	}
}

func TestAppProcessMatchTokens(t *testing.T) {
	hasToken := func(tokens []string, want string) bool {
		for _, tok := range tokens {
			if tok == want {
				return true
			}
		}
		return false
	}

	chrome := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: "/usr/bin/google-chrome-stable %U"})
	if !hasToken(chrome, "google-chrome-stable") || !hasToken(chrome, "google-chrome") {
		t.Fatalf("expected chrome tokens, got %v", chrome)
	}

	tmp := t.TempDir()
	fakeSnapd := filepath.Join(tmp, "snapd")
	writeTestFile(t, fakeSnapd, "#!/bin/sh\n")
	snapLink := filepath.Join(tmp, "telegram-desktop")
	if err := os.Symlink(fakeSnapd, snapLink); err != nil {
		t.Fatalf("symlink failed: %v", err)
	}
	snap := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: snapLink + " -- %U"})
	if !hasToken(snap, "telegram-desktop") || hasToken(snap, "snapd") {
		t.Fatalf("expected telegram-desktop without snapd, got %v", snap)
	}

	flatpak := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: "flatpak run --branch=stable com.spotify.Client %U"})
	if !hasToken(flatpak, "com.spotify.client") || hasToken(flatpak, "flatpak") {
		t.Fatalf("expected com.spotify.client without flatpak, got %v", flatpak)
	}

	jetbrains := appProcessMatchTokens(DiscoveredDesktopApp{
		ExecLine: `"/home/u/.local/share/JetBrains/Toolbox/apps/android-studio/bin/studio" %u`,
	})
	if !hasToken(jetbrains, "studio") || !hasToken(jetbrains, "android-studio") {
		t.Fatalf("expected studio and android-studio tokens, got %v", jetbrains)
	}

	wrapper := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: "sh -c 'echo hi'"})
	if len(wrapper) != 0 {
		t.Fatalf("expected empty tokens for generic sh wrapper, got %v", wrapper)
	}

	snapRun := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: "snap run firefox %u"})
	if !hasToken(snapRun, "firefox") || hasToken(snapRun, "snap") {
		t.Fatalf("expected firefox without snap, got %v", snapRun)
	}

	snapRunFlag := appProcessMatchTokens(DiscoveredDesktopApp{ExecLine: "snap run --shell foo"})
	if !hasToken(snapRunFlag, "foo") || hasToken(snapRunFlag, "snap") || hasToken(snapRunFlag, "--shell") {
		t.Fatalf("expected foo without snap or --shell, got %v", snapRunFlag)
	}
}

func TestLaunchDesktopAppUnifiedReadinessAndFallback(t *testing.T) {
	tmp := t.TempDir()
	desktopFile := filepath.Join(tmp, "google-chrome.desktop")
	writeTestFile(t, desktopFile, "[Desktop Entry]\nType=Application\nName=Google Chrome\nExec=/usr/bin/google-chrome-stable %U\n")

	app := DiscoveredDesktopApp{
		DesktopID:       "google-chrome.desktop",
		DesktopFilePath: desktopFile,
		Name:            "Google Chrome",
		ExecLine:        "/usr/bin/google-chrome-stable %U",
	}

	// 1. Cold start: gio exits 0, process appears on 2nd poll -> succeeds without gtk-launch.
	var cmdCalls []string
	var polls int
	backend := &XDGAppsBackend{
		readyTimeout:      120 * time.Millisecond,
		readyPollInterval: 10 * time.Millisecond,
		lookPathFn: func(name string) (string, error) {
			return "/usr/bin/" + name, nil
		},
		launchCmdFn: func(bin string, args ...string) error {
			cmdCalls = append(cmdCalls, bin)
			return nil
		},
		isAppRunningFn: func(DiscoveredDesktopApp) bool {
			polls++
			// Poll 1: pre-flight (false), Poll 2: immediate check (false), Poll 3: 1st tick (true)
			return polls >= 3
		},
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected cold start to succeed once process appeared, got: %v", err)
	}
	if len(cmdCalls) != 1 || cmdCalls[0] != "/usr/bin/gio" {
		t.Fatalf("expected only gio called, got: %v", cmdCalls)
	}

	// 2. Cold start: gio exits 0 but process never appears -> falls back to gtk-launch and succeeds when process appears.
	cmdCalls = nil
	polls = 0
	gtkLaunched := false
	backend.launchCmdFn = func(bin string, args ...string) error {
		cmdCalls = append(cmdCalls, bin)
		if bin == "/usr/bin/gtk-launch" {
			gtkLaunched = true
		}
		return nil
	}
	backend.isAppRunningFn = func(DiscoveredDesktopApp) bool {
		polls++
		return gtkLaunched
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected fallback to gtk-launch to succeed, got: %v", err)
	}
	if len(cmdCalls) != 2 || cmdCalls[0] != "/usr/bin/gio" || cmdCalls[1] != "/usr/bin/gtk-launch" {
		t.Fatalf("expected gio then gtk-launch, got: %v", cmdCalls)
	}

	// 3. Cold start: both gio and gtk-launch exit 0, process never appears -> returns error.
	cmdCalls = nil
	backend.launchCmdFn = func(bin string, args ...string) error {
		cmdCalls = append(cmdCalls, bin)
		return nil
	}
	backend.isAppRunningFn = func(DiscoveredDesktopApp) bool {
		return false
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err == nil {
		t.Fatalf("expected error when process never appeared")
	}
	if len(cmdCalls) != 2 {
		t.Fatalf("expected both gio and gtk-launch tried, got: %v", cmdCalls)
	}

	// 4. Already running before launch + gio exits 0 -> returns nil immediately without polling or gtk-launch.
	cmdCalls = nil
	polls = 0
	backend.isAppRunningFn = func(DiscoveredDesktopApp) bool {
		polls++
		return true
	}
	if err := backend.LaunchDesktopApp(context.Background(), app); err != nil {
		t.Fatalf("expected already-running app to succeed, got: %v", err)
	}
	if len(cmdCalls) != 1 || cmdCalls[0] != "/usr/bin/gio" {
		t.Fatalf("expected only gio called for already-running app, got: %v", cmdCalls)
	}
	if polls != 1 {
		t.Fatalf("expected only 1 pre-flight check when already running, got %d polls", polls)
	}

	// 5. Canceled context aborts cleanly before gio/gtk-launch fallback stages.
	cmdCalls = nil
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	if err := backend.LaunchDesktopApp(canceledCtx, app); !errors.Is(err, context.Canceled) {
		t.Fatalf("expected context.Canceled, got: %v", err)
	}
	if len(cmdCalls) != 0 {
		t.Fatalf("expected no launcher commands invoked on canceled context, got: %v", cmdCalls)
	}
}

func TestAppsControllerIconValidationCancelNoPoisonAndNilBackend(t *testing.T) {
	// Invalid icon IDs must be rejected before hitting backend.
	if isValidIconID("") || isValidIconID("../etc/passwd") || isValidIconID(strings.Repeat("a", 65)) {
		t.Fatalf("expected invalid icon IDs to be rejected")
	}
	if !isValidIconID("abc_123-XYZ") {
		t.Fatalf("expected valid icon ID to pass")
	}

	// Nil backend must return errors cleanly without panicking.
	nilCtrl := NewAppsController(nil)
	if _, err := nilCtrl.GetIcon(context.Background(), "valid_id"); err == nil {
		t.Fatalf("expected GetIcon error on nil backend")
	}
	if _, err := nilCtrl.Launch(context.Background(), "firefox.desktop"); err == nil {
		t.Fatalf("expected Launch error on nil backend")
	}

	// Canceled ctx during icon rasterize must NOT permanently poison iconFailed.
	failCancel := true
	fake := &fakeAppsBackend{
		apps: []DiscoveredDesktopApp{
			{DesktopID: "firefox.desktop", Name: "Firefox", IconID: "icon-ff", IconPath: "/tmp/ff.png"},
		},
		rasterizeFn: func(_ string, _ int) ([]byte, error) {
			if failCancel {
				return nil, context.Canceled
			}
			return []byte{0x89, 'P', 'N', 'G'}, nil
		},
	}
	ctrl := NewAppsController(fake)
	if _, err := ctrl.Refresh(context.Background()); err != nil {
		t.Fatalf("Refresh failed: %v", err)
	}

	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := ctrl.GetIcon(canceledCtx, "icon-ff"); err == nil {
		t.Fatalf("expected GetIcon to fail on canceled context")
	}

	// Subsequent call with live context must succeed (not permanently poisoned in iconFailed).
	failCancel = false
	if payload, err := ctrl.GetIcon(context.Background(), "icon-ff"); err != nil || payload.IconID != "icon-ff" {
		t.Fatalf("expected GetIcon to recover after canceled call, got payload=%+v err=%v", payload, err)
	}
}

func TestDiscoverAppsParsesStartupWMClassAndResolveWindowApp(t *testing.T) {
	tmp := t.TempDir()
	appsDir := filepath.Join(tmp, "applications")
	if err := os.MkdirAll(appsDir, 0o755); err != nil {
		t.Fatal(err)
	}

	writeTestFile(t, filepath.Join(appsDir, "jetbrains-studio-uuid.desktop"),
		"[Desktop Entry]\nType=Application\nName=Android Studio\nExec=/bin/true\nStartupWMClass=jetbrains-studio\n")
	writeTestFile(t, filepath.Join(appsDir, "telegram-desktop_telegram-desktop.desktop"),
		"[Desktop Entry]\nType=Application\nName=Telegram\nExec=/bin/true\n")
	writeTestFile(t, filepath.Join(appsDir, "org.gnome.Ptyxis.desktop"),
		"[Desktop Entry]\nType=Application\nName=Terminal\nExec=/bin/true\n")

	backend := &XDGAppsBackend{
		currentDesktop: "GNOME",
		appDirs:        []xdgAppDir{{path: appsDir, source: "system"}},
		iconBaseDirs:   []string{filepath.Join(tmp, "icons")},
		lookPathFn:     func(string) (string, error) { return "", errors.New("not found") },
		runCmdOutputFn: func(context.Context, string, ...string) ([]byte, error) { return nil, errors.New("unavailable") },
	}

	ctrl := NewAppsController(backend)
	if _, err := ctrl.Refresh(context.Background()); err != nil {
		t.Fatalf("Refresh failed: %v", err)
	}

	// Tier 1: exact desktop_id
	r1 := ctrl.ResolveWindowApp(context.Background(), "org.gnome.Ptyxis.desktop", "org.gnome.Ptyxis", "")
	if r1.DesktopID != "org.gnome.Ptyxis.desktop" {
		t.Fatalf("expected Tier 1 exact match, got %+v", r1)
	}

	// Tier 2: StartupWMClass match for synthetic/UUID desktop ID
	r2 := ctrl.ResolveWindowApp(context.Background(), "window:12345", "jetbrains-studio", "jetbrains-studio")
	if r2.DesktopID != "jetbrains-studio-uuid.desktop" || r2.AppName != "Android Studio" {
		t.Fatalf("expected Tier 2 StartupWMClass match, got %+v", r2)
	}

	// Tier 3: Snap/stem fallback
	r3 := ctrl.ResolveWindowApp(context.Background(), "", "telegram-desktop", "")
	if r3.DesktopID != "telegram-desktop_telegram-desktop.desktop" {
		t.Fatalf("expected Tier 3 stem match, got %+v", r3)
	}
}
