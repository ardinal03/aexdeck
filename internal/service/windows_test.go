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

type trackingDisplaySystemBackend struct {
	fakeDisplaySystemBackend
	getMonitorsCalls int
	hadDeadline      bool
	monitorsErr      error
}

func (b *trackingDisplaySystemBackend) GetMonitors(ctx context.Context) ([]MonitorDescriptor, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.getMonitorsCalls++
	if _, ok := ctx.Deadline(); ok {
		b.hadDeadline = true
	}
	if b.monitorsErr != nil {
		return nil, b.monitorsErr
	}
	return nil, nil
}

type trackingAppsBackend struct {
	fakeAppsBackend
	mu          sync.Mutex
	hadDeadline bool
}

func (b *trackingAppsBackend) DiscoverApps(ctx context.Context) ([]DiscoveredDesktopApp, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.discoverCalls++
	if _, ok := ctx.Deadline(); ok {
		b.hadDeadline = true
	}
	return nil, b.discoverErr
}

type ctxAwareWindowBackend struct {
	fakeWindowBackend
	onList func(ctx context.Context) (RawWindowsSnapshot, error)
}

func (b *ctxAwareWindowBackend) ListWindows(ctx context.Context) (RawWindowsSnapshot, error) {
	if b.onList != nil {
		return b.onList(ctx)
	}
	return b.fakeWindowBackend.ListWindows(ctx)
}

func TestWindowsControllerPublishCurrentStatePreventsOutOfOrderBroadcast(t *testing.T) {
	backend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:  "1",
			WorkspaceCount: 1,
			Windows: []RawDesktopWindow{
				{ID: "1", Title: "First", AppName: "App1", Focused: true, UserTime: 10},
				{ID: "2", Title: "Second", AppName: "App2", Focused: false, UserTime: 5},
			},
		},
	}

	firstInCB := make(chan struct{})
	releaseFirstCB := make(chan struct{})
	var pubMu sync.Mutex
	var published []string

	ctrl := NewWindowsController(backend, nil, nil, true, func(s transport.WindowsStatePayload) {
		pubMu.Lock()
		n := len(published)
		published = append(published, s.FocusedWindowID)
		pubMu.Unlock()
		if n == 0 {
			close(firstInCB)
			<-releaseFirstCB
		}
	})

	// Initial state: window 1 focused.
	_ = ctrl.GetState(context.Background())

	var wg sync.WaitGroup
	wg.Add(1)
	go func() {
		defer wg.Done()
		ctrl.publishCurrentState()
	}()

	<-firstInCB

	// While first callback holds cbMu, state advances to window 2 focused, then window 3 focused.
	backend.mu.Lock()
	backend.snap.Windows = []RawDesktopWindow{
		{ID: "2", Title: "Second", AppName: "App2", Focused: true, UserTime: 20},
	}
	backend.mu.Unlock()
	_ = ctrl.GetState(context.Background())

	// Start a publisher that would have carried stale "2" under the old publishIfChanged(state) pattern.
	wg.Add(1)
	go func() {
		defer wg.Done()
		ctrl.publishCurrentState()
	}()

	// Before the first callback finishes, advance state again to window 3 focused.
	backend.mu.Lock()
	backend.snap.Windows = []RawDesktopWindow{
		{ID: "3", Title: "Third", AppName: "App3", Focused: true, UserTime: 30},
	}
	backend.mu.Unlock()
	_ = ctrl.GetState(context.Background())

	close(releaseFirstCB)
	wg.Wait()

	pubMu.Lock()
	got := append([]string(nil), published...)
	pubMu.Unlock()

	if len(got) < 2 {
		t.Fatalf("expected at least 2 broadcasts, got %v", got)
	}
	if got[0] != "1" || got[len(got)-1] != "3" {
		t.Fatalf("expected monotonic broadcasts ending at newest window 3, got %v", got)
	}
}

func TestWindowsControllerContextCancellationPreservesCachedState(t *testing.T) {
	backend := &ctxAwareWindowBackend{
		fakeWindowBackend: fakeWindowBackend{
			snap: RawWindowsSnapshot{
				BridgeVersion:  "1",
				WorkspaceCount: 2,
				Windows: []RawDesktopWindow{
					{ID: "11", Title: "Editor", AppName: "Code", Focused: true, UserTime: 100},
				},
			},
		},
	}

	ctrl := NewWindowsController(backend, nil, nil, true, nil)

	// 1. Warm healthy cached state.
	initial := ctrl.GetState(context.Background())
	if !initial.Available || initial.SetupRequired || len(initial.Windows) != 1 {
		t.Fatalf("expected healthy initial state, got %+v", initial)
	}

	// 2. Pre-canceled context must preserve cached state without overwriting SetupRequired.
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	gotPre := ctrl.GetState(canceledCtx)
	if !gotPre.Available || gotPre.SetupRequired || len(gotPre.Windows) != 1 || gotPre.Windows[0].ID != "11" {
		t.Fatalf("expected pre-canceled GetState to preserve cached state, got %+v", gotPre)
	}

	// 3. Mid-call cancellation must also preserve cached state.
	midCtx, midCancel := context.WithCancel(context.Background())
	backend.onList = func(ctx context.Context) (RawWindowsSnapshot, error) {
		midCancel()
		<-ctx.Done()
		return RawWindowsSnapshot{}, ctx.Err()
	}
	gotMid := ctrl.GetState(midCtx)
	if !gotMid.Available || gotMid.SetupRequired || len(gotMid.Windows) != 1 || gotMid.Windows[0].ID != "11" {
		t.Fatalf("expected mid-call canceled GetState to preserve cached state, got %+v", gotMid)
	}

	// 4. Real non-canceled backend error must still degrade to unavailable.
	backend.onList = func(_ context.Context) (RawWindowsSnapshot, error) {
		return RawWindowsSnapshot{}, errors.New("ServiceUnknown")
	}
	degraded := ctrl.GetState(context.Background())
	if degraded.Available || !degraded.SetupRequired {
		t.Fatalf("expected real backend error to degrade state, got %+v", degraded)
	}
}

func TestWindowsControllerSinglePreWarmNoNxStorm(t *testing.T) {
	appsBackend := &trackingAppsBackend{
		fakeAppsBackend: fakeAppsBackend{discoverErr: errors.New("xdg scan failed")},
	}
	appsCtrl := NewAppsController(appsBackend)

	dispBackend := &trackingDisplaySystemBackend{
		monitorsErr: errors.New("mutter unavailable"),
	}
	dispCtrl := NewDisplayController(dispBackend, nil, t.TempDir(), nil)

	rawWindows := make([]RawDesktopWindow, 0, 40)
	for i := 1; i <= 40; i++ {
		rawWindows = append(rawWindows, RawDesktopWindow{
			ID:           fmt.Sprintf("%d", i),
			Title:        fmt.Sprintf("Win %d", i),
			AppName:      "App",
			AppID:        "unknown.desktop",
			WMClass:      "unknown",
			MonitorIndex: 0,
			UserTime:     uint64(i),
		})
	}
	winBackend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:  "1",
			WorkspaceCount: 1,
			Windows:        rawWindows,
		},
	}

	ctrl := NewWindowsController(winBackend, appsCtrl, dispCtrl, true, nil)
	state := ctrl.GetState(context.Background())
	if !state.Available || len(state.Windows) != 40 {
		t.Fatalf("expected 40 windows, got avail=%v len=%d", state.Available, len(state.Windows))
	}

	appsBackend.mu.Lock()
	discCalls := appsBackend.discoverCalls
	appsDeadline := appsBackend.hadDeadline
	appsBackend.mu.Unlock()
	if discCalls != 1 {
		t.Fatalf("expected DiscoverApps to be called once per refresh, got %d", discCalls)
	}
	if !appsDeadline {
		t.Fatalf("expected DiscoverApps to receive bounded context with deadline")
	}

	dispBackend.mu.Lock()
	monCalls := dispBackend.getMonitorsCalls
	dispDeadline := dispBackend.hadDeadline
	dispBackend.mu.Unlock()
	if monCalls != 1 {
		t.Fatalf("expected GetMonitors to be called once per refresh, got %d", monCalls)
	}
	if !dispDeadline {
		t.Fatalf("expected GetMonitors to receive bounded context with deadline")
	}
}

func TestWindowsControllerSanitizesDesktopIDFallbackAndBridgeVersion(t *testing.T) {
	winBackend := &fakeWindowBackend{
		snap: RawWindowsSnapshot{
			BridgeVersion:  "1.2\n\t" + strings.Repeat("v", 50),
			WorkspaceCount: 1,
			Windows: []RawDesktopWindow{
				{ID: "1", Title: "Traversal", AppName: "Evil", AppID: "../../etc/evil.desktop", UserTime: 50},
				{ID: "2", Title: "LeadingDash", AppName: "Evil2", AppID: "-flag.desktop", UserTime: 40},
				{ID: "3", Title: "ControlChar", AppName: "Evil3", AppID: "foo\x00bar.desktop", UserTime: 30},
				{ID: "4", Title: "TooLong", AppName: "Evil4", AppID: strings.Repeat("a", 260) + ".desktop", UserTime: 20},
				{ID: "5", Title: "ValidFallback", AppName: "Good", AppID: "org.example.Good.desktop", UserTime: 10},
			},
		},
	}

	ctrl := NewWindowsController(winBackend, nil, nil, true, nil)
	state := ctrl.GetState(context.Background())
	if !state.Available || len(state.Windows) != 5 {
		t.Fatalf("expected 5 windows, got %+v", state)
	}
	if len([]rune(state.BridgeVersion)) > 32 || strings.ContainsAny(state.BridgeVersion, "\n\t") {
		t.Fatalf("expected sanitized BridgeVersion <= 32 runes, got %q", state.BridgeVersion)
	}

	byID := make(map[string]transport.DesktopWindowPayload, len(state.Windows))
	for _, w := range state.Windows {
		byID[w.ID] = w
	}
	for _, badID := range []string{"1", "2", "3", "4"} {
		if byID[badID].DesktopID != "" {
			t.Fatalf("expected invalid AppID fallback on window %s to be rejected, got %q", badID, byID[badID].DesktopID)
		}
	}
	if byID["5"].DesktopID != "org.example.Good.desktop" {
		t.Fatalf("expected valid AppID fallback on window 5, got %q", byID["5"].DesktopID)
	}
}
