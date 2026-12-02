package service

import (
	"bufio"
	"context"
	"fmt"
	"os/exec"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"ubuntu-control-panel/internal/transport"
)

const (
	defaultFallbackVolume = 50
	volumeCmdTimeout      = 3 * time.Second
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
	mu                sync.Mutex
	backend           VolumeBackend
	lastNonZeroVolume int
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

	state, err := c.readStateLocked(ctx)
	if err != nil {
		return transport.VolumeStatePayload{
			Volume:            0,
			Muted:             true,
			Available:         false,
			LastNonZeroVolume: c.lastNonZeroVolume,
		}
	}
	return state
}

func (c *VolumeController) SetVolume(ctx context.Context, requested int) (transport.VolumeStatePayload, error) {
	clamped := clampVolume(requested)

	c.mu.Lock()
	curVol, curMuted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		unavail := c.unavailableStateLocked()
		changed := c.markPublishedLocked(unavail)
		cb := c.onChange
		c.mu.Unlock()
		if changed && cb != nil {
			cb(unavail)
		}
		return unavail, fmt.Errorf("audio service unavailable: %w", err)
	}
	curVol = clampVolume(curVol)

	if clamped == 0 {
		if curVol > 0 {
			c.lastNonZeroVolume = curVol
		}
		if curVol != 0 {
			if err := c.backend.SetVolume(ctx, 0); err != nil {
				c.mu.Unlock()
				return c.unavailableState(), fmt.Errorf("failed to set volume: %w", err)
			}
		}
		if !curMuted {
			if err := c.backend.SetMute(ctx, true); err != nil {
				c.mu.Unlock()
				return c.unavailableState(), fmt.Errorf("failed to activate mute: %w", err)
			}
		}
	} else {
		c.lastNonZeroVolume = clamped
		if curMuted {
			if err := c.backend.SetMute(ctx, false); err != nil {
				c.mu.Unlock()
				return c.unavailableState(), fmt.Errorf("failed to deactivate mute: %w", err)
			}
		}
		if curVol != clamped {
			if err := c.backend.SetVolume(ctx, clamped); err != nil {
				c.mu.Unlock()
				return c.unavailableState(), fmt.Errorf("failed to set volume: %w", err)
			}
		}
	}

	next := transport.VolumeStatePayload{
		Volume:            clamped,
		Muted:             clamped == 0,
		Available:         true,
		SinkName:          sinkName,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}
	changed := c.markPublishedLocked(next)
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(next)
	}
	return next, nil
}

func (c *VolumeController) SetMute(ctx context.Context, targetMuted bool) (transport.VolumeStatePayload, error) {
	c.mu.Lock()
	curVol, curMuted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		unavail := c.unavailableStateLocked()
		changed := c.markPublishedLocked(unavail)
		cb := c.onChange
		c.mu.Unlock()
		if changed && cb != nil {
			cb(unavail)
		}
		return unavail, fmt.Errorf("audio service unavailable: %w", err)
	}
	curVol = clampVolume(curVol)

	next, err := c.applyMuteLocked(ctx, targetMuted, curVol, curMuted, sinkName)
	if err != nil {
		c.mu.Unlock()
		return c.unavailableState(), err
	}
	changed := c.markPublishedLocked(next)
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(next)
	}
	return next, nil
}

func (c *VolumeController) ToggleMute(ctx context.Context) (transport.VolumeStatePayload, error) {
	c.mu.Lock()
	curVol, curMuted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		unavail := c.unavailableStateLocked()
		changed := c.markPublishedLocked(unavail)
		cb := c.onChange
		c.mu.Unlock()
		if changed && cb != nil {
			cb(unavail)
		}
		return unavail, fmt.Errorf("audio service unavailable: %w", err)
	}
	curVol = clampVolume(curVol)
	effectivelyMuted := curMuted || curVol == 0

	next, err := c.applyMuteLocked(ctx, !effectivelyMuted, curVol, curMuted, sinkName)
	if err != nil {
		c.mu.Unlock()
		return c.unavailableState(), err
	}
	changed := c.markPublishedLocked(next)
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(next)
	}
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
	state, err := c.readStateLocked(ctx)
	if err != nil {
		state = c.unavailableStateLocked()
	}
	changed := c.markPublishedLocked(state)
	cb := c.onChange
	c.mu.Unlock()

	if changed && cb != nil {
		cb(state)
	}
	return state
}

// StartWatcher subscribes to external Ubuntu audio changes (keyboard keys, system tray,
// other apps, output device switches) and broadcasts synchronized volume_state snapshots.
func (c *VolumeController) StartWatcher(ctx context.Context) {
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
					} else {
						timer.Reset(80 * time.Millisecond)
					}
					select {
					case <-ctx.Done():
						timer.Stop()
						return
					case <-timer.C:
						syncCtx, cancel := context.WithTimeout(ctx, volumeCmdTimeout)
						c.SyncNow(syncCtx)
						cancel()
					}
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
	vol, muted, sinkName, err := c.backend.GetState(ctx)
	if err != nil {
		return transport.VolumeStatePayload{}, err
	}
	vol = clampVolume(vol)
	if vol > 0 {
		c.lastNonZeroVolume = vol
	}
	effectiveMuted := muted || vol == 0
	return transport.VolumeStatePayload{
		Volume:            vol,
		Muted:             effectiveMuted,
		Available:         true,
		SinkName:          sinkName,
		LastNonZeroVolume: c.lastNonZeroVolume,
	}, nil
}

func (c *VolumeController) unavailableState() transport.VolumeStatePayload {
	c.mu.Lock()
	defer c.mu.Unlock()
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
type PactlBackend struct{}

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

func (p *PactlBackend) GetState(ctx context.Context) (int, bool, string, error) {
	volOut, err := exec.CommandContext(ctx, "pactl", "get-sink-volume", "@DEFAULT_SINK@").CombinedOutput()
	if err != nil {
		return 0, true, "", fmt.Errorf("pactl get-sink-volume failed: %w: %s", err, strings.TrimSpace(string(volOut)))
	}
	vol, err := parsePactlVolume(string(volOut))
	if err != nil {
		return 0, true, "", err
	}

	muteOut, err := exec.CommandContext(ctx, "pactl", "get-sink-mute", "@DEFAULT_SINK@").CombinedOutput()
	if err != nil {
		return 0, true, "", fmt.Errorf("pactl get-sink-mute failed: %w: %s", err, strings.TrimSpace(string(muteOut)))
	}
	muted, err := parsePactlMute(string(muteOut))
	if err != nil {
		return 0, true, "", err
	}

	sinkName := ""
	if defOut, err := exec.CommandContext(ctx, "pactl", "get-default-sink").CombinedOutput(); err == nil {
		defSink := strings.TrimSpace(string(defOut))
		if listOut, err := exec.CommandContext(ctx, "pactl", "list", "sinks").CombinedOutput(); err == nil {
			sinkName = parseSinkDescription(defSink, string(listOut))
		} else {
			sinkName = defSink
		}
	}

	return vol, muted, sinkName, nil
}

func (p *PactlBackend) SetVolume(ctx context.Context, percent int) error {
	out, err := exec.CommandContext(ctx, "pactl", "set-sink-volume", "@DEFAULT_SINK@", fmt.Sprintf("%d%%", clampVolume(percent))).CombinedOutput()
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
	out, err := exec.CommandContext(ctx, "pactl", "set-sink-mute", "@DEFAULT_SINK@", val).CombinedOutput()
	if err != nil {
		return fmt.Errorf("pactl set-sink-mute failed: %w: %s", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (p *PactlBackend) Subscribe(ctx context.Context, onEvent func()) error {
	cmd := exec.CommandContext(ctx, "pactl", "subscribe")
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	scanner := bufio.NewScanner(stdout)
	for scanner.Scan() {
		line := strings.ToLower(scanner.Text())
		// React to sink changes (volume/mute) and server changes (default output device switch).
		if strings.Contains(line, "on sink") || strings.Contains(line, "on server") {
			onEvent()
		}
	}
	return cmd.Wait()
}
