package service

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"os"
	"path/filepath"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/godbus/dbus/v5"
	"aexdeck/internal/transport"
)

type fakeDisplaySystemBackend struct {
	mu                       sync.Mutex
	monitors                 []MonitorDescriptor
	backlights               []BuiltinBacklightSnapshot
	nightLight               NightLightSnapshot
	setBuiltinCalls          []struct{ conn string; pct int }
	setBuiltinDelay          time.Duration
	setScheduleCalls         []NightLightSchedule
	setScheduleErr           error
	clearedDisabledUntilTmrw bool
	eventCh                  chan DisplayEventKind
}

func newFakeDisplaySystemBackend() *fakeDisplaySystemBackend {
	return &fakeDisplaySystemBackend{
		monitors: []MonitorDescriptor{
			{
				Connector:   "eDP-1",
				Vendor:      "BOE",
				Product:     "0x0900",
				DisplayName: "Built-in display",
				IsBuiltin:   true,
				Active:      true,
			},
			{
				Connector:   "DP-1",
				Vendor:      "MSI",
				Product:     "MSI MD241P",
				Serial:      "PA5H011600346",
				DisplayName: `Microstep 24"`,
				IsBuiltin:   false,
				Active:      true,
			},
		},
		backlights: []BuiltinBacklightSnapshot{
			{
				Connector: "eDP-1",
				Active:    true,
				Min:       655,
				Max:       65535,
				Value:     33095, // ~50%
				Backend:   "mutter",
				Available: true,
			},
		},
		nightLight: NightLightSnapshot{
			Supported:   true,
			Enabled:     false,
			Active:      false,
			Temperature: 2700,
			Schedule: NightLightSchedule{
				Automatic: false,
				From:      20.0,
				To:        6.0,
			},
		},
		eventCh: make(chan DisplayEventKind, 16),
	}
}

func (f *fakeDisplaySystemBackend) GetMonitors(ctx context.Context) ([]MonitorDescriptor, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	cp := make([]MonitorDescriptor, len(f.monitors))
	copy(cp, f.monitors)
	return cp, nil
}

func (f *fakeDisplaySystemBackend) GetBuiltinBacklights(ctx context.Context) ([]BuiltinBacklightSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	cp := make([]BuiltinBacklightSnapshot, len(f.backlights))
	copy(cp, f.backlights)
	return cp, nil
}

func (f *fakeDisplaySystemBackend) SetBuiltinBrightness(ctx context.Context, connector string, percent int) error {
	f.mu.Lock()
	delay := f.setBuiltinDelay
	f.mu.Unlock()

	if delay > 0 {
		time.Sleep(delay)
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	f.setBuiltinCalls = append(f.setBuiltinCalls, struct{ conn string; pct int }{conn: connector, pct: percent})
	for i := range f.backlights {
		if f.backlights[i].Connector == connector {
			f.backlights[i].Value = percentToRaw(percent, f.backlights[i].Min, f.backlights[i].Max)
		}
	}
	return nil
}

func (f *fakeDisplaySystemBackend) GetNightLight(ctx context.Context) (NightLightSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.nightLight, nil
}

func (f *fakeDisplaySystemBackend) SetNightLightEnabled(ctx context.Context, enabled bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.nightLight.Enabled = enabled
	f.nightLight.Active = enabled && isFullDaySchedule(f.nightLight.Schedule)
	return nil
}

func (f *fakeDisplaySystemBackend) SetNightLightTemperature(ctx context.Context, temperature int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.nightLight.Temperature = temperature
	return nil
}

func (f *fakeDisplaySystemBackend) SetNightLightSchedule(ctx context.Context, schedule NightLightSchedule) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setScheduleErr != nil {
		return f.setScheduleErr
	}
	f.nightLight.Schedule = schedule
	f.setScheduleCalls = append(f.setScheduleCalls, schedule)
	return nil
}

func (f *fakeDisplaySystemBackend) ClearNightLightDisabledUntilTomorrow(ctx context.Context) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.clearedDisabledUntilTmrw = true
	return nil
}

func (f *fakeDisplaySystemBackend) Subscribe(ctx context.Context, onEvent func(DisplayEventKind)) error {
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case ev := <-f.eventCh:
			onEvent(ev)
		}
	}
}

type fakeExternalDisplayBackend struct {
	mu           sync.Mutex
	detectCalls  int32
	detectHook   func()
	customName   string
	brightness   map[string]int
	setCalls     []struct{ id string; pct int }
}

func newFakeExternalDisplayBackend() *fakeExternalDisplayBackend {
	return &fakeExternalDisplayBackend{
		brightness: map[string]int{"ext:DP-1": 65},
	}
}

func (f *fakeExternalDisplayBackend) DetectExternal(ctx context.Context, monitors []MonitorDescriptor) ([]transport.DisplayInfoPayload, error) {
	atomic.AddInt32(&f.detectCalls, 1)
	f.mu.Lock()
	hook := f.detectHook
	f.mu.Unlock()
	if hook != nil {
		hook()
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	out := make([]transport.DisplayInfoPayload, 0, len(monitors))
	for _, mon := range monitors {
		id := externalDisplayID(mon.Connector)
		name := externalDisplayName(mon)
		if f.customName != "" {
			name = f.customName
		}
		out = append(out, transport.DisplayInfoPayload{
			ID:         id,
			Name:       name,
			Connector:  mon.Connector,
			IsBuiltin:  false,
			Brightness: f.brightness[id],
			Available:  true,
			Backend:    "ddcutil",
		})
	}
	return out, nil
}

func (f *fakeExternalDisplayBackend) SetExternalBrightness(ctx context.Context, displayID string, percent int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.brightness[displayID] = percent
	f.setCalls = append(f.setCalls, struct{ id string; pct int }{id: displayID, pct: percent})
	return nil
}

func TestBrightnessRawPercentMapping(t *testing.T) {
	// Mutter safe floor: min=655, max=65535 -> 0% must stay at 655 (never pitch-black 0).
	if got := percentToRaw(0, 655, 65535); got != 655 {
		t.Fatalf("expected 0%% -> 655, got %d", got)
	}
	if got := percentToRaw(100, 655, 65535); got != 65535 {
		t.Fatalf("expected 100%% -> 65535, got %d", got)
	}
	if got := percentToRaw(-10, 655, 65535); got != 655 {
		t.Fatalf("expected clamped -10%% -> 655, got %d", got)
	}
	if got := percentToRaw(150, 655, 65535); got != 65535 {
		t.Fatalf("expected clamped 150%% -> 65535, got %d", got)
	}

	if got := rawToPercent(655, 655, 65535); got != 0 {
		t.Fatalf("expected 655 -> 0%%, got %d", got)
	}
	if got := rawToPercent(65535, 655, 65535); got != 100 {
		t.Fatalf("expected 65535 -> 100%%, got %d", got)
	}
	mid := percentToRaw(50, 655, 65535)
	if got := rawToPercent(mid, 655, 65535); got != 50 {
		t.Fatalf("expected round-trip 50%% -> %d -> 50%%, got %d", mid, got)
	}
}

func TestParseMutterBacklightVariant(t *testing.T) {
	v := dbus.MakeVariant([]interface{}{
		uint32(7),
		[]map[string]dbus.Variant{
			{
				"connector": dbus.MakeVariant("eDP-1"),
				"active":    dbus.MakeVariant(true),
				"min":       dbus.MakeVariant(int32(655)),
				"max":       dbus.MakeVariant(int32(65535)),
				"value":     dbus.MakeVariant(int32(20119)),
			},
		},
	})

	serial, snaps, err := parseMutterBacklightVariant(v)
	if err != nil {
		t.Fatalf("parseMutterBacklightVariant failed: %v", err)
	}
	if serial != 7 {
		t.Fatalf("expected serial 7, got %d", serial)
	}
	if len(snaps) != 1 {
		t.Fatalf("expected 1 snapshot, got %d", len(snaps))
	}
	if snaps[0].Connector != "eDP-1" || snaps[0].Min != 655 || snaps[0].Max != 65535 || snaps[0].Value != 20119 || !snaps[0].Available {
		t.Fatalf("unexpected snapshot: %+v", snaps[0])
	}
}

func TestDisplayControllerRefreshAndOrder(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	// Add an inactive clamshell monitor that should be omitted.
	sys.monitors = append(sys.monitors, MonitorDescriptor{
		Connector:   "HDMI-A-1",
		Product:     "Disconnected TV",
		DisplayName: "TV",
		IsBuiltin:   false,
		Active:      false,
	})

	ctrl := NewDisplayController(sys, nil, t.TempDir(), nil)
	state := ctrl.GetState(context.Background())

	if !state.Available {
		t.Fatalf("expected display state available")
	}
	if len(state.Displays) != 2 {
		t.Fatalf("expected 2 active displays, got %d: %+v", len(state.Displays), state.Displays)
	}
	// Built-in must be sorted first.
	if state.Displays[0].ID != "builtin:eDP-1" || !state.Displays[0].IsBuiltin || !state.Displays[0].Available || state.Displays[0].Brightness != 50 {
		t.Fatalf("unexpected built-in display: %+v", state.Displays[0])
	}
	// Without Phase 2 extBackend, external monitor is reported cleanly as unavailable.
	if state.Displays[1].ID != "ext:DP-1" || state.Displays[1].Name != "MSI MD241P" || state.Displays[1].Available || state.Displays[1].UnavailableReason != DisplayUnavailableDDCUtilMissing {
		t.Fatalf("unexpected external display: %+v", state.Displays[1])
	}
}

func TestDisplayControllerSetBrightnessSingleAndAll(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	ext := newFakeExternalDisplayBackend()
	var broadcasts []transport.DisplayStatePayload
	ctrl := NewDisplayController(sys, ext, t.TempDir(), func(s transport.DisplayStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	ctx := context.Background()
	// Set single built-in display.
	state, err := ctrl.SetBrightness(ctx, "builtin:eDP-1", "", 80)
	if err != nil {
		t.Fatalf("SetBrightness built-in failed: %v", err)
	}
	if state.Displays[0].Brightness != 80 {
		t.Fatalf("expected built-in brightness 80, got %d", state.Displays[0].Brightness)
	}
	if state.Displays[1].Brightness != 65 {
		t.Fatalf("expected external brightness unchanged at 65, got %d", state.Displays[1].Brightness)
	}

	// Set all displays uniformly (Link ON / Quick Preset).
	state, err = ctrl.SetBrightness(ctx, "", "all", 40)
	if err != nil {
		t.Fatalf("SetBrightness all failed: %v", err)
	}
	for _, d := range state.Displays {
		if d.Brightness != 40 {
			t.Fatalf("expected %s brightness 40, got %d", d.ID, d.Brightness)
		}
	}
	if len(broadcasts) < 2 {
		t.Fatalf("expected broadcasts on state changes, got %d", len(broadcasts))
	}
}

func TestDisplayControllerLatestWinsCoalescing(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	sys.setBuiltinDelay = 35 * time.Millisecond
	ctrl := NewDisplayController(sys, nil, t.TempDir(), nil)
	ctx := context.Background()
	_ = ctrl.GetState(ctx)

	var wg sync.WaitGroup
	for _, level := range []int{10, 20, 30, 40, 50, 75} {
		wg.Add(1)
		go func(v int) {
			defer wg.Done()
			_, _ = ctrl.SetBrightness(ctx, "builtin:eDP-1", "", v)
		}(level)
		time.Sleep(3 * time.Millisecond)
	}
	wg.Wait()

	sys.mu.Lock()
	calls := len(sys.setBuiltinCalls)
	last := sys.setBuiltinCalls[calls-1].pct
	sys.mu.Unlock()

	if calls >= 6 {
		t.Fatalf("expected coalescing to drop intermediate writes, got %d calls", calls)
	}
	if last != 75 {
		t.Fatalf("expected final coalesced value 75, got %d", last)
	}
}

func TestDisplayControllerCoalescedSetBrightnessEndsAtFinalValue(t *testing.T) {
	for iter := 0; iter < 10; iter++ {
		sys := newFakeDisplaySystemBackend()
		sys.setBuiltinDelay = 25 * time.Millisecond

		var bcMu sync.Mutex
		var broadcasts []transport.DisplayStatePayload
		ctrl := NewDisplayController(sys, nil, t.TempDir(), func(s transport.DisplayStatePayload) {
			bcMu.Lock()
			broadcasts = append(broadcasts, s)
			bcMu.Unlock()
		})

		ctx := context.Background()
		_ = ctrl.GetState(ctx)

		var wg sync.WaitGroup
		for _, level := range []int{20, 50, 80} {
			wg.Add(1)
			go func(v int) {
				defer wg.Done()
				if _, err := ctrl.SetBrightness(ctx, "builtin:eDP-1", "", v); err != nil {
					t.Errorf("SetBrightness(%d) failed: %v", v, err)
				}
			}(level)
			time.Sleep(4 * time.Millisecond)
		}
		wg.Wait()

		finalState := ctrl.GetState(ctx)
		if finalState.Displays[0].Brightness != 80 {
			t.Fatalf("iter %d: expected final currentState brightness 80, got %d", iter, finalState.Displays[0].Brightness)
		}

		bcMu.Lock()
		if len(broadcasts) == 0 {
			bcMu.Unlock()
			t.Fatalf("iter %d: expected at least one broadcast", iter)
		}
		lastBroadcast := broadcasts[len(broadcasts)-1]
		bcMu.Unlock()

		if lastBroadcast.Displays[0].Brightness != 80 {
			t.Fatalf("iter %d: expected final broadcast brightness 80, got %d", iter, lastBroadcast.Displays[0].Brightness)
		}
	}
}

func TestDisplayControllerNightLightDaytimeOverrideAndRestoreAcrossRestart(t *testing.T) {
	stateDir := t.TempDir()
	sys := newFakeDisplaySystemBackend()
	ctrl := NewDisplayController(sys, nil, stateDir, nil)
	ctx := context.Background()

	on := true
	temp := 3100
	state, err := ctrl.SetNightLight(ctx, &on, &temp)
	if err != nil {
		t.Fatalf("SetNightLight ON failed: %v", err)
	}
	if !state.NightLight.Enabled || !state.NightLight.Active || state.NightLight.Temperature != 3100 {
		t.Fatalf("unexpected night light state after ON: %+v", state.NightLight)
	}
	if !sys.clearedDisabledUntilTmrw {
		t.Fatalf("expected DisabledUntilTomorrow to be cleared")
	}
	if !isFullDaySchedule(sys.nightLight.Schedule) {
		t.Fatalf("expected full-day schedule override, got %+v", sys.nightLight.Schedule)
	}
	overrideFile := filepath.Join(stateDir, nightLightOverrideFilename)
	if _, err := os.Stat(overrideFile); err != nil {
		t.Fatalf("expected persisted override file at %s: %v", overrideFile, err)
	}

	// Simulate host restart with a brand-new DisplayController loading the persisted backup.
	restarted := NewDisplayController(sys, nil, stateDir, nil)
	off := false
	state, err = restarted.SetNightLight(ctx, &off, nil)
	if err != nil {
		t.Fatalf("SetNightLight OFF after restart failed: %v", err)
	}
	if state.NightLight.Enabled || state.NightLight.Active {
		t.Fatalf("expected night light OFF, got %+v", state.NightLight)
	}
	if sys.nightLight.Schedule.Automatic != false || sys.nightLight.Schedule.From != 20.0 || sys.nightLight.Schedule.To != 6.0 {
		t.Fatalf("expected original 20:00-06:00 schedule restored, got %+v", sys.nightLight.Schedule)
	}
	if _, err := os.Stat(overrideFile); !os.IsNotExist(err) {
		t.Fatalf("expected override file cleaned up after restore")
	}
}

func TestDisplayMacrosDispatch(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	ext := newFakeExternalDisplayBackend()
	ctrl := NewDisplayController(sys, ext, t.TempDir(), nil)

	out, err := executeMacroWithAllControllers("display_get", "d1", nil, nil, nil, ctrl)
	if err != nil {
		t.Fatalf("display_get failed: %v", err)
	}
	var got transport.DisplayStatePayload
	if err := json.Unmarshal([]byte(out), &got); err != nil {
		t.Fatalf("unmarshal display_get: %v", err)
	}
	if len(got.Displays) != 2 {
		t.Fatalf("expected 2 displays from display_get, got %d", len(got.Displays))
	}

	out, err = executeMacroWithAllControllers("display_set_brightness", "d2", json.RawMessage(`{"target":"all","brightness":15}`), nil, nil, ctrl)
	if err != nil {
		t.Fatalf("display_set_brightness failed: %v", err)
	}
	if err := json.Unmarshal([]byte(out), &got); err != nil {
		t.Fatalf("unmarshal display_set_brightness: %v", err)
	}
	if got.Displays[0].Brightness != 15 || got.Displays[1].Brightness != 15 {
		t.Fatalf("expected all displays at 15%%, got %+v", got.Displays)
	}

	out, err = executeMacroWithAllControllers("display_set_night_light", "d3", json.RawMessage(`{"enabled":true,"temperature":2500}`), nil, nil, ctrl)
	if err != nil {
		t.Fatalf("display_set_night_light failed: %v", err)
	}
	if err := json.Unmarshal([]byte(out), &got); err != nil {
		t.Fatalf("unmarshal display_set_night_light: %v", err)
	}
	if !got.NightLight.Enabled || got.NightLight.Temperature != 2500 {
		t.Fatalf("unexpected night light output: %+v", got.NightLight)
	}

	_, err = executeMacroWithAllControllers("display_refresh", "d4", nil, nil, nil, ctrl)
	if err != nil {
		t.Fatalf("display_refresh failed: %v", err)
	}
	if atomic.LoadInt32(&ext.detectCalls) < 2 {
		t.Fatalf("expected display_refresh to re-probe external displays")
	}
}

func TestDisplayWatcherBroadcastsOnEvents(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	ext := newFakeExternalDisplayBackend()
	notifyCh := make(chan transport.DisplayStatePayload, 8)
	ctrl := NewDisplayController(sys, ext, t.TempDir(), func(s transport.DisplayStatePayload) {
		notifyCh <- s
	})

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ctrl.StartWatcher(ctx)

	// Wait for initial refresh broadcast.
	select {
	case <-notifyCh:
	case <-time.After(time.Second):
		t.Fatalf("timed out waiting for initial watcher broadcast")
	}

	// Simulate external brightness key press on laptop.
	sys.mu.Lock()
	sys.backlights[0].Value = percentToRaw(90, 655, 65535)
	sys.mu.Unlock()
	sys.eventCh <- DisplayEventBacklightChanged

	select {
	case updated := <-notifyCh:
		if updated.Displays[0].Brightness != 90 {
			t.Fatalf("expected watcher sync to 90%%, got %d", updated.Displays[0].Brightness)
		}
	case <-time.After(time.Second):
		t.Fatalf("timed out waiting for backlight change broadcast")
	}
}

func TestSysfsBacklightFallbackSafeFloor(t *testing.T) {
	dir := t.TempDir()
	blDir := filepath.Join(dir, "amdgpu_bl0")
	if err := os.MkdirAll(blDir, 0755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	if err := os.WriteFile(filepath.Join(blDir, "max_brightness"), []byte("1000\n"), 0644); err != nil {
		t.Fatalf("write max_brightness: %v", err)
	}
	if err := os.WriteFile(filepath.Join(blDir, "brightness"), []byte("500\n"), 0644); err != nil {
		t.Fatalf("write brightness: %v", err)
	}

	backend := &DBusDisplayBackend{backlightDir: dir}
	snaps, err := backend.getSysfsBacklights()
	if err != nil {
		t.Fatalf("getSysfsBacklights failed: %v", err)
	}
	if len(snaps) != 1 || snaps[0].Min != 10 || snaps[0].Max != 1000 || snaps[0].Value != 500 || snaps[0].Backend != "sysfs" {
		t.Fatalf("unexpected sysfs snapshot: %+v", snaps)
	}
}

func TestLiveDBusDisplayBackendReadOnly(t *testing.T) {
	if os.Getenv("AEXDECK_LIVE_DISPLAY_TEST") != "1" {
		t.Skip("set AEXDECK_LIVE_DISPLAY_TEST=1 to run live read-only GNOME D-Bus verification")
	}
	ctx, cancel := context.WithTimeout(context.Background(), displayRefreshTimeout)
	defer cancel()

	backend := NewDBusDisplayBackend()
	extBackend := NewHybridExternalDisplayBackend(NewDDCUtilBackend(), backend)
	ctrl := NewDisplayController(backend, extBackend, t.TempDir(), nil)
	state := ctrl.Refresh(ctx)
	raw, err := json.MarshalIndent(state, "", "  ")
	if err != nil {
		t.Fatalf("marshal state: %v", err)
	}
	t.Logf("Live display_state:\n%s", string(raw))
	if !state.Available {
		t.Fatalf("expected live display state to be available")
	}
	if len(state.Displays) == 0 {
		t.Fatalf("expected at least 1 live display")
	}
}

func TestDisplayControllerSyncPreservesMutationsAndDDCModelName(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	ext := newFakeExternalDisplayBackend()
	ext.customName = "MSI MD241P DDC"
	ctrl := NewDisplayController(sys, ext, t.TempDir(), nil)
	ctx := context.Background()

	// Initial Refresh gets DDC model name.
	st := ctrl.Refresh(ctx)
	if st.Displays[1].Name != "MSI MD241P DDC" {
		t.Fatalf("expected DDC model name, got %q", st.Displays[1].Name)
	}

	// SyncFast must preserve DDC-detected name instead of reverting to Mutter monitor name.
	fast := ctrl.SyncFast(ctx)
	if fast.Displays[1].Name != "MSI MD241P DDC" {
		t.Fatalf("SyncFast reverted DDC model name to %q", fast.Displays[1].Name)
	}

	// Simulate a SetBrightness(85) executing while a full Refresh's DetectExternal is in flight.
	inDetect := make(chan struct{})
	releaseDetect := make(chan struct{})
	ext.mu.Lock()
	ext.detectHook = func() {
		close(inDetect)
		<-releaseDetect
	}
	ext.mu.Unlock()

	refreshDone := make(chan transport.DisplayStatePayload, 1)
	go func() {
		refreshDone <- ctrl.Refresh(ctx)
	}()

	<-inDetect
	if _, err := ctrl.SetBrightness(ctx, "builtin:eDP-1", "", 85); err != nil {
		close(releaseDetect)
		t.Fatalf("SetBrightness during Refresh failed: %v", err)
	}
	close(releaseDetect)

	final := <-refreshDone
	if final.Displays[0].Brightness != 85 {
		t.Fatalf("Refresh clobbered concurrent SetBrightness(85) with stale %d", final.Displays[0].Brightness)
	}
}

func TestDisplayControllerNightLightOverridePreservedOnFailureAndAutoRestored(t *testing.T) {
	stateDir := t.TempDir()
	sys := newFakeDisplaySystemBackend()
	ctrl := NewDisplayController(sys, nil, stateDir, nil)
	ctx := context.Background()

	on := true
	if _, err := ctrl.SetNightLight(ctx, &on, nil); err != nil {
		t.Fatalf("SetNightLight(true) failed: %v", err)
	}
	overrideFile := filepath.Join(stateDir, nightLightOverrideFilename)
	if _, err := os.Stat(overrideFile); err != nil {
		t.Fatalf("expected override file created: %v", err)
	}

	// Fail schedule restoration on SetNightLight(false) -> backup MUST be preserved.
	sys.mu.Lock()
	sys.setScheduleErr = errors.New("dconf temporarily busy")
	sys.mu.Unlock()

	off := false
	if _, err := ctrl.SetNightLight(ctx, &off, nil); err != nil {
		t.Fatalf("SetNightLight(false) failed: %v", err)
	}
	if _, err := os.Stat(overrideFile); err != nil {
		t.Fatalf("expected override file preserved when restore fails, got: %v", err)
	}

	// Clear transient error and run SyncFast (also covers external disable) -> auto-restores schedule and clears backup.
	sys.mu.Lock()
	sys.setScheduleErr = nil
	sys.nightLight.Enabled = false
	sys.mu.Unlock()

	_ = ctrl.SyncFast(ctx)
	if sys.nightLight.Schedule.From != 20.0 || sys.nightLight.Schedule.To != 6.0 {
		t.Fatalf("expected original 20:00-06:00 schedule auto-restored, got %+v", sys.nightLight.Schedule)
	}
	if _, err := os.Stat(overrideFile); !os.IsNotExist(err) {
		t.Fatalf("expected override file removed after successful auto-restore")
	}
}

func TestDisplaySanitizeNightLightScheduleAndRollback(t *testing.T) {
	if _, ok := sanitizeNightLightSchedule(NightLightSchedule{From: math.NaN(), To: 6}); ok {
		t.Fatalf("expected NaN From to be rejected")
	}
	if _, ok := sanitizeNightLightSchedule(NightLightSchedule{From: 20, To: math.Inf(1)}); ok {
		t.Fatalf("expected Inf To to be rejected")
	}
	clamped, ok := sanitizeNightLightSchedule(NightLightSchedule{Automatic: false, From: -5, To: 30})
	if !ok || clamped.From != 0 || clamped.To != 24 {
		t.Fatalf("expected clamped [0,24], got %+v ok=%v", clamped, ok)
	}

	dir := t.TempDir()
	sys := &fakeDisplaySystemBackend{
		nightLight: NightLightSnapshot{
			Supported: true,
			Enabled:   false,
			Schedule:  NightLightSchedule{Automatic: false, From: 21.0, To: 7.0},
		},
		setScheduleErr: errors.New("dbus schedule write failed"),
	}
	ctrl := NewDisplayController(sys, nil, dir, nil)
	enable := true
	if _, err := ctrl.SetNightLight(context.Background(), &enable, nil); err == nil {
		t.Fatalf("expected SetNightLight to fail when SetNightLightSchedule fails")
	}
	overrideFile := filepath.Join(dir, nightLightOverrideFilename)
	if _, err := os.Stat(overrideFile); !os.IsNotExist(err) {
		t.Fatalf("expected override file rolled back on SetNightLightSchedule failure")
	}
}

func TestDisplayRefreshCanceledWaiterDoesNotPoisonUnsyncedState(t *testing.T) {
	sys := &fakeDisplaySystemBackend{
		nightLight: NightLightSnapshot{Supported: true, Enabled: false, Temperature: 4000},
	}
	ctrl := NewDisplayController(sys, nil, t.TempDir(), nil)

	// Simulate an in-flight initial refresh while controller is not yet synced.
	inFlight := make(chan struct{})
	ctrl.refreshMu.Lock()
	ctrl.refreshInFlight = inFlight
	ctrl.refreshMu.Unlock()

	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()

	_ = ctrl.Refresh(canceledCtx)

	ctrl.mu.Lock()
	wasSynced := ctrl.synced
	ctrl.mu.Unlock()
	if wasSynced {
		t.Fatalf("expected canceled coalesced Refresh waiter not to poison synced state")
	}

	ctrl.refreshMu.Lock()
	ctrl.refreshInFlight = nil
	close(inFlight)
	ctrl.refreshMu.Unlock()
}

func TestDisplaySyncStatePreservesNewerNightLightMutation(t *testing.T) {
	started := make(chan struct{})
	release := make(chan struct{})
	sys := &fakeDisplaySystemBackend{
		nightLight: NightLightSnapshot{Supported: true, Enabled: false, Temperature: 4000},
		monitors: []MonitorDescriptor{
			{Connector: "DP-1", DisplayName: "Monitor", Active: true, IsBuiltin: false},
		},
	}
	ext := &blockingExternalBackend{
		started: started,
		release: release,
	}
	ctrl := NewDisplayController(sys, ext, t.TempDir(), nil)

	// Initial warm Refresh so prevExternal is populated (SyncFast won't re-probe external).
	_ = ctrl.Refresh(context.Background())

	// Enable blocking on the next DetectExternal call, then start a slow Refresh.
	ext.enableBlock()
	refreshDone := make(chan transport.DisplayStatePayload, 1)
	go func() {
		refreshDone <- ctrl.Refresh(context.Background())
	}()
	<-started

	// While slow Refresh is in flight, enable Night Light and change temperature.
	enable := true
	temp := 3200
	if _, err := ctrl.SetNightLight(context.Background(), &enable, &temp); err != nil {
		t.Fatalf("SetNightLight failed: %v", err)
	}

	// Release the stale Refresh; it must NOT overwrite the newer Night Light state.
	close(release)
	finalState := <-refreshDone
	if !finalState.NightLight.Enabled || finalState.NightLight.Temperature != 3200 {
		t.Fatalf("expected newer Night Light mutation preserved over stale Refresh, got %+v", finalState.NightLight)
	}
}

type blockingExternalBackend struct {
	mu      sync.Mutex
	block   bool
	started chan struct{}
	release chan struct{}
	once    sync.Once
}

func (b *blockingExternalBackend) enableBlock() {
	b.mu.Lock()
	b.block = true
	b.mu.Unlock()
}

func (b *blockingExternalBackend) DetectExternal(_ context.Context, _ []MonitorDescriptor) ([]transport.DisplayInfoPayload, error) {
	b.mu.Lock()
	shouldBlock := b.block
	b.mu.Unlock()
	if shouldBlock {
		b.once.Do(func() { close(b.started) })
		<-b.release
	}
	return []transport.DisplayInfoPayload{
		{ID: "ext:DP-1", Name: "Monitor", Connector: "DP-1", Available: true, Brightness: 70, Backend: "ddc"},
	}, nil
}

func (b *blockingExternalBackend) SetExternalBrightness(_ context.Context, _ string, _ int) error {
	return nil
}

type blockingNightLightSystemBackend struct {
	*fakeDisplaySystemBackend
	blockMu sync.Mutex
	blockNL bool
	started chan struct{}
	release chan struct{}
	once    sync.Once
}

func (b *blockingNightLightSystemBackend) GetNightLight(ctx context.Context) (NightLightSnapshot, error) {
	b.blockMu.Lock()
	shouldBlock := b.blockNL
	b.blockMu.Unlock()
	if shouldBlock {
		b.once.Do(func() { close(b.started) })
		<-b.release
	}
	return b.fakeDisplaySystemBackend.GetNightLight(ctx)
}

func TestDisplayStaleSyncFastDoesNotOverwriteNewerSync(t *testing.T) {
	started := make(chan struct{})
	release := make(chan struct{})
	base := &fakeDisplaySystemBackend{
		nightLight: NightLightSnapshot{Supported: true, Enabled: false, Temperature: 4000},
	}
	sys := &blockingNightLightSystemBackend{
		fakeDisplaySystemBackend: base,
		blockNL:                  true,
		started:                  started,
		release:                  release,
	}
	ctrl := NewDisplayController(sys, nil, t.TempDir(), nil)

	// Start an older SyncFast that blocks while reading Night Light.
	oldDone := make(chan struct{})
	go func() {
		defer close(oldDone)
		_ = ctrl.SyncFast(context.Background())
	}()
	<-started

	// Unblock future reads, update Night Light state, and run a newer SyncFast to completion.
	sys.blockMu.Lock()
	sys.blockNL = false
	sys.blockMu.Unlock()
	base.mu.Lock()
	base.nightLight = NightLightSnapshot{Supported: true, Enabled: true, Active: true, Temperature: 3200}
	base.mu.Unlock()

	newer := ctrl.SyncFast(context.Background())
	if !newer.NightLight.Enabled || newer.NightLight.Temperature != 3200 {
		t.Fatalf("expected newer SyncFast to apply 3200K enabled, got %+v", newer.NightLight)
	}

	// Now let the older SyncFast finish; it must NOT regress currentState.
	base.mu.Lock()
	base.nightLight = NightLightSnapshot{Supported: true, Enabled: false, Active: false, Temperature: 4000}
	base.mu.Unlock()
	close(release)
	<-oldDone

	ctrl.mu.Lock()
	got := ctrl.currentState.NightLight
	ctrl.mu.Unlock()
	if !got.Enabled || got.Temperature != 3200 {
		t.Fatalf("stale SyncFast overwrote newer state: got %+v", got)
	}
}

func TestResolveMonitorNameSkipsInactiveMonitorAtOrigin(t *testing.T) {
	monitors := []MonitorDescriptor{
		{Connector: "eDP-1", DisplayName: "Built-in", IsBuiltin: true, Active: false, X: 0, Y: 0},
		{Connector: "DP-1", DisplayName: "Dell U2723QE", IsBuiltin: false, Active: true, Primary: true, X: 0, Y: 0},
	}
	got := resolveMonitorNameFromList(monitors, 0, 0, 0, true)
	if got != "Dell U2723QE" {
		t.Fatalf("expected active external monitor Dell U2723QE, got %q", got)
	}
}

func TestDisplaySyncStatePreservesStateOnCanceledContext(t *testing.T) {
	sys := &fakeDisplaySystemBackend{
		nightLight: NightLightSnapshot{Supported: true, Enabled: true, Active: true, Temperature: 3500},
	}
	broadcastCount := 0
	ctrl := NewDisplayController(sys, nil, t.TempDir(), func(transport.DisplayStatePayload) {
		broadcastCount++
	})
	initial := ctrl.SyncFast(context.Background())
	if !initial.Available || !initial.NightLight.Enabled {
		t.Fatalf("expected initial synced state, got %+v", initial)
	}
	beforeBroadcasts := broadcastCount

	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	after := ctrl.SyncFast(canceledCtx)
	if !after.Available || !after.NightLight.Enabled || after.NightLight.Temperature != 3500 {
		t.Fatalf("canceled SyncFast clobbered state: %+v", after)
	}
	if broadcastCount != beforeBroadcasts {
		t.Fatalf("canceled SyncFast must not broadcast state")
	}
}

type failOnCallSoftwareBackend struct {
	t *testing.T
}

func (b *failOnCallSoftwareBackend) ProbeSoftwareBrightness(context.Context, string) (int, error) {
	b.t.Fatalf("ProbeSoftwareBrightness must not run on canceled context")
	return 0, nil
}
func (b *failOnCallSoftwareBackend) SetSoftwareBrightness(context.Context, string, int) error {
	return nil
}
func (b *failOnCallSoftwareBackend) ReapplySoftwareBrightness(context.Context) error {
	return nil
}

func TestHybridDetectExternalCanceledSkipsSoftwareFallback(t *testing.T) {
	hybrid := NewHybridExternalDisplayBackend(nil, &failOnCallSoftwareBackend{t: t})
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	_, err := hybrid.DetectExternal(ctx, []MonitorDescriptor{
		{Connector: "DP-1", DisplayName: "External", Active: true},
	})
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("expected context.Canceled, got %v", err)
	}
}
