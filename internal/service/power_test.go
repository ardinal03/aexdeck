package service

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"ubuntu-control-panel/internal/transport"
)

type fakePowerBackend struct {
	mu          sync.Mutex
	profile     PowerProfileSnapshot
	actions     transport.PowerActionsPayload
	setCalls    []string
	actionCalls []string
	actionCh    chan string
	setErr      error
	actionsErr  error
	execErr     error
}

func (f *fakePowerBackend) GetPowerProfile(_ context.Context) (PowerProfileSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.profile, nil
}

func (f *fakePowerBackend) SetPowerProfile(_ context.Context, profile string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setErr != nil {
		return f.setErr
	}
	f.setCalls = append(f.setCalls, profile)
	f.profile.ActiveProfile = profile
	return nil
}

func (f *fakePowerBackend) GetPowerActions(_ context.Context) (transport.PowerActionsPayload, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.actionsErr != nil {
		return transport.PowerActionsPayload{}, f.actionsErr
	}
	return f.actions, nil
}

func (f *fakePowerBackend) ExecutePowerAction(_ context.Context, action string) error {
	f.mu.Lock()
	f.actionCalls = append(f.actionCalls, action)
	err := f.execErr
	ch := f.actionCh
	f.mu.Unlock()
	if ch != nil {
		ch <- action
	}
	return err
}

func (f *fakePowerBackend) SubscribeProfileChanges(ctx context.Context, _ func()) error {
	<-ctx.Done()
	return ctx.Err()
}

type fakeHwmonBackend struct {
	mu      sync.Mutex
	fan     transport.FanStatePayload
	thermal transport.ThermalStatePayload
	setErr  error
	modes   []string
}

func (f *fakeHwmonBackend) ReadFanState() transport.FanStatePayload {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.fan
}

func (f *fakeHwmonBackend) SetFanMode(mode string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setErr != nil {
		return f.setErr
	}
	f.modes = append(f.modes, mode)
	f.fan.Mode = mode
	return nil
}

func (f *fakeHwmonBackend) ReadThermalState() transport.ThermalStatePayload {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.thermal
}

func writeHwmonFixtureFile(t *testing.T, dir, name, content string) {
	t.Helper()
	if err := os.MkdirAll(dir, 0755); err != nil {
		t.Fatalf("mkdir %s: %v", dir, err)
	}
	if err := os.WriteFile(filepath.Join(dir, name), []byte(content), 0644); err != nil {
		t.Fatalf("write %s/%s: %v", dir, name, err)
	}
}

func TestSysfsHwmonBackend_HPOMENDiscoveryAndToggle(t *testing.T) {
	root := t.TempDir()

	// Mimic HP OMEN 15-en0xxx sysfs layout.
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon1"), "name", "acpitz\n")
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon1"), "temp1_input", "48000\n")

	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon5"), "name", "k10temp\n")
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon5"), "temp1_label", "Tctl\n")
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon5"), "temp1_input", "62375\n")

	hpDir := filepath.Join(root, "hwmon6")
	writeHwmonFixtureFile(t, hpDir, "name", "hp\n")
	writeHwmonFixtureFile(t, hpDir, "fan1_input", "3120\n")
	writeHwmonFixtureFile(t, hpDir, "fan2_input", "2940\n")
	writeHwmonFixtureFile(t, hpDir, "pwm1_enable", "2\n")

	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon7"), "name", "amdgpu\n")
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon7"), "temp1_label", "edge\n")
	writeHwmonFixtureFile(t, filepath.Join(root, "hwmon7"), "temp1_input", "55000\n")

	backend := NewSysfsHwmonBackendWithRoot(root)
	backend.writeCheck = func(string) bool { return true }

	fan := backend.ReadFanState()
	if !fan.Supported || !fan.Controllable || fan.SetupRequired {
		t.Fatalf("unexpected fan flags: %+v", fan)
	}
	if fan.Mode != FanModeAuto || fan.Driver != "hp" {
		t.Fatalf("unexpected fan mode/driver: %+v", fan)
	}
	if len(fan.Fans) != 2 || fan.Fans[0].RPM != 3120 || fan.Fans[1].RPM != 2940 {
		t.Fatalf("unexpected fan RPM readings: %+v", fan.Fans)
	}

	if err := backend.SetFanMode(FanModeMax); err != nil {
		t.Fatalf("SetFanMode(max) failed: %v", err)
	}
	if raw := readTrimmedFile(filepath.Join(hpDir, "pwm1_enable")); raw != "0" {
		t.Fatalf("expected pwm1_enable=0 after max, got %q", raw)
	}
	if mode := backend.ReadFanState().Mode; mode != FanModeMax {
		t.Fatalf("expected fan mode max, got %q", mode)
	}

	if err := backend.SetFanMode(FanModeAuto); err != nil {
		t.Fatalf("SetFanMode(auto) failed: %v", err)
	}
	if raw := readTrimmedFile(filepath.Join(hpDir, "pwm1_enable")); raw != "2" {
		t.Fatalf("expected pwm1_enable=2 after auto, got %q", raw)
	}

	thermal := backend.ReadThermalState()
	if !thermal.Available || len(thermal.Sensors) != 2 {
		t.Fatalf("unexpected thermal state: %+v", thermal)
	}
	if thermal.Sensors[0].ID != "cpu" || thermal.Sensors[0].TempC != 62.4 || thermal.Sensors[0].Source != "k10temp" {
		t.Fatalf("unexpected CPU sensor: %+v", thermal.Sensors[0])
	}
	if thermal.Sensors[1].ID != "gpu" || thermal.Sensors[1].TempC != 55.0 || thermal.Sensors[1].Source != "amdgpu" {
		t.Fatalf("unexpected GPU sensor: %+v", thermal.Sensors[1])
	}
}

func TestSysfsHwmonBackend_ReadOnlySetsSetupRequired(t *testing.T) {
	root := t.TempDir()
	hpDir := filepath.Join(root, "hwmon6")
	writeHwmonFixtureFile(t, hpDir, "name", "hp\n")
	writeHwmonFixtureFile(t, hpDir, "fan1_input", "2500\n")
	writeHwmonFixtureFile(t, hpDir, "pwm1_enable", "2\n")

	backend := NewSysfsHwmonBackendWithRoot(root)
	backend.writeCheck = func(string) bool { return false }

	fan := backend.ReadFanState()
	if !fan.Supported || fan.Controllable || !fan.SetupRequired {
		t.Fatalf("expected supported=true controllable=false setup_required=true, got %+v", fan)
	}
	if err := backend.SetFanMode(FanModeMax); err == nil {
		t.Fatalf("expected permission error when pwm1_enable is not writable")
	}
}

func TestPowerController_ProfileFanAndActions(t *testing.T) {
	actionCh := make(chan string, 1)
	powerBackend := &fakePowerBackend{
		profile: PowerProfileSnapshot{
			Available:         true,
			ActiveProfile:     PowerProfileBalanced,
			AvailableProfiles: []string{PowerProfilePerformance, PowerProfileSaver, PowerProfileBalanced},
		},
		actions: transport.PowerActionsPayload{
			CanSuspend:  true,
			CanRestart:  true,
			CanShutdown: false,
		},
		actionCh: actionCh,
	}
	hwmonBackend := &fakeHwmonBackend{
		fan: transport.FanStatePayload{
			Supported:    true,
			Controllable: true,
			Mode:         FanModeAuto,
			Driver:       "hp",
			Fans: []transport.FanReadingPayload{
				{ID: "fan1", Label: "Fan 1", RPM: 2400},
			},
		},
		thermal: transport.ThermalStatePayload{
			Available: true,
			Sensors: []transport.ThermalSensorPayload{
				{ID: "cpu", Label: "CPU", TempC: 49.5, Source: "k10temp"},
			},
		},
	}

	var published []transport.PowerStatePayload
	ctrl := NewPowerController(powerBackend, hwmonBackend, func(s transport.PowerStatePayload) {
		published = append(published, s)
	})
	ctrl.actionDelay = 5 * time.Millisecond

	ctx := context.Background()
	state := ctrl.GetState(ctx)
	if !state.Available || !state.ProfileAvailable || state.ActiveProfile != PowerProfileBalanced {
		t.Fatalf("unexpected initial state: %+v", state)
	}
	if len(state.AvailableProfiles) != 3 ||
		state.AvailableProfiles[0] != PowerProfileSaver ||
		state.AvailableProfiles[1] != PowerProfileBalanced ||
		state.AvailableProfiles[2] != PowerProfilePerformance {
		t.Fatalf("expected canonical profile order, got %+v", state.AvailableProfiles)
	}

	// Set profile via allowlisted macro action.
	out, err := executeMacroWithServices(
		"power_set_profile",
		"m-1",
		json.RawMessage(`{"profile":"performance"}`),
		macroControllers{power: ctrl},
	)
	if err != nil {
		t.Fatalf("power_set_profile failed: %v", err)
	}
	var updated transport.PowerStatePayload
	if err := json.Unmarshal([]byte(out), &updated); err != nil {
		t.Fatalf("unmarshal power_set_profile output: %v", err)
	}
	if updated.ActiveProfile != PowerProfilePerformance {
		t.Fatalf("expected performance profile, got %q", updated.ActiveProfile)
	}

	// Toggle fan mode via allowlisted macro action.
	out, err = executeMacroWithServices(
		"fan_set_mode",
		"m-2",
		json.RawMessage(`{"mode":"max"}`),
		macroControllers{power: ctrl},
	)
	if err != nil {
		t.Fatalf("fan_set_mode failed: %v", err)
	}
	if err := json.Unmarshal([]byte(out), &updated); err != nil {
		t.Fatalf("unmarshal fan_set_mode output: %v", err)
	}
	if updated.Fan.Mode != FanModeMax {
		t.Fatalf("expected fan mode max, got %q", updated.Fan.Mode)
	}

	// Shutdown disallowed by capability check.
	if _, err := executeMacroWithServices("power_shutdown", "m-3", nil, macroControllers{power: ctrl}); err == nil {
		t.Fatalf("expected shutdown error when CanShutdown=false")
	}

	// Suspend allowed and dispatches asynchronously after flush delay.
	msg, err := executeMacroWithServices("power_suspend", "m-4", nil, macroControllers{power: ctrl})
	if err != nil {
		t.Fatalf("power_suspend failed: %v", err)
	}
	if msg == "" {
		t.Fatalf("expected confirmation output from power_suspend")
	}
	select {
	case act := <-actionCh:
		if act != PowerActionSuspend {
			t.Fatalf("expected suspend action, got %q", act)
		}
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for async suspend dispatch")
	}

	// Cooldown prevents accidental immediate duplicate power action.
	if _, err := executeMacroWithServices("power_restart", "m-5", nil, macroControllers{power: ctrl}); err == nil {
		t.Fatalf("expected cooldown rejection on rapid duplicate power action")
	}

	if len(published) < 3 {
		t.Fatalf("expected at least 3 power_state broadcasts, got %d", len(published))
	}
}

func TestPowerHwmonNaNRejectionAndPWMNumericSort(t *testing.T) {
	hwmonRoot := t.TempDir()
	devDir := filepath.Join(hwmonRoot, "hwmon0")
	writeHwmonFixtureFile(t, devDir, "name", "k10temp\n")
	writeHwmonFixtureFile(t, devDir, "temp1_label", "Tctl\n")
	// Inject NaN temperature value on temp1_input and valid value on temp2_input.
	writeHwmonFixtureFile(t, devDir, "temp1_input", "NaN\n")
	writeHwmonFixtureFile(t, devDir, "temp2_input", "52000\n")
	writeHwmonFixtureFile(t, devDir, "pwm10_enable", "2\n")
	writeHwmonFixtureFile(t, devDir, "pwm2_enable", "2\n")

	backend := NewSysfsHwmonBackendWithRoot(hwmonRoot)
	thermal := backend.ReadThermalState()
	// Marshal must succeed (NaN temp1_input must be skipped) and temp2_input must be read.
	if _, err := json.Marshal(thermal); err != nil {
		t.Fatalf("expected thermal JSON marshal to succeed (no NaN), got %v", err)
	}
	if !thermal.Available || len(thermal.Sensors) != 1 || thermal.Sensors[0].TempC < 51 || thermal.Sensors[0].TempC > 53 {
		t.Fatalf("expected valid temp2_input=52C, got %+v", thermal)
	}
	pwmPath := findPWMEnablePath(devDir)
	if !strings.HasSuffix(pwmPath, "pwm2_enable") {
		t.Fatalf("expected numeric sort to select pwm2_enable over pwm10_enable, got %q", pwmPath)
	}
}

func TestPowerExecuteActionFailsClosedAndSyncPreservesOnCanceledCtx(t *testing.T) {
	pBackend := &fakePowerBackend{
		profile: PowerProfileSnapshot{
			Available:         true,
			ActiveProfile:     PowerProfileBalanced,
			AvailableProfiles: []string{PowerProfileSaver, PowerProfileBalanced, PowerProfilePerformance},
		},
		actions: transport.PowerActionsPayload{CanSuspend: true, CanRestart: true, CanShutdown: true},
	}
	ctrl := NewPowerController(pBackend, nil, nil)

	// Warm initial state.
	st := ctrl.GetState(context.Background())
	if !st.ProfileAvailable {
		t.Fatalf("expected initial state synced and available")
	}

	// Canceled ctx during sync must NOT wipe currentState.
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	afterCanceled := ctrl.Refresh(canceledCtx)
	if !afterCanceled.ProfileAvailable || afterCanceled.ActiveProfile != PowerProfileBalanced {
		t.Fatalf("expected canceled Refresh to preserve currentState, got %+v", afterCanceled)
	}

	// ExecutePowerAction must reject canceled ctx.
	if _, err := ctrl.ExecutePowerAction(canceledCtx, PowerActionSuspend); err == nil {
		t.Fatalf("expected ExecutePowerAction to fail on canceled context")
	}

	// ExecutePowerAction must fail closed when GetPowerActions errors.
	pBackend.mu.Lock()
	pBackend.actionsErr = errors.New("logind unreachable")
	pBackend.mu.Unlock()
	if _, err := ctrl.ExecutePowerAction(context.Background(), PowerActionSuspend); err == nil {
		t.Fatalf("expected ExecutePowerAction to fail closed when GetPowerActions fails")
	}
}

func TestPowerHwmonControllablePriorityAndZeroTempFallback(t *testing.T) {
	// Controllable tie-breaker (+10) beats read-only of same driver tier, while not allowing amdgpu (-20) to beat hp (+30).
	if fanDriverPriority("hp", true, true, true) <= fanDriverPriority("hp", true, true, false) {
		t.Fatalf("expected controllable device to outrank read-only device of same driver")
	}
	if fanDriverPriority("amdgpu", true, true, true) >= fanDriverPriority("hp", true, true, false) {
		t.Fatalf("expected read-only laptop EC (hp) to still outrank controllable amdgpu")
	}

	// Dead 0°C channel at temp1_input must not shadow active 58°C channel at temp2_input.
	hwmonRoot := t.TempDir()
	devDir := filepath.Join(hwmonRoot, "hwmon0")
	writeHwmonFixtureFile(t, devDir, "name", "k10temp\n")
	writeHwmonFixtureFile(t, devDir, "temp1_input", "0\n")
	writeHwmonFixtureFile(t, devDir, "temp2_input", "58000\n")

	backend := NewSysfsHwmonBackendWithRoot(hwmonRoot)
	thermal := backend.ReadThermalState()
	if !thermal.Available || len(thermal.Sensors) != 1 || thermal.Sensors[0].TempC != 58.0 {
		t.Fatalf("expected active 58.0C sensor to beat dead 0C channel, got %+v", thermal)
	}
}

func TestIsDBusServiceUnavailableErr(t *testing.T) {
	if !isDBusServiceUnavailableErr(errors.New("org.freedesktop.DBus.Error.ServiceUnknown: not found")) {
		t.Fatalf("expected ServiceUnknown to trigger fallback")
	}
	if isDBusServiceUnavailableErr(errors.New("org.freedesktop.DBus.Error.InvalidArgs: unsupported profile")) {
		t.Fatalf("expected InvalidArgs NOT to trigger fallback")
	}
}
