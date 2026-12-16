package service

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"testing"
	"time"

	"aexdeck/internal/transport"
)

type fakeWindowBackend struct {
	mu       sync.Mutex
	snap     RawWindowsSnapshot
	err      error
	focusErr error
	focused  []string
	emitFn   func()
}

func (f *fakeWindowBackend) GetVersion(_ context.Context) (string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.err != nil {
		return "", f.err
	}
	return f.snap.BridgeVersion, nil
}

func (f *fakeWindowBackend) ListWindows(_ context.Context) (RawWindowsSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.err != nil {
		return RawWindowsSnapshot{}, f.err
	}
	return f.snap, nil
}

func (f *fakeWindowBackend) FocusWindow(_ context.Context, windowID string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.focusErr != nil {
		return f.focusErr
	}
	f.focused = append(f.focused, windowID)
	for i := range f.snap.Windows {
		f.snap.Windows[i].Focused = f.snap.Windows[i].ID == windowID
		if f.snap.Windows[i].Focused {
			f.snap.Windows[i].Minimized = false
			f.snap.FocusedWindowID = windowID
		}
	}
	return nil
}

func (f *fakeWindowBackend) Subscribe(ctx context.Context, onEvent func()) error {
	f.mu.Lock()
	f.emitFn = onEvent
	f.mu.Unlock()
	<-ctx.Done()
	return nil
}

func (f *fakeWindowBackend) Close() error {
	return nil
}

func TestWindowsControllerDegradesWhenBridgeUnavailable(t *testing.T) {
	backend := &fakeWindowBackend{err: errors.New("ServiceUnknown")}

	devCtrl := NewWindowsController(backend, nil, nil, true, nil)
	devState := devCtrl.GetState(context.Background())
	if devState.Available || !devState.SetupRequired {
		t.Fatalf("expected unavailable + setup_required, got %+v", devState)
	}
	if !strings.Contains(devState.SetupHint, "./scripts/setup-quick-focus.sh") {
		t.Fatalf("expected dev setup hint, got %q", devState.SetupHint)
	}
	if devState.Windows == nil || len(devState.Windows) != 0 {
		t.Fatalf("expected non-nil empty windows slice, got %+v", devState.Windows)
	}

	prodCtrl := NewWindowsController(backend, nil, nil, false, nil)
	prodState := prodCtrl.GetState(context.Background())
	if !strings.Contains(prodState.SetupHint, "/usr/share/aexdeck/scripts/setup-quick-focus.sh") {
		t.Fatalf("expected prod setup hint, got %q", prodState.SetupHint)
	}
}

func TestWindowsControllerSortsSanitizesBoundsAndEnriches(t *testing.T) {
	appsCtrl := NewAppsController(&fakeAppsBackend{
		apps: []DiscoveredDesktopApp{
			{
				DesktopID:      "jetbrains-studio-uuid.desktop",
				Name:           "Android Studio",
				IconID:         "icon-studio",
				StartupWMClass: "jetbrains-studio",
			},
			{
				DesktopID: "org.gnome.Ptyxis.desktop",
				Name:      "Terminal",
				IconID:    "icon-ptyxis",
			},
		},
	})
	dispCtrl := NewDisplayController(&fakeDisplaySystemBackend{
		monitors: []MonitorDescriptor{
			{Connector: "eDP-1", DisplayName: "Built-in", IsBuiltin: true, Active: true, X: 0, Y: 0, Primary: true},
			{Connector: "DP-1", DisplayName: "DELL U2723QE", IsBuiltin: false, Active: true, X: 1920, Y: 0, Primary: false},
		},
	}, nil, t.TempDir(), nil)
	_ = dispCtrl.GetState(context.Background())

	rawWindows := make([]RawDesktopWindow, 0, 70)
	// Add 68 normal windows plus special ones to verify 64-cap, sorting, and self-exclusion.
	rawWindows = append(rawWindows,
		RawDesktopWindow{
			ID:        "10",
			Title:     "Minimized Recent",
			AppID:     "org.gnome.Ptyxis.desktop",
			AppName:   "Terminal",
			Minimized: true,
			UserTime:  9000,
			MonitorX:  1920,
			MonitorY:  0,
		},
		RawDesktopWindow{
			ID:               "20",
			Title:            "Urgent\tTitle\n" + strings.Repeat("X", 200),
			WMClass:          "jetbrains-studio",
			AppID:            "window:999",
			DemandsAttention: true,
			UserTime:         100,
			MonitorX:         0,
			MonitorY:         0,
			MonitorPrimary:   true,
		},
		RawDesktopWindow{
			ID:       "30",
			Title:    "Focused Window",
			AppID:    "org.gnome.Ptyxis.desktop",
			Focused:  true,
			UserTime: 50,
			MonitorX: 1920,
			MonitorY: 0,
		},
		RawDesktopWindow{
			ID:      "40",
			Title:   "AEXDeck Self",
			AppID:   "aexdeck.desktop",
			WMClass: "aexdeck",
		},
	)
	for i := 0; i < 66; i++ {
		rawWindows = append(rawWindows, RawDesktopWindow{
			ID:       fmt.Sprintf("%d", 100+i),
			Title:    fmt.Sprintf("Window %d", i),
			AppName:  "App",
			UserTime: uint64(200 + i),
		})
	}

	backend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:   "1",
			ActiveWorkspace: 1,
			WorkspaceCount:  3,
			Windows:         rawWindows,
		},
	}

	ctrl := NewWindowsController(backend, appsCtrl, dispCtrl, true, nil)
	state := ctrl.GetState(context.Background())
	if !state.Available || state.SetupRequired {
		t.Fatalf("expected available state, got %+v", state)
	}
	if len(state.Windows) != maxWindowsCount {
		t.Fatalf("expected %d windows (capped), got %d", maxWindowsCount, len(state.Windows))
	}
	if state.Windows[0].ID != "30" || !state.Windows[0].Focused {
		t.Fatalf("expected focused window 30 first, got %+v", state.Windows[0])
	}
	if state.Windows[0].MonitorName != "DELL U2723QE" {
		t.Fatalf("expected DELL U2723QE, got %q", state.Windows[0].MonitorName)
	}
	if state.Windows[1].ID != "20" || !state.Windows[1].DemandsAttention {
		t.Fatalf("expected urgent window 20 second, got %+v", state.Windows[1])
	}
	if state.Windows[1].DesktopID != "jetbrains-studio-uuid.desktop" || state.Windows[1].IconID != "icon-studio" {
		t.Fatalf("expected StartupWMClass enrichment on window 20, got %+v", state.Windows[1])
	}
	if state.Windows[1].MonitorName != "Built-in Display" {
		t.Fatalf("expected Built-in Display, got %q", state.Windows[1].MonitorName)
	}
	if len([]rune(state.Windows[1].Title)) > maxWindowTitleRunes || strings.ContainsAny(state.Windows[1].Title, "\t\n") {
		t.Fatalf("expected sanitized <=160 rune title, got len=%d %q", len([]rune(state.Windows[1].Title)), state.Windows[1].Title)
	}
	for _, w := range state.Windows {
		if w.ID == "40" {
			t.Fatalf("expected aexdeck self-window 40 to be excluded")
		}
	}
}

func TestWindowsControllerFocusValidationAndWatcherDedup(t *testing.T) {
	backend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:  "1",
			WorkspaceCount: 2,
			Windows: []RawDesktopWindow{
				{ID: "101", Title: "One", AppName: "App1", Focused: true, UserTime: 100},
				{ID: "202", Title: "Two", AppName: "App2", Focused: false, Minimized: true, UserTime: 50},
			},
		},
	}

	var published []transport.WindowsStatePayload
	var pubMu sync.Mutex
	ctrl := NewWindowsController(backend, nil, nil, true, func(s transport.WindowsStatePayload) {
		pubMu.Lock()
		published = append(published, s)
		pubMu.Unlock()
	})

	for _, bad := range []string{"", "0", "-5", "abc", "999"} {
		if _, err := ctrl.FocusWindow(context.Background(), bad); err == nil {
			t.Fatalf("expected FocusWindow(%q) to fail", bad)
		}
	}

	updated, err := ctrl.FocusWindow(context.Background(), "202")
	if err != nil {
		t.Fatalf("expected FocusWindow(202) to succeed, got %v", err)
	}
	if updated.FocusedWindowID != "202" || !updated.Windows[0].Focused || updated.Windows[0].Minimized {
		t.Fatalf("expected 202 focused and unminimized, got %+v", updated)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ctrl.StartWatcher(ctx)

	deadline := time.Now().Add(time.Second)
	for time.Now().Before(deadline) {
		backend.mu.Lock()
		ready := backend.emitFn != nil
		backend.mu.Unlock()
		if ready {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}

	// Emit twice without changing state; only 1 new publish should happen (or 0 if already equal).
	backend.mu.Lock()
	emit := backend.emitFn
	backend.mu.Unlock()
	if emit == nil {
		t.Fatalf("watcher did not subscribe")
	}

	pubMu.Lock()
	before := len(published)
	pubMu.Unlock()

	emit()
	time.Sleep(120 * time.Millisecond)
	emit()
	time.Sleep(120 * time.Millisecond)

	pubMu.Lock()
	after := len(published)
	pubMu.Unlock()
	if after != before {
		t.Fatalf("expected unchanged state to be deduplicated, published count went %d -> %d", before, after)
	}
}

func TestWindowsMacroDispatch(t *testing.T) {
	backend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:  "1",
			WorkspaceCount: 1,
			Windows: []RawDesktopWindow{
				{ID: "55", Title: "Term", AppName: "Terminal", Focused: false},
			},
		},
	}
	ctrl := NewWindowsController(backend, nil, nil, true, nil)

	raw, err := executeMacroWithServices("windows_get", "m-win-get", nil, macroControllers{windows: ctrl})
	if err != nil {
		t.Fatalf("windows_get failed: %v", err)
	}
	var got transport.WindowsStatePayload
	if err := json.Unmarshal([]byte(raw), &got); err != nil {
		t.Fatalf("decode windows_get output: %v", err)
	}
	if !got.Available || len(got.Windows) != 1 || got.Windows[0].ID != "55" {
		t.Fatalf("unexpected windows_get output: %+v", got)
	}

	if _, err := executeMacroWithServices("window_focus", "m-win-bad", json.RawMessage(`{}`), macroControllers{windows: ctrl}); err == nil {
		t.Fatalf("expected empty window_id to fail")
	}

	rawFocus, err := executeMacroWithServices("window_focus", "m-win-focus", json.RawMessage(`{"window_id":"55"}`), macroControllers{windows: ctrl})
	if err != nil {
		t.Fatalf("window_focus failed: %v", err)
	}
	var focused transport.WindowsStatePayload
	if err := json.Unmarshal([]byte(rawFocus), &focused); err != nil {
		t.Fatalf("decode window_focus output: %v", err)
	}
	if focused.FocusedWindowID != "55" || !focused.Windows[0].Focused {
		t.Fatalf("expected window 55 focused, got %+v", focused)
	}
}
