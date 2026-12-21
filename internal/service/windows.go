package service

import (
	"context"
	"errors"
	"fmt"
	"log"
	"reflect"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	"aexdeck/internal/transport"
)

const (
	windowsCmdTimeout    = 3 * time.Second
	windowsEventDebounce = 60 * time.Millisecond
	maxWindowsCount      = 64
	maxRawWindowsScan    = maxWindowsCount * 4
	maxWindowTitleRunes  = 160
)

// RawDesktopWindow represents a single window entry returned by the GNOME Shell bridge.
type RawDesktopWindow struct {
	ID               string `json:"id"`
	Title            string `json:"title"`
	WMClass          string `json:"wm_class"`
	WMClassInstance  string `json:"wm_class_instance"`
	AppID            string `json:"app_id"`
	AppName          string `json:"app_name"`
	PID              int    `json:"pid"`
	WorkspaceIndex   int    `json:"workspace_index"`
	MonitorIndex     int    `json:"monitor_index"`
	MonitorX         int    `json:"monitor_x"`
	MonitorY         int    `json:"monitor_y"`
	MonitorPrimary   bool   `json:"monitor_primary"`
	Focused          bool   `json:"focused"`
	Minimized        bool   `json:"minimized"`
	DemandsAttention bool   `json:"demands_attention"`
	UserTime         uint64 `json:"user_time"`
}

// RawWindowsSnapshot represents the raw JSON payload returned by WindowBridge.ListWindows.
type RawWindowsSnapshot struct {
	BridgeVersion   string             `json:"bridge_version"`
	ActiveWorkspace int                `json:"active_workspace"`
	WorkspaceCount  int                `json:"workspace_count"`
	FocusedWindowID string             `json:"focused_window_id"`
	Windows         []RawDesktopWindow `json:"windows"`
	Error           string             `json:"error,omitempty"`
}

// WindowBackend abstracts the local GNOME Shell Session D-Bus window bridge.
type WindowBackend interface {
	GetVersion(ctx context.Context) (string, error)
	ListWindows(ctx context.Context) (RawWindowsSnapshot, error)
	FocusWindow(ctx context.Context, windowID string) error
	Subscribe(ctx context.Context, onEvent func()) error
	Close() error
}

// WindowsController manages live desktop window enumeration, app/monitor enrichment,
// allowlisted focus execution, and signal-driven windows_state broadcasts.
type WindowsController struct {
	backend       WindowBackend
	appsCtrl      *AppsController
	displayCtrl   *DisplayController
	appResolverFn func(ctx context.Context, appID, wmClass, wmClassInstance string) ResolvedWindowApp
	monitorSnapFn func(ctx context.Context) []MonitorDescriptor
	development   bool
	onChange      func(transport.WindowsStatePayload)

	mu            sync.Mutex
	cbMu          sync.Mutex
	refreshMu     sync.Mutex
	currentState  transport.WindowsStatePayload
	lastPublished *transport.WindowsStatePayload
}

func NewWindowsController(
	backend WindowBackend,
	appsCtrl *AppsController,
	displayCtrl *DisplayController,
	development bool,
	onChange func(transport.WindowsStatePayload),
) *WindowsController {
	return &WindowsController{
		backend:     backend,
		appsCtrl:    appsCtrl,
		displayCtrl: displayCtrl,
		development: development,
		onChange:    onChange,
		currentState: transport.WindowsStatePayload{
			Available:      false,
			SetupRequired:  true,
			SetupHint:      quickFocusSetupHint(development),
			WorkspaceCount: 1,
			Windows:        []transport.DesktopWindowPayload{},
		},
	}
}

func quickFocusSetupHint(development bool) string {
	if development {
		return "Run ./scripts/setup-quick-focus.sh on Ubuntu, then log out and log back in once to enable Quick Focus."
	}
	return "Run /usr/share/aexdeck/scripts/setup-quick-focus.sh on Ubuntu, then log out and log back in once to enable Quick Focus."
}

// SetAppResolver configures an optional app-metadata resolver (used when running out-of-process).
func (c *WindowsController) SetAppResolver(fn func(ctx context.Context, appID, wmClass, wmClassInstance string) ResolvedWindowApp) {
	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()
	c.appResolverFn = fn
}

// SetMonitorSnapshotFunc configures an optional monitor snapshot function (used when running out-of-process).
func (c *WindowsController) SetMonitorSnapshotFunc(fn func(ctx context.Context) []MonitorDescriptor) {
	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()
	c.monitorSnapFn = fn
}

// GetState queries the local window bridge, enriches desktop_id/icon_id/monitor_name,
// and returns a bounded, sanitized WindowsStatePayload.
func (c *WindowsController) GetState(ctx context.Context) transport.WindowsStatePayload {
	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()
	return c.refreshLocked(ctx)
}

func (c *WindowsController) refreshLocked(ctx context.Context) transport.WindowsStatePayload {
	if ctx.Err() != nil {
		c.mu.Lock()
		state := cloneWindowsState(c.currentState)
		c.mu.Unlock()
		return state
	}
	if c.backend == nil {
		state := c.unavailableState()
		c.setCurrentState(state)
		return cloneWindowsState(state)
	}

	callCtx, cancel := context.WithTimeout(ctx, windowsCmdTimeout)
	defer cancel()

	snap, err := c.backend.ListWindows(callCtx)
	if err != nil {
		if ctx.Err() != nil || errors.Is(err, context.Canceled) {
			c.mu.Lock()
			state := cloneWindowsState(c.currentState)
			c.mu.Unlock()
			return state
		}
		state := c.unavailableState()
		c.setCurrentState(state)
		return cloneWindowsState(state)
	}
	if strings.TrimSpace(snap.Error) != "" {
		state := c.unavailableState()
		c.setCurrentState(state)
		return cloneWindowsState(state)
	}

	rawList := snap.Windows
	if len(rawList) > maxRawWindowsScan {
		rawList = rawList[:maxRawWindowsScan]
	}

	type candidateWindow struct {
		raw      RawDesktopWindow
		cleanID  string
		parsedID uint64
	}

	candidates := make([]candidateWindow, 0, len(rawList))
	for _, raw := range rawList {
		cleanID := strings.TrimSpace(raw.ID)
		parsedID, parseErr := parsePositiveWindowID(cleanID)
		if parseErr != nil {
			continue
		}
		if strings.EqualFold(raw.AppID, selfDesktopID) || strings.EqualFold(raw.WMClass, "aexdeck") {
			continue
		}
		candidates = append(candidates, candidateWindow{
			raw:      raw,
			cleanID:  cleanID,
			parsedID: parsedID,
		})
	}

	sort.Slice(candidates, func(i, j int) bool {
		a, b := candidates[i], candidates[j]
		if a.raw.Focused != b.raw.Focused {
			return a.raw.Focused
		}
		if a.raw.Minimized != b.raw.Minimized {
			return !a.raw.Minimized
		}
		if !a.raw.Minimized && a.raw.DemandsAttention != b.raw.DemandsAttention {
			return a.raw.DemandsAttention
		}
		if a.raw.UserTime != b.raw.UserTime {
			return a.raw.UserTime > b.raw.UserTime
		}
		return a.parsedID < b.parsedID
	})

	if len(candidates) > maxWindowsCount {
		candidates = candidates[:maxWindowsCount]
	}

	var activeMonitors []MonitorDescriptor
	hasMonitorResolver := c.displayCtrl != nil || c.monitorSnapFn != nil
	if len(candidates) > 0 {
		if c.appsCtrl != nil {
			c.appsCtrl.ensureCatalogLoaded(callCtx)
		}
		if c.displayCtrl != nil {
			activeMonitors = c.displayCtrl.snapshotActiveMonitors(callCtx)
		} else if c.monitorSnapFn != nil {
			activeMonitors = c.monitorSnapFn(callCtx)
		}
	}

	windows := make([]transport.DesktopWindowPayload, 0, len(candidates))
	focusedID := ""
	for _, item := range candidates {
		raw := item.raw

		resolvedApp := ResolvedWindowApp{}
		if c.appsCtrl != nil {
			resolvedApp = c.appsCtrl.resolveWindowAppFromCache(raw.AppID, raw.WMClass, raw.WMClassInstance)
		} else if c.appResolverFn != nil {
			resolvedApp = c.appResolverFn(callCtx, raw.AppID, raw.WMClass, raw.WMClassInstance)
		}

		appName := sanitizeWindowText(raw.AppName, 80)
		if appName == "" {
			appName = sanitizeWindowText(resolvedApp.AppName, 80)
		}
		if appName == "" {
			appName = sanitizeWindowText(raw.WMClass, 80)
		}

		title := sanitizeWindowText(raw.Title, maxWindowTitleRunes)
		if title == "" {
			title = appName
		}

		desktopID := strings.TrimSpace(resolvedApp.DesktopID)
		if desktopID == "" {
			candidateDesktopID := strings.TrimSpace(raw.AppID)
			if isValidDesktopID(candidateDesktopID) {
				desktopID = candidateDesktopID
			}
		}

		monitorName := ""
		if hasMonitorResolver {
			monitorName = resolveMonitorNameFromList(activeMonitors, raw.MonitorIndex, raw.MonitorX, raw.MonitorY, raw.MonitorPrimary)
		} else if raw.MonitorIndex >= 0 {
			monitorName = fmt.Sprintf("Monitor %d", raw.MonitorIndex+1)
		}

		wsIndex := raw.WorkspaceIndex
		if wsIndex < -1 {
			wsIndex = -1
		}
		monIndex := raw.MonitorIndex
		if monIndex < 0 {
			monIndex = 0
		}

		w := transport.DesktopWindowPayload{
			ID:               item.cleanID,
			Title:            title,
			AppName:          appName,
			DesktopID:        desktopID,
			IconID:           strings.TrimSpace(resolvedApp.IconID),
			WorkspaceIndex:   wsIndex,
			MonitorIndex:     monIndex,
			MonitorName:      sanitizeWindowText(monitorName, 64),
			Focused:          raw.Focused,
			Minimized:        raw.Minimized,
			DemandsAttention: raw.DemandsAttention,
		}
		if w.Focused && focusedID == "" {
			focusedID = w.ID
		}
		windows = append(windows, w)
	}
	if focusedID == "" {
		candidate := strings.TrimSpace(snap.FocusedWindowID)
		if candidate != "" {
			for _, w := range windows {
				if w.ID == candidate {
					focusedID = candidate
					break
				}
			}
		}
	}

	wsCount := snap.WorkspaceCount
	if wsCount < 1 {
		wsCount = 1
	}
	activeWS := snap.ActiveWorkspace
	if activeWS < 0 {
		activeWS = 0
	}

	state := transport.WindowsStatePayload{
		Available:       true,
		SetupRequired:   false,
		SetupHint:       "",
		BridgeVersion:   sanitizeWindowText(snap.BridgeVersion, 32),
		ActiveWorkspace: activeWS,
		WorkspaceCount:  wsCount,
		FocusedWindowID: focusedID,
		Windows:         windows,
	}
	c.setCurrentState(state)
	return cloneWindowsState(state)
}

// FocusWindow validates windowID against the active window snapshot, invokes the
// bridge's FocusWindow method, and returns the refreshed WindowsStatePayload.
func (c *WindowsController) FocusWindow(ctx context.Context, windowID string) (transport.WindowsStatePayload, error) {
	if c == nil || c.backend == nil {
		return transport.WindowsStatePayload{}, fmt.Errorf("windows controller unavailable")
	}

	cleanID := strings.TrimSpace(windowID)
	if _, err := parsePositiveWindowID(cleanID); err != nil {
		return transport.WindowsStatePayload{}, err
	}

	c.mu.Lock()
	known := windowExistsInState(c.currentState, cleanID)
	c.mu.Unlock()

	if !known {
		refreshed := c.GetState(ctx)
		if !refreshed.Available {
			return refreshed, fmt.Errorf("quick focus bridge unavailable")
		}
		if !windowExistsInState(refreshed, cleanID) {
			return refreshed, fmt.Errorf("window %s not found", cleanID)
		}
	}

	callCtx, cancel := context.WithTimeout(ctx, windowsCmdTimeout)
	defer cancel()
	if err := c.backend.FocusWindow(callCtx, cleanID); err != nil {
		return transport.WindowsStatePayload{}, err
	}

	updated := c.GetState(ctx)
	if ctx.Err() == nil {
		c.publishCurrentState()
	}
	return updated, nil
}

// StartWatcher subscribes to real-time WindowBridge D-Bus signals and broadcasts
// deduplicated windows_state updates on change.
func (c *WindowsController) StartWatcher(ctx context.Context) {
	if c == nil || c.backend == nil {
		return
	}

	events := make(chan struct{}, 16)
	go func() {
		var timer *time.Timer
		var timerCh <-chan time.Time
		defer func() {
			if timer != nil {
				timer.Stop()
			}
		}()

		for {
			select {
			case <-ctx.Done():
				return
			case <-events:
				if timer == nil {
					timer = time.NewTimer(windowsEventDebounce)
					timerCh = timer.C
				} else {
					if !timer.Stop() {
						select {
						case <-timer.C:
						default:
						}
					}
					timer.Reset(windowsEventDebounce)
				}
			case <-timerCh:
				timerCh = nil
				timer = nil
				syncCtx, cancel := context.WithTimeout(ctx, windowsCmdTimeout)
				_ = c.GetState(syncCtx)
				cancel()
				if ctx.Err() == nil {
					c.publishCurrentState()
				}
			}
		}
	}()

	go func() {
		backoff := 1 * time.Second
		for {
			if ctx.Err() != nil {
				return
			}
			startedAt := time.Now()
			err := c.backend.Subscribe(ctx, func() {
				select {
				case events <- struct{}{}:
				default:
				}
			})
			if ctx.Err() != nil {
				return
			}
			if time.Since(startedAt) >= 10*time.Second {
				backoff = 1 * time.Second
			}
			if err != nil {
				log.Printf("WindowsController: D-Bus watcher disconnected (%v); retrying in %s", err, backoff)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(backoff):
			}
			if backoff < 10*time.Second {
				backoff *= 2
				if backoff > 10*time.Second {
					backoff = 10 * time.Second
				}
			}
		}
	}()
}

func (c *WindowsController) unavailableState() transport.WindowsStatePayload {
	return transport.WindowsStatePayload{
		Available:      false,
		SetupRequired:  true,
		SetupHint:      quickFocusSetupHint(c.development),
		WorkspaceCount: 1,
		Windows:        []transport.DesktopWindowPayload{},
	}
}

func (c *WindowsController) setCurrentState(state transport.WindowsStatePayload) {
	c.mu.Lock()
	c.currentState = cloneWindowsState(state)
	c.mu.Unlock()
}

func (c *WindowsController) publishCurrentState() transport.WindowsStatePayload {
	c.cbMu.Lock()
	defer c.cbMu.Unlock()

	c.mu.Lock()
	state := cloneWindowsState(c.currentState)
	changed := c.lastPublished == nil || !reflect.DeepEqual(*c.lastPublished, state)
	if changed {
		copied := cloneWindowsState(state)
		c.lastPublished = &copied
	}
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(cloneWindowsState(state))
	}
	return state
}

func windowExistsInState(state transport.WindowsStatePayload, id string) bool {
	for _, w := range state.Windows {
		if w.ID == id {
			return true
		}
	}
	return false
}

func parsePositiveWindowID(raw string) (uint64, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return 0, fmt.Errorf("window_id is required")
	}
	val, err := strconv.ParseUint(trimmed, 10, 64)
	if err != nil || val == 0 {
		return 0, fmt.Errorf("invalid window_id")
	}
	return val, nil
}

func sanitizeWindowText(raw string, maxRunes int) string {
	var b strings.Builder
	prevSpace := false
	count := 0
	for _, r := range strings.TrimSpace(raw) {
		if isBidiControlRune(r) {
			continue
		}
		if unicode.IsControl(r) {
			if !prevSpace && b.Len() > 0 {
				if maxRunes > 0 && count >= maxRunes {
					break
				}
				b.WriteByte(' ')
				count++
				prevSpace = true
			}
			continue
		}
		if unicode.IsSpace(r) {
			if !prevSpace && b.Len() > 0 {
				if maxRunes > 0 && count >= maxRunes {
					break
				}
				b.WriteByte(' ')
				count++
				prevSpace = true
			}
			continue
		}
		if maxRunes > 0 && count >= maxRunes {
			break
		}
		b.WriteRune(r)
		count++
		prevSpace = false
	}
	return strings.TrimSpace(b.String())
}

func cloneWindowsState(in transport.WindowsStatePayload) transport.WindowsStatePayload {
	out := in
	if in.Windows != nil {
		out.Windows = make([]transport.DesktopWindowPayload, len(in.Windows))
		copy(out.Windows, in.Windows)
	} else {
		out.Windows = []transport.DesktopWindowPayload{}
	}
	return out
}
