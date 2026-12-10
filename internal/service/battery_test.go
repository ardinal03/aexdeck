package service

import (
	"context"
	"encoding/json"
	"errors"
	"sync"
	"testing"
	"time"

	"ubuntu-control-panel/internal/transport"
)

type fakeBatteryBackend struct {
	mu               sync.Mutex
	upowerDevices    []UPowerDeviceSnapshot
	upowerErr        error
	bluezDevices     []BlueZDeviceSnapshot
	bluezErr         error
	bluezExp         bool
	refreshCalls     int
	expCheckCalls    int
	subscribeTrigger chan struct{}
}

func (f *fakeBatteryBackend) GetUPowerDevices(_ context.Context, refresh bool) ([]UPowerDeviceSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if refresh {
		f.refreshCalls++
	}
	if f.upowerErr != nil {
		return nil, f.upowerErr
	}
	out := make([]UPowerDeviceSnapshot, len(f.upowerDevices))
	copy(out, f.upowerDevices)
	return out, nil
}

func (f *fakeBatteryBackend) GetBlueZDevices(_ context.Context) ([]BlueZDeviceSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.bluezErr != nil {
		return nil, f.bluezErr
	}
	out := make([]BlueZDeviceSnapshot, len(f.bluezDevices))
	copy(out, f.bluezDevices)
	return out, nil
}

func (f *fakeBatteryBackend) IsBlueZExperimentalEnabled(_ context.Context) bool {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.expCheckCalls++
	return f.bluezExp
}

func (f *fakeBatteryBackend) Subscribe(ctx context.Context, onEvent func()) error {
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-f.subscribeTrigger:
			onEvent()
		}
	}
}

func TestBuildBatteryState_UPowerAndBlueZMergeAndOrdering(t *testing.T) {
	upower := []UPowerDeviceSnapshot{
		// Excluded: DisplayDevice
		{
			ObjectPath:  "/org/freedesktop/UPower/devices/DisplayDevice",
			Type:        upowerTypeBattery,
			PowerSupply: true,
			IsPresent:   true,
			Percentage:  100,
		},
		// Excluded: Line power AC adapter
		{
			ObjectPath:  "/org/freedesktop/UPower/devices/line_power_ACAD",
			NativePath:  "ACAD",
			Type:        upowerTypeLinePower,
			PowerSupply: true,
			IsPresent:   true,
		},
		// Excluded: Not present
		{
			ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT1",
			NativePath:  "BAT1",
			Type:        upowerTypeBattery,
			PowerSupply: true,
			IsPresent:   false,
			Percentage:  50,
		},
		// Included: Wireless HID mouse with coarse battery level
		{
			ObjectPath:   "/org/freedesktop/UPower/devices/mouse_hidpp_battery_0",
			NativePath:   "hidpp_battery_0",
			Model:        "MX Master 3S",
			Type:         upowerTypeMouse,
			PowerSupply:  false,
			IsPresent:    true,
			Percentage:   55,
			BatteryLevel: upowerLevelNormal,
			State:        upowerStateDischarging,
			WarningLevel: upowerWarnNone,
			UpdateTime:   1700000010,
		},
		// Included & merged with BlueZ: Galaxy Buds3 FE
		{
			ObjectPath:   "/org/freedesktop/UPower/devices/headset_dev_78_C1_1D_C0_83_4C",
			NativePath:   "/org/bluez/hci0/dev_78_C1_1D_C0_83_4C",
			Model:        "Generic Headset",
			Type:         upowerTypeHeadset,
			PowerSupply:  false,
			IsPresent:    true,
			Percentage:   79.6,
			BatteryLevel: upowerLevelNone,
			State:        upowerStateDischarging,
			WarningLevel: upowerWarnNone,
			UpdateTime:   1700000020,
		},
		// Excluded stale UPower mirror: disconnected in BlueZ
		{
			ObjectPath:   "/org/freedesktop/UPower/devices/headset_dev_9B_43_50_FF_E1_BD",
			NativePath:   "/org/bluez/hci0/dev_9B_43_50_FF_E1_BD",
			Model:        "KiiP-Y6",
			Type:         upowerTypeHeadset,
			PowerSupply:  false,
			IsPresent:    true,
			Percentage:   90,
			BatteryLevel: upowerLevelNone,
			State:        upowerStateDischarging,
		},
		// Included: Host laptop battery (should sort first despite "Laptop" > "Galaxy")
		{
			ObjectPath:   "/org/freedesktop/UPower/devices/battery_BAT0",
			NativePath:   "BAT0",
			Vendor:       "Hewlett-Packard",
			Model:        "Primary",
			Type:         upowerTypeBattery,
			PowerSupply:  true,
			IsPresent:    true,
			Percentage:   99.7,
			BatteryLevel: upowerLevelNone,
			State:        upowerStateFullyCharged,
			WarningLevel: upowerWarnNone,
			Capacity:     96.4,
			UpdateTime:   1700000001,
		},
	}

	bluez := []BlueZDeviceSnapshot{
		// Connected + Battery1 (matches UPower entry above -> deduplicated!)
		{
			ObjectPath:        "/org/bluez/hci0/dev_78_C1_1D_C0_83_4C",
			Address:           "78:C1:1D:C0:83:4C",
			Name:              "Galaxy Buds3 FE",
			Alias:             "My Buds3 FE",
			Icon:              "audio-headset",
			Connected:         true,
			HasBattery:        true,
			BatteryPercentage: 80,
		},
		// Disconnected (should suppress stale UPower mirror)
		{
			ObjectPath: "/org/bluez/hci0/dev_9B_43_50_FF_E1_BD",
			Address:    "9B:43:50:FF:E1:BD",
			Name:       "KiiP-Y6",
			Alias:      "KiiP-Y6",
			Icon:       "audio-headset",
			Connected:  false,
		},
		// Connected BlueZ-only battery device (not in UPower yet)
		{
			ObjectPath:        "/org/bluez/hci0/dev_AA_BB_CC_DD_EE_FF",
			Address:           "AA:BB:CC:DD:EE:FF",
			Name:              "Keychron K2",
			Alias:             "Keychron K2",
			Icon:              "input-keyboard",
			Connected:         true,
			HasBattery:        true,
			BatteryPercentage: 18,
		},
	}

	state := buildBatteryState(upower, nil, bluez, nil, true)

	if !state.Available {
		t.Fatalf("expected available=true")
	}
	if state.BlueZHint.Show {
		t.Fatalf("expected bluez_hint.show=false, got true")
	}
	if len(state.Devices) != 4 {
		t.Fatalf("expected 4 deduplicated devices, got %d: %+v", len(state.Devices), state.Devices)
	}

	// Order: Laptop first, then Keychron K2, MX Master 3S, My Buds3 FE
	if state.Devices[0].ID != "upower:BAT0" || state.Devices[0].Name != "Laptop" || !state.Devices[0].IsHostBattery {
		t.Errorf("unexpected slot 0: %+v", state.Devices[0])
	}
	if state.Devices[0].Percentage != 100 || state.Devices[0].CapacityPercent != 96 || state.Devices[0].State != "fully_charged" {
		t.Errorf("unexpected laptop metrics: %+v", state.Devices[0])
	}

	if state.Devices[1].ID != "bt:aa:bb:cc:dd:ee:ff" || state.Devices[1].Category != "keyboard" || state.Devices[1].Source != "bluez" || state.Devices[1].Percentage != 18 {
		t.Errorf("unexpected slot 1 (bluez-only keyboard): %+v", state.Devices[1])
	}

	if state.Devices[2].ID != "upower:hidpp_battery_0" || !state.Devices[2].IsCoarse || state.Devices[2].CoarseLevel != "normal" || state.Devices[2].ConnectionType != "wireless_hid" {
		t.Errorf("unexpected slot 2 (coarse HID mouse): %+v", state.Devices[2])
	}

	if state.Devices[3].ID != "bt:78:c1:1d:c0:83:4c" || state.Devices[3].Name != "My Buds3 FE" || state.Devices[3].Source != "upower+bluez" || state.Devices[3].Percentage != 80 {
		t.Errorf("unexpected slot 3 (merged buds): %+v", state.Devices[3])
	}
}

func TestBuildBatteryState_BlueZHintAndDegradation(t *testing.T) {
	// Connected BT device without battery + Experimental disabled -> hint shown
	bluez := []BlueZDeviceSnapshot{
		{
			ObjectPath: "/org/bluez/hci0/dev_78_C1_1D_C0_83_4C",
			Address:    "78:C1:1D:C0:83:4C",
			Alias:      "Galaxy Buds3 FE",
			Connected:  true,
			HasBattery: false,
		},
		{
			ObjectPath: "/org/bluez/hci0/dev_9B_43_50_FF_E1_BD",
			Address:    "9B:43:50:FF:E1:BD",
			Alias:      "KiiP-Y6",
			Connected:  false,
			HasBattery: false,
		},
	}

	stateOff := buildBatteryState(nil, nil, bluez, nil, false)
	if !stateOff.BlueZHint.Show {
		t.Fatalf("expected bluez_hint.show=true when experimental disabled and active BT lacks battery")
	}
	if len(stateOff.BlueZHint.MissingDevices) != 1 || stateOff.BlueZHint.MissingDevices[0] != "Galaxy Buds3 FE" {
		t.Fatalf("unexpected missing_devices: %+v", stateOff.BlueZHint.MissingDevices)
	}

	// Experimental enabled -> hint hidden even if device does not report battery
	stateOn := buildBatteryState(nil, nil, bluez, nil, true)
	if stateOn.BlueZHint.Show {
		t.Fatalf("expected bluez_hint.show=false when experimental enabled")
	}

	// Graceful degradation: BlueZ error, UPower OK -> available=true, hint=false
	upowerOnly := buildBatteryState([]UPowerDeviceSnapshot{
		{
			ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT0",
			NativePath:  "BAT0",
			Type:        upowerTypeBattery,
			PowerSupply: true,
			IsPresent:   true,
			Percentage:  85,
			State:       upowerStateDischarging,
		},
	}, nil, nil, errors.New("bluez unavailable"), false)
	if !upowerOnly.Available || len(upowerOnly.Devices) != 1 || upowerOnly.BlueZHint.Show {
		t.Fatalf("unexpected UPower-only degradation state: %+v", upowerOnly)
	}

	// Both UPower and BlueZ fail -> available=false
	bothFailed := buildBatteryState(nil, errors.New("upower down"), nil, errors.New("bluez down"), false)
	if bothFailed.Available {
		t.Fatalf("expected available=false when both backends fail")
	}
}

func TestBatteryController_NoiseSuppressionAndRefresh(t *testing.T) {
	backend := &fakeBatteryBackend{
		upowerDevices: []UPowerDeviceSnapshot{
			{
				ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT0",
				NativePath:  "BAT0",
				Type:        upowerTypeBattery,
				PowerSupply: true,
				IsPresent:   true,
				Percentage:  80,
				State:       upowerStateDischarging,
				TimeToEmpty: 3650, // 60 min
				UpdateTime:  1000,
			},
		},
		bluezExp:         false,
		subscribeTrigger: make(chan struct{}, 4),
	}

	var mu sync.Mutex
	broadcasts := make([]transport.BatteryStatePayload, 0)
	ctrl := NewBatteryController(backend, func(state transport.BatteryStatePayload) {
		mu.Lock()
		broadcasts = append(broadcasts, state)
		mu.Unlock()
	})

	ctx := context.Background()
	initial := ctrl.GetState(ctx)
	if len(initial.Devices) != 1 || initial.Devices[0].Percentage != 80 {
		t.Fatalf("unexpected initial state: %+v", initial)
	}

	// Tick only UpdateTime and sub-minute TimeToEmpty -> should NOT broadcast
	backend.mu.Lock()
	backend.upowerDevices[0].UpdateTime = 1060
	backend.upowerDevices[0].TimeToEmpty = 3620 // still 60 min
	backend.mu.Unlock()
	ctrl.sync(ctx, false, false)

	mu.Lock()
	countAfterNoise := len(broadcasts)
	mu.Unlock()
	if countAfterNoise != 1 {
		t.Fatalf("expected UpdateTime-only tick to be suppressed (1 broadcast total), got %d", countAfterNoise)
	}

	// Real percentage drop -> MUST broadcast
	backend.mu.Lock()
	backend.upowerDevices[0].Percentage = 79
	backend.mu.Unlock()
	ctrl.sync(ctx, false, false)

	mu.Lock()
	countAfterDrop := len(broadcasts)
	mu.Unlock()
	if countAfterDrop != 2 {
		t.Fatalf("expected real percentage change to broadcast (2 total), got %d", countAfterDrop)
	}

	// Explicit Refresh re-checks BlueZ experimental flag and forces broadcast
	backend.mu.Lock()
	backend.bluezExp = true
	backend.mu.Unlock()

	refreshed := ctrl.Refresh(ctx)
	if !refreshed.BlueZHint.ExperimentalEnabled {
		t.Fatalf("expected Refresh to re-read BlueZ experimental state")
	}
	if backend.refreshCalls != 1 {
		t.Fatalf("expected 1 backend refresh call, got %d", backend.refreshCalls)
	}
	if backend.expCheckCalls < 2 {
		t.Fatalf("expected experimental flag to be re-checked on Refresh, got %d checks", backend.expCheckCalls)
	}
}

func TestBatteryController_WatcherDebouncesBurstEvents(t *testing.T) {
	backend := &fakeBatteryBackend{
		upowerDevices: []UPowerDeviceSnapshot{
			{
				ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT0",
				NativePath:  "BAT0",
				Type:        upowerTypeBattery,
				PowerSupply: true,
				IsPresent:   true,
				Percentage:  90,
				State:       upowerStateDischarging,
			},
		},
		subscribeTrigger: make(chan struct{}, 16),
	}

	broadcastCh := make(chan transport.BatteryStatePayload, 8)
	ctrl := NewBatteryController(backend, func(state transport.BatteryStatePayload) {
		broadcastCh <- state
	})

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ctrl.StartWatcher(ctx)

	// Wait for initial broadcast (90%)
	select {
	case st := <-broadcastCh:
		if len(st.Devices) != 1 || st.Devices[0].Percentage != 90 {
			t.Fatalf("unexpected initial watcher state: %+v", st)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timed out waiting for initial battery broadcast")
	}

	// Update percentage and burst 5 D-Bus signals quickly -> debounced into 1 broadcast
	backend.mu.Lock()
	backend.upowerDevices[0].Percentage = 88
	backend.mu.Unlock()
	for i := 0; i < 5; i++ {
		backend.subscribeTrigger <- struct{}{}
	}

	select {
	case st := <-broadcastCh:
		if len(st.Devices) != 1 || st.Devices[0].Percentage != 88 {
			t.Fatalf("unexpected debounced state: %+v", st)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timed out waiting for debounced battery broadcast")
	}

	select {
	case extra := <-broadcastCh:
		t.Fatalf("expected burst signals to coalesce into 1 broadcast, got extra: %+v", extra)
	case <-time.After(350 * time.Millisecond):
	}
}

func TestExecuteMacro_BatteryActions(t *testing.T) {
	backend := &fakeBatteryBackend{
		upowerDevices: []UPowerDeviceSnapshot{
			{
				ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT0",
				NativePath:  "BAT0",
				Type:        upowerTypeBattery,
				PowerSupply: true,
				IsPresent:   true,
				Percentage:  75,
				State:       upowerStateCharging,
			},
		},
		subscribeTrigger: make(chan struct{}, 1),
	}
	ctrl := NewBatteryController(backend, nil)

	out, err := executeMacroWithServices("battery_get", "b1", nil, macroControllers{battery: ctrl})
	if err != nil {
		t.Fatalf("battery_get failed: %v", err)
	}
	var payload transport.BatteryStatePayload
	if err := json.Unmarshal([]byte(out), &payload); err != nil {
		t.Fatalf("invalid battery_get JSON: %v", err)
	}
	if !payload.Available || len(payload.Devices) != 1 || payload.Devices[0].Percentage != 75 {
		t.Fatalf("unexpected battery_get payload: %+v", payload)
	}

	out, err = executeMacroWithServices("battery_refresh", "b2", nil, macroControllers{battery: ctrl})
	if err != nil {
		t.Fatalf("battery_refresh failed: %v", err)
	}
	if backend.refreshCalls != 1 {
		t.Fatalf("expected battery_refresh to invoke backend refresh, got %d", backend.refreshCalls)
	}
	if err := json.Unmarshal([]byte(out), &payload); err != nil {
		t.Fatalf("invalid battery_refresh JSON: %v", err)
	}

	if _, err := executeMacroWithServices("battery_get", "b3", nil, macroControllers{}); err == nil {
		t.Fatalf("expected error when battery controller is nil")
	}
}

func TestParseBlueZMainConfExperimental(t *testing.T) {
	cases := []struct {
		name string
		conf string
		want bool
	}{
		{
			name: "default commented out",
			conf: "[General]\n#Experimental = false\n#Experimental = true\n",
			want: false,
		},
		{
			name: "enabled in General",
			conf: "[General]\nExperimental = true\n",
			want: true,
		},
		{
			name: "enabled with inline comment and mixed case",
			conf: "[general]\n  experimental=TRUE # enable battery1\n",
			want: true,
		},
		{
			name: "explicitly disabled in General",
			conf: "[General]\nExperimental = false\n",
			want: false,
		},
		{
			name: "enabled in wrong section ignored",
			conf: "[General]\n#Experimental = false\n[LE]\nExperimental = true\n",
			want: false,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := parseBlueZMainConfExperimental(tc.conf); got != tc.want {
				t.Errorf("parseBlueZMainConfExperimental() = %v, want %v", got, tc.want)
			}
		})
	}
}

func TestCmdlineHasBluetoothdExperimental(t *testing.T) {
	if cmdlineHasBluetoothdExperimental([]string{"/usr/libexec/bluetooth/bluetoothd"}) {
		t.Error("expected false without -E/--experimental")
	}
	if !cmdlineHasBluetoothdExperimental([]string{"/usr/libexec/bluetooth/bluetoothd", "-E"}) {
		t.Error("expected true with -E")
	}
	if !cmdlineHasBluetoothdExperimental([]string{"/usr/libexec/bluetooth/bluetoothd", "--experimental"}) {
		t.Error("expected true with --experimental")
	}
	if !cmdlineHasBluetoothdExperimental([]string{"bluetoothd", "-dE"}) {
		t.Error("expected true with combined short flag -dE")
	}
	if cmdlineHasBluetoothdExperimental([]string{"/usr/bin/otherdaemon", "-E"}) {
		t.Error("expected false for non-bluetoothd process")
	}
}

func TestBatterySyncCanceledCtxDoesNotPoisonState(t *testing.T) {
	backend := &fakeBatteryBackend{
		upowerDevices: []UPowerDeviceSnapshot{
			{
				ObjectPath:  "/org/freedesktop/UPower/devices/battery_BAT0",
				NativePath:  "BAT0",
				Type:        upowerTypeBattery,
				PowerSupply: true,
				IsPresent:   true,
				Percentage:  82,
				State:       upowerStateDischarging,
			},
		},
		subscribeTrigger: make(chan struct{}, 1),
	}
	var broadcasts int
	ctrl := NewBatteryController(backend, func(transport.BatteryStatePayload) {
		broadcasts++
	})

	st := ctrl.GetState(context.Background())
	if !st.Available || len(st.Devices) != 1 || st.Devices[0].Percentage != 82 {
		t.Fatalf("expected initial battery state 82%%, got %+v", st)
	}
	prevBroadcasts := broadcasts

	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	afterCanceled := ctrl.Refresh(canceledCtx)
	if !afterCanceled.Available || len(afterCanceled.Devices) != 1 || afterCanceled.Devices[0].Percentage != 82 {
		t.Fatalf("expected canceled Refresh to preserve currentState, got %+v", afterCanceled)
	}
	if broadcasts != prevBroadcasts {
		t.Fatalf("expected canceled Refresh not to broadcast, got %d -> %d", prevBroadcasts, broadcasts)
	}
}
