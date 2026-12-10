package service

import (
	"context"
	"fmt"
	"log"
	"strings"
	"sync"
	"time"

	"aexdeck/internal/transport"
)

const (
	powerCmdTimeout      = 4 * time.Second
	powerRefreshTimeout  = 6 * time.Second
	powerEventDebounce   = 200 * time.Millisecond
	powerWatcherMinRetry = 2 * time.Second
	powerWatcherMaxRetry = 15 * time.Second
	powerActionFlushWait = 150 * time.Millisecond
	powerActionCooldown  = 5 * time.Second
)

const (
	PowerProfileSaver       = "power-saver"
	PowerProfileBalanced    = "balanced"
	PowerProfilePerformance = "performance"

	FanModeAuto    = "auto"
	FanModeMax     = "max"
	FanModeManual  = "manual"
	FanModeUnknown = "unknown"

	PowerActionSuspend  = "suspend"
	PowerActionRestart  = "restart"
	PowerActionShutdown = "shutdown"
)

// PowerProfileSnapshot represents the current state from power-profiles-daemon.
type PowerProfileSnapshot struct {
	Available           bool
	ActiveProfile       string
	AvailableProfiles   []string
	PerformanceDegraded string
}

// PowerBackend abstracts System D-Bus access to PowerProfiles and systemd-logind.
type PowerBackend interface {
	GetPowerProfile(ctx context.Context) (PowerProfileSnapshot, error)
	SetPowerProfile(ctx context.Context, profile string) error
	GetPowerActions(ctx context.Context) (transport.PowerActionsPayload, error)
	ExecutePowerAction(ctx context.Context, action string) error
	SubscribeProfileChanges(ctx context.Context, onEvent func()) error
}

// HwmonBackend abstracts Linux sysfs hwmon fan control & thermal telemetry.
type HwmonBackend interface {
	ReadFanState() transport.FanStatePayload
	SetFanMode(mode string) error
	ReadThermalState() transport.ThermalStatePayload
}

// PowerController manages Ubuntu power profiles, fan Auto/Max control,
// live CPU/GPU thermal readings, and confirmed suspend/restart/shutdown actions.
type PowerController struct {
	opMu             sync.Mutex
	cbMu             sync.Mutex
	mu               sync.Mutex
	powerBackend     PowerBackend
	hwmonBackend     HwmonBackend
	resourcesBackend SystemResourcesBackend
	onChange         func(transport.PowerStatePayload)
	actionDelay     time.Duration
	synced          bool
	syncSeq         uint64
	appliedSeq      uint64
	currentState    transport.PowerStatePayload
	lastPublished   *transport.PowerStatePayload
	lastPowerAction time.Time
}

func NewPowerController(
	powerBackend PowerBackend,
	hwmonBackend HwmonBackend,
	onChange func(transport.PowerStatePayload),
) *PowerController {
	return &PowerController{
		powerBackend: powerBackend,
		hwmonBackend: hwmonBackend,
		onChange:     onChange,
		actionDelay:  powerActionFlushWait,
		currentState: defaultPowerState(),
	}
}

// SetResourcesBackend attaches an optional kernel resource telemetry reader.
func (c *PowerController) SetResourcesBackend(backend SystemResourcesBackend) {
	c.mu.Lock()
	c.resourcesBackend = backend
	c.mu.Unlock()
}

func defaultPowerState() transport.PowerStatePayload {
	return transport.PowerStatePayload{
		Available:         false,
		ProfileAvailable:  false,
		AvailableProfiles: []string{},
		Fan: transport.FanStatePayload{
			Mode: FanModeUnknown,
			Fans: []transport.FanReadingPayload{},
		},
		Thermal: transport.ThermalStatePayload{
			Sensors: []transport.ThermalSensorPayload{},
		},
	}
}

// GetState returns the cached power state if already synced, or fetches a fresh snapshot.
func (c *PowerController) GetState(ctx context.Context) transport.PowerStatePayload {
	c.mu.Lock()
	if c.synced {
		state := clonePowerState(c.currentState)
		c.mu.Unlock()
		return state
	}
	c.mu.Unlock()

	return c.sync(ctx, false)
}

// Refresh forces a live re-read of PowerProfiles, logind capabilities, and hwmon fans/temps,
// broadcasting the updated snapshot to connected clients.
func (c *PowerController) Refresh(ctx context.Context) transport.PowerStatePayload {
	return c.sync(ctx, true)
}

// SetProfile updates the active Ubuntu GNOME power profile via D-Bus, then re-reads
// both profile and hwmon fan state (since laptop EC firmware may reset fan mode on profile change).
func (c *PowerController) SetProfile(ctx context.Context, profile string) (transport.PowerStatePayload, error) {
	normalized := normalizePowerProfile(profile)
	if normalized == "" {
		return c.GetState(ctx), fmt.Errorf("invalid power profile %q (expected power-saver, balanced, or performance)", profile)
	}
	if c.powerBackend == nil {
		return c.GetState(ctx), fmt.Errorf("power profile backend unavailable")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	if err := c.powerBackend.SetPowerProfile(ctx, normalized); err != nil {
		return c.GetState(ctx), err
	}

	state := c.sync(ctx, true)
	return state, nil
}

// SetFanMode toggles hwmon fan control between "auto" (pwm1_enable=2) and "max" (pwm1_enable=0).
func (c *PowerController) SetFanMode(ctx context.Context, mode string) (transport.PowerStatePayload, error) {
	normalized := strings.ToLower(strings.TrimSpace(mode))
	if normalized != FanModeAuto && normalized != FanModeMax {
		return c.GetState(ctx), fmt.Errorf("invalid fan mode %q (expected auto or max)", mode)
	}
	if c.hwmonBackend == nil {
		return c.GetState(ctx), fmt.Errorf("fan control hardware unavailable")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	if err := c.hwmonBackend.SetFanMode(normalized); err != nil {
		// Refresh state so setup_required / mode flags stay accurate.
		state := c.sync(ctx, false)
		return state, err
	}

	state := c.sync(ctx, true)
	return state, nil
}

// ExecutePowerAction validates capability and schedules Suspend/Restart/Shutdown after a short
// response-flush delay so the Android client receives macro_resp cleanly before connection drop.
func (c *PowerController) ExecutePowerAction(ctx context.Context, action string) (string, error) {
	normalized := strings.ToLower(strings.TrimSpace(action))
	var message string
	switch normalized {
	case PowerActionSuspend:
		message = "Suspending Ubuntu..."
	case PowerActionRestart:
		message = "Restarting Ubuntu..."
	case PowerActionShutdown:
		message = "Shutting down Ubuntu..."
	default:
		return "", fmt.Errorf("unsupported power action %q", action)
	}

	if c.powerBackend == nil {
		return "", fmt.Errorf("power backend unavailable")
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}

	c.mu.Lock()
	if !c.lastPowerAction.IsZero() && time.Since(c.lastPowerAction) < powerActionCooldown {
		c.mu.Unlock()
		return "", fmt.Errorf("a power action is already in progress")
	}
	c.mu.Unlock()

	caps, err := c.powerBackend.GetPowerActions(ctx)
	if err != nil {
		return "", fmt.Errorf("verify power action capability: %w", err)
	}
	switch normalized {
	case PowerActionSuspend:
		if !caps.CanSuspend {
			return "", fmt.Errorf("suspend is not permitted on this host")
		}
	case PowerActionRestart:
		if !caps.CanRestart {
			return "", fmt.Errorf("restart is not permitted on this host")
		}
	case PowerActionShutdown:
		if !caps.CanShutdown {
			return "", fmt.Errorf("shutdown is not permitted on this host")
		}
	}
	if err := ctx.Err(); err != nil {
		return "", err
	}

	c.mu.Lock()
	if !c.lastPowerAction.IsZero() && time.Since(c.lastPowerAction) < powerActionCooldown {
		c.mu.Unlock()
		return "", fmt.Errorf("a power action is already in progress")
	}
	actionTS := time.Now()
	c.lastPowerAction = actionTS
	delay := c.actionDelay
	c.mu.Unlock()

	go func() { //nolint:gosec // G118: delayed suspend/reboot/poweroff must outlive the macro RPC context so response flushes first
		if delay > 0 {
			time.Sleep(delay)
		}
		execCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		if err := c.powerBackend.ExecutePowerAction(execCtx, normalized); err != nil {
			log.Printf("Power action %s failed: %v", normalized, err)
			c.mu.Lock()
			if c.lastPowerAction.Equal(actionTS) {
				c.lastPowerAction = time.Time{}
			}
			c.mu.Unlock()
		}
	}()

	return message, nil
}

// StartWatcher performs an initial sync and listens for PowerProfiles D-Bus PropertiesChanged signals
// with zero background hwmon polling.
func (c *PowerController) StartWatcher(ctx context.Context) {
	go func() {
		initCtx, cancel := context.WithTimeout(ctx, powerCmdTimeout)
		c.sync(initCtx, false)
		cancel()

		if c.powerBackend == nil {
			return
		}

		triggerCh := make(chan struct{}, 1)
		trigger := func() {
			select {
			case triggerCh <- struct{}{}:
			default:
			}
		}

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
						timer = time.NewTimer(powerEventDebounce)
						timerCh = timer.C
					} else {
						if !timer.Stop() {
							select {
							case <-timer.C:
							default:
							}
						}
						timer.Reset(powerEventDebounce)
					}
				case <-timerCh:
					timerCh = nil
					timer = nil
					syncCtx, cancelSync := context.WithTimeout(ctx, powerCmdTimeout)
					c.sync(syncCtx, false)
					cancelSync()
				}
			}
		}()

		backoff := powerWatcherMinRetry
		firstAttempt := true
		for {
			if ctx.Err() != nil {
				return
			}
			if !firstAttempt {
				syncCtx, cancelSync := context.WithTimeout(ctx, powerCmdTimeout)
				c.sync(syncCtx, false)
				cancelSync()
			}
			firstAttempt = false
			startedAt := time.Now()
			err := c.powerBackend.SubscribeProfileChanges(ctx, trigger)
			if ctx.Err() != nil {
				return
			}
			if time.Since(startedAt) > 30*time.Second {
				backoff = powerWatcherMinRetry
			}
			if err != nil {
				log.Printf("PowerProfiles watcher stopped: %v (retrying in %v)", err, backoff)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(backoff):
			}
			if backoff < powerWatcherMaxRetry {
				backoff *= 2
				if backoff > powerWatcherMaxRetry {
					backoff = powerWatcherMaxRetry
				}
			}
		}
	}()
}

func (c *PowerController) sync(ctx context.Context, forcePublish bool) transport.PowerStatePayload {
	if ctx.Err() != nil {
		c.mu.Lock()
		current := clonePowerState(c.currentState)
		c.mu.Unlock()
		return current
	}

	c.mu.Lock()
	c.syncSeq++
	gen := c.syncSeq
	c.mu.Unlock()

	state := defaultPowerState()

	if c.powerBackend != nil {
		if prof, err := c.powerBackend.GetPowerProfile(ctx); err == nil && prof.Available {
			state.ProfileAvailable = true
			state.ActiveProfile = normalizePowerProfile(prof.ActiveProfile)
			state.AvailableProfiles = orderPowerProfiles(prof.AvailableProfiles)
			state.PerformanceDegraded = strings.TrimSpace(prof.PerformanceDegraded)
		}
		if actions, err := c.powerBackend.GetPowerActions(ctx); err == nil {
			state.Actions = actions
		}
	}

	if ctx.Err() != nil {
		c.mu.Lock()
		current := clonePowerState(c.currentState)
		c.mu.Unlock()
		return current
	}

	if c.hwmonBackend != nil {
		state.Fan = normalizeFanState(c.hwmonBackend.ReadFanState())
		state.Thermal = normalizeThermalState(c.hwmonBackend.ReadThermalState())
	}

	c.mu.Lock()
	resBackend := c.resourcesBackend
	c.mu.Unlock()
	if resBackend != nil {
		state.Resources = resBackend.ReadResources()
	}

	state.Available = state.ProfileAvailable ||
		state.Actions.CanSuspend || state.Actions.CanRestart || state.Actions.CanShutdown ||
		state.Fan.Supported || len(state.Fan.Fans) > 0 || state.Thermal.Available ||
		(state.Resources != nil && state.Resources.Available)

	if ctx.Err() != nil {
		c.mu.Lock()
		current := clonePowerState(c.currentState)
		c.mu.Unlock()
		return current
	}

	c.cbMu.Lock()
	defer c.cbMu.Unlock()
	c.mu.Lock()
	if gen < c.appliedSeq {
		current := clonePowerState(c.currentState)
		c.mu.Unlock()
		return current
	}
	c.appliedSeq = gen
	c.synced = true
	c.currentState = clonePowerState(state)
	shouldPublish := forcePublish || c.lastPublished == nil || !powerStatesEqual(*c.lastPublished, state)
	if shouldPublish {
		copied := clonePowerState(state)
		c.lastPublished = &copied
	}
	onChange := c.onChange
	c.mu.Unlock()

	if shouldPublish && onChange != nil {
		onChange(clonePowerState(state))
	}
	return state
}

func normalizePowerProfile(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case PowerProfileSaver:
		return PowerProfileSaver
	case PowerProfileBalanced:
		return PowerProfileBalanced
	case PowerProfilePerformance:
		return PowerProfilePerformance
	default:
		return ""
	}
}

func orderPowerProfiles(raw []string) []string {
	seen := make(map[string]bool, len(raw))
	for _, p := range raw {
		if norm := normalizePowerProfile(p); norm != "" {
			seen[norm] = true
		}
	}
	canonical := []string{PowerProfileSaver, PowerProfileBalanced, PowerProfilePerformance}
	out := make([]string, 0, len(seen))
	for _, p := range canonical {
		if seen[p] {
			out = append(out, p)
		}
	}
	return out
}

func normalizeFanState(in transport.FanStatePayload) transport.FanStatePayload {
	if in.Mode == "" {
		in.Mode = FanModeUnknown
	}
	if in.Fans == nil {
		in.Fans = []transport.FanReadingPayload{}
	}
	return in
}

func normalizeThermalState(in transport.ThermalStatePayload) transport.ThermalStatePayload {
	if in.Sensors == nil {
		in.Sensors = []transport.ThermalSensorPayload{}
	}
	in.Available = len(in.Sensors) > 0
	return in
}

func clonePowerState(in transport.PowerStatePayload) transport.PowerStatePayload {
	out := in
	out.AvailableProfiles = append([]string{}, in.AvailableProfiles...)
	out.Fan.Fans = append([]transport.FanReadingPayload{}, in.Fan.Fans...)
	out.Thermal.Sensors = append([]transport.ThermalSensorPayload{}, in.Thermal.Sensors...)
	if in.Resources != nil {
		resCopy := *in.Resources
		if in.Resources.CPUPercent != nil {
			v := *in.Resources.CPUPercent
			resCopy.CPUPercent = &v
		}
		if in.Resources.NetRxBytesPerSec != nil {
			v := *in.Resources.NetRxBytesPerSec
			resCopy.NetRxBytesPerSec = &v
		}
		if in.Resources.NetTxBytesPerSec != nil {
			v := *in.Resources.NetTxBytesPerSec
			resCopy.NetTxBytesPerSec = &v
		}
		if len(in.Resources.Disks) > 0 {
			resCopy.Disks = append([]transport.DiskUsagePayload{}, in.Resources.Disks...)
		}
		out.Resources = &resCopy
	}
	return out
}

func systemResourcesEqual(a, b *transport.SystemResourcesPayload) bool {
	if a == nil && b == nil {
		return true
	}
	if a == nil || b == nil {
		return false
	}
	if a.Available != b.Available ||
		a.MemoryUsedBytes != b.MemoryUsedBytes ||
		a.MemoryTotalBytes != b.MemoryTotalBytes ||
		a.MemoryPercent != b.MemoryPercent ||
		a.SwapUsedBytes != b.SwapUsedBytes ||
		a.SwapTotalBytes != b.SwapTotalBytes ||
		a.DiskUsedBytes != b.DiskUsedBytes ||
		a.DiskTotalBytes != b.DiskTotalBytes ||
		a.DiskPercent != b.DiskPercent ||
		a.UptimeSec != b.UptimeSec {
		return false
	}
	if (a.CPUPercent == nil) != (b.CPUPercent == nil) ||
		(a.CPUPercent != nil && *a.CPUPercent != *b.CPUPercent) {
		return false
	}
	if (a.NetRxBytesPerSec == nil) != (b.NetRxBytesPerSec == nil) ||
		(a.NetRxBytesPerSec != nil && *a.NetRxBytesPerSec != *b.NetRxBytesPerSec) {
		return false
	}
	if (a.NetTxBytesPerSec == nil) != (b.NetTxBytesPerSec == nil) ||
		(a.NetTxBytesPerSec != nil && *a.NetTxBytesPerSec != *b.NetTxBytesPerSec) {
		return false
	}
	if len(a.Disks) != len(b.Disks) {
		return false
	}
	for i := range a.Disks {
		if a.Disks[i] != b.Disks[i] {
			return false
		}
	}
	return true
}

func powerStatesEqual(a, b transport.PowerStatePayload) bool {
	if a.Available != b.Available ||
		a.ProfileAvailable != b.ProfileAvailable ||
		a.ActiveProfile != b.ActiveProfile ||
		a.PerformanceDegraded != b.PerformanceDegraded ||
		a.Actions != b.Actions ||
		a.Fan.Supported != b.Fan.Supported ||
		a.Fan.Controllable != b.Fan.Controllable ||
		a.Fan.SetupRequired != b.Fan.SetupRequired ||
		a.Fan.Mode != b.Fan.Mode ||
		a.Fan.Driver != b.Fan.Driver ||
		a.Thermal.Available != b.Thermal.Available ||
		!systemResourcesEqual(a.Resources, b.Resources) {
		return false
	}
	if len(a.AvailableProfiles) != len(b.AvailableProfiles) {
		return false
	}
	for i := range a.AvailableProfiles {
		if a.AvailableProfiles[i] != b.AvailableProfiles[i] {
			return false
		}
	}
	if len(a.Fan.Fans) != len(b.Fan.Fans) {
		return false
	}
	for i := range a.Fan.Fans {
		if a.Fan.Fans[i] != b.Fan.Fans[i] {
			return false
		}
	}
	if len(a.Thermal.Sensors) != len(b.Thermal.Sensors) {
		return false
	}
	for i := range a.Thermal.Sensors {
		if a.Thermal.Sensors[i] != b.Thermal.Sensors[i] {
			return false
		}
	}
	return true
}
