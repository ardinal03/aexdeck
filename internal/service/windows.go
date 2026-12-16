package service

import (
	"context"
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
	backend     WindowBackend
	appsCtrl    *AppsController
	displayCtrl *DisplayController
	development bool
	onChange    func(transport.WindowsStatePayload)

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

// GetState queries the local window bridge, enriches desktop_id/icon_id/monitor_name,
// and returns a bounded, sanitized WindowsStatePayload.
func (c *WindowsController) GetState(ctx context.Context) transport.WindowsStatePayload {
	c.refreshMu.Lock()
	defer c.refreshMu.Unlock()
	return c.refreshLocked(ctx)
}

func (c *WindowsController) refreshLocked(ctx context.Context) transport.WindowsStatePayload {
	if c.backend == nil {
		state := c.unavailableState()
		c.setCurrentState(state)
		return cloneWindowsState(state)
	}

	callCtx, cancel := context.WithTimeout(ctx, windowsCmdTimeout)
	defer cancel()

	snap, err := c.backend.ListWindows(callCtx)
	if err != nil || strings.TrimSpace(snap.Error) != "" {
		state := c.unavailableState()
		c.setCurrentState(state)
		return cloneWindowsState(state)
	}

	type windowItem struct {
		payload  transport.DesktopWindowPayload
		userTime uint64
	}

	items := make([]windowItem, 0, len(snap.Windows))
	for _, raw := range snap.Windows {
		cleanID := strings.TrimSpace(raw.ID)
		if _, parseErr := parsePositiveWindowID(cleanID); parseErr != nil {
			continue
		}
		if strings.EqualFold(raw.AppID, selfDesktopID) || strings.EqualFold(raw.WMClass, "aexdeck") {
			continue
		}

		resolvedApp := ResolvedWindowApp{}
		if c.appsCtrl != nil {
			resolvedApp = c.appsCtrl.ResolveWindowApp(ctx, raw.AppID, raw.WMClass, raw.WMClassInstance)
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
		if desktopID == "" && strings.HasSuffix(strings.ToLower(strings.TrimSpace(raw.AppID)), ".desktop") {
			desktopID = strings.TrimSpace(raw.AppID)
		}

		monitorName := ""
		if c.displayCtrl != nil {
			monitorName = c.displayCtrl.ResolveMonitorName(ctx, raw.MonitorIndex, raw.MonitorX, raw.MonitorY, raw.MonitorPrimary)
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

		items = append(items, windowItem{
			payload: transport.DesktopWindowPayload{
				ID:               cleanID,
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
			},
			userTime: raw.UserTime,
		})
	}

	sort.Slice(items, func(i, j int) bool {
		a, b := items[i], items[j]
		if a.payload.Focused != b.payload.Focused {
			return a.payload.Focused
		}
		if a.payload.Minimized != b.payload.Minimized {
			return !a.payload.Minimized
		}
		if !a.payload.Minimized && a.payload.DemandsAttention != b.payload.DemandsAttention {
			return a.payload.DemandsAttention
		}
		if a.userTime != b.userTime {
			return a.userTime > b.userTime
		}
		idA, _ := parsePositiveWindowID(a.payload.ID)
		idB, _ := parsePositiveWindowID(b.payload.ID)
		return idA < idB
	})

	if len(items) > maxWindowsCount {
		items = items[:maxWindowsCount]
	}

	windows := make([]transport.DesktopWindowPayload, len(items))
	focusedID := ""
	for i, item := range items {
		windows[i] = item.payload
		if item.payload.Focused && focusedID == "" {
			focusedID = item.payload.ID
		}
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
		BridgeVersion:   strings.TrimSpace(snap.BridgeVersion),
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
	c.publishIfChanged(updated)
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
				state := c.GetState(ctx)
				c.publishIfChanged(state)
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

func (c *WindowsController) publishIfChanged(state transport.WindowsStatePayload) {
	if c.onChange == nil {
		return
	}
	c.cbMu.Lock()
	defer c.cbMu.Unlock()

	if c.lastPublished != nil && reflect.DeepEqual(*c.lastPublished, state) {
		return
	}
	copied := cloneWindowsState(state)
	c.lastPublished = &copied
	c.onChange(cloneWindowsState(state))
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
