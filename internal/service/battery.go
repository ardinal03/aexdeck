package service

import (
	"context"
	"log"
	"math"
	"path"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"ubuntu-control-panel/internal/transport"
)

const (
	batteryCmdTimeout      = 4 * time.Second
	batteryRefreshTimeout  = 8 * time.Second
	batteryEventDebounce   = 250 * time.Millisecond
	batteryWatcherMinRetry = 2 * time.Second
	batteryWatcherMaxRetry = 15 * time.Second
)

// UPower UpDeviceKind enum values (org.freedesktop.UPower.Device.Type).
const (
	upowerTypeUnknown          uint32 = 0
	upowerTypeLinePower        uint32 = 1
	upowerTypeBattery          uint32 = 2
	upowerTypeUPS              uint32 = 3
	upowerTypeMonitor          uint32 = 4
	upowerTypeMouse            uint32 = 5
	upowerTypeKeyboard         uint32 = 6
	upowerTypePDA              uint32 = 7
	upowerTypePhone            uint32 = 8
	upowerTypeMediaPlayer      uint32 = 9
	upowerTypeTablet           uint32 = 10
	upowerTypeComputer         uint32 = 11
	upowerTypeGamingInput      uint32 = 12
	upowerTypePen              uint32 = 13
	upowerTypeTouchpad         uint32 = 14
	upowerTypeModem            uint32 = 15
	upowerTypeNetwork          uint32 = 16
	upowerTypeHeadset          uint32 = 17
	upowerTypeSpeakers         uint32 = 18
	upowerTypeHeadphones       uint32 = 19
	upowerTypeVideo            uint32 = 20
	upowerTypeOtherAudio       uint32 = 21
	upowerTypeRemoteControl    uint32 = 22
	upowerTypePrinter          uint32 = 23
	upowerTypeScanner          uint32 = 24
	upowerTypeCamera           uint32 = 25
	upowerTypeWearable         uint32 = 26
	upowerTypeToy              uint32 = 27
	upowerTypeBluetoothGeneric uint32 = 28
)

// UPower UpDeviceState enum values.
const (
	upowerStateUnknown          uint32 = 0
	upowerStateCharging         uint32 = 1
	upowerStateDischarging      uint32 = 2
	upowerStateEmpty            uint32 = 3
	upowerStateFullyCharged     uint32 = 4
	upowerStatePendingCharge    uint32 = 5
	upowerStatePendingDischarge uint32 = 6
)

// UPower UpDeviceWarningLevel enum values.
const (
	upowerWarnUnknown     uint32 = 0
	upowerWarnNone        uint32 = 1
	upowerWarnDischarging uint32 = 2
	upowerWarnLow         uint32 = 3
	upowerWarnCritical    uint32 = 4
	upowerWarnAction      uint32 = 5
)

// UPower UpDeviceLevel enum values (coarse battery reporting).
const (
	upowerLevelUnknown  uint32 = 0
	upowerLevelNone     uint32 = 1
	upowerLevelLow      uint32 = 3
	upowerLevelCritical uint32 = 4
	upowerLevelNormal   uint32 = 6
	upowerLevelHigh     uint32 = 7
	upowerLevelFull     uint32 = 8
)

var (
	macColonRegex      = regexp.MustCompile(`(?i)\b([0-9a-f]{2}(?::[0-9a-f]{2}){5})\b`)
	macUnderscoreRegex = regexp.MustCompile(`(?i)dev_([0-9a-f]{2}(?:_[0-9a-f]{2}){5})`)
	idSanitizeRegex    = regexp.MustCompile(`[^a-zA-Z0-9._:-]+`)
)

// UPowerDeviceSnapshot represents a normalized snapshot of an org.freedesktop.UPower.Device.
type UPowerDeviceSnapshot struct {
	ObjectPath   string
	NativePath   string
	Vendor       string
	Model        string
	Serial       string
	Type         uint32
	PowerSupply  bool
	IsPresent    bool
	Percentage   float64
	BatteryLevel uint32
	State        uint32
	WarningLevel uint32
	TimeToEmpty  int64
	TimeToFull   int64
	Capacity     float64
	UpdateTime   uint64
	IconName     string
}

// BlueZDeviceSnapshot represents an org.bluez.Device1 (and optional org.bluez.Battery1) entry.
type BlueZDeviceSnapshot struct {
	ObjectPath        string
	Address           string
	Name              string
	Alias             string
	Icon              string
	Connected         bool
	UUIDs             []string
	HasBattery        bool
	BatteryPercentage int
	BatterySource     string
}

// BatteryBackend abstracts UPower & BlueZ System D-Bus access for BatteryController.
type BatteryBackend interface {
	GetUPowerDevices(ctx context.Context, refresh bool) ([]UPowerDeviceSnapshot, error)
	GetBlueZDevices(ctx context.Context) ([]BlueZDeviceSnapshot, error)
	IsBlueZExperimentalEnabled(ctx context.Context) bool
	Subscribe(ctx context.Context, onEvent func()) error
}

// BatteryController manages host & peripheral battery snapshots, deduplication,
// BlueZ Experimental hint detection, and real-time battery_state broadcasts.
type BatteryController struct {
	cbMu                    sync.Mutex
	mu                      sync.Mutex
	backend                 BatteryBackend
	galaxyBuds              GalaxyBudsBatteryProvider
	onChange                func(transport.BatteryStatePayload)
	synced                  bool
	syncSeq                 uint64
	appliedSeq              uint64
	currentState            transport.BatteryStatePayload
	lastPublished           *transport.BatteryStatePayload
	bluezExperimentalCached bool
	bluezExperimentalKnown  bool
}

func NewBatteryController(backend BatteryBackend, onChange func(transport.BatteryStatePayload)) *BatteryController {
	return &BatteryController{
		backend:  backend,
		onChange: onChange,
		currentState: transport.BatteryStatePayload{
			Available: false,
			Devices:   []transport.BatteryDevicePayload{},
			BlueZHint: transport.BlueZBatteryHintPayload{
				MissingDevices: []string{},
			},
		},
	}
}

// SetGalaxyBudsProvider attaches an optional Samsung Galaxy Buds RFCOMM battery provider.
func (c *BatteryController) SetGalaxyBudsProvider(provider GalaxyBudsBatteryProvider) {
	c.mu.Lock()
	c.galaxyBuds = provider
	c.mu.Unlock()
}

// GetState returns the cached battery state if already synced, or fetches a fresh snapshot.
func (c *BatteryController) GetState(ctx context.Context) transport.BatteryStatePayload {
	c.mu.Lock()
	if c.synced {
		state := cloneBatteryState(c.currentState)
		c.mu.Unlock()
		return state
	}
	c.mu.Unlock()

	return c.sync(ctx, false, false)
}

// Refresh re-checks BlueZ experimental configuration, performs best-effort UPower refresh,
// updates cached state, and broadcasts the fresh battery_state to connected clients.
func (c *BatteryController) Refresh(ctx context.Context) transport.BatteryStatePayload {
	return c.sync(ctx, true, true)
}

// StartWatcher performs an initial sync and listens for UPower & BlueZ System D-Bus signals.
func (c *BatteryController) StartWatcher(ctx context.Context) {
	go func() {
		triggerCh := make(chan struct{}, 1)
		trigger := func() {
			select {
			case triggerCh <- struct{}{}:
			default:
			}
		}

		c.mu.Lock()
		budsProvider := c.galaxyBuds
		c.mu.Unlock()
		if budsProvider != nil {
			budsProvider.SetOnUpdate(trigger)
			budsProvider.Start(ctx)
		}

		initCtx, cancel := context.WithTimeout(ctx, batteryCmdTimeout)
		c.sync(initCtx, false, false)
		cancel()

		if c.backend == nil {
			return
		}

		// Debounced event worker.
		go func() {
			var timer *time.Timer
			var timerCh <-chan time.Time
			for {
				select {
				case <-ctx.Done():
					if timer != nil {
						timer.Stop()
					}
					return
				case <-triggerCh:
					if timer == nil {
						timer = time.NewTimer(batteryEventDebounce)
						timerCh = timer.C
					} else {
						if !timer.Stop() {
							select {
							case <-timer.C:
							default:
							}
						}
						timer.Reset(batteryEventDebounce)
					}
				case <-timerCh:
					timerCh = nil
					timer = nil
					syncCtx, cancelSync := context.WithTimeout(ctx, batteryCmdTimeout)
					c.sync(syncCtx, false, false)
					cancelSync()
				}
			}
		}()

		backoff := batteryWatcherMinRetry
		for {
			if ctx.Err() != nil {
				return
			}
			startedAt := time.Now()
			err := c.backend.Subscribe(ctx, trigger)
			if ctx.Err() != nil {
				return
			}
			if time.Since(startedAt) > 30*time.Second {
				backoff = batteryWatcherMinRetry
			}
			if err != nil {
				log.Printf("Battery watcher disconnected (retrying in %s): %v", backoff, err)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(backoff):
			}
			if backoff < batteryWatcherMaxRetry {
				backoff *= 2
				if backoff > batteryWatcherMaxRetry {
					backoff = batteryWatcherMaxRetry
				}
			}
			// Re-sync after reconnect to avoid missed events.
			syncCtx, cancelSync := context.WithTimeout(ctx, batteryCmdTimeout)
			c.sync(syncCtx, false, false)
			cancelSync()
		}
	}()
}

func (c *BatteryController) sync(ctx context.Context, forceRefresh bool, forceBroadcast bool) transport.BatteryStatePayload {
	if c.backend == nil {
		return transport.BatteryStatePayload{
			Available: false,
			Devices:   []transport.BatteryDevicePayload{},
			BlueZHint: transport.BlueZBatteryHintPayload{MissingDevices: []string{}},
		}
	}
	if ctx.Err() != nil {
		c.mu.Lock()
		current := cloneBatteryState(c.currentState)
		c.mu.Unlock()
		return current
	}

	c.mu.Lock()
	c.syncSeq++
	gen := c.syncSeq
	needBlueZCheck := forceRefresh || !c.bluezExperimentalKnown
	bluezExp := c.bluezExperimentalCached
	c.mu.Unlock()

	if needBlueZCheck {
		bluezExp = c.backend.IsBlueZExperimentalEnabled(ctx)
		c.mu.Lock()
		c.bluezExperimentalCached = bluezExp
		c.bluezExperimentalKnown = true
		c.mu.Unlock()
	}

	upowerDevices, upowerErr := c.backend.GetUPowerDevices(ctx, forceRefresh)
	bluezDevices, bluezErr := c.backend.GetBlueZDevices(ctx)
	if ctx.Err() != nil {
		c.mu.Lock()
		current := cloneBatteryState(c.currentState)
		c.mu.Unlock()
		return current
	}

	c.mu.Lock()
	budsProvider := c.galaxyBuds
	c.mu.Unlock()

	var budsSnapshots map[string]GalaxyBudsBatterySnapshot
	if budsProvider != nil {
		if bluezErr == nil {
			if forceRefresh {
				budsProvider.Refresh(ctx, bluezDevices)
			} else {
				budsProvider.Reconcile(bluezDevices)
			}
		}
		budsSnapshots = budsProvider.GetSnapshots()
	}

	state := buildBatteryStateWithBuds(upowerDevices, upowerErr, bluezDevices, bluezErr, bluezExp, budsSnapshots)

	var publish bool
	var onChange func(transport.BatteryStatePayload)

	c.cbMu.Lock()
	defer c.cbMu.Unlock()

	c.mu.Lock()
	if gen < c.appliedSeq {
		current := cloneBatteryState(c.currentState)
		c.mu.Unlock()
		return current
	}
	c.appliedSeq = gen
	c.currentState = cloneBatteryState(state)
	c.synced = true
	if c.onChange != nil {
		if forceBroadcast || c.lastPublished == nil || !batteryStatesEquivalent(*c.lastPublished, state) {
			publishedCopy := cloneBatteryState(state)
			c.lastPublished = &publishedCopy
			publish = true
			onChange = c.onChange
		}
	}
	c.mu.Unlock()

	if publish && onChange != nil {
		onChange(cloneBatteryState(state))
	}

	return state
}

func buildBatteryState(
	upowerDevices []UPowerDeviceSnapshot,
	upowerErr error,
	bluezDevices []BlueZDeviceSnapshot,
	bluezErr error,
	bluezExperimentalEnabled bool,
) transport.BatteryStatePayload {
	return buildBatteryStateWithBuds(upowerDevices, upowerErr, bluezDevices, bluezErr, bluezExperimentalEnabled, nil)
}

func buildBatteryStateWithBuds(
	upowerDevices []UPowerDeviceSnapshot,
	upowerErr error,
	bluezDevices []BlueZDeviceSnapshot,
	bluezErr error,
	bluezExperimentalEnabled bool,
	budsSnapshots map[string]GalaxyBudsBatterySnapshot,
) transport.BatteryStatePayload {
	if upowerErr != nil && bluezErr != nil {
		return transport.BatteryStatePayload{
			Available: false,
			Devices:   []transport.BatteryDevicePayload{},
			BlueZHint: transport.BlueZBatteryHintPayload{
				Show:                false,
				ExperimentalEnabled: bluezExperimentalEnabled,
				MissingDevices:      []string{},
			},
		}
	}

	btByMAC := make(map[string]BlueZDeviceSnapshot)
	if bluezErr == nil {
		for _, dev := range bluezDevices {
			mac := normalizeBluetoothMAC(dev.Address)
			if mac == "" {
				mac = extractBluetoothMAC(dev.ObjectPath)
			}
			if mac != "" {
				btByMAC[mac] = dev
			}
		}
	}

	devices := make([]transport.BatteryDevicePayload, 0, len(upowerDevices)+len(bluezDevices))
	seenMACs := make(map[string]bool)
	seenIDs := make(map[string]bool)

	if upowerErr == nil {
		for _, dev := range upowerDevices {
			if strings.HasSuffix(dev.ObjectPath, "/DisplayDevice") {
				continue
			}
			if dev.Type == upowerTypeLinePower || !dev.IsPresent {
				continue
			}

			mac := extractUPowerBluetoothMAC(dev)
			if mac != "" {
				// Filter stale UPower mirrors when BlueZ explicitly reports the device is disconnected.
				bt, hasBT := btByMAC[mac]
				if hasBT && !bt.Connected {
					continue
				}
				id := "bt:" + mac
				if seenIDs[id] {
					continue
				}
				seenIDs[id] = true
				seenMACs[mac] = true

				isCoarse, coarseLevel := mapUPowerBatteryLevel(dev.BatteryLevel)
				pct := clampBatteryPercentFloat(dev.Percentage)
				if pct == 0 && hasBT && bt.HasBattery && bt.BatteryPercentage > 0 {
					pct = clampBatteryPercent(bt.BatteryPercentage)
					isCoarse = false
					coarseLevel = ""
				}

				name := deriveMergedBluetoothName(dev, bt, hasBT, mac)
				category := deriveMergedBluetoothCategory(dev.Type, bt.Icon, hasBT)
				source := "upower"
				if hasBT {
					source = "upower+bluez"
				}

				devPayload := transport.BatteryDevicePayload{
					ID:              id,
					Name:            name,
					Category:        category,
					ConnectionType:  "bluetooth",
					IsHostBattery:   false,
					Percentage:      pct,
					IsCoarse:        isCoarse,
					CoarseLevel:     coarseLevel,
					State:           mapUPowerState(dev.State),
					WarningLevel:    mapUPowerWarningLevel(dev.WarningLevel),
					TimeToEmptySec:  nonNegativeInt64(dev.TimeToEmpty),
					TimeToFullSec:   nonNegativeInt64(dev.TimeToFull),
					CapacityPercent: clampCapacityPercent(dev.Capacity),
					UpdatedAt:       int64(dev.UpdateTime),
					Source:          source,
				}
				if budsSnap, hasBuds := budsSnapshots[mac]; hasBuds {
					applyGalaxyBudsOverlay(&devPayload, budsSnap)
				}
				devices = append(devices, devPayload)
				continue
			}

			// Non-Bluetooth UPower device (internal laptop battery, HID++ wireless, USB, UPS, etc.)
			isHostBattery := dev.PowerSupply && (dev.Type == upowerTypeBattery || dev.Type == upowerTypeUnknown)
			category := mapUPowerCategory(dev.Type, isHostBattery)
			connType := deriveUPowerConnectionType(dev, isHostBattery)
			idKey := strings.TrimSpace(dev.NativePath)
			if idKey == "" {
				idKey = path.Base(dev.ObjectPath)
			}
			id := "upower:" + sanitizeBatteryID(idKey)
			if seenIDs[id] {
				continue
			}
			seenIDs[id] = true

			isCoarse, coarseLevel := mapUPowerBatteryLevel(dev.BatteryLevel)
			devices = append(devices, transport.BatteryDevicePayload{
				ID:              id,
				Name:            deriveUPowerName(dev, isHostBattery, category),
				Category:        category,
				ConnectionType:  connType,
				IsHostBattery:   isHostBattery,
				Percentage:      clampBatteryPercentFloat(dev.Percentage),
				IsCoarse:        isCoarse,
				CoarseLevel:     coarseLevel,
				State:           mapUPowerState(dev.State),
				WarningLevel:    mapUPowerWarningLevel(dev.WarningLevel),
				TimeToEmptySec:  nonNegativeInt64(dev.TimeToEmpty),
				TimeToFullSec:   nonNegativeInt64(dev.TimeToFull),
				CapacityPercent: clampCapacityPercent(dev.Capacity),
				UpdatedAt:       int64(dev.UpdateTime),
				Source:          "upower",
			})
		}
	}

	missingDevices := make([]string, 0)
	if bluezErr == nil {
		for _, bt := range bluezDevices {
			if !bt.Connected {
				continue
			}
			mac := normalizeBluetoothMAC(bt.Address)
			if mac == "" {
				mac = extractBluetoothMAC(bt.ObjectPath)
			}
			if mac == "" || seenMACs[mac] {
				continue
			}

			displayName := firstNonEmpty(bt.Alias, bt.Name, strings.ToUpper(mac))
			budsSnap, hasBuds := budsSnapshots[mac]
			if bt.HasBattery || hasBuds {
				id := "bt:" + mac
				if seenIDs[id] {
					continue
				}
				seenIDs[id] = true
				seenMACs[mac] = true
				devPayload := transport.BatteryDevicePayload{
					ID:              id,
					Name:            displayName,
					Category:        mapBlueZIconCategory(bt.Icon),
					ConnectionType:  "bluetooth",
					IsHostBattery:   false,
					Percentage:      clampBatteryPercent(bt.BatteryPercentage),
					IsCoarse:        false,
					CoarseLevel:     "",
					State:           "unknown",
					WarningLevel:    "none",
					TimeToEmptySec:  0,
					TimeToFullSec:   0,
					CapacityPercent: 0,
					UpdatedAt:       0,
					Source:          "",
				}
				if bt.HasBattery {
					devPayload.Source = "bluez"
				}
				if hasBuds {
					applyGalaxyBudsOverlay(&devPayload, budsSnap)
				}
				devices = append(devices, devPayload)
			} else {
				missingDevices = append(missingDevices, displayName)
			}
		}
	}

	// Stable ordering: Host laptop battery pinned first, then peripherals sorted alphabetically.
	sort.Slice(devices, func(i, j int) bool {
		if devices[i].IsHostBattery != devices[j].IsHostBattery {
			return devices[i].IsHostBattery
		}
		ni := strings.ToLower(devices[i].Name)
		nj := strings.ToLower(devices[j].Name)
		if ni != nj {
			return ni < nj
		}
		return devices[i].ID < devices[j].ID
	})

	sort.Slice(missingDevices, func(i, j int) bool {
		li := strings.ToLower(missingDevices[i])
		lj := strings.ToLower(missingDevices[j])
		if li != lj {
			return li < lj
		}
		return missingDevices[i] < missingDevices[j]
	})

	showHint := bluezErr == nil && !bluezExperimentalEnabled && len(missingDevices) > 0

	return transport.BatteryStatePayload{
		Available: true,
		Devices:   devices,
		BlueZHint: transport.BlueZBatteryHintPayload{
			Show:                showHint,
			ExperimentalEnabled: bluezExperimentalEnabled,
			MissingDevices:      missingDevices,
		},
	}
}

// batteryStatesEquivalent compares two snapshots while ignoring UpdatedAt ticks
// and sub-minute TimeToEmpty/TimeToFull jitter so unchanged states do not spam broadcasts.
func batteryStatesEquivalent(a, b transport.BatteryStatePayload) bool {
	if a.Available != b.Available {
		return false
	}
	if a.BlueZHint.Show != b.BlueZHint.Show ||
		a.BlueZHint.ExperimentalEnabled != b.BlueZHint.ExperimentalEnabled ||
		len(a.BlueZHint.MissingDevices) != len(b.BlueZHint.MissingDevices) {
		return false
	}
	for i := range a.BlueZHint.MissingDevices {
		if a.BlueZHint.MissingDevices[i] != b.BlueZHint.MissingDevices[i] {
			return false
		}
	}
	if len(a.Devices) != len(b.Devices) {
		return false
	}
	for i := range a.Devices {
		da, db := a.Devices[i], b.Devices[i]
		if da.ID != db.ID ||
			da.Name != db.Name ||
			da.Category != db.Category ||
			da.ConnectionType != db.ConnectionType ||
			da.IsHostBattery != db.IsHostBattery ||
			da.Percentage != db.Percentage ||
			da.IsCoarse != db.IsCoarse ||
			da.CoarseLevel != db.CoarseLevel ||
			da.State != db.State ||
			da.WarningLevel != db.WarningLevel ||
			(da.TimeToEmptySec/60) != (db.TimeToEmptySec/60) ||
			(da.TimeToFullSec/60) != (db.TimeToFullSec/60) ||
			da.CapacityPercent != db.CapacityPercent ||
			da.Source != db.Source ||
			!batteryComponentsEquivalent(da.Components, db.Components) {
			return false
		}
	}
	return true
}

func batteryComponentsEquivalent(a, b []transport.BatteryComponentPayload) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i].ID != b[i].ID ||
			a[i].Label != b[i].Label ||
			a[i].Percentage != b[i].Percentage ||
			a[i].Available != b[i].Available ||
			a[i].Charging != b[i].Charging ||
			a[i].Stale != b[i].Stale ||
			a[i].Placement != b[i].Placement {
			return false
		}
	}
	return true
}

func applyGalaxyBudsOverlay(dev *transport.BatteryDevicePayload, snap GalaxyBudsBatterySnapshot) {
	components := []transport.BatteryComponentPayload{
		{
			ID:         "left",
			Label:      "Left",
			Percentage: normalizeComponentPct(snap.LeftPercent),
			Available:  snap.LeftPercent >= 0,
			Charging:   snap.LeftCharging,
			Placement:  snap.LeftPlacement,
			UpdatedAt:  snap.UpdatedAt,
		},
		{
			ID:         "right",
			Label:      "Right",
			Percentage: normalizeComponentPct(snap.RightPercent),
			Available:  snap.RightPercent >= 0,
			Charging:   snap.RightCharging,
			Placement:  snap.RightPlacement,
			UpdatedAt:  snap.UpdatedAt,
		},
		{
			ID:         "case",
			Label:      "Case",
			Percentage: normalizeComponentPct(snap.CasePercent),
			Available:  snap.CasePercent >= 0,
			Charging:   snap.CaseCharging,
			Stale:      snap.CaseStale,
			UpdatedAt:  snap.CaseUpdatedAt,
		},
	}
	dev.Components = components

	// Prefer exact 1%-granularity earbud minimum for the headline pill percentage.
	var budPcts []int
	var availableCharging, availableNotCharging int
	if snap.LeftPercent >= 0 {
		budPcts = append(budPcts, clampBatteryPercent(snap.LeftPercent))
		if snap.LeftCharging {
			availableCharging++
		} else {
			availableNotCharging++
		}
	}
	if snap.RightPercent >= 0 {
		budPcts = append(budPcts, clampBatteryPercent(snap.RightPercent))
		if snap.RightCharging {
			availableCharging++
		} else {
			availableNotCharging++
		}
	}
	if len(budPcts) > 0 {
		minPct := budPcts[0]
		for _, p := range budPcts[1:] {
			if p < minPct {
				minPct = p
			}
		}
		dev.Percentage = minPct
		dev.IsCoarse = false
		dev.CoarseLevel = ""
	} else if dev.Percentage == 0 && snap.CasePercent >= 0 {
		dev.Percentage = clampBatteryPercent(snap.CasePercent)
		dev.IsCoarse = false
		dev.CoarseLevel = ""
	}

	if availableCharging > 0 && availableNotCharging == 0 {
		dev.State = "charging"
	} else if dev.State == "" || dev.State == "unknown" {
		dev.State = "discharging"
	}

	if snap.UpdatedAt > dev.UpdatedAt {
		dev.UpdatedAt = snap.UpdatedAt
	}

	if dev.Source == "" {
		dev.Source = "galaxybuds"
	} else if !strings.Contains(dev.Source, "galaxybuds") {
		dev.Source += "+galaxybuds"
	}
}

func normalizeComponentPct(pct int) int {
	if pct < 0 {
		return 0
	}
	return clampBatteryPercent(pct)
}

func cloneBatteryState(state transport.BatteryStatePayload) transport.BatteryStatePayload {
	devices := make([]transport.BatteryDevicePayload, len(state.Devices))
	copy(devices, state.Devices)
	for i := range devices {
		if len(state.Devices[i].Components) > 0 {
			comps := make([]transport.BatteryComponentPayload, len(state.Devices[i].Components))
			copy(comps, state.Devices[i].Components)
			devices[i].Components = comps
		}
	}
	missing := make([]string, len(state.BlueZHint.MissingDevices))
	copy(missing, state.BlueZHint.MissingDevices)
	return transport.BatteryStatePayload{
		Available: state.Available,
		Devices:   devices,
		BlueZHint: transport.BlueZBatteryHintPayload{
			Show:                state.BlueZHint.Show,
			ExperimentalEnabled: state.BlueZHint.ExperimentalEnabled,
			MissingDevices:      missing,
		},
	}
}

func extractUPowerBluetoothMAC(dev UPowerDeviceSnapshot) string {
	if mac := extractBluetoothMAC(dev.NativePath); mac != "" {
		return mac
	}
	if mac := extractBluetoothMAC(dev.ObjectPath); mac != "" {
		return mac
	}
	// Only treat Serial as Bluetooth MAC when UPower indicates a Bluetooth/audio peripheral path or type.
	if dev.Type == upowerTypeBluetoothGeneric ||
		strings.Contains(strings.ToLower(dev.NativePath), "bluez") ||
		strings.Contains(strings.ToLower(dev.ObjectPath), "_dev_") {
		if mac := normalizeBluetoothMAC(dev.Serial); mac != "" {
			return mac
		}
	}
	return ""
}

func extractBluetoothMAC(raw string) string {
	if m := macUnderscoreRegex.FindStringSubmatch(raw); len(m) == 2 {
		return strings.ToLower(strings.ReplaceAll(m[1], "_", ":"))
	}
	if m := macColonRegex.FindStringSubmatch(raw); len(m) == 2 {
		return strings.ToLower(m[1])
	}
	return ""
}

func normalizeBluetoothMAC(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if m := macColonRegex.FindStringSubmatch(trimmed); len(m) == 2 && len(trimmed) == 17 {
		return strings.ToLower(m[1])
	}
	return ""
}

func deriveUPowerConnectionType(dev UPowerDeviceSnapshot, isHostBattery bool) string {
	if isHostBattery {
		return "internal"
	}
	np := strings.ToLower(strings.TrimSpace(dev.NativePath))
	switch {
	case strings.Contains(np, "bluez") || strings.Contains(np, "bluetooth"):
		return "bluetooth"
	case strings.HasPrefix(np, "hidpp") || strings.HasPrefix(np, "hid-") || strings.Contains(np, "hid"):
		return "wireless_hid"
	case strings.Contains(np, "usb"):
		return "usb"
	default:
		return "unknown"
	}
}

func deriveMergedBluetoothName(dev UPowerDeviceSnapshot, bt BlueZDeviceSnapshot, hasBT bool, mac string) string {
	if hasBT {
		if n := firstNonEmpty(bt.Alias, bt.Name); n != "" {
			return n
		}
	}
	if m := strings.TrimSpace(dev.Model); m != "" {
		return m
	}
	if v := strings.TrimSpace(dev.Vendor); v != "" {
		return v
	}
	return strings.ToUpper(mac)
}

func deriveMergedBluetoothCategory(upowerType uint32, btIcon string, hasBT bool) string {
	if upowerType != upowerTypeUnknown && upowerType != upowerTypeBattery && upowerType != upowerTypeBluetoothGeneric {
		return mapUPowerCategory(upowerType, false)
	}
	if hasBT {
		if cat := mapBlueZIconCategory(btIcon); cat != "battery" {
			return cat
		}
	}
	return mapUPowerCategory(upowerType, false)
}

func deriveUPowerName(dev UPowerDeviceSnapshot, isHostBattery bool, category string) string {
	model := strings.TrimSpace(dev.Model)
	vendor := strings.TrimSpace(dev.Vendor)
	if isHostBattery {
		if model == "" || strings.EqualFold(model, "primary") || strings.EqualFold(model, "battery") {
			return "Laptop"
		}
		return model
	}
	if model != "" {
		return model
	}
	if vendor != "" {
		return vendor + " " + titleCategory(category)
	}
	if np := strings.TrimSpace(dev.NativePath); np != "" {
		return np
	}
	return titleCategory(category)
}

func titleCategory(category string) string {
	if category == "" {
		return "Device"
	}
	return strings.ToUpper(category[:1]) + category[1:]
}

func mapUPowerCategory(kind uint32, isHostBattery bool) string {
	if isHostBattery {
		return "laptop"
	}
	switch kind {
	case upowerTypeComputer:
		return "laptop"
	case upowerTypeUPS:
		return "ups"
	case upowerTypeMouse, upowerTypeTouchpad:
		return "mouse"
	case upowerTypeKeyboard:
		return "keyboard"
	case upowerTypePhone, upowerTypePDA:
		return "phone"
	case upowerTypeTablet:
		return "tablet"
	case upowerTypeGamingInput:
		return "gamepad"
	case upowerTypePen:
		return "pen"
	case upowerTypeHeadset:
		return "headset"
	case upowerTypeSpeakers:
		return "speaker"
	case upowerTypeHeadphones, upowerTypeOtherAudio, upowerTypeMediaPlayer:
		return "headphones"
	case upowerTypeWearable:
		return "wearable"
	case upowerTypeBattery, upowerTypeBluetoothGeneric:
		return "battery"
	default:
		return "unknown"
	}
}

func mapBlueZIconCategory(icon string) string {
	ic := strings.ToLower(strings.TrimSpace(icon))
	switch {
	case strings.Contains(ic, "headset"):
		return "headset"
	case strings.Contains(ic, "headphone") || strings.Contains(ic, "audio-card"):
		return "headphones"
	case strings.Contains(ic, "speaker"):
		return "speaker"
	case strings.Contains(ic, "mouse") || strings.Contains(ic, "touchpad"):
		return "mouse"
	case strings.Contains(ic, "keyboard"):
		return "keyboard"
	case strings.Contains(ic, "gaming") || strings.Contains(ic, "joystick"):
		return "gamepad"
	case strings.Contains(ic, "phone"):
		return "phone"
	case strings.Contains(ic, "tablet"):
		return "tablet"
	case strings.Contains(ic, "computer") || strings.Contains(ic, "laptop"):
		return "laptop"
	case strings.Contains(ic, "watch") || strings.Contains(ic, "wearable"):
		return "wearable"
	default:
		return "battery"
	}
}

func mapUPowerState(state uint32) string {
	switch state {
	case upowerStateCharging:
		return "charging"
	case upowerStateDischarging:
		return "discharging"
	case upowerStateEmpty:
		return "empty"
	case upowerStateFullyCharged:
		return "fully_charged"
	case upowerStatePendingCharge:
		return "pending_charge"
	case upowerStatePendingDischarge:
		return "pending_discharge"
	default:
		return "unknown"
	}
}

func mapUPowerWarningLevel(level uint32) string {
	switch level {
	case upowerWarnNone, upowerWarnDischarging:
		return "none"
	case upowerWarnLow:
		return "low"
	case upowerWarnCritical:
		return "critical"
	case upowerWarnAction:
		return "action"
	default:
		return "unknown"
	}
}

func mapUPowerBatteryLevel(level uint32) (bool, string) {
	switch level {
	case upowerLevelLow:
		return true, "low"
	case upowerLevelCritical:
		return true, "critical"
	case upowerLevelNormal:
		return true, "normal"
	case upowerLevelHigh:
		return true, "high"
	case upowerLevelFull:
		return true, "full"
	default:
		return false, ""
	}
}

func clampBatteryPercentFloat(val float64) int {
	if math.IsNaN(val) || math.IsInf(val, 0) {
		return 0
	}
	return clampBatteryPercent(int(math.Round(val)))
}

func clampBatteryPercent(val int) int {
	if val < 0 {
		return 0
	}
	if val > 100 {
		return 100
	}
	return val
}

func clampCapacityPercent(val float64) int {
	if val <= 0 || math.IsNaN(val) || math.IsInf(val, 0) {
		return 0
	}
	return clampBatteryPercent(int(math.Round(val)))
}

func nonNegativeInt64(v int64) int64 {
	if v < 0 {
		return 0
	}
	return v
}

func sanitizeBatteryID(raw string) string {
	cleaned := idSanitizeRegex.ReplaceAllString(strings.TrimSpace(raw), "_")
	cleaned = strings.Trim(cleaned, "_")
	if cleaned == "" {
		return "device"
	}
	return cleaned
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if trimmed := strings.TrimSpace(v); trimmed != "" {
			return trimmed
		}
	}
	return ""
}
