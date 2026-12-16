package service

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"io/fs"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
	"time"
	"unicode"

	"github.com/godbus/dbus/v5"
)

const (
	gsettingsCmdTimeout        = 2 * time.Second
	gioLaunchWaitTimeout       = 2 * time.Second
	dbusActivateTimeout        = 3 * time.Second
	appLaunchReadyTimeout      = 3 * time.Second
	appLaunchReadyPollInterval = 100 * time.Millisecond
	selfDesktopID              = "aexdeck.desktop"
	desktopEntryMaxReadBytes   = 1 << 20         // 1 MiB cap for .desktop & index.theme
	appIconMaxRasterInputBytes = 4 * 1024 * 1024 // 4 MiB cap for raster icons
	appIconMaxSVGInputBytes    = 1 * 1024 * 1024 // 1 MiB cap for SVG icons
	appIconMaxCGOOutBytes      = 4 * 1024 * 1024 // 4 MiB cap on CGO PNG output
)

type xdgAppDir struct {
	path   string
	source string
}

// XDGAppsBackend discovers installed XDG .desktop applications, reads GNOME
// favorites, resolves themed/absolute icons, rasterizes icons to PNG via
// gdk-pixbuf-2.0, and launches apps natively via gio launch / gtk-launch.
type XDGAppsBackend struct {
	homeDir        string
	xdgDataHome    string
	xdgDataDirs    string
	currentDesktop string
	appDirs        []xdgAppDir
	iconBaseDirs   []string
	lookPathFn     func(string) (string, error)
	runCmdOutputFn func(context.Context, string, ...string) ([]byte, error)
	rasterizeFn    func(path string, maxSize int) ([]byte, error)
	launchCmdFn       func(binary string, args ...string) error
	dbusActivateFn    func(ctx context.Context, desktopID string) error
	isAppRunningFn    func(app DiscoveredDesktopApp) bool
	readyTimeout      time.Duration
	readyPollInterval time.Duration
}

func NewXDGAppsBackend() *XDGAppsBackend {
	home, _ := os.UserHomeDir()
	return &XDGAppsBackend{
		homeDir:           home,
		xdgDataHome:       os.Getenv("XDG_DATA_HOME"),
		xdgDataDirs:       os.Getenv("XDG_DATA_DIRS"),
		currentDesktop:    os.Getenv("XDG_CURRENT_DESKTOP"),
		lookPathFn:        exec.LookPath,
		runCmdOutputFn:    defaultRunCmdOutput,
		rasterizeFn:       rasterizeIconFileToPNG,
		launchCmdFn:       startDetachedCommand,
		dbusActivateFn:    activateDesktopAppDBus,
		isAppRunningFn:    isDesktopAppRunning,
		readyTimeout:      appLaunchReadyTimeout,
		readyPollInterval: appLaunchReadyPollInterval,
	}
}

func defaultRunCmdOutput(ctx context.Context, name string, args ...string) ([]byte, error) {
	return exec.CommandContext(ctx, name, args...).Output()
}

func startDetachedCommand(binary string, args ...string) error {
	return startDetachedCommandWithWait(binary, gioLaunchWaitTimeout, args...)
}

func startDetachedCommandWithWait(binary string, waitTimeout time.Duration, args ...string) error {
	cmd := exec.Command(binary, args...)
	cmd.Env = os.Environ()
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
	devNull, err := os.OpenFile(os.DevNull, os.O_RDWR, 0)
	if err == nil {
		cmd.Stdin = devNull
		cmd.Stdout = devNull
		cmd.Stderr = devNull
	}
	if err := cmd.Start(); err != nil {
		if devNull != nil {
			_ = devNull.Close()
		}
		return err
	}
	if devNull != nil {
		_ = devNull.Close()
	}

	waitCh := make(chan error, 1)
	go func() {
		waitCh <- cmd.Wait()
	}()

	if waitTimeout <= 0 {
		return nil
	}

	timer := time.NewTimer(waitTimeout)
	defer timer.Stop()
	select {
	case waitErr := <-waitCh:
		return waitErr
	case <-timer.C:
		// Launcher shim stayed alive beyond the wait window; background goroutine reaps it.
		return nil
	}
}

func (b *XDGAppsBackend) effectiveAppDirs() []xdgAppDir {
	if len(b.appDirs) > 0 {
		return b.appDirs
	}

	var dirs []xdgAppDir
	seen := make(map[string]bool)
	add := func(dirPath, source string) {
		clean := filepath.Clean(strings.TrimSpace(dirPath))
		if clean == "" || clean == "." || seen[clean] {
			return
		}
		seen[clean] = true
		dirs = append(dirs, xdgAppDir{path: clean, source: source})
	}

	// 1. User-local overrides & JetBrains Toolbox (~/.local/share/applications)
	dataHome := strings.TrimSpace(b.xdgDataHome)
	if dataHome == "" && b.homeDir != "" {
		dataHome = filepath.Join(b.homeDir, ".local", "share")
	}
	if dataHome != "" {
		add(filepath.Join(dataHome, "applications"), "local")
	}

	// 2. Snap applications
	add("/var/lib/snapd/desktop/applications", "snap")

	// 3. Flatpak user + system applications
	if b.homeDir != "" {
		add(filepath.Join(b.homeDir, ".local", "share", "flatpak", "exports", "share", "applications"), "flatpak")
	}
	add("/var/lib/flatpak/exports/share/applications", "flatpak")

	// 4. System XDG_DATA_DIRS
	rawDirs := strings.TrimSpace(b.xdgDataDirs)
	if rawDirs == "" {
		rawDirs = "/usr/local/share:/usr/share"
	}
	for _, base := range strings.Split(rawDirs, ":") {
		base = strings.TrimSpace(base)
		if base == "" {
			continue
		}
		src := "system"
		switch {
		case strings.Contains(base, "snapd"):
			src = "snap"
		case strings.Contains(base, "flatpak"):
			src = "flatpak"
		case b.homeDir != "" && strings.HasPrefix(base, b.homeDir):
			src = "local"
		}
		add(filepath.Join(base, "applications"), src)
	}
	add("/usr/local/share/applications", "system")
	add("/usr/share/applications", "system")

	return dirs
}

func (b *XDGAppsBackend) effectiveIconBaseDirs() []string {
	if len(b.iconBaseDirs) > 0 {
		return b.iconBaseDirs
	}
	var dirs []string
	seen := make(map[string]bool)
	add := func(p string) {
		clean := filepath.Clean(strings.TrimSpace(p))
		if clean == "" || clean == "." || seen[clean] {
			return
		}
		seen[clean] = true
		dirs = append(dirs, clean)
	}

	if b.homeDir != "" {
		add(filepath.Join(b.homeDir, ".local", "share", "icons"))
		add(filepath.Join(b.homeDir, ".icons"))
	}
	add("/usr/share/icons")
	add("/var/lib/snapd/desktop/icons")
	if b.homeDir != "" {
		add(filepath.Join(b.homeDir, ".local", "share", "flatpak", "exports", "share", "icons"))
	}
	add("/var/lib/flatpak/exports/share/icons")
	add("/usr/local/share/icons")
	return dirs
}

func (b *XDGAppsBackend) effectiveDesktopTokens() []string {
	raw := strings.TrimSpace(b.currentDesktop)
	if raw == "" {
		raw = "GNOME"
	}
	var tokens []string
	for _, part := range strings.Split(raw, ":") {
		p := strings.ToLower(strings.TrimSpace(part))
		if p != "" {
			tokens = append(tokens, p)
		}
	}
	if len(tokens) == 0 {
		return []string{"gnome"}
	}
	return tokens
}

func (b *XDGAppsBackend) DiscoverApps(ctx context.Context) ([]DiscoveredDesktopApp, error) {
	dirs := b.effectiveAppDirs()
	desktopTokens := b.effectiveDesktopTokens()
	themeChain := b.buildIconThemeChain(ctx)
	iconBaseDirs := b.effectiveIconBaseDirs()
	iconResolveCache := make(map[string]resolvedIconMeta)

	seenDesktopIDs := make(map[string]bool)
	var discovered []DiscoveredDesktopApp

	for _, dir := range dirs {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		info, err := os.Stat(dir.path)
		if err != nil || !info.IsDir() {
			continue
		}

		var desktopFiles []string
		walkErr := filepath.WalkDir(dir.path, func(p string, d fs.DirEntry, walkErr error) error {
			if err := ctx.Err(); err != nil {
				return err
			}
			if walkErr != nil {
				return nil
			}
			if d.IsDir() {
				// Prevent deep traversal on unexpected nested trees.
				if p != dir.path {
					rel, relErr := filepath.Rel(dir.path, p)
					if relErr != nil || strings.Count(rel, string(filepath.Separator)) > 2 {
						return filepath.SkipDir
					}
				}
				return nil
			}
			if strings.HasSuffix(d.Name(), ".desktop") {
				desktopFiles = append(desktopFiles, p)
			}
			return nil
		})
		if walkErr != nil && ctx.Err() != nil {
			return nil, ctx.Err()
		}

		for _, fullPath := range desktopFiles {
			if err := ctx.Err(); err != nil {
				return nil, err
			}
			rel, err := filepath.Rel(dir.path, fullPath)
			if err != nil {
				continue
			}
			desktopID := strings.ReplaceAll(filepath.ToSlash(rel), "/", "-")
			if !isValidDesktopID(desktopID) || seenDesktopIDs[desktopID] {
				continue
			}

			parsed, err := parseDesktopEntryFile(fullPath)
			if err != nil {
				log.Printf("Apps scanner: skipping %s: %v", fullPath, err)
				continue
			}
			if !parsed.hasDesktopEntry {
				continue
			}

			// Mask lower-precedence files with the same desktop_id even if this
			// override sets Hidden=true or NoDisplay=true (Freedesktop spec).
			seenDesktopIDs[desktopID] = true

			if !b.isUsableDesktopEntry(desktopID, parsed, desktopTokens) {
				continue
			}

			var iconMeta resolvedIconMeta
			if parsed.icon != "" {
				if cached, ok := iconResolveCache[parsed.icon]; ok {
					iconMeta = cached
				} else {
					iconMeta = resolveIconPathAndID(parsed.icon, themeChain, iconBaseDirs)
					iconResolveCache[parsed.icon] = iconMeta
				}
			}

			discovered = append(discovered, DiscoveredDesktopApp{
				DesktopID:       desktopID,
				DesktopFilePath: fullPath,
				Name:            parsed.name,
				Comment:         parsed.comment,
				Categories:      parsed.categories,
				IconID:          iconMeta.iconID,
				IconPath:        iconMeta.iconPath,
				Source:          dir.source,
				ExecLine:        parsed.execLine,
				StartupWMClass:  parsed.startupWMClass,
				DBusActivatable: parsed.dbusActivatable,
			})
		}
	}

	return discovered, nil
}

func (b *XDGAppsBackend) GetGNOMEFavorites(ctx context.Context) ([]string, error) {
	cmdCtx, cancel := context.WithTimeout(ctx, gsettingsCmdTimeout)
	defer cancel()

	out, err := b.runCmdOutputFn(cmdCtx, "gsettings", "get", "org.gnome.shell", "favorite-apps")
	if err != nil {
		return nil, err
	}
	return parseGVariantStringArray(string(out)), nil
}

func (b *XDGAppsBackend) RasterizeIconPNG(_ context.Context, iconPath string, maxSize int) ([]byte, error) {
	if strings.TrimSpace(iconPath) == "" {
		return nil, fmt.Errorf("empty icon path")
	}
	return b.rasterizeFn(iconPath, maxSize)
}

func (b *XDGAppsBackend) effectiveReadyTimeout() time.Duration {
	if b.readyTimeout > 0 {
		return b.readyTimeout
	}
	return appLaunchReadyTimeout
}

func (b *XDGAppsBackend) effectiveReadyPollInterval() time.Duration {
	if b.readyPollInterval > 0 {
		return b.readyPollInterval
	}
	return appLaunchReadyPollInterval
}

func (b *XDGAppsBackend) waitForAppRunning(ctx context.Context, app DiscoveredDesktopApp) bool {
	if ctx.Err() != nil {
		return false
	}
	if b.isAppRunningFn == nil {
		return true
	}
	if b.isAppRunningFn(app) {
		return true
	}

	timeout := b.effectiveReadyTimeout()
	pollInterval := b.effectiveReadyPollInterval()
	deadline := time.NewTimer(timeout)
	defer deadline.Stop()
	ticker := time.NewTicker(pollInterval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return false
		case <-deadline.C:
			return b.isAppRunningFn(app)
		case <-ticker.C:
			if b.isAppRunningFn(app) {
				return true
			}
		}
	}
}

func (b *XDGAppsBackend) LaunchDesktopApp(ctx context.Context, app DiscoveredDesktopApp) error {
	if strings.TrimSpace(app.DesktopFilePath) == "" {
		return fmt.Errorf("desktop file path is empty")
	}
	if _, err := os.Stat(app.DesktopFilePath); err != nil {
		return fmt.Errorf("desktop file unavailable: %w", err)
	}

	canVerify := len(appProcessMatchTokens(app)) > 0 && b.isAppRunningFn != nil
	alreadyRunning := canVerify && b.isAppRunningFn(app)

	if app.DBusActivatable && b.dbusActivateFn != nil {
		if err := b.dbusActivateFn(ctx, app.DesktopID); err == nil {
			return nil
		} else {
			log.Printf("Apps launcher: D-Bus activate %s failed (%v); falling back to gio/gtk-launch", app.DesktopID, err)
		}
	}

	readyTimeout := b.effectiveReadyTimeout()
	hasLauncher := false

	if err := ctx.Err(); err != nil {
		return err
	}

	if gioPath, err := b.lookPathFn("gio"); err == nil && gioPath != "" {
		hasLauncher = true
		if err := b.launchCmdFn(gioPath, "launch", "--", app.DesktopFilePath); err == nil {
			if !canVerify || alreadyRunning || b.waitForAppRunning(ctx, app) {
				return nil
			}
			log.Printf("Apps launcher: gio launch %s exited 0 but process not detected within %v; falling back to gtk-launch", app.DesktopID, readyTimeout)
		} else {
			log.Printf("Apps launcher: gio launch %s failed (%v); falling back to gtk-launch", app.DesktopID, err)
		}
	}

	if err := ctx.Err(); err != nil {
		return err
	}

	if gtkLaunchPath, err := b.lookPathFn("gtk-launch"); err == nil && gtkLaunchPath != "" {
		target := strings.TrimSuffix(app.DesktopID, ".desktop")
		if err := b.launchCmdFn(gtkLaunchPath, "--", target); err != nil {
			log.Printf("Apps launcher: gtk-launch %s failed: %v", app.DesktopID, err)
			return err
		}
		if !canVerify || alreadyRunning || b.waitForAppRunning(ctx, app) {
			return nil
		}
		return fmt.Errorf("application %s did not start within %v", app.Name, readyTimeout)
	}

	if hasLauncher {
		return fmt.Errorf("application %s did not start within %v", app.Name, readyTimeout)
	}
	return fmt.Errorf("neither gio nor gtk-launch is available on host")
}

var genericAppTokenDenylist = map[string]bool{
	"env":                  true,
	"sh":                   true,
	"bash":                 true,
	"dash":                 true,
	"zsh":                  true,
	"flatpak":              true,
	"snap":                 true,
	"snapd":                true,
	"gio":                  true,
	"gtk-launch":           true,
	"python":               true,
	"python3":              true,
	"java":                 true,
	"node":                 true,
	"electron":             true,
	"xdg-open":             true,
	"aexdeck": true,
}

var genericParentDirDenylist = map[string]bool{
	"usr":   true,
	"local": true,
	"opt":   true,
	"snap":  true,
	"var":   true,
	"home":  true,
}

func appProcessMatchTokens(app DiscoveredDesktopApp) []string {
	execLine := strings.TrimSpace(app.ExecLine)
	if execLine == "" {
		return nil
	}
	execBin := strings.TrimSpace(extractExecBinary(execLine))
	if execBin == "" {
		return nil
	}

	seen := make(map[string]bool)
	var tokens []string
	addToken := func(raw string) {
		tok := strings.ToLower(strings.TrimSpace(raw))
		if len(tok) < 3 || genericAppTokenDenylist[tok] || seen[tok] {
			return
		}
		seen[tok] = true
		tokens = append(tokens, tok)
	}

	base := filepath.Base(execBin)
	addToken(base)
	for _, suffix := range []string{"-stable", "-bin"} {
		if strings.HasSuffix(strings.ToLower(base), suffix) {
			addToken(strings.TrimSuffix(base, suffix))
		}
	}

	if filepath.IsAbs(execBin) {
		if resolved, err := filepath.EvalSymlinks(execBin); err == nil {
			addToken(filepath.Base(resolved))
		}
		cleanBin := filepath.ToSlash(filepath.Clean(execBin))
		if idx := strings.LastIndex(cleanBin, "/bin/"); idx > 0 {
			parent := filepath.Base(cleanBin[:idx])
			if !genericParentDirDenylist[strings.ToLower(parent)] {
				addToken(parent)
			}
		}
	}

	if strings.EqualFold(base, "flatpak") || strings.EqualFold(base, "snap") {
		args := splitDesktopExec(execLine)
		foundRun := false
		for _, arg := range args {
			a := strings.TrimSpace(arg)
			if a == "" {
				continue
			}
			if !foundRun {
				if a == "run" {
					foundRun = true
				}
				continue
			}
			if strings.HasPrefix(a, "-") || strings.HasPrefix(a, "%") {
				continue
			}
			addToken(a)
			break
		}
	}

	return tokens
}

func isDesktopAppRunning(app DiscoveredDesktopApp) bool {
	tokens := appProcessMatchTokens(app)
	if len(tokens) == 0 {
		return false
	}

	entries, err := os.ReadDir("/proc")
	if err != nil {
		return false
	}
	selfPID := os.Getpid()
	uid := os.Getuid()

	for _, entry := range entries {
		if !entry.IsDir() {
			continue
		}
		pid, err := strconv.Atoi(entry.Name())
		if err != nil || pid <= 0 || pid == selfPID {
			continue
		}
		procDir := filepath.Join("/proc", entry.Name())
		info, err := os.Stat(procDir)
		if err != nil {
			continue
		}
		st, ok := info.Sys().(*syscall.Stat_t)
		if !ok || uid < 0 || int(st.Uid) != uid {
			continue
		}
		if statBytes, err := os.ReadFile(filepath.Join(procDir, "stat")); err == nil {
			if rparen := strings.LastIndexByte(string(statBytes), ')'); rparen >= 0 && rparen+2 < len(statBytes) {
				if statBytes[rparen+2] == 'Z' {
					continue
				}
			}
		}

		commLower := ""
		if commBytes, err := os.ReadFile(filepath.Join(procDir, "comm")); err == nil {
			commLower = strings.ToLower(strings.TrimSpace(string(commBytes)))
		}
		cmdlineLower := ""
		if cmdBytes, err := os.ReadFile(filepath.Join(procDir, "cmdline")); err == nil {
			cmdlineLower = strings.ToLower(strings.ReplaceAll(string(cmdBytes), "\x00", " "))
		}

		for _, tok := range tokens {
			if commLower == tok || (cmdlineLower != "" && strings.Contains(cmdlineLower, tok)) {
				return true
			}
		}
	}
	return false
}

func dbusDesktopTarget(desktopID string) (string, dbus.ObjectPath, bool) {
	id := strings.TrimSpace(desktopID)
	if !strings.HasSuffix(id, ".desktop") {
		return "", "", false
	}
	busName := strings.TrimSuffix(id, ".desktop")
	if busName == "" || strings.HasPrefix(busName, ".") || strings.HasSuffix(busName, ".") || strings.Contains(busName, "..") {
		return "", "", false
	}
	elems := strings.Split(busName, ".")
	if len(elems) < 2 {
		return "", "", false
	}
	for _, elem := range elems {
		if elem == "" {
			return "", "", false
		}
		if elem[0] >= '0' && elem[0] <= '9' {
			return "", "", false
		}
		for i := 0; i < len(elem); i++ {
			ch := elem[i]
			valid := (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-'
			if !valid {
				return "", "", false
			}
		}
	}
	rawPath := "/" + strings.ReplaceAll(strings.ReplaceAll(busName, ".", "/"), "-", "_")
	objPath := dbus.ObjectPath(rawPath)
	if !objPath.IsValid() {
		return "", "", false
	}
	return busName, objPath, true
}

func activateDesktopAppDBus(ctx context.Context, desktopID string) error {
	busName, objPath, ok := dbusDesktopTarget(desktopID)
	if !ok {
		return fmt.Errorf("invalid D-Bus desktop ID %q", desktopID)
	}
	callCtx, cancel := context.WithTimeout(ctx, dbusActivateTimeout)
	defer cancel()

	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return fmt.Errorf("connect session bus: %w", err)
	}
	defer conn.Close()

	return conn.Object(busName, objPath).
		CallWithContext(callCtx, "org.freedesktop.Application.Activate", 0, map[string]dbus.Variant{}).Err
}

type parsedDesktopEntry struct {
	hasDesktopEntry bool
	entryType       string
	name            string
	localizedName   string
	comment         string
	localizedComm   string
	execLine        string
	tryExec         string
	icon            string
	startupWMClass  string
	categories      []string
	onlyShowIn      []string
	notShowIn       []string
	hidden          bool
	noDisplay       bool
	terminal        bool
	dbusActivatable bool
}

func parseDesktopEntryFile(path string) (parsedDesktopEntry, error) {
	f, err := os.Open(path)
	if err != nil {
		return parsedDesktopEntry{}, err
	}
	defer f.Close()

	st, err := f.Stat()
	if err != nil {
		return parsedDesktopEntry{}, err
	}
	if !st.Mode().IsRegular() {
		return parsedDesktopEntry{}, fmt.Errorf("desktop entry is not a regular file")
	}

	var entry parsedDesktopEntry
	inDesktopEntry := false

	scanner := bufio.NewScanner(io.LimitReader(f, desktopEntryMaxReadBytes))
	scanner.Buffer(make([]byte, 0, 16*1024), 256*1024)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			if line == "[Desktop Entry]" {
				inDesktopEntry = true
				entry.hasDesktopEntry = true
				continue
			}
			if inDesktopEntry {
				// Stop once [Desktop Entry] ends so [Desktop Action ...] keys
				// never overwrite the main entry's Name/Exec/Icon.
				break
			}
			continue
		}
		if !inDesktopEntry {
			continue
		}

		eq := strings.IndexByte(line, '=')
		if eq <= 0 {
			continue
		}
		key := strings.TrimSpace(line[:eq])
		val := strings.TrimSpace(line[eq+1:])

		switch {
		case key == "Type":
			entry.entryType = val
		case key == "Name":
			entry.name = unescapeDesktopValue(val)
		case strings.HasPrefix(key, "Name[") && entry.localizedName == "":
			entry.localizedName = unescapeDesktopValue(val)
		case key == "Comment":
			entry.comment = unescapeDesktopValue(val)
		case strings.HasPrefix(key, "Comment[") && entry.localizedComm == "":
			entry.localizedComm = unescapeDesktopValue(val)
		case key == "Exec":
			entry.execLine = val
		case key == "TryExec":
			entry.tryExec = unescapeDesktopValue(val)
		case key == "Icon":
			entry.icon = unescapeDesktopValue(val)
		case key == "StartupWMClass":
			entry.startupWMClass = unescapeDesktopValue(val)
		case key == "Categories":
			entry.categories = splitSemicolonList(val)
		case key == "OnlyShowIn":
			entry.onlyShowIn = splitSemicolonList(val)
		case key == "NotShowIn":
			entry.notShowIn = splitSemicolonList(val)
		case key == "Hidden":
			entry.hidden = strings.EqualFold(val, "true")
		case key == "NoDisplay":
			entry.noDisplay = strings.EqualFold(val, "true")
		case key == "Terminal":
			entry.terminal = strings.EqualFold(val, "true")
		case key == "DBusActivatable":
			entry.dbusActivatable = strings.EqualFold(val, "true")
		}
	}
	if err := scanner.Err(); err != nil {
		return parsedDesktopEntry{}, err
	}

	if entry.name == "" {
		entry.name = entry.localizedName
	}
	if entry.comment == "" {
		entry.comment = entry.localizedComm
	}
	return entry, nil
}

func (b *XDGAppsBackend) isUsableDesktopEntry(desktopID string, entry parsedDesktopEntry, desktopTokens []string) bool {
	if strings.EqualFold(desktopID, selfDesktopID) {
		return false
	}
	if entry.entryType != "Application" {
		return false
	}
	if strings.TrimSpace(entry.name) == "" {
		return false
	}
	if entry.hidden || entry.noDisplay {
		return false
	}
	// Strictly exclude terminal/CLI applications (Terminal=true or ConsoleOnly).
	if entry.terminal {
		return false
	}
	for _, cat := range entry.categories {
		if strings.EqualFold(cat, "ConsoleOnly") {
			return false
		}
	}
	// Enforce desktop environment visibility rules (OnlyShowIn / NotShowIn).
	if len(entry.onlyShowIn) > 0 && !desktopListIntersects(entry.onlyShowIn, desktopTokens) {
		return false
	}
	if len(entry.notShowIn) > 0 && desktopListIntersects(entry.notShowIn, desktopTokens) {
		return false
	}
	// Validate TryExec when declared.
	if entry.tryExec != "" && !b.isExecutableAvailable(entry.tryExec) {
		return false
	}
	// Validate Exec binary unless DBusActivatable=true.
	if strings.TrimSpace(entry.execLine) == "" {
		return entry.dbusActivatable
	}
	if !entry.dbusActivatable {
		execBin := extractExecBinary(entry.execLine)
		if execBin == "" || !b.isExecutableAvailable(execBin) {
			return false
		}
	}
	return true
}

func (b *XDGAppsBackend) isExecutableAvailable(bin string) bool {
	bin = strings.TrimSpace(bin)
	if bin == "" {
		return false
	}
	if strings.ContainsRune(bin, filepath.Separator) {
		info, err := os.Stat(bin)
		return err == nil && !info.IsDir() && info.Mode()&0o111 != 0
	}
	p, err := b.lookPathFn(bin)
	return err == nil && p != ""
}

// extractExecBinary parses the primary command token from a Desktop Entry Exec=
// line, honoring XDG quoting/escaping and skipping leading `env` and `KEY=VAL`
// environment variable assignments.
func extractExecBinary(execLine string) string {
	tokens := splitDesktopExec(execLine)
	inEnv := false
	for i := 0; i < len(tokens); i++ {
		tok := strings.TrimSpace(tokens[i])
		if tok == "" {
			continue
		}
		if !inEnv && (tok == "env" || tok == "/usr/bin/env") {
			inEnv = true
			continue
		}
		if inEnv {
			if tok == "--" {
				inEnv = false
				continue
			}
			if tok == "-u" || tok == "--unset" || tok == "-C" || tok == "--chdir" {
				i++ // skip the flag argument
				continue
			}
			if strings.HasPrefix(tok, "-") {
				continue
			}
		}
		if isEnvAssignmentToken(tok) {
			continue
		}
		return tok
	}
	return ""
}

func isEnvAssignmentToken(tok string) bool {
	eq := strings.IndexByte(tok, '=')
	if eq <= 0 {
		return false
	}
	if strings.ContainsRune(tok[:eq], '/') {
		return false
	}
	for i := 0; i < eq; i++ {
		ch := tok[i]
		isValid := (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_' || (i > 0 && ch >= '0' && ch <= '9')
		if !isValid {
			return false
		}
	}
	return true
}

func splitDesktopExec(line string) []string {
	var tokens []string
	var cur strings.Builder
	inDouble := false
	inSingle := false
	escaped := false
	hasToken := false

	for i := 0; i < len(line); i++ {
		ch := line[i]
		if escaped {
			cur.WriteByte(ch)
			escaped = false
			hasToken = true
			continue
		}
		if ch == '\\' && !inSingle {
			escaped = true
			hasToken = true
			continue
		}
		if ch == '"' && !inSingle {
			inDouble = !inDouble
			hasToken = true
			continue
		}
		if ch == '\'' && !inDouble {
			inSingle = !inSingle
			hasToken = true
			continue
		}
		if (ch == ' ' || ch == '\t') && !inDouble && !inSingle {
			if hasToken {
				tokens = append(tokens, cur.String())
				cur.Reset()
				hasToken = false
			}
			continue
		}
		cur.WriteByte(ch)
		hasToken = true
	}
	if hasToken {
		tokens = append(tokens, cur.String())
	}
	return tokens
}

func desktopListIntersects(entryList, currentTokens []string) bool {
	for _, a := range entryList {
		al := strings.ToLower(strings.TrimSpace(a))
		if al == "" {
			continue
		}
		for _, b := range currentTokens {
			if al == b {
				return true
			}
		}
	}
	return false
}

func splitSemicolonList(raw string) []string {
	var out []string
	for _, part := range strings.Split(raw, ";") {
		p := strings.TrimSpace(part)
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

func unescapeDesktopValue(v string) string {
	if !strings.ContainsRune(v, '\\') {
		return v
	}
	var b strings.Builder
	b.Grow(len(v))
	for i := 0; i < len(v); i++ {
		if v[i] == '\\' && i+1 < len(v) {
			i++
			switch v[i] {
			case 's':
				b.WriteByte(' ')
			case 'n':
				b.WriteByte('\n')
			case 't':
				b.WriteByte('\t')
			case 'r':
				b.WriteByte('\r')
			case '\\':
				b.WriteByte('\\')
			default:
				b.WriteByte(v[i])
			}
			continue
		}
		b.WriteByte(v[i])
	}
	return b.String()
}

func parseGVariantStringArray(raw string) []string {
	s := strings.TrimSpace(raw)
	if s == "" || strings.HasPrefix(s, "@as []") || s == "[]" {
		return nil
	}
	start := strings.IndexByte(s, '[')
	end := strings.LastIndexByte(s, ']')
	if start < 0 || end <= start {
		return nil
	}
	inner := s[start+1 : end]
	var result []string
	var cur strings.Builder
	inQuote := byte(0)
	escaped := false

	for i := 0; i < len(inner); i++ {
		ch := inner[i]
		if inQuote == 0 {
			if ch == '\'' || ch == '"' {
				inQuote = ch
				cur.Reset()
			}
			continue
		}
		if escaped {
			cur.WriteByte(ch)
			escaped = false
			continue
		}
		if ch == '\\' {
			escaped = true
			continue
		}
		if ch == inQuote {
			val := strings.TrimSpace(cur.String())
			if val != "" {
				result = append(result, val)
			}
			inQuote = 0
			continue
		}
		cur.WriteByte(ch)
	}
	return result
}

type resolvedIconMeta struct {
	iconID   string
	iconPath string
}

func (b *XDGAppsBackend) buildIconThemeChain(ctx context.Context) []string {
	baseDirs := b.effectiveIconBaseDirs()
	var queue []string

	cmdCtx, cancel := context.WithTimeout(ctx, gsettingsCmdTimeout)
	defer cancel()
	if out, err := b.runCmdOutputFn(cmdCtx, "gsettings", "get", "org.gnome.desktop.interface", "icon-theme"); err == nil {
		theme := strings.Trim(strings.TrimSpace(string(out)), "'\"")
		if theme != "" {
			queue = append(queue, theme)
		}
	}
	if len(queue) == 0 {
		queue = append(queue, "Yaru")
	}

	seen := make(map[string]bool)
	var chain []string

	for len(queue) > 0 {
		theme := strings.TrimSpace(queue[0])
		queue = queue[1:]
		if theme == "" || seen[theme] {
			continue
		}
		seen[theme] = true
		chain = append(chain, theme)

		for _, parent := range readThemeInherits(theme, baseDirs) {
			if !seen[parent] {
				queue = append(queue, parent)
			}
		}
	}
	if !seen["hicolor"] {
		chain = append(chain, "hicolor")
	}
	return chain
}

func readThemeInherits(theme string, baseDirs []string) []string {
	if !isSafeSinglePathToken(theme) {
		return nil
	}
	for _, base := range baseDirs {
		idxPath := filepath.Join(base, theme, "index.theme")
		if !isPathWithinDir(base, idxPath) {
			continue
		}
		f, err := os.Open(idxPath)
		if err != nil {
			continue
		}
		st, err := f.Stat()
		if err != nil || !st.Mode().IsRegular() {
			_ = f.Close()
			continue
		}
		var parents []string
		inHeader := false
		scanner := bufio.NewScanner(io.LimitReader(f, desktopEntryMaxReadBytes))
		scanner.Buffer(make([]byte, 0, 16*1024), 256*1024)
		for scanner.Scan() {
			line := strings.TrimSpace(scanner.Text())
			if line == "" || strings.HasPrefix(line, "#") {
				continue
			}
			if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
				if line == "[Icon Theme]" {
					inHeader = true
					continue
				}
				if inHeader {
					break
				}
				continue
			}
			if inHeader && strings.HasPrefix(line, "Inherits=") {
				for _, item := range strings.Split(strings.TrimPrefix(line, "Inherits="), ",") {
					p := strings.TrimSpace(item)
					if isSafeSinglePathToken(p) {
						parents = append(parents, p)
					}
				}
				break
			}
		}
		_ = f.Close()
		if len(parents) > 0 {
			return parents
		}
	}
	return nil
}

var (
	preferredIconSizes = []string{
		"128x128",
		"96x96",
		"48x48@2x",
		"256x256",
		"64x64",
		"scalable",
		"48x48",
		"512x512",
		"32x32",
		"256x256@2x",
		"64x64@2x",
	}
	preferredIconContexts = []string{
		"apps",
		"categories",
		"places",
		"devices",
		"status",
		"mimetypes",
	}
	preferredIconExts = []string{".png", ".svg", ".xpm"}
)

func resolveIconPathAndID(iconName string, themeChain []string, iconBaseDirs []string) resolvedIconMeta {
	path := resolveIconFilePath(iconName, themeChain, iconBaseDirs)
	if path == "" {
		return resolvedIconMeta{}
	}
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() {
		return resolvedIconMeta{}
	}
	id := computeIconID(path, info.ModTime().Unix(), info.Size())
	return resolvedIconMeta{
		iconID:   id,
		iconPath: path,
	}
}

func computeIconID(absPath string, mtimeUnix, sizeBytes int64) string {
	raw := absPath + "|" + strconv.FormatInt(mtimeUnix, 10) + "|" + strconv.FormatInt(sizeBytes, 10)
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:8])
}

func isSafeSinglePathToken(token string) bool {
	if token == "" || token == "." || token == ".." || len(token) > 256 {
		return false
	}
	if strings.HasPrefix(token, "-") || strings.Contains(token, "..") || strings.ContainsAny(token, "/\\\x00") {
		return false
	}
	for _, r := range token {
		if unicode.IsControl(r) {
			return false
		}
	}
	return true
}

func isPathWithinDir(baseDir, candidate string) bool {
	cleanBase := filepath.Clean(baseDir)
	cleanCandidate := filepath.Clean(candidate)
	rel, err := filepath.Rel(cleanBase, cleanCandidate)
	if err != nil || rel == "." || rel == ".." {
		return false
	}
	return !strings.HasPrefix(rel, ".."+string(filepath.Separator))
}

func validateIconInputFile(path string) error {
	if strings.TrimSpace(path) == "" {
		return fmt.Errorf("empty icon path")
	}
	for _, r := range path {
		if unicode.IsControl(r) {
			return fmt.Errorf("icon path contains control characters")
		}
	}
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	if !info.Mode().IsRegular() {
		return fmt.Errorf("icon path is not a regular file")
	}
	size := info.Size()
	if size <= 0 {
		return fmt.Errorf("icon file is empty")
	}
	lower := strings.ToLower(path)
	limit := int64(appIconMaxRasterInputBytes)
	if strings.HasSuffix(lower, ".svg") || strings.HasSuffix(lower, ".svgz") {
		limit = int64(appIconMaxSVGInputBytes)
	}
	if size > limit {
		return fmt.Errorf("icon file size %d exceeds limit %d", size, limit)
	}
	return nil
}

func resolveIconFilePath(iconName string, themeChain []string, iconBaseDirs []string) string {
	iconName = strings.TrimSpace(iconName)
	if iconName == "" {
		return ""
	}
	for _, r := range iconName {
		if unicode.IsControl(r) {
			return ""
		}
	}

	// 1. Direct absolute path (e.g., Snap icons /snap/.../icon.png).
	if filepath.IsAbs(iconName) {
		clean := filepath.Clean(iconName)
		if isReadableRegularFile(clean) {
			return clean
		}
		return ""
	}

	// Non-absolute icon names must be a single safe path token (no traversal or separators).
	if !isSafeSinglePathToken(iconName) {
		return ""
	}

	// Strip accidental extension from themed icon names (e.g. "foo.png" -> "foo").
	baseName := iconName
	for _, ext := range []string{".png", ".svg", ".xpm", ".ico"} {
		if strings.HasSuffix(strings.ToLower(baseName), ext) {
			baseName = baseName[:len(baseName)-len(ext)]
			break
		}
	}
	if !isSafeSinglePathToken(baseName) {
		return ""
	}

	// 2. Search across icon theme hierarchy.
	for _, theme := range themeChain {
		if !isSafeSinglePathToken(theme) {
			continue
		}
		for _, baseDir := range iconBaseDirs {
			themeDir := filepath.Join(baseDir, theme)
			if !isPathWithinDir(baseDir, themeDir) {
				continue
			}
			if st, err := os.Stat(themeDir); err != nil || !st.IsDir() {
				continue
			}
			for _, sizeDir := range preferredIconSizes {
				for _, ctxDir := range preferredIconContexts {
					dir := filepath.Join(themeDir, sizeDir, ctxDir)
					for _, ext := range preferredIconExts {
						candidate := filepath.Join(dir, baseName+ext)
						if isPathWithinDir(baseDir, candidate) && isReadableRegularFile(candidate) {
							return candidate
						}
					}
				}
			}
			// Fallback: <context>/<size> layout used by some themes.
			for _, ctxDir := range preferredIconContexts {
				for _, sizeDir := range preferredIconSizes {
					dir := filepath.Join(themeDir, ctxDir, sizeDir)
					for _, ext := range preferredIconExts {
						candidate := filepath.Join(dir, baseName+ext)
						if isPathWithinDir(baseDir, candidate) && isReadableRegularFile(candidate) {
							return candidate
						}
					}
				}
			}
		}
	}

	// 3. Fallback to /usr/share/pixmaps.
	const pixmapsDir = "/usr/share/pixmaps"
	for _, ext := range preferredIconExts {
		candidate := filepath.Join(pixmapsDir, baseName+ext)
		if isPathWithinDir(pixmapsDir, candidate) && isReadableRegularFile(candidate) {
			return candidate
		}
	}
	if baseName != iconName {
		candidate := filepath.Join(pixmapsDir, iconName)
		if isPathWithinDir(pixmapsDir, candidate) && isReadableRegularFile(candidate) {
			return candidate
		}
	}

	return ""
}

func isReadableRegularFile(path string) bool {
	return validateIconInputFile(path) == nil
}
