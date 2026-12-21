package service

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"aexdeck/internal/transport"
)

const (
	defaultFallbackVolume = 50
	volumeCmdTimeout      = 3 * time.Second
	volumeCacheTTL        = 2 * time.Second
)

// VolumeBackend abstracts the underlying Ubuntu audio stack (PipeWire / PulseAudio).
type VolumeBackend interface {
	GetState(ctx context.Context) (volume int, muted bool, sinkName string, err error)
	SetVolume(ctx context.Context, percent int) error
	SetMute(ctx context.Context, muted bool) error
	Subscribe(ctx context.Context, onEvent func()) error
}

// VolumeController coordinates system volume level and mute state while keeping
// internal volume and mute properties distinct per docs/volume-control-spec.md.
type VolumeController struct {
	cbMu              sync.Mutex
	mu                sync.Mutex
	backend           VolumeBackend
	lastNonZeroVolume int
	hasCachedState    bool
	cachedVolume      int
	cachedMuted       bool
	cachedSinkName    string
	cacheUpdatedAt    time.Time
	stateSeq          uint64
	publishedSeq      uint64
	lastPublished     *transport.VolumeStatePayload
	onChange          func(transport.VolumeStatePayload)
}

func NewVolumeController(backend VolumeBackend, onChange func(transport.VolumeStatePayload)) *VolumeController {
	return &VolumeController{
		backend:           backend,
		lastNonZeroVolume: defaultFallbackVolume,
		onChange:          onChange,
	}
}

func (c *VolumeController) GetState(ctx context.Context) transport.VolumeStatePayload {
	c.mu.Lock()
	defer c.mu.Unlock()

	if errors.Is(ctx.Err(), context.Canceled) {
		return c.cachedOrUnavailableStateLocked()
	}
	state, err := c.readStateLocked(ctx)
	if err != nil {
		if errors.Is(ctx.Err(), context.Canceled) || errors.Is(err, context.Canceled) {
			return c.cachedOrUnavailableStateLocked()
		}
		return c.unavailableStateLocked()
	}
	return state
}

func (c *VolumeController) SetVolume(ctx context.Context, requested int) (transport.VolumeStatePayload, error) {
	clamped := clampVolume(requested)

	c.mu.Lock()
	if c.backend == nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, fmt.Errorf("audio service unavailable")
	}
	var (
		curVol   int
		curMuted bool
		sinkName string
		err      error
	)
	// Fast path for rapid slider drags: reuse recently synced state to avoid spawning
	// 4 sequential pactl read subprocesses before every volume_set.
	if c.hasCachedState && time.Since(c.cacheUpdatedAt) <= volumeCacheTTL {
		curVol = c.cachedVolume
		curMuted = c.cachedMuted
		sinkName = c.cachedSinkName
	} else {
		curVol, curMuted, sinkName, err = c.backend.GetState(ctx)
		if err != nil {
			unavail, seq := c.markUnavailableLocked()
			c.mu.Unlock()
			c.publishIfLatest(seq, unavail)
			return unavail, fmt.Errorf("audio service unavailable: %w", err)
		}
		curVol = clampVolume(curVol)
	}

	if clamped == 0 {
		if curVol > 0 {
			c.lastNonZeroVolume = curVol
		}
		if curVol != 0 {
			if err := c.backend.SetVolume(ctx, 0); err != nil {
				unavail, seq := c.markUnavailableLocked()
				c.mu.Unlock()
				c.publishIfLatest(seq, unavail)
				return unavail, fmt.Errorf("failed to set volume: %w", err)
			}
		}
		if !curMuted {
			if err := c.backend.SetMute(ctx, true); err != nil {
				unavail, seq := c.markUnavailableLocked()
				c.mu.Unlock()
				c.publishIfLatest(seq, unavail)
				return unavail, fmt.Errorf("failed to activate mute: %w", err)
			}
		}
	} else {
		c.lastNonZeroVolume = clamped
		if curMuted {
			if err := c.backend.SetMute(ctx, false); err != nil {
				unavail, seq := c.markUnavailableLocked()
				c.mu.Unlock()
				c.publishIfLatest(seq, unavail)
				return unavail, fmt.Errorf("failed to deactivate mute: %w", err)
			}
		}
		if curVol != clamped {
			if err := c.backend.SetVolume(ctx, clamped); err != nil {
				unavail, seq := c.markUnavailableLocked()
				c.mu.Unlock()
				c.publishIfLatest(seq, unavail)
				return unavail, fmt.Errorf("failed to set volume: %w", err)
			}
		}
	}

	c.updateCacheLocked(clamped, clamped == 0, sinkName)

	next := transport.VolumeStatePayload{
		Volume:            clamped,
		Muted:             clamped == 0,
		Available:         true,
		SinkName:          sinkName,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, next)
	return next, nil
}

func (c *VolumeController) SetMute(ctx context.Context, targetMuted bool) (transport.VolumeStatePayload, error) {
	c.mu.Lock()
	if c.backend == nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, fmt.Errorf("audio service unavailable")
	}
	curVol, curMuted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, fmt.Errorf("audio service unavailable: %w", err)
	}
	curVol = clampVolume(curVol)

	next, err := c.applyMuteLocked(ctx, targetMuted, curVol, curMuted, sinkName)
	if err != nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, err
	}
	c.updateCacheLocked(next.Volume, next.Muted, next.SinkName)
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, next)
	return next, nil
}

func (c *VolumeController) ToggleMute(ctx context.Context) (transport.VolumeStatePayload, error) {
	c.mu.Lock()
	if c.backend == nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, fmt.Errorf("audio service unavailable")
	}
	curVol, curMuted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, fmt.Errorf("audio service unavailable: %w", err)
	}
	curVol = clampVolume(curVol)
	effectivelyMuted := curMuted || curVol == 0

	next, err := c.applyMuteLocked(ctx, !effectivelyMuted, curVol, curMuted, sinkName)
	if err != nil {
		unavail, seq := c.markUnavailableLocked()
		c.mu.Unlock()
		c.publishIfLatest(seq, unavail)
		return unavail, err
	}
	c.updateCacheLocked(next.Volume, next.Muted, next.SinkName)
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, next)
	return next, nil
}

func (c *VolumeController) applyMuteLocked(
	ctx context.Context,
	targetMuted bool,
	curVol int,
	curMuted bool,
	sinkName string,
) (transport.VolumeStatePayload, error) {
	if targetMuted {
		if curVol > 0 {
			c.lastNonZeroVolume = curVol
		}
		if !curMuted {
			if err := c.backend.SetMute(ctx, true); err != nil {
				return transport.VolumeStatePayload{}, fmt.Errorf("failed to mute: %w", err)
			}
		}
		return transport.VolumeStatePayload{
			Volume:            curVol,
			Muted:             true,
			Available:         true,
			SinkName:          sinkName,
			LastNonZeroVolume: c.lastNonZeroVolume,
		}, nil
	}

	// Unmuting: restore saved non-zero volume when current volume is 0 (with 50% fallback).
	targetVol := curVol
	if targetVol == 0 {
		if c.lastNonZeroVolume > 0 {
			targetVol = clampVolume(c.lastNonZeroVolume)
		} else {
			targetVol = defaultFallbackVolume
		}
		if err := c.backend.SetVolume(ctx, targetVol); err != nil {
			return transport.VolumeStatePayload{}, fmt.Errorf("failed to restore volume: %w", err)
		}
	}
	c.lastNonZeroVolume = targetVol
	if curMuted {
		if err := c.backend.SetMute(ctx, false); err != nil {
			return transport.VolumeStatePayload{}, fmt.Errorf("failed to unmute: %w", err)
		}
	}
	return transport.VolumeStatePayload{
		Volume:            targetVol,
		Muted:             false,
		Available:         true,
		SinkName:          sinkName,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}, nil
}

// SyncNow polls the current system audio state and notifies onChange only if changed.
func (c *VolumeController) SyncNow(ctx context.Context) transport.VolumeStatePayload {
	c.mu.Lock()
	if errors.Is(ctx.Err(), context.Canceled) {
		state := c.cachedOrUnavailableStateLocked()
		c.mu.Unlock()
		return state
	}
	state, err := c.readStateLocked(ctx)
	if err != nil {
		if errors.Is(ctx.Err(), context.Canceled) || errors.Is(err, context.Canceled) {
			state = c.cachedOrUnavailableStateLocked()
			c.mu.Unlock()
			return state
		}
		state = c.unavailableStateLocked()
	}
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, state)
	return state
}

// StartWatcher subscribes to external Ubuntu audio changes (keyboard keys, system tray,
// other apps, output device switches) and broadcasts synchronized volume_state snapshots.
func (c *VolumeController) StartWatcher(ctx context.Context) {
	if c.backend == nil {
		return
	}
	go func() {
		triggerCh := make(chan struct{}, 1)
		requestSync := func() {
			select {
			case triggerCh <- struct{}{}:
			default:
			}
		}

		// Debounced sync consumer
		go func() {
			var timer *time.Timer
			var timerC <-chan time.Time
			for {
				select {
				case <-ctx.Done():
					if timer != nil {
						timer.Stop()
					}
					return
				case <-triggerCh:
					if timer == nil {
						timer = time.NewTimer(80 * time.Millisecond)
						timerC = timer.C
					} else {
						if !timer.Stop() {
							select {
							case <-timer.C:
							default:
							}
						}
						timer.Reset(80 * time.Millisecond)
						timerC = timer.C
					}
				case <-timerC:
					timerC = nil
					syncCtx, cancel := context.WithTimeout(ctx, volumeCmdTimeout)
					c.SyncNow(syncCtx)
					cancel()
				}
			}
		}()

		for {
			if ctx.Err() != nil {
				return
			}
			syncCtx, cancel := context.WithTimeout(ctx, volumeCmdTimeout)
			c.SyncNow(syncCtx)
			cancel()

			err := c.backend.Subscribe(ctx, requestSync)
			if ctx.Err() != nil {
				return
			}
			if err != nil {
				syncCtx, cancel := context.WithTimeout(ctx, volumeCmdTimeout)
				c.SyncNow(syncCtx)
				cancel()
			}

			select {
			case <-ctx.Done():
				return
			case <-time.After(2 * time.Second):
			}
		}
	}()
}

func (c *VolumeController) readStateLocked(ctx context.Context) (transport.VolumeStatePayload, error) {
	if c.backend == nil {
		c.hasCachedState = false
		return transport.VolumeStatePayload{}, fmt.Errorf("volume backend unavailable")
	}
	vol, muted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		if !errors.Is(ctx.Err(), context.Canceled) && !errors.Is(err, context.Canceled) {
			c.hasCachedState = false
		}
		return transport.VolumeStatePayload{}, err
	}
	vol = clampVolume(vol)
	if vol > 0 {
		c.lastNonZeroVolume = vol
	}
	effectiveMuted := muted || vol == 0
	c.updateCacheLocked(vol, effectiveMuted, sinkName)
	return transport.VolumeStatePayload{
		Volume:            vol,
		Muted:             effectiveMuted,
		Available:         true,
		SinkName:          sinkName,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}, nil
}

func (c *VolumeController) updateCacheLocked(volume int, muted bool, sinkName string) {
	c.hasCachedState = true
	c.cachedVolume = clampVolume(volume)
	c.cachedMuted = muted
	c.cachedSinkName = sinkName
	c.cacheUpdatedAt = time.Now()
}

func (c *VolumeController) nextSeqLocked() uint64 {
	c.stateSeq++
	return c.stateSeq
}

func (c *VolumeController) publishIfLatest(seq uint64, state transport.VolumeStatePayload) {
	c.cbMu.Lock()
	defer c.cbMu.Unlock()
	c.mu.Lock()
	if seq < c.publishedSeq {
		c.mu.Unlock()
		return
	}
	changed := c.markPublishedLocked(state)
	c.publishedSeq = seq
	cb := c.onChange
	c.mu.Unlock()
	if changed && cb != nil {
		cb(state)
	}
}

func (c *VolumeController) markUnavailableLocked() (transport.VolumeStatePayload, uint64) {
	c.hasCachedState = false
	unavail := c.unavailableStateLocked()
	return unavail, c.nextSeqLocked()
}

func (c *VolumeController) cachedOrUnavailableStateLocked() transport.VolumeStatePayload {
	if c.hasCachedState {
		return transport.VolumeStatePayload{
			Volume:            c.cachedVolume,
			Muted:             c.cachedMuted,
			Available:         true,
			SinkName:          c.cachedSinkName,
			LastNonZeroVolume: c.lastNonZeroVolume,
		}
	}
	return c.unavailableStateLocked()
}

func (c *VolumeController) unavailableStateLocked() transport.VolumeStatePayload {
	return transport.VolumeStatePayload{
		Volume:            0,
		Muted:             true,
		Available:         false,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}
}

func (c *VolumeController) markPublishedLocked(next transport.VolumeStatePayload) bool {
	if c.lastPublished != nil && *c.lastPublished == next {
		return false
	}
	copyVal := next
	c.lastPublished = &copyVal
	return true
}

func clampVolume(v int) int {
	if v < 0 {
		return 0
	}
	if v > 100 {
		return 100
	}
	return v
}

// PactlBackend controls Ubuntu PipeWire/PulseAudio via pactl.
type PactlBackend struct {
	sinkDescMu    sync.RWMutex
	cachedDefSink string
	cachedDesc    string
}

func NewPactlBackend() *PactlBackend {
	return &PactlBackend{}
}

var volumePercentRe = regexp.MustCompile(`(\d+)%`)

func parsePactlVolume(output string) (int, error) {
	matches := volumePercentRe.FindAllStringSubmatch(output, -1)
	if len(matches) == 0 {
		return 0, fmt.Errorf("could not parse volume percentage from %q", strings.TrimSpace(output))
	}
	sum := 0
	for _, m := range matches {
		v, err := strconv.Atoi(m[1])
		if err != nil {
			return 0, err
		}
		sum += v
	}
	return clampVolume(sum / len(matches)), nil
}

func parsePactlMute(output string) (bool, error) {
	lower := strings.ToLower(strings.TrimSpace(output))
	if strings.Contains(lower, "yes") {
		return true, nil
	}
	if strings.Contains(lower, "no") {
		return false, nil
	}
	return false, fmt.Errorf("could not parse mute state from %q", strings.TrimSpace(output))
}

func parseSinkDescription(defaultSinkName, listSinksOutput string) string {
	target := strings.TrimSpace(defaultSinkName)
	if target == "" {
		return ""
	}
	var currentName string
	scanner := bufio.NewScanner(strings.NewReader(listSinksOutput))
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if strings.HasPrefix(line, "Name:") {
			currentName = strings.TrimSpace(strings.TrimPrefix(line, "Name:"))
		} else if strings.HasPrefix(line, "Description:") && currentName == target {
			return strings.TrimSpace(strings.TrimPrefix(line, "Description:"))
		}
	}
	return target
}

func newCommandWithCLocale(ctx context.Context, name string, args ...string) *exec.Cmd {
	cmd := exec.CommandContext(ctx, name, args...)
	cmd.Env = append(os.Environ(), "LC_ALL=C", "LANG=C")
	return cmd
}

func newPactlCommand(ctx context.Context, args ...string) *exec.Cmd {
	return newCommandWithCLocale(ctx, "pactl", args...)
}

func (p *PactlBackend) GetState(ctx context.Context) (int, bool, string, error) {
	var (
		vol      int
		volErr   error
		muted    bool
		muteErr  error
		sinkName string
		wg       sync.WaitGroup
	)

	wg.Add(3)
	go func() {
		defer wg.Done()
		volOut, err := newPactlCommand(ctx, "get-sink-volume", "@DEFAULT_SINK@").CombinedOutput()
		if err != nil {
			volErr = fmt.Errorf("pactl get-sink-volume failed: %w: %s", err, strings.TrimSpace(string(volOut)))
			return
		}
		vol, volErr = parsePactlVolume(string(volOut))
	}()

	go func() {
		defer wg.Done()
		muteOut, err := newPactlCommand(ctx, "get-sink-mute", "@DEFAULT_SINK@").CombinedOutput()
		if err != nil {
			muteErr = fmt.Errorf("pactl get-sink-mute failed: %w: %s", err, strings.TrimSpace(string(muteOut)))
			return
		}
		muted, muteErr = parsePactlMute(string(muteOut))
	}()

	go func() {
		defer wg.Done()
		defOut, err := newPactlCommand(ctx, "get-default-sink").CombinedOutput()
		if err != nil {
			return
		}
		defSink := strings.TrimSpace(string(defOut))
		if defSink == "" {
			return
		}
		p.sinkDescMu.RLock()
		if p.cachedDefSink == defSink && p.cachedDesc != "" {
			sinkName = p.cachedDesc
			p.sinkDescMu.RUnlock()
			return
		}
		p.sinkDescMu.RUnlock()

		if listOut, err := newPactlCommand(ctx, "list", "sinks").CombinedOutput(); err == nil {
			sinkName = parseSinkDescription(defSink, string(listOut))
		} else {
			sinkName = defSink
		}
		p.sinkDescMu.Lock()
		p.cachedDefSink = defSink
		p.cachedDesc = sinkName
		p.sinkDescMu.Unlock()
	}()

	wg.Wait()
	if volErr != nil {
		return 0, true, "", volErr
	}
	if muteErr != nil {
		return 0, true, "", muteErr
	}

	return vol, muted, sinkName, nil
}

func (p *PactlBackend) SetVolume(ctx context.Context, percent int) error {
	out, err := newPactlCommand(ctx, "set-sink-volume", "@DEFAULT_SINK@", fmt.Sprintf("%d%%", clampVolume(percent))).CombinedOutput()
	if err != nil {
		return fmt.Errorf("pactl set-sink-volume failed: %w: %s", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (p *PactlBackend) SetMute(ctx context.Context, muted bool) error {
	val := "0"
	if muted {
		val = "1"
	}
	out, err := newPactlCommand(ctx, "set-sink-mute", "@DEFAULT_SINK@", val).CombinedOutput()
	if err != nil {
		return fmt.Errorf("pactl set-sink-mute failed: %w: %s", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func isMasterVolumePactlEvent(line string) bool {
	lower := strings.ToLower(line)
	if strings.Contains(lower, "on sink-input") {
		return false
	}
	return strings.Contains(lower, "on sink") || strings.Contains(lower, "on server")
}

func (p *PactlBackend) Subscribe(ctx context.Context, onEvent func()) error {
	subCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	cmd := newPactlCommand(subCtx, "subscribe")
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	scanner := bufio.NewScanner(stdout)
	scanner.Buffer(make([]byte, 0, 16*1024), 256*1024)
	for scanner.Scan() {
		// React to sink changes (volume/mute) and server changes (default output device switch),
		// ignoring per-app sink-input events handled by AudioController.
		if isMasterVolumePactlEvent(scanner.Text()) {
			onEvent()
		}
	}
	cancel()
	waitErr := cmd.Wait()
	if ctx.Err() != nil {
		return ctx.Err()
	}
	if scanErr := scanner.Err(); scanErr != nil {
		return scanErr
	}
	return waitErr
}
