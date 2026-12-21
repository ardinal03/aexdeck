package service

import (
	"context"
	"encoding/base64"
	"fmt"
	"log"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode"

	"aexdeck/internal/transport"
)

const (
	appsCatalogCacheTTL    = 60 * time.Second
	appIconTargetSize      = 96
	appIconFallbackSize    = 64
	appIconMaxBytes        = 64 * 1024
	appIconCacheMaxEntries = 128
	appLaunchDebounce      = 500 * time.Millisecond
)

// DiscoveredDesktopApp represents a validated, usable XDG desktop entry on the host.
type DiscoveredDesktopApp struct {
	DesktopID       string
	DesktopFilePath string
	Name            string
	Comment         string
	Categories      []string
	IconID          string
	IconPath        string
	Source          string
	ExecLine        string
	StartupWMClass  string
	DBusActivatable bool
}

// ResolvedWindowApp holds the desktop_id, display name, and icon_id matched for a running window.
type ResolvedWindowApp struct {
	DesktopID string
	AppName   string
	IconID    string
}

// AppsBackend abstracts OS discovery, GNOME favorites, icon rasterization, and launching.
type AppsBackend interface {
	DiscoverApps(ctx context.Context) ([]DiscoveredDesktopApp, error)
	GetGNOMEFavorites(ctx context.Context) ([]string, error)
	RasterizeIconPNG(ctx context.Context, iconPath string, maxSize int) ([]byte, error)
	LaunchDesktopApp(ctx context.Context, app DiscoveredDesktopApp) error
}

type appIconCacheEntry struct {
	iconID     string
	mimeType   string
	dataBase64 string
}

type iconInFlightCall struct {
	done    chan struct{}
	payload transport.AppIconPayload
	err     error
}

// AppsController manages allowlisted Ubuntu desktop application discovery,
// cached icon rasterization, and safe launching.
type AppsController struct {
	backend AppsBackend
	nowFn   func() time.Time

	refreshMu      sync.Mutex
	mu             sync.Mutex
	catalogLoaded         bool
	catalogUpdated        time.Time
	catalog               transport.AppsCatalogPayload
	appsByID              map[string]DiscoveredDesktopApp
	windowMatchCandidates []DiscoveredDesktopApp
	iconSources           map[string]string
	iconCache      map[string]appIconCacheEntry
	iconCacheOrder []string
	iconFailed     map[string]bool
	iconInFlight   map[string]*iconInFlightCall
	lastLaunchAt   map[string]time.Time
	inFlightLaunch map[string]bool
}

func NewAppsController(backend AppsBackend) *AppsController {
	return &AppsController{
		backend:        backend,
		nowFn:          time.Now,
		appsByID:       make(map[string]DiscoveredDesktopApp),
		iconSources:    make(map[string]string),
		iconCache:      make(map[string]appIconCacheEntry),
		iconFailed:     make(map[string]bool),
		iconInFlight:   make(map[string]*iconInFlightCall),
		lastLaunchAt:   make(map[string]time.Time),
		inFlightLaunch: make(map[string]bool),
	}
}

// GetCatalog returns the cached apps catalog when fresh within appsCatalogCacheTTL,
// otherwise performs a discovery scan.
func (c *AppsController) GetCatalog(ctx context.Context) (transport.AppsCatalogPayload, error) {
	c.mu.Lock()
	if c.catalogLoaded && c.nowFn().Sub(c.catalogUpdated) < appsCatalogCacheTTL {
		out := cloneAppsCatalog(c.catalog)
		c.mu.Unlock()
		return out, nil
	}
	c.mu.Unlock()

	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()

	c.mu.Lock()
	if c.catalogLoaded && c.nowFn().Sub(c.catalogUpdated) < appsCatalogCacheTTL {
		out := cloneAppsCatalog(c.catalog)
		c.mu.Unlock()
		return out, nil
	}
	c.mu.Unlock()

	return c.refreshLocked(ctx)
}

// Refresh rescans XDG .desktop entries, GNOME favorites, and icon metadata.
func (c *AppsController) Refresh(ctx context.Context) (transport.AppsCatalogPayload, error) {
	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()
	return c.refreshLocked(ctx)
}

func (c *AppsController) refreshLocked(ctx context.Context) (transport.AppsCatalogPayload, error) {
	if c.backend == nil {
		return transport.AppsCatalogPayload{Available: false, Apps: []transport.AppEntryPayload{}}, fmt.Errorf("apps backend unavailable")
	}

	discovered, err := c.backend.DiscoverApps(ctx)
	if err != nil {
		return transport.AppsCatalogPayload{Available: false, Apps: []transport.AppEntryPayload{}}, fmt.Errorf("discover apps: %w", err)
	}

	favorites, favErr := c.backend.GetGNOMEFavorites(ctx)
	if favErr != nil {
		log.Printf("AppsController: gsettings favorites unavailable (continuing without favorites): %v", favErr)
	}

	favExact := make(map[string]int, len(favorites))
	favLower := make(map[string]int, len(favorites))
	for i, id := range favorites {
		trimmed := strings.TrimSpace(id)
		if trimmed == "" {
			continue
		}
		if _, exists := favExact[trimmed]; !exists {
			favExact[trimmed] = i
		}
		lower := strings.ToLower(trimmed)
		if _, exists := favLower[lower]; !exists {
			favLower[lower] = i
		}
	}

	now := c.nowFn()
	appsByID := make(map[string]DiscoveredDesktopApp, len(discovered))
	iconSources := make(map[string]string, len(discovered))
	payloadApps := make([]transport.AppEntryPayload, 0, len(discovered))

	for _, app := range discovered {
		appsByID[app.DesktopID] = app
		if app.IconID != "" && app.IconPath != "" {
			iconSources[app.IconID] = app.IconPath
		}

		isFav := false
		favOrder := -1
		if idx, ok := favExact[app.DesktopID]; ok {
			isFav = true
			favOrder = idx
		} else if idx, ok := favLower[strings.ToLower(app.DesktopID)]; ok {
			isFav = true
			favOrder = idx
		}

		payloadApps = append(payloadApps, transport.AppEntryPayload{
			DesktopID:     app.DesktopID,
			Name:          app.Name,
			Comment:       app.Comment,
			Category:      classifyAppCategory(app.Categories),
			IsFavorite:    isFav,
			FavoriteOrder: favOrder,
			IconID:        app.IconID,
			Source:        app.Source,
		})
	}

	sort.Slice(payloadApps, func(i, j int) bool {
		a, b := payloadApps[i], payloadApps[j]
		if a.IsFavorite != b.IsFavorite {
			return a.IsFavorite
		}
		if a.IsFavorite && b.IsFavorite && a.FavoriteOrder != b.FavoriteOrder {
			return a.FavoriteOrder < b.FavoriteOrder
		}
		an, bn := strings.ToLower(a.Name), strings.ToLower(b.Name)
		if an != bn {
			return an < bn
		}
		return a.DesktopID < b.DesktopID
	})

	favSet := make(map[string]bool, len(payloadApps))
	for _, entry := range payloadApps {
		if entry.IsFavorite {
			favSet[entry.DesktopID] = true
		}
	}
	windowMatchCandidates := make([]DiscoveredDesktopApp, 0, len(appsByID))
	for _, app := range appsByID {
		windowMatchCandidates = append(windowMatchCandidates, app)
	}
	sort.Slice(windowMatchCandidates, func(i, j int) bool {
		favI := favSet[windowMatchCandidates[i].DesktopID]
		favJ := favSet[windowMatchCandidates[j].DesktopID]
		if favI != favJ {
			return favI
		}
		return windowMatchCandidates[i].DesktopID < windowMatchCandidates[j].DesktopID
	})

	catalog := transport.AppsCatalogPayload{
		Available: true,
		UpdatedAt: now.Unix(),
		Apps:      payloadApps,
	}

	c.mu.Lock()
	c.catalogLoaded = true
	c.catalogUpdated = now
	c.catalog = catalog
	c.appsByID = appsByID
	c.windowMatchCandidates = windowMatchCandidates
	c.iconSources = iconSources
	c.iconFailed = make(map[string]bool)
	out := cloneAppsCatalog(c.catalog)
	c.mu.Unlock()

	return out, nil
}

func isValidIconID(id string) bool {
	if len(id) == 0 || len(id) > 64 {
		return false
	}
	for i := 0; i < len(id); i++ {
		ch := id[i]
		if (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-' {
			continue
		}
		return false
	}
	return true
}

// GetIcon rasterizes and caches the 96x96 PNG icon for the requested icon_id.
func (c *AppsController) GetIcon(ctx context.Context, iconID string) (transport.AppIconPayload, error) {
	id := strings.TrimSpace(iconID)
	if !isValidIconID(id) {
		return transport.AppIconPayload{}, fmt.Errorf("invalid icon_id")
	}
	if c.backend == nil {
		return transport.AppIconPayload{}, fmt.Errorf("apps backend unavailable")
	}

	c.mu.Lock()
	if cached, ok := c.iconCache[id]; ok {
		c.touchIconOrderLocked(id)
		c.mu.Unlock()
		return transport.AppIconPayload{
			IconID:     cached.iconID,
			MimeType:   cached.mimeType,
			DataBase64: cached.dataBase64,
		}, nil
	}
	if c.iconFailed[id] {
		c.mu.Unlock()
		return transport.AppIconPayload{}, fmt.Errorf("icon %q failed to rasterize", id)
	}
	if existing, ok := c.iconInFlight[id]; ok {
		c.mu.Unlock()
		select {
		case <-existing.done:
			return existing.payload, existing.err
		case <-ctx.Done():
			return transport.AppIconPayload{}, ctx.Err()
		}
	}
	sourcePath := c.iconSources[id]
	loaded := c.catalogLoaded
	c.mu.Unlock()

	if sourcePath == "" && !loaded {
		if _, err := c.Refresh(ctx); err == nil {
			c.mu.Lock()
			sourcePath = c.iconSources[id]
			c.mu.Unlock()
		}
	}
	if sourcePath == "" {
		return transport.AppIconPayload{}, fmt.Errorf("icon %q not found", id)
	}
	return c.rasterizeAndCacheIcon(ctx, id, sourcePath)
}

// GetIconByPath rasterizes and caches a verified local icon path (used for bundled extension icons).
func (c *AppsController) GetIconByPath(ctx context.Context, iconID, sourcePath string) (transport.AppIconPayload, error) {
	id := strings.TrimSpace(iconID)
	if !isValidIconID(id) {
		return transport.AppIconPayload{}, fmt.Errorf("invalid icon_id")
	}
	if strings.TrimSpace(sourcePath) == "" {
		return transport.AppIconPayload{}, fmt.Errorf("icon %q not found", id)
	}
	if c.backend == nil {
		return transport.AppIconPayload{}, fmt.Errorf("apps backend unavailable")
	}
	return c.rasterizeAndCacheIcon(ctx, id, sourcePath)
}

func (c *AppsController) rasterizeAndCacheIcon(ctx context.Context, id, sourcePath string) (transport.AppIconPayload, error) {
	c.mu.Lock()
	if cached, ok := c.iconCache[id]; ok {
		c.touchIconOrderLocked(id)
		c.mu.Unlock()
		return transport.AppIconPayload{
			IconID:     cached.iconID,
			MimeType:   cached.mimeType,
			DataBase64: cached.dataBase64,
		}, nil
	}
	if c.iconFailed[id] {
		c.mu.Unlock()
		return transport.AppIconPayload{}, fmt.Errorf("icon %q failed to rasterize", id)
	}
	if existing, ok := c.iconInFlight[id]; ok {
		c.mu.Unlock()
		select {
		case <-existing.done:
			return existing.payload, existing.err
		case <-ctx.Done():
			return transport.AppIconPayload{}, ctx.Err()
		}
	}
	call := &iconInFlightCall{done: make(chan struct{})}
	c.iconInFlight[id] = call
	c.mu.Unlock()

	finish := func(payload transport.AppIconPayload, err error) (transport.AppIconPayload, error) {
		call.payload = payload
		call.err = err
		c.mu.Lock()
		delete(c.iconInFlight, id)
		c.mu.Unlock()
		close(call.done)
		return payload, err
	}

	pngBytes, err := c.backend.RasterizeIconPNG(ctx, sourcePath, appIconTargetSize)
	if err != nil {
		if ctx.Err() == nil {
			c.mu.Lock()
			c.iconFailed[id] = true
			c.mu.Unlock()
		}
		return finish(transport.AppIconPayload{}, fmt.Errorf("rasterize icon %q: %w", id, err))
	}
	if len(pngBytes) > appIconMaxBytes {
		if smaller, smallErr := c.backend.RasterizeIconPNG(ctx, sourcePath, appIconFallbackSize); smallErr == nil && len(smaller) > 0 {
			pngBytes = smaller
		}
	}
	if len(pngBytes) == 0 || len(pngBytes) > appIconMaxBytes {
		if ctx.Err() == nil {
			c.mu.Lock()
			c.iconFailed[id] = true
			c.mu.Unlock()
		}
		return finish(transport.AppIconPayload{}, fmt.Errorf("icon %q exceeds size cap (%d bytes)", id, len(pngBytes)))
	}

	entry := appIconCacheEntry{
		iconID:     id,
		mimeType:   "image/png",
		dataBase64: base64.StdEncoding.EncodeToString(pngBytes),
	}

	c.mu.Lock()
	c.putIconCacheLocked(id, entry)
	c.mu.Unlock()

	return finish(transport.AppIconPayload{
		IconID:     entry.iconID,
		MimeType:   entry.mimeType,
		DataBase64: entry.dataBase64,
	}, nil)
}

// Launch strictly validates desktop_id against the allowlisted discovered catalog
// and launches the desktop application natively.
func (c *AppsController) Launch(ctx context.Context, desktopID string) (transport.AppLaunchResultPayload, error) {
	id := strings.TrimSpace(desktopID)
	if !isValidDesktopID(id) {
		return transport.AppLaunchResultPayload{}, fmt.Errorf("invalid desktop_id")
	}
	if c.backend == nil {
		return transport.AppLaunchResultPayload{}, fmt.Errorf("apps backend unavailable")
	}

	c.mu.Lock()
	app, ok := c.appsByID[id]
	loaded := c.catalogLoaded
	c.mu.Unlock()

	if !ok && !loaded {
		if _, err := c.Refresh(ctx); err != nil {
			return transport.AppLaunchResultPayload{}, err
		}
		c.mu.Lock()
		app, ok = c.appsByID[id]
		c.mu.Unlock()
	}
	if !ok {
		return transport.AppLaunchResultPayload{}, fmt.Errorf("application %q not found in host catalog", id)
	}

	now := c.nowFn()
	c.mu.Lock()
	if c.inFlightLaunch[id] {
		c.mu.Unlock()
		return transport.AppLaunchResultPayload{}, fmt.Errorf("application %q is already launching", id)
	}
	if prev, exists := c.lastLaunchAt[id]; exists && now.Sub(prev) < appLaunchDebounce {
		c.mu.Unlock()
		return transport.AppLaunchResultPayload{
			DesktopID: app.DesktopID,
			Name:      app.Name,
			Launched:  true,
		}, nil
	}
	c.inFlightLaunch[id] = true
	c.mu.Unlock()

	err := c.backend.LaunchDesktopApp(ctx, app)
	c.mu.Lock()
	delete(c.inFlightLaunch, id)
	if err == nil {
		c.lastLaunchAt[id] = c.nowFn()
	}
	c.mu.Unlock()
	if err != nil {
		return transport.AppLaunchResultPayload{}, fmt.Errorf("launch %s: %w", app.Name, err)
	}

	return transport.AppLaunchResultPayload{
		DesktopID: app.DesktopID,
		Name:      app.Name,
		Launched:  true,
	}, nil
}

func isValidDesktopID(id string) bool {
	if id == "" || len(id) > 256 {
		return false
	}
	if strings.HasPrefix(id, "-") || !strings.HasSuffix(id, ".desktop") {
		return false
	}
	if strings.Contains(id, "..") || strings.ContainsAny(id, "/\\\x00") {
		return false
	}
	for _, r := range id {
		if unicode.IsControl(r) {
			return false
		}
	}
	return true
}

func classifyAppCategory(categories []string) string {
	has := make(map[string]bool, len(categories))
	for _, c := range categories {
		trimmed := strings.ToLower(strings.TrimSpace(c))
		if trimmed != "" {
			has[trimmed] = true
		}
	}

	// 1. Dev (includes TerminalEmulator so developers find Terminal with IDEs)
	for _, token := range []string{
		"development", "ide", "debugger", "revisioncontrol",
		"webdevelopment", "building", "guidesigner", "profiling",
		"terminalemulator",
	} {
		if has[token] {
			return "dev"
		}
	}

	// 2. Internet
	for _, token := range []string{
		"network", "webbrowser", "email", "chat", "instantmessaging",
		"videoconference", "remoteaccess", "p2p", "filetransfer", "telephony",
	} {
		if has[token] {
			return "internet"
		}
	}

	// 3. System (excluding FileManager so Files sits in Utilities)
	if !has["filemanager"] {
		for _, token := range []string{
			"system", "settings", "hardwaresettings", "desktopsettings",
			"packagemanager", "security", "monitor", "filesystem",
		} {
			if has[token] {
				return "system"
			}
		}
	}

	// 4. Utilities (default fallback for all other GUI apps)
	return "utilities"
}

func (c *AppsController) putIconCacheLocked(id string, entry appIconCacheEntry) {
	c.iconCache[id] = entry
	c.touchIconOrderLocked(id)
	for len(c.iconCacheOrder) > appIconCacheMaxEntries {
		evict := c.iconCacheOrder[0]
		c.iconCacheOrder = c.iconCacheOrder[1:]
		delete(c.iconCache, evict)
	}
}

func (c *AppsController) touchIconOrderLocked(id string) {
	for i, existing := range c.iconCacheOrder {
		if existing == id {
			c.iconCacheOrder = append(c.iconCacheOrder[:i], c.iconCacheOrder[i+1:]...)
			break
		}
	}
	c.iconCacheOrder = append(c.iconCacheOrder, id)
}

func cloneAppsCatalog(in transport.AppsCatalogPayload) transport.AppsCatalogPayload {
	out := in
	if in.Apps != nil {
		out.Apps = make([]transport.AppEntryPayload, len(in.Apps))
		copy(out.Apps, in.Apps)
	} else {
		out.Apps = []transport.AppEntryPayload{}
	}
	return out
}

// ResolveWindowApp maps a GNOME Shell window's (appID, wmClass, wmClassInstance) to an
// installed XDG desktop entry using 3-tier matching:
//  1. Exact desktop_id match (e.g. "code.desktop")
//  2. Case-insensitive desktop_id or StartupWMClass match (e.g. JetBrains UUID .desktop)
//  3. Normalized stem fallback (Snap pkg_app, reverse-DNS last segment, or wm_class stem)
func (c *AppsController) ResolveWindowApp(ctx context.Context, appID, wmClass, wmClassInstance string) ResolvedWindowApp {
	if c == nil {
		return ResolvedWindowApp{}
	}
	c.ensureCatalogLoaded(ctx)
	return c.resolveWindowAppFromCache(appID, wmClass, wmClassInstance)
}

func (c *AppsController) ensureCatalogLoaded(ctx context.Context) {
	if c == nil || c.backend == nil || ctx.Err() != nil {
		return
	}
	c.mu.Lock()
	loaded := c.catalogLoaded
	c.mu.Unlock()
	if !loaded {
		_, _ = c.GetCatalog(ctx)
	}
}

func (c *AppsController) resolveWindowAppFromCache(appID, wmClass, wmClassInstance string) ResolvedWindowApp {
	if c == nil {
		return ResolvedWindowApp{}
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.appsByID) == 0 {
		return ResolvedWindowApp{}
	}

	candidates := c.windowMatchCandidates

	normAppID := strings.TrimSpace(appID)
	if normAppID != "" && !strings.HasSuffix(strings.ToLower(normAppID), ".desktop") {
		normAppID += ".desktop"
	}

	// Tier 1: Exact desktop_id match
	if normAppID != "" {
		if app, ok := c.appsByID[normAppID]; ok {
			return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
		}
	}

	// Tier 2: Case-insensitive desktop_id or StartupWMClass match
	if normAppID != "" {
		for _, app := range candidates {
			if strings.EqualFold(app.DesktopID, normAppID) {
				return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
			}
		}
	}
	wmTokens := uniqueNonEmptyLower(wmClass, wmClassInstance)
	for _, tok := range wmTokens {
		for _, app := range candidates {
			if app.StartupWMClass != "" && strings.EqualFold(strings.TrimSpace(app.StartupWMClass), tok) {
				return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
			}
		}
	}

	// Tier 3: Normalized stem fallback (Snap pkg_app, reverse-DNS tail, wm_class stem)
	stems := make([]string, 0, 4)
	if normAppID != "" {
		stems = append(stems, normalizeAppStem(strings.TrimSuffix(normAppID, ".desktop"))...)
	}
	for _, tok := range wmTokens {
		stems = append(stems, normalizeAppStem(tok)...)
	}
	stems = uniqueNonEmptyLower(stems...)

	for _, stem := range stems {
		for _, app := range candidates {
			idStem := strings.TrimSuffix(strings.ToLower(app.DesktopID), ".desktop")
			if idStem == stem {
				return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
			}
			for _, appStem := range normalizeAppStem(idStem) {
				if appStem == stem {
					return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
				}
			}
			if app.StartupWMClass != "" {
				for _, swmStem := range normalizeAppStem(app.StartupWMClass) {
					if swmStem == stem {
						return ResolvedWindowApp{DesktopID: app.DesktopID, AppName: app.Name, IconID: app.IconID}
					}
				}
			}
		}
	}

	return ResolvedWindowApp{}
}

func uniqueNonEmptyLower(values ...string) []string {
	seen := make(map[string]bool, len(values))
	out := make([]string, 0, len(values))
	for _, v := range values {
		clean := strings.ToLower(strings.TrimSpace(v))
		if clean == "" || seen[clean] {
			continue
		}
		seen[clean] = true
		out = append(out, clean)
	}
	return out
}

func normalizeAppStem(raw string) []string {
	clean := strings.ToLower(strings.TrimSpace(raw))
	clean = strings.TrimSuffix(clean, ".desktop")
	if clean == "" {
		return nil
	}
	out := []string{clean}
	if idx := strings.IndexByte(clean, '_'); idx > 0 && idx+1 < len(clean) {
		out = append(out, clean[:idx], clean[idx+1:])
	}
	if idx := strings.LastIndexByte(clean, '.'); idx >= 0 && idx+1 < len(clean) {
		out = append(out, clean[idx+1:])
	}
	return uniqueNonEmptyLower(out...)
}
