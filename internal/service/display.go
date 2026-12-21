package service

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"math"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"sync"
	"syscall"
	"time"

	"aexdeck/internal/transport"
)

const (
	displayCmdTimeout              = 4 * time.Second
	displayRefreshTimeout          = 12 * time.Second
	displayEventDebounce           = 80 * time.Millisecond
	displayMonitorsChangedDebounce = 500 * time.Millisecond

	nightLightMinTemp     = 1700
	nightLightMaxTemp     = 6500
	nightLightDefaultTemp = 2700
	nightLightFullDayFrom = 0.0
	nightLightFullDayTo   = 23.99

	nightLightOverrideFilename = "display_night_light_schedule.json"
)

const (
	DisplayUnavailableDDCUtilMissing = "ddcutil_missing"
	DisplayUnavailableI2CPermission  = "i2c_permission_denied"
	DisplayUnavailableDDCUnsupported = "ddc_unsupported"
	DisplayUnavailableDDCError       = "ddc_error"
	DisplayUnavailableBacklight      = "backlight_unavailable"
)

type DisplayEventKind int

const (
	DisplayEventBacklightChanged DisplayEventKind = iota
	DisplayEventMonitorsChanged
	DisplayEventNightLightChanged
)

// MonitorDescriptor represents a physical display reported by the compositor (e.g. Mutter).
type MonitorDescriptor struct {
	Connector   string
	Vendor      string
	Product     string
	Serial      string
	DisplayName string
	IsBuiltin   bool
	Active      bool
	X           int
	Y           int
	Primary     bool
}

// BuiltinBacklightSnapshot represents the current hardware backlight state for a built-in panel.
type BuiltinBacklightSnapshot struct {
	Connector string
	Active    bool
	Min       int
	Max       int
	Value     int
	Backend   string
	Available bool
}

// NightLightSchedule holds GNOME Night Light scheduling settings.
type NightLightSchedule struct {
	Automatic bool    `json:"automatic"`
	From      float64 `json:"from"`
	To        float64 `json:"to"`
}

// NightLightSnapshot represents the current GNOME Night Light state.
type NightLightSnapshot struct {
	Supported   bool
	Enabled     bool
	Active      bool
	Temperature int
	Schedule    NightLightSchedule
}

// DisplaySystemBackend abstracts GNOME/Mutter D-Bus, sysfs fallback, and Night Light controls.
type DisplaySystemBackend interface {
	GetMonitors(ctx context.Context) ([]MonitorDescriptor, error)
	GetBuiltinBacklights(ctx context.Context) ([]BuiltinBacklightSnapshot, error)
	SetBuiltinBrightness(ctx context.Context, connector string, percent int) error
	GetNightLight(ctx context.Context) (NightLightSnapshot, error)
	SetNightLightEnabled(ctx context.Context, enabled bool) error
	SetNightLightTemperature(ctx context.Context, temperature int) error
	SetNightLightSchedule(ctx context.Context, schedule NightLightSchedule) error
	ClearNightLightDisabledUntilTomorrow(ctx context.Context) error
	Subscribe(ctx context.Context, onEvent func(DisplayEventKind)) error
}

// ExternalDisplayBackend abstracts external monitor DDC/CI detection and brightness control (Phase 2).
type ExternalDisplayBackend interface {
	DetectExternal(ctx context.Context, monitors []MonitorDescriptor) ([]transport.DisplayInfoPayload, error)
	SetExternalBrightness(ctx context.Context, displayID string, percent int) error
}

type nightLightScheduleOverride struct {
	Active   bool               `json:"active"`
	Original NightLightSchedule `json:"original"`
}

// DisplayController manages built-in and external display brightness, GNOME Night Light,
// latest-wins brightness updates, and real-time display_state broadcasts.
type DisplayController struct {
	mu                 sync.Mutex
	cbMu               sync.Mutex
	nightLightMu       sync.Mutex
	sysBackend         DisplaySystemBackend
	extBackend         ExternalDisplayBackend
	stateDir           string
	onChange           func(transport.DisplayStatePayload)
	synced             bool
	syncSeq            uint64
	appliedSeq         uint64
	mutationSeq        uint64
	nightLightMutSeq   uint64
	nightLightWriteSeq uint64
	displayMutSeq      map[string]uint64
	currentState       transport.DisplayStatePayload
	cachedMonitors     []MonitorDescriptor
	lastPublished      *transport.DisplayStatePayload
	nightLightOverride *nightLightScheduleOverride

	reapplyMu     sync.Mutex
	reapplyCtx    context.Context
	reapplyCancel context.CancelFunc

	refreshMu       sync.Mutex
	refreshInFlight chan struct{}

	workerMu sync.Mutex
	workers  map[string]*brightnessWorker
}

type brightnessWorker struct {
	mu      sync.Mutex
	pending *brightnessJob
	running bool
}

type brightnessResult struct {
	percent int
	err     error
}

type brightnessJob struct {
	percent int
	done    []chan brightnessResult
}

func NewDisplayController(
	sysBackend DisplaySystemBackend,
	extBackend ExternalDisplayBackend,
	stateDir string,
	onChange func(transport.DisplayStatePayload),
) *DisplayController {
	ctrl := &DisplayController{
		sysBackend:    sysBackend,
		extBackend:    extBackend,
		stateDir:      stateDir,
		onChange:      onChange,
		displayMutSeq: make(map[string]uint64),
		workers:       make(map[string]*brightnessWorker),
		currentState: transport.DisplayStatePayload{
			Available: false,
			Displays:  []transport.DisplayInfoPayload{},
			NightLight: transport.NightLightStatePayload{
				MinTemperature: nightLightMinTemp,
				MaxTemperature: nightLightMaxTemp,
			},
		},
	}
	ctrl.loadNightLightOverrideLocked()
	return ctrl
}

// GetState returns the cached synchronized display state, performing an initial sync if needed.
func (c *DisplayController) GetState(ctx context.Context) transport.DisplayStatePayload {
	c.mu.Lock()
	if c.synced {
		state := cloneDisplayState(c.currentState)
		c.mu.Unlock()
		return state
	}
	c.mu.Unlock()
	return c.Refresh(ctx)
}

// Refresh forces a full re-read of monitors, built-in backlights, external displays, and Night Light.
// Concurrent Refresh/initial-GetState calls coalesce onto a single in-flight probe so slow DDC/CI scans
// never stack up and trigger false ddc_error timeouts.
func (c *DisplayController) Refresh(ctx context.Context) transport.DisplayStatePayload {
	c.refreshMu.Lock()
	if waitCh := c.refreshInFlight; waitCh != nil {
		c.refreshMu.Unlock()
		select {
		case <-waitCh:
			c.mu.Lock()
			state := cloneDisplayState(c.currentState)
			c.mu.Unlock()
			return state
		case <-ctx.Done():
			c.mu.Lock()
			state := cloneDisplayState(c.currentState)
			c.mu.Unlock()
			return state
		}
	}
	doneCh := make(chan struct{})
	c.refreshInFlight = doneCh
	c.refreshMu.Unlock()

	defer func() {
		c.refreshMu.Lock()
		c.refreshInFlight = nil
		close(doneCh)
		c.refreshMu.Unlock()
	}()

	return c.syncState(ctx, true)
}

// SyncFast refreshes built-in backlight and Night Light without forcing an external DDC re-probe.
func (c *DisplayController) SyncFast(ctx context.Context) transport.DisplayStatePayload {
	return c.syncState(ctx, false)
}

func (c *DisplayController) syncState(ctx context.Context, probeExternal bool) transport.DisplayStatePayload {
	if c.sysBackend == nil {
		return transport.DisplayStatePayload{
			Available: false,
			Displays:  []transport.DisplayInfoPayload{},
			NightLight: transport.NightLightStatePayload{
				MinTemperature: nightLightMinTemp,
				MaxTemperature: nightLightMaxTemp,
			},
		}
	}
	if ctx.Err() != nil {
		c.mu.Lock()
		current := cloneDisplayState(c.currentState)
		c.mu.Unlock()
		return current
	}

	c.mu.Lock()
	c.syncSeq++
	gen := c.syncSeq
	startSeq := c.mutationSeq
	prevExternal := make(map[string]transport.DisplayInfoPayload)
	for _, d := range c.currentState.Displays {
		if !d.IsBuiltin {
			prevExternal[d.ID] = d
		}
	}
	c.mu.Unlock()

	monitors, monErr := c.sysBackend.GetMonitors(ctx)
	backlights, blErr := c.sysBackend.GetBuiltinBacklights(ctx)
	nlSnap, nlErr := c.sysBackend.GetNightLight(ctx)

	externalMonitors := make([]MonitorDescriptor, 0)
	if monErr == nil && len(monitors) > 0 {
		for _, mon := range monitors {
			if !mon.Active {
				continue
			}
			if !mon.IsBuiltin {
				externalMonitors = append(externalMonitors, mon)
			}
		}
	}

	// External monitors: use ExternalDisplayBackend when available (Phase 2), or preserve cached state on fast sync.
	extDisplaysResolved := make([]transport.DisplayInfoPayload, 0, len(externalMonitors))
	probedExternal := false
	if len(externalMonitors) > 0 {
		if c.extBackend != nil {
			if probeExternal || len(prevExternal) == 0 {
				probedExternal = true
				extDisplays, err := c.extBackend.DetectExternal(ctx, externalMonitors)
				if err == nil && len(extDisplays) > 0 {
					extDisplaysResolved = append(extDisplaysResolved, extDisplays...)
				} else {
					for _, mon := range externalMonitors {
						id := externalDisplayID(mon.Connector)
						if cached, ok := prevExternal[id]; ok && cached.Available {
							extDisplaysResolved = append(extDisplaysResolved, cached)
						} else {
							extDisplaysResolved = append(extDisplaysResolved, fallbackExternalDisplay(mon, DisplayUnavailableDDCError))
						}
					}
				}
			} else {
				for _, mon := range externalMonitors {
					id := externalDisplayID(mon.Connector)
					if cached, ok := prevExternal[id]; ok {
						if cached.Name == "" || strings.HasPrefix(cached.Name, "External") {
							cached.Name = externalDisplayName(mon)
						}
						extDisplaysResolved = append(extDisplaysResolved, cached)
					} else {
						extDisplaysResolved = append(extDisplaysResolved, fallbackExternalDisplay(mon, DisplayUnavailableDDCUnsupported))
					}
				}
			}
		} else {
			for _, mon := range externalMonitors {
				extDisplaysResolved = append(extDisplaysResolved, fallbackExternalDisplay(mon, DisplayUnavailableDDCUtilMissing))
			}
		}
	}

	// If a user mutation (SetBrightness / SetNightLight) happened while DetectExternal was running,
	// re-read built-in backlights and Night Light so fresher user state is never clobbered.
	if probedExternal {
		c.mu.Lock()
		mutated := c.mutationSeq != startSeq
		c.mu.Unlock()
		if mutated {
			backlights, blErr = c.sysBackend.GetBuiltinBacklights(ctx)
			nlSnap, nlErr = c.sysBackend.GetNightLight(ctx)
		}
	}

	// If Night Light was turned off externally while a daytime schedule override is saved,
	// automatically restore the user's original schedule and clear the backup on success.
	if nlErr == nil && !nlSnap.Enabled {
		c.nightLightMu.Lock()
		if orig, ok := c.peekNightLightOverride(); ok {
			// Re-verify Night Light is still disabled under nightLightMu so a concurrent
			// SetNightLight(true) cannot have its freshly-saved override clobbered.
			if latestNL, latestErr := c.sysBackend.GetNightLight(ctx); latestErr == nil && !latestNL.Enabled {
				if err := c.sysBackend.SetNightLightSchedule(ctx, orig); err != nil {
					log.Printf("Warning: failed to auto-restore original night light schedule: %v", err)
				} else {
					c.clearNightLightOverride()
				}
			}
		}
		c.nightLightMu.Unlock()
	}

	displays := make([]transport.DisplayInfoPayload, 0, len(monitors)+len(backlights))
	backlightByConn := make(map[string]BuiltinBacklightSnapshot, len(backlights))
	for _, bl := range backlights {
		backlightByConn[bl.Connector] = bl
	}

	seenBuiltinConn := make(map[string]bool)
	if monErr == nil && len(monitors) > 0 {
		for _, mon := range monitors {
			if !mon.Active || !mon.IsBuiltin {
				continue
			}
			seenBuiltinConn[mon.Connector] = true
			disp := buildBuiltinDisplayPayload(mon, backlightByConn[mon.Connector], blErr == nil)
			displays = append(displays, disp)
		}
	}

	// Include any active built-in backlights not already covered by Mutter monitors (fallback path).
	if blErr == nil {
		for _, bl := range backlights {
			if !bl.Active || seenBuiltinConn[bl.Connector] {
				continue
			}
			name := "Built-in display"
			if bl.Connector != "" && bl.Connector != "builtin" {
				name = fmt.Sprintf("Built-in (%s)", bl.Connector)
			}
			disp := transport.DisplayInfoPayload{
				ID:         builtinDisplayID(bl.Connector),
				Name:       name,
				Connector:  bl.Connector,
				IsBuiltin:  true,
				Brightness: rawToPercent(bl.Value, bl.Min, bl.Max),
				Available:  bl.Available,
				Backend:    bl.Backend,
			}
			if !bl.Available {
				disp.UnavailableReason = DisplayUnavailableBacklight
			}
			displays = append(displays, disp)
		}
	}

	displays = append(displays, extDisplaysResolved...)

	// Sort displays deterministically: built-in first, then external by connector/name.
	sort.SliceStable(displays, func(i, j int) bool {
		if displays[i].IsBuiltin != displays[j].IsBuiltin {
			return displays[i].IsBuiltin
		}
		if displays[i].Connector != displays[j].Connector {
			return displays[i].Connector < displays[j].Connector
		}
		return displays[i].ID < displays[j].ID
	})

	nlPayload := transport.NightLightStatePayload{
		Supported:      false,
		Enabled:        false,
		Active:         false,
		Temperature:    nightLightDefaultTemp,
		MinTemperature: nightLightMinTemp,
		MaxTemperature: nightLightMaxTemp,
	}
	if nlErr == nil {
		temp := nlSnap.Temperature
		if temp == 0 {
			temp = nightLightDefaultTemp
		}
		nlPayload.Supported = nlSnap.Supported
		nlPayload.Enabled = nlSnap.Enabled
		nlPayload.Active = nlSnap.Active
		nlPayload.Temperature = clampInt(temp, nightLightMinTemp, nightLightMaxTemp)
	}

	anyControllable := nlPayload.Supported
	for _, d := range displays {
		if d.Available {
			anyControllable = true
			break
		}
	}
	if len(displays) > 0 && (monErr == nil || blErr == nil) {
		anyControllable = true
	}

	if ctx.Err() != nil {
		c.mu.Lock()
		current := cloneDisplayState(c.currentState)
		c.mu.Unlock()
		return current
	}

	nextState := transport.DisplayStatePayload{
		Available:  anyControllable,
		Displays:   displays,
		NightLight: nlPayload,
	}

	c.mu.Lock()
	if gen < c.appliedSeq {
		if !probedExternal {
			current := cloneDisplayState(c.currentState)
			c.mu.Unlock()
			return current
		}
		// A slower external-probe Refresh finished after a newer fast sync:
		// preserve fresher NightLight & built-in displays while merging newly probed external displays.
		curByID := make(map[string]transport.DisplayInfoPayload, len(c.currentState.Displays))
		for _, d := range c.currentState.Displays {
			curByID[d.ID] = d
		}
		for i := range nextState.Displays {
			d := nextState.Displays[i]
			if d.IsBuiltin {
				if fresher, ok := curByID[d.ID]; ok {
					nextState.Displays[i] = fresher
				}
			} else if c.displayMutSeq[d.ID] > startSeq {
				if fresher, ok := curByID[d.ID]; ok {
					nextState.Displays[i].Brightness = fresher.Brightness
				}
			}
		}
		nextState.NightLight = c.currentState.NightLight
	} else {
		c.appliedSeq = gen
		// Preserve any newer brightness mutations (built-in or external) that completed
		// while syncState / DetectExternal was in flight.
		if c.mutationSeq != startSeq {
			curByID := make(map[string]int, len(c.currentState.Displays))
			for _, d := range c.currentState.Displays {
				curByID[d.ID] = d.Brightness
			}
			for i := range nextState.Displays {
				id := nextState.Displays[i].ID
				if c.displayMutSeq[id] > startSeq {
					if newerBrightness, ok := curByID[id]; ok {
						nextState.Displays[i].Brightness = newerBrightness
					}
				}
			}
			if c.nightLightMutSeq > startSeq {
				nextState.NightLight = c.currentState.NightLight
			}
		}
	}
	c.currentState = cloneDisplayState(nextState)
	if monErr == nil && len(monitors) > 0 {
		copied := make([]MonitorDescriptor, len(monitors))
		copy(copied, monitors)
		c.cachedMonitors = copied
	}
	c.synced = true
	c.mu.Unlock()

	return c.publishCurrentState()
}

// ResolveMonitorName resolves a human-readable monitor name from cached Mutter descriptors
// using logical (x, y) coordinates first, then primary flag, then monitor index.
func (c *DisplayController) ResolveMonitorName(ctx context.Context, monitorIndex, monitorX, monitorY int, isPrimary bool) string {
	if c == nil {
		if monitorIndex >= 0 {
			return fmt.Sprintf("Monitor %d", monitorIndex+1)
		}
		return ""
	}
	active := c.snapshotActiveMonitors(ctx)
	return resolveMonitorNameFromList(active, monitorIndex, monitorX, monitorY, isPrimary)
}

func (c *DisplayController) snapshotActiveMonitors(ctx context.Context) []MonitorDescriptor {
	if c == nil {
		return nil
	}
	c.mu.Lock()
	monitors := make([]MonitorDescriptor, len(c.cachedMonitors))
	copy(monitors, c.cachedMonitors)
	c.mu.Unlock()

	if len(monitors) == 0 && c.sysBackend != nil && ctx.Err() == nil {
		if fetched, err := c.sysBackend.GetMonitors(ctx); err == nil && len(fetched) > 0 {
			c.mu.Lock()
			c.cachedMonitors = make([]MonitorDescriptor, len(fetched))
			copy(c.cachedMonitors, fetched)
			c.mu.Unlock()
			monitors = fetched
		}
	}

	active := make([]MonitorDescriptor, 0, len(monitors))
	for _, mon := range monitors {
		if mon.Active {
			active = append(active, mon)
		}
	}
	return active
}

func resolveMonitorNameFromList(monitors []MonitorDescriptor, monitorIndex, monitorX, monitorY int, isPrimary bool) string {
	active := make([]MonitorDescriptor, 0, len(monitors))
	for _, mon := range monitors {
		if mon.Active {
			active = append(active, mon)
		}
	}

	formatMon := func(mon MonitorDescriptor) string {
		if mon.IsBuiltin {
			return "Built-in Display"
		}
		if name := strings.TrimSpace(mon.DisplayName); name != "" {
			return name
		}
		return strings.TrimSpace(mon.Connector)
	}

	for _, mon := range active {
		if mon.X == monitorX && mon.Y == monitorY {
			if name := formatMon(mon); name != "" {
				return name
			}
		}
	}
	if isPrimary {
		for _, mon := range active {
			if mon.Primary {
				if name := formatMon(mon); name != "" {
					return name
				}
			}
		}
	}
	if monitorIndex >= 0 && monitorIndex < len(active) {
		if name := formatMon(active[monitorIndex]); name != "" {
			return name
		}
	}
	if monitorIndex >= 0 {
		return fmt.Sprintf("Monitor %d", monitorIndex+1)
	}
	return ""
}

// SetBrightness updates brightness (0..100) for either a single display_id or target=="all".
func (c *DisplayController) SetBrightness(
	ctx context.Context,
	displayID, target string,
	brightness int,
) (transport.DisplayStatePayload, error) {
	if c.sysBackend == nil {
		return transport.DisplayStatePayload{}, fmt.Errorf("display backend unavailable")
	}

	clamped := clampInt(brightness, 0, 100)
	state := c.GetState(ctx)

	targets := make([]transport.DisplayInfoPayload, 0, len(state.Displays))
	trimmedTarget := strings.TrimSpace(strings.ToLower(target))
	trimmedID := strings.TrimSpace(displayID)

	if trimmedTarget == "all" {
		for _, d := range state.Displays {
			if d.Available {
				targets = append(targets, d)
			}
		}
		if len(targets) == 0 {
			return state, fmt.Errorf("no controllable displays available")
		}
	} else {
		if trimmedID == "" {
			return state, fmt.Errorf("display_id or target='all' is required")
		}
		var found *transport.DisplayInfoPayload
		for i := range state.Displays {
			if state.Displays[i].ID == trimmedID {
				found = &state.Displays[i]
				break
			}
		}
		if found == nil {
			return state, fmt.Errorf("display %q not found", trimmedID)
		}
		if !found.Available {
			return state, fmt.Errorf("display %q is unavailable (%s)", trimmedID, found.UnavailableReason)
		}
		targets = append(targets, *found)
	}

	// Dispatch targets concurrently through per-display latest-wins workers so built-in displays
	// never wait on external DDC/CI I2C latency.
	type result struct {
		disp    transport.DisplayInfoPayload
		percent int
		err     error
	}
	resCh := make(chan result, len(targets))
	for _, disp := range targets {
		d := disp
		go func() {
			applied, err := c.applyDisplayBrightness(ctx, d, clamped)
			resCh <- result{disp: d, percent: applied, err: err}
		}()
	}

	var firstErr error
	succeeded := 0
	for i := 0; i < len(targets); i++ {
		r := <-resCh
		if r.err != nil {
			if firstErr == nil {
				firstErr = r.err
			}
		} else {
			succeeded++
		}
	}

	if succeeded == 0 && firstErr != nil {
		return c.GetState(ctx), firstErr
	}

	return c.GetState(ctx), nil
}

func (c *DisplayController) applyDisplayBrightness(
	ctx context.Context,
	disp transport.DisplayInfoPayload,
	percent int,
) (int, error) {
	worker := c.getWorker(disp.ID)
	doneCh := make(chan brightnessResult, 1)

	worker.mu.Lock()
	if worker.pending == nil {
		worker.pending = &brightnessJob{percent: percent, done: []chan brightnessResult{doneCh}}
	} else {
		// Coalesce: overwrite target value and fan out final result to all waiting callers.
		worker.pending.percent = percent
		worker.pending.done = append(worker.pending.done, doneCh)
	}
	shouldStart := !worker.running
	if shouldStart {
		worker.running = true
	}
	worker.mu.Unlock()

	if shouldStart {
		go c.runBrightnessWorker(worker, disp) //nolint:gosec // G118: shared coalescing worker must outlive individual caller request contexts
	}

	select {
	case res := <-doneCh:
		return res.percent, res.err
	case <-ctx.Done():
		return 0, ctx.Err()
	}
}

func (c *DisplayController) runBrightnessWorker(worker *brightnessWorker, disp transport.DisplayInfoPayload) {
	for {
		worker.mu.Lock()
		job := worker.pending
		worker.pending = nil
		if job == nil {
			worker.running = false
			worker.mu.Unlock()
			return
		}
		worker.mu.Unlock()

		opCtx, cancel := context.WithTimeout(context.Background(), displayCmdTimeout)
		var err error
		if disp.IsBuiltin {
			err = c.sysBackend.SetBuiltinBrightness(opCtx, disp.Connector, job.percent)
		} else if c.extBackend != nil {
			err = c.extBackend.SetExternalBrightness(opCtx, disp.ID, job.percent)
		} else {
			err = fmt.Errorf("external display backend unavailable")
		}
		cancel()

		if err == nil {
			c.mu.Lock()
			c.mutationSeq++
			c.displayMutSeq[disp.ID] = c.mutationSeq
			for i := range c.currentState.Displays {
				if c.currentState.Displays[i].ID == disp.ID {
					c.currentState.Displays[i].Brightness = job.percent
					break
				}
			}
			c.mu.Unlock()
			c.publishCurrentState()
		}

		res := brightnessResult{percent: job.percent, err: err}
		for _, ch := range job.done {
			ch <- res
		}
	}
}

func (c *DisplayController) publishCurrentState() transport.DisplayStatePayload {
	c.cbMu.Lock()
	defer c.cbMu.Unlock()

	c.mu.Lock()
	state := cloneDisplayState(c.currentState)
	changed := c.markPublishedLocked(state)
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(cloneDisplayState(state))
	}
	return state
}

func (c *DisplayController) getWorker(displayID string) *brightnessWorker {
	c.workerMu.Lock()
	defer c.workerMu.Unlock()
	if w, ok := c.workers[displayID]; ok {
		return w
	}
	w := &brightnessWorker{}
	c.workers[displayID] = w
	return w
}

// SetNightLight toggles GNOME Night Light (with immediate daytime schedule activation/restore)
// and/or updates its color temperature (1700K..6500K).
func (c *DisplayController) SetNightLight(
	ctx context.Context,
	enabled *bool,
	temperature *int,
) (transport.DisplayStatePayload, error) {
	if c.sysBackend == nil {
		return transport.DisplayStatePayload{}, fmt.Errorf("display backend unavailable")
	}
	if enabled == nil && temperature == nil {
		return c.GetState(ctx), fmt.Errorf("enabled or temperature is required")
	}

	c.nightLightMu.Lock()
	snap, err := c.sysBackend.GetNightLight(ctx)
	if err != nil {
		c.nightLightMu.Unlock()
		return c.GetState(ctx), fmt.Errorf("read night light state: %w", err)
	}
	if !snap.Supported {
		c.nightLightMu.Unlock()
		return c.GetState(ctx), fmt.Errorf("night light is not supported on this desktop session")
	}

	if temperature != nil {
		clampedTemp := clampInt(*temperature, nightLightMinTemp, nightLightMaxTemp)
		if err := c.sysBackend.SetNightLightTemperature(ctx, clampedTemp); err != nil {
			c.nightLightMu.Unlock()
			return c.GetState(ctx), fmt.Errorf("set night light temperature: %w", err)
		}
	}

	if enabled != nil {
		if *enabled {
			// Ensure immediate daytime activation by overriding restricted GNOME schedules
			// while saving the user's original schedule for clean restoration on disable.
			c.mu.Lock()
			hasOverride := c.nightLightOverride != nil && c.nightLightOverride.Active
			c.mu.Unlock()

			overrodeSchedule := false
			var origSchedule NightLightSchedule
			if !hasOverride && !isFullDaySchedule(snap.Schedule) {
				if sanitized, ok := sanitizeNightLightSchedule(snap.Schedule); ok {
					origSchedule = sanitized
				} else {
					origSchedule = NightLightSchedule{Automatic: true, From: 20.0, To: 6.0}
				}
				if err := c.saveNightLightOverride(origSchedule); err != nil {
					log.Printf("Warning: failed to persist night light schedule backup: %v", err)
				}
				fullDay := NightLightSchedule{
					Automatic: false,
					From:      nightLightFullDayFrom,
					To:        nightLightFullDayTo,
				}
				if err := c.sysBackend.SetNightLightSchedule(ctx, fullDay); err != nil {
					c.clearNightLightOverride()
					c.nightLightMu.Unlock()
					return c.GetState(ctx), fmt.Errorf("override night light schedule: %w", err)
				}
				overrodeSchedule = true
			}
			_ = c.sysBackend.ClearNightLightDisabledUntilTomorrow(ctx)
			if err := c.sysBackend.SetNightLightEnabled(ctx, true); err != nil {
				if overrodeSchedule {
					if restoreErr := c.sysBackend.SetNightLightSchedule(ctx, origSchedule); restoreErr == nil {
						c.clearNightLightOverride()
					}
				}
				c.nightLightMu.Unlock()
				return c.GetState(ctx), fmt.Errorf("enable night light: %w", err)
			}
		} else {
			if err := c.sysBackend.SetNightLightEnabled(ctx, false); err != nil {
				c.nightLightMu.Unlock()
				return c.GetState(ctx), fmt.Errorf("disable night light: %w", err)
			}
			if orig, ok := c.peekNightLightOverride(); ok {
				if err := c.sysBackend.SetNightLightSchedule(ctx, orig); err != nil {
					log.Printf("Warning: failed to restore original night light schedule: %v", err)
				} else {
					c.clearNightLightOverride()
				}
			}
		}
	}
	c.mu.Lock()
	c.nightLightWriteSeq++
	myWriteSeq := c.nightLightWriteSeq
	c.mu.Unlock()
	c.nightLightMu.Unlock()

	// Re-read state cleanly and reflect the newly requested values immediately even if
	// GNOME's D-Bus NightLightActive property takes a few milliseconds to transition.
	c.SyncFast(ctx)
	c.mu.Lock()
	if myWriteSeq == c.nightLightWriteSeq {
		c.mutationSeq++
		c.nightLightMutSeq = c.mutationSeq
		if enabled != nil {
			c.currentState.NightLight.Enabled = *enabled
			if *enabled {
				c.currentState.NightLight.Active = true
			} else {
				c.currentState.NightLight.Active = false
			}
		}
		if temperature != nil {
			c.currentState.NightLight.Temperature = clampInt(*temperature, nightLightMinTemp, nightLightMaxTemp)
		}
	}
	c.mu.Unlock()

	updated := c.publishCurrentState()
	c.scheduleSoftwareBrightnessReapply()
	return updated, nil
}

func (c *DisplayController) scheduleSoftwareBrightnessReapply() {
	reapplier, ok := c.extBackend.(SoftwareBrightnessReapplier)
	if !ok || reapplier == nil {
		return
	}

	c.reapplyMu.Lock()
	parentCtx := c.reapplyCtx
	if parentCtx == nil {
		parentCtx = context.Background()
	}
	if parentCtx.Err() != nil {
		c.reapplyMu.Unlock()
		return
	}
	if c.reapplyCancel != nil {
		c.reapplyCancel()
	}
	runCtx, cancel := context.WithCancel(parentCtx)
	c.reapplyCancel = cancel
	c.reapplyMu.Unlock()

	go func() {
		defer cancel()
		for _, wait := range []time.Duration{250 * time.Millisecond, 600 * time.Millisecond} {
			timer := time.NewTimer(wait)
			select {
			case <-runCtx.Done():
				timer.Stop()
				return
			case <-timer.C:
			}
			opCtx, opCancel := context.WithTimeout(runCtx, displayCmdTimeout)
			_ = reapplier.ReapplySoftwareBrightness(opCtx)
			opCancel()
		}
	}()
}

// StartWatcher subscribes to D-Bus display and Night Light signals and broadcasts state changes.
func (c *DisplayController) StartWatcher(ctx context.Context) {
	if c.sysBackend == nil {
		return
	}

	c.reapplyMu.Lock()
	c.reapplyCtx = ctx
	c.reapplyMu.Unlock()

	go func() {
		initCtx, cancel := context.WithTimeout(ctx, displayRefreshTimeout)
		c.Refresh(initCtx)
		cancel()

		fastTrigger := make(chan struct{}, 1)
		fullTrigger := make(chan struct{}, 1)

		go func() {
			var fastTimer *time.Timer
			var fullTimer *time.Timer
			var fastCh <-chan time.Time
			var fullCh <-chan time.Time
			defer func() {
				if fastTimer != nil {
					fastTimer.Stop()
				}
				if fullTimer != nil {
					fullTimer.Stop()
				}
			}()

			for {
				select {
				case <-ctx.Done():
					return
				case <-fastTrigger:
					if fastTimer == nil {
						fastTimer = time.NewTimer(displayEventDebounce)
						fastCh = fastTimer.C
					} else {
						if !fastTimer.Stop() {
							select {
							case <-fastTimer.C:
							default:
							}
						}
						fastTimer.Reset(displayEventDebounce)
					}
				case <-fullTrigger:
					if fullTimer == nil {
						fullTimer = time.NewTimer(displayMonitorsChangedDebounce)
						fullCh = fullTimer.C
					} else {
						if !fullTimer.Stop() {
							select {
							case <-fullTimer.C:
							default:
							}
						}
						fullTimer.Reset(displayMonitorsChangedDebounce)
					}
				case <-fastCh:
					fastCh = nil
					fastTimer = nil
					syncCtx, cancel := context.WithTimeout(ctx, displayCmdTimeout)
					c.SyncFast(syncCtx)
					cancel()
				case <-fullCh:
					fullCh = nil
					fullTimer = nil
					syncCtx, cancel := context.WithTimeout(ctx, displayRefreshTimeout)
					c.Refresh(syncCtx)
					cancel()
				}
			}
		}()

		for {
			if ctx.Err() != nil {
				return
			}
			err := c.sysBackend.Subscribe(ctx, func(ev DisplayEventKind) {
				if ev == DisplayEventMonitorsChanged {
					select {
					case fullTrigger <- struct{}{}:
					default:
					}
					return
				}
				if ev == DisplayEventNightLightChanged {
					c.scheduleSoftwareBrightnessReapply()
				}
				select {
				case fastTrigger <- struct{}{}:
				default:
				}
			})
			if ctx.Err() != nil {
				return
			}
			if err != nil {
				log.Printf("Display D-Bus watcher disconnected (%v); reconnecting...", err)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(2 * time.Second):
				syncCtx, cancel := context.WithTimeout(ctx, displayRefreshTimeout)
				c.Refresh(syncCtx)
				cancel()
			}
		}
	}()
}

func (c *DisplayController) markPublishedLocked(state transport.DisplayStatePayload) bool {
	if c.lastPublished != nil && reflect.DeepEqual(*c.lastPublished, state) {
		return false
	}
	cp := cloneDisplayState(state)
	c.lastPublished = &cp
	return true
}

func (c *DisplayController) overrideFilePath() string {
	if strings.TrimSpace(c.stateDir) == "" {
		return ""
	}
	return filepath.Join(c.stateDir, nightLightOverrideFilename)
}

func sanitizeNightLightSchedule(s NightLightSchedule) (NightLightSchedule, bool) {
	if math.IsNaN(s.From) || math.IsInf(s.From, 0) || math.IsNaN(s.To) || math.IsInf(s.To, 0) {
		return NightLightSchedule{}, false
	}
	if s.From < 0 {
		s.From = 0
	} else if s.From > 24 {
		s.From = 24
	}
	if s.To < 0 {
		s.To = 0
	} else if s.To > 24 {
		s.To = 24
	}
	return s, true
}

func (c *DisplayController) loadNightLightOverrideLocked() {
	path := c.overrideFilePath()
	if path == "" {
		return
	}
	f, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: state file inside validated AEXDeck DataDir
	if err != nil {
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil || !st.Mode().IsRegular() {
		return
	}
	raw, err := io.ReadAll(io.LimitReader(f, 64*1024))
	if err != nil {
		return
	}
	var saved nightLightScheduleOverride
	if err := json.Unmarshal(raw, &saved); err != nil || !saved.Active {
		return
	}
	sanitized, ok := sanitizeNightLightSchedule(saved.Original)
	if !ok {
		return
	}
	saved.Original = sanitized
	c.nightLightOverride = &saved
}

func (c *DisplayController) saveNightLightOverride(orig NightLightSchedule) error {
	if sanitized, ok := sanitizeNightLightSchedule(orig); ok {
		orig = sanitized
	}
	override := &nightLightScheduleOverride{
		Active:   true,
		Original: orig,
	}
	c.mu.Lock()
	c.nightLightOverride = override
	path := c.overrideFilePath()
	c.mu.Unlock()

	if path == "" {
		return nil
	}
	data, err := json.MarshalIndent(override, "", "  ")
	if err != nil {
		return err
	}
	return writePrivateFileAtomic(path, data)
}

func (c *DisplayController) peekNightLightOverride() (NightLightSchedule, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.nightLightOverride == nil || !c.nightLightOverride.Active {
		return NightLightSchedule{}, false
	}
	return c.nightLightOverride.Original, true
}

func (c *DisplayController) clearNightLightOverride() {
	c.mu.Lock()
	c.nightLightOverride = nil
	path := c.overrideFilePath()
	c.mu.Unlock()

	if path != "" {
		if err := os.Remove(path); err != nil && !errors.Is(err, os.ErrNotExist) {
			log.Printf("Warning: failed to clean up night light schedule override file: %v", err)
		}
	}
}

func buildBuiltinDisplayPayload(
	mon MonitorDescriptor,
	bl BuiltinBacklightSnapshot,
	backlightOK bool,
) transport.DisplayInfoPayload {
	name := strings.TrimSpace(mon.DisplayName)
	if name == "" {
		name = "Built-in display"
	}
	disp := transport.DisplayInfoPayload{
		ID:        builtinDisplayID(mon.Connector),
		Name:      name,
		Connector: mon.Connector,
		IsBuiltin: true,
		Backend:   bl.Backend,
	}
	if backlightOK && bl.Available && bl.Max > bl.Min {
		disp.Available = true
		disp.Brightness = rawToPercent(bl.Value, bl.Min, bl.Max)
	} else {
		disp.Available = false
		disp.UnavailableReason = DisplayUnavailableBacklight
	}
	return disp
}

func fallbackExternalDisplay(mon MonitorDescriptor, reason string) transport.DisplayInfoPayload {
	return transport.DisplayInfoPayload{
		ID:                externalDisplayID(mon.Connector),
		Name:              externalDisplayName(mon),
		Connector:         mon.Connector,
		IsBuiltin:         false,
		Brightness:        0,
		Available:         false,
		Backend:           "ddcutil",
		UnavailableReason: reason,
	}
}

func externalDisplayName(mon MonitorDescriptor) string {
	if p := strings.TrimSpace(mon.Product); p != "" {
		return p
	}
	if d := strings.TrimSpace(mon.DisplayName); d != "" {
		return d
	}
	if c := strings.TrimSpace(mon.Connector); c != "" {
		return "External (" + c + ")"
	}
	return "External display"
}

func builtinDisplayID(connector string) string {
	c := strings.TrimSpace(connector)
	if c == "" {
		c = "builtin"
	}
	return "builtin:" + c
}

func externalDisplayID(connector string) string {
	c := strings.TrimSpace(connector)
	if c == "" {
		c = "external"
	}
	return "ext:" + c
}

func isFullDaySchedule(s NightLightSchedule) bool {
	return !s.Automatic && s.From <= 0.01 && s.To >= 23.95
}

func rawToPercent(value, minVal, maxVal int) int {
	if maxVal <= minVal {
		return clampInt(value, 0, 100)
	}
	if value <= minVal {
		return 0
	}
	if value >= maxVal {
		return 100
	}
	ratio := float64(value-minVal) / float64(maxVal-minVal)
	return clampInt(int(math.Round(ratio*100.0)), 0, 100)
}

func percentToRaw(percent, minVal, maxVal int) int {
	p := clampInt(percent, 0, 100)
	if maxVal <= minVal {
		return minVal
	}
	raw := float64(minVal) + (float64(p)/100.0)*float64(maxVal-minVal)
	return clampInt(int(math.Round(raw)), minVal, maxVal)
}

func clampInt(v, minVal, maxVal int) int {
	if v < minVal {
		return minVal
	}
	if v > maxVal {
		return maxVal
	}
	return v
}

func cloneDisplayState(s transport.DisplayStatePayload) transport.DisplayStatePayload {
	cp := s
	if s.Displays == nil {
		cp.Displays = []transport.DisplayInfoPayload{}
	} else {
		cp.Displays = make([]transport.DisplayInfoPayload, len(s.Displays))
		copy(cp.Displays, s.Displays)
	}
	return cp
}
