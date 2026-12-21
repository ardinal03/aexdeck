package service

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	"aexdeck/internal/transport"
)

const (
	audioCmdTimeout      = 4 * time.Second
	audioEventDebounce   = 120 * time.Millisecond
	audioWatcherRetryDelay = 3 * time.Second
)

// AudioSnapshot is the raw PipeWire/PulseAudio state read from AudioBackend.
type AudioSnapshot struct {
	DefaultSinkName    string
	DefaultSourceName  string
	MicVolume          int
	MicMuted           bool
	MicAvailable       bool
	MicActiveApps      []string
	RecordingOutputIDs []int
	Sinks              []transport.AudioSinkPayload
	Sources            []transport.AudioSourcePayload
	AppStreams         []transport.AudioAppStreamPayload
}

// AudioBackend abstracts PipeWire/PulseAudio mixer queries, commands, and event subscriptions.
type AudioBackend interface {
	GetSnapshot(ctx context.Context) (AudioSnapshot, error)
	SetDefaultSink(ctx context.Context, sinkName string) error
	MoveSinkInput(ctx context.Context, streamID int, sinkName string) error
	SetDefaultSource(ctx context.Context, sourceName string) error
	MoveSourceOutput(ctx context.Context, outputID int, sourceName string) error
	SetSourceVolume(ctx context.Context, sourceName string, percent int) error
	SetSourceMute(ctx context.Context, sourceName string, muted bool) error
	SetSinkInputVolume(ctx context.Context, streamID int, percent int) error
	SetSinkInputMute(ctx context.Context, streamID int, muted bool) error
	Subscribe(ctx context.Context, onEvent func()) error
}

// AudioController manages PipeWire/PulseAudio output switching, microphone control,
// and per-application volume mixing with event-driven real-time synchronization.
type AudioController struct {
	opMu              sync.Mutex
	publishMu         sync.Mutex
	mu                sync.Mutex
	backend           AudioBackend
	onChange          func(transport.AudioStatePayload)
	lastNonZeroMicVol int
	hasCached         bool
	refreshSeq        uint64
	appliedSeq        uint64
	cachedSnap        AudioSnapshot
	cachedPayload     transport.AudioStatePayload
	lastPublishedJSON string
}

func NewAudioController(backend AudioBackend, onChange func(transport.AudioStatePayload)) *AudioController {
	return &AudioController{
		backend:           backend,
		onChange:          onChange,
		lastNonZeroMicVol: defaultFallbackVolume,
	}
}

func (c *AudioController) GetState(ctx context.Context) transport.AudioStatePayload {
	c.mu.Lock()
	if c.hasCached {
		out := cloneAudioState(c.cachedPayload)
		c.mu.Unlock()
		return out
	}
	c.mu.Unlock()
	return c.Refresh(ctx)
}

func (c *AudioController) Refresh(ctx context.Context) transport.AudioStatePayload {
	if c.backend == nil {
		return unavailableAudioState()
	}
	if errors.Is(ctx.Err(), context.Canceled) {
		c.mu.Lock()
		defer c.mu.Unlock()
		if c.hasCached {
			return cloneAudioState(c.cachedPayload)
		}
		return unavailableAudioState()
	}
	c.mu.Lock()
	c.refreshSeq++
	gen := c.refreshSeq
	c.mu.Unlock()

	snap, err := c.backend.GetSnapshot(ctx)
	if err != nil {
		if errors.Is(ctx.Err(), context.Canceled) || errors.Is(err, context.Canceled) {
			c.mu.Lock()
			defer c.mu.Unlock()
			if c.hasCached {
				return cloneAudioState(c.cachedPayload)
			}
			return unavailableAudioState()
		}
		unavail := unavailableAudioState()
		c.mu.Lock()
		if gen < c.appliedSeq {
			out := cloneAudioState(c.cachedPayload)
			c.mu.Unlock()
			return out
		}
		c.appliedSeq = gen
		c.hasCached = false
		c.cachedPayload = unavail
		c.mu.Unlock()
		c.publishIfChanged(gen, unavail)
		return unavail
	}

	c.mu.Lock()
	if gen < c.appliedSeq {
		out := cloneAudioState(c.cachedPayload)
		c.mu.Unlock()
		return out
	}
	c.appliedSeq = gen
	if snap.MicAvailable && snap.MicVolume > 0 {
		c.lastNonZeroMicVol = clampVolume(snap.MicVolume)
	}
	payload := buildAudioPayload(snap)
	c.hasCached = true
	c.cachedSnap = snap
	c.cachedPayload = payload
	out := cloneAudioState(payload)
	c.mu.Unlock()

	c.publishIfChanged(gen, out)
	return out
}

func (c *AudioController) SetDefaultSink(ctx context.Context, sinkName string, moveStreams bool) (transport.AudioStatePayload, error) {
	target := strings.TrimSpace(sinkName)
	if target == "" {
		return c.GetState(ctx), fmt.Errorf("sink_name is required")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	if !hasSink(snap.Sinks, target) {
		return c.GetState(ctx), fmt.Errorf("audio output %q is not available", target)
	}

	if err := c.backend.SetDefaultSink(ctx, target); err != nil {
		return c.Refresh(ctx), fmt.Errorf("set default sink: %w", err)
	}

	if moveStreams {
		for _, stream := range snap.AppStreams {
			if stream.SinkName != target {
				_ = c.backend.MoveSinkInput(ctx, stream.ID, target)
			}
		}
	}

	return c.Refresh(ctx), nil
}

func (c *AudioController) SetDefaultSource(ctx context.Context, sourceName string, moveStreams bool) (transport.AudioStatePayload, error) {
	target := strings.TrimSpace(sourceName)
	if target == "" {
		return c.GetState(ctx), fmt.Errorf("source_name is required")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	if !hasSource(snap.Sources, target) {
		return c.GetState(ctx), fmt.Errorf("audio input %q is not available", target)
	}

	if err := c.backend.SetDefaultSource(ctx, target); err != nil {
		return c.Refresh(ctx), fmt.Errorf("set default source: %w", err)
	}

	if moveStreams {
		for _, recID := range snap.RecordingOutputIDs {
			_ = c.backend.MoveSourceOutput(ctx, recID, target)
		}
	}

	return c.Refresh(ctx), nil
}

func (c *AudioController) SetMicVolume(ctx context.Context, requested int) (transport.AudioStatePayload, error) {
	clamped := clampVolume(requested)

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	if !snap.MicAvailable || strings.TrimSpace(snap.DefaultSourceName) == "" {
		return c.GetState(ctx), fmt.Errorf("no microphone available")
	}
	targetSource := snap.DefaultSourceName

	if clamped == 0 {
		c.mu.Lock()
		if snap.MicVolume > 0 {
			c.lastNonZeroMicVol = clampVolume(snap.MicVolume)
		}
		c.mu.Unlock()
		if err := c.backend.SetSourceVolume(ctx, targetSource, 0); err != nil {
			return c.Refresh(ctx), fmt.Errorf("set mic volume: %w", err)
		}
		if !snap.MicMuted {
			if err := c.backend.SetSourceMute(ctx, targetSource, true); err != nil {
				return c.Refresh(ctx), fmt.Errorf("mute mic: %w", err)
			}
		}
	} else {
		c.mu.Lock()
		c.lastNonZeroMicVol = clamped
		c.mu.Unlock()
		if snap.MicMuted {
			if err := c.backend.SetSourceMute(ctx, targetSource, false); err != nil {
				return c.Refresh(ctx), fmt.Errorf("unmute mic: %w", err)
			}
		}
		if err := c.backend.SetSourceVolume(ctx, targetSource, clamped); err != nil {
			return c.Refresh(ctx), fmt.Errorf("set mic volume: %w", err)
		}
	}

	return c.Refresh(ctx), nil
}

func (c *AudioController) SetMicMute(ctx context.Context, muted bool) (transport.AudioStatePayload, error) {
	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	return c.setMicMuteWithSnapLocked(ctx, snap, muted)
}

func (c *AudioController) ToggleMicMute(ctx context.Context) (transport.AudioStatePayload, error) {
	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	effectivelyMuted := snap.MicMuted || snap.MicVolume == 0
	return c.setMicMuteWithSnapLocked(ctx, snap, !effectivelyMuted)
}

func (c *AudioController) setMicMuteWithSnapLocked(ctx context.Context, snap AudioSnapshot, muted bool) (transport.AudioStatePayload, error) {
	if !snap.MicAvailable || strings.TrimSpace(snap.DefaultSourceName) == "" {
		return c.GetState(ctx), fmt.Errorf("no microphone available")
	}
	targetSource := snap.DefaultSourceName

	if muted {
		c.mu.Lock()
		if snap.MicVolume > 0 {
			c.lastNonZeroMicVol = clampVolume(snap.MicVolume)
		}
		c.mu.Unlock()
		if err := c.backend.SetSourceMute(ctx, targetSource, true); err != nil {
			return c.Refresh(ctx), fmt.Errorf("mute mic: %w", err)
		}
	} else {
		if snap.MicVolume == 0 {
			c.mu.Lock()
			restore := c.lastNonZeroMicVol
			c.mu.Unlock()
			if restore <= 0 {
				restore = defaultFallbackVolume
			}
			if err := c.backend.SetSourceVolume(ctx, targetSource, restore); err != nil {
				return c.Refresh(ctx), fmt.Errorf("restore mic volume: %w", err)
			}
		}
		if err := c.backend.SetSourceMute(ctx, targetSource, false); err != nil {
			return c.Refresh(ctx), fmt.Errorf("unmute mic: %w", err)
		}
	}

	return c.Refresh(ctx), nil
}

func (c *AudioController) SetAppVolume(ctx context.Context, streamID int, requested int) (transport.AudioStatePayload, error) {
	if streamID < 0 {
		return c.GetState(ctx), fmt.Errorf("invalid stream_id")
	}
	clamped := clampVolume(requested)

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	stream, ok := findAppStream(snap.AppStreams, streamID)
	if !ok {
		return c.GetState(ctx), fmt.Errorf("audio stream %d is no longer active", streamID)
	}

	if clamped == 0 {
		if err := c.backend.SetSinkInputVolume(ctx, streamID, 0); err != nil {
			return c.Refresh(ctx), fmt.Errorf("set app volume: %w", err)
		}
		if !stream.Muted {
			if err := c.backend.SetSinkInputMute(ctx, streamID, true); err != nil {
				return c.Refresh(ctx), fmt.Errorf("mute app stream: %w", err)
			}
		}
	} else {
		if stream.Muted {
			if err := c.backend.SetSinkInputMute(ctx, streamID, false); err != nil {
				return c.Refresh(ctx), fmt.Errorf("unmute app stream: %w", err)
			}
		}
		if err := c.backend.SetSinkInputVolume(ctx, streamID, clamped); err != nil {
			return c.Refresh(ctx), fmt.Errorf("set app volume: %w", err)
		}
	}

	return c.Refresh(ctx), nil
}

func (c *AudioController) SetAppMute(ctx context.Context, streamID int, muted bool) (transport.AudioStatePayload, error) {
	if streamID < 0 {
		return c.GetState(ctx), fmt.Errorf("invalid stream_id")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	stream, ok := findAppStream(snap.AppStreams, streamID)
	if !ok {
		return c.GetState(ctx), fmt.Errorf("audio stream %d is no longer active", streamID)
	}
	if !muted && stream.Volume == 0 {
		if err := c.backend.SetSinkInputVolume(ctx, streamID, defaultFallbackVolume); err != nil {
			return c.Refresh(ctx), fmt.Errorf("restore app volume: %w", err)
		}
	}
	if err := c.backend.SetSinkInputMute(ctx, streamID, muted); err != nil {
		return c.Refresh(ctx), fmt.Errorf("set app mute: %w", err)
	}
	return c.Refresh(ctx), nil
}

func (c *AudioController) MoveAppSink(ctx context.Context, streamID int, sinkName string) (transport.AudioStatePayload, error) {
	target := strings.TrimSpace(sinkName)
	if streamID < 0 || target == "" {
		return c.GetState(ctx), fmt.Errorf("stream_id and sink_name are required")
	}

	c.opMu.Lock()
	defer c.opMu.Unlock()

	snap, err := c.ensureFreshSnapshot(ctx)
	if err != nil {
		return unavailableAudioState(), fmt.Errorf("audio service unavailable: %w", err)
	}
	if _, ok := findAppStream(snap.AppStreams, streamID); !ok {
		return c.GetState(ctx), fmt.Errorf("audio stream %d is no longer active", streamID)
	}
	if !hasSink(snap.Sinks, target) {
		return c.GetState(ctx), fmt.Errorf("audio output %q is not available", target)
	}
	if err := c.backend.MoveSinkInput(ctx, streamID, target); err != nil {
		return c.Refresh(ctx), fmt.Errorf("move app stream: %w", err)
	}
	return c.Refresh(ctx), nil
}

func (c *AudioController) StartWatcher(ctx context.Context) {
	if c.backend == nil {
		return
	}
	go func() {
		triggerCh := make(chan struct{}, 1)
		requestRefresh := func() {
			select {
			case triggerCh <- struct{}{}:
			default:
			}
		}

		// Debounced event consumer (zero background polling).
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
						timer = time.NewTimer(audioEventDebounce)
						timerC = timer.C
					} else {
						if !timer.Stop() {
							select {
							case <-timer.C:
							default:
							}
						}
						timer.Reset(audioEventDebounce)
						timerC = timer.C
					}
				case <-timerC:
					timerC = nil
					syncCtx, cancel := context.WithTimeout(ctx, audioCmdTimeout)
					c.Refresh(syncCtx)
					cancel()
				}
			}
		}()

		for {
			if ctx.Err() != nil {
				return
			}
			syncCtx, cancel := context.WithTimeout(ctx, audioCmdTimeout)
			c.Refresh(syncCtx)
			cancel()

			_ = c.backend.Subscribe(ctx, requestRefresh)
			if ctx.Err() != nil {
				return
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(audioWatcherRetryDelay):
			}
		}
	}()
}

func (c *AudioController) ensureFreshSnapshot(ctx context.Context) (AudioSnapshot, error) {
	if c.backend == nil {
		return AudioSnapshot{}, fmt.Errorf("audio backend unavailable")
	}
	return c.backend.GetSnapshot(ctx)
}

func (c *AudioController) publishIfChanged(gen uint64, state transport.AudioStatePayload) {
	encoded, err := json.Marshal(state)
	if err != nil {
		return
	}
	sig := string(encoded)

	c.publishMu.Lock()
	defer c.publishMu.Unlock()

	c.mu.Lock()
	if gen < c.appliedSeq || c.lastPublishedJSON == sig {
		c.mu.Unlock()
		return
	}
	c.lastPublishedJSON = sig
	cb := c.onChange
	c.mu.Unlock()

	if cb != nil {
		cb(cloneAudioState(state))
	}
}

func buildAudioPayload(snap AudioSnapshot) transport.AudioStatePayload {
	sinks := snap.Sinks
	if sinks == nil {
		sinks = []transport.AudioSinkPayload{}
	}
	sources := snap.Sources
	if sources == nil {
		sources = []transport.AudioSourcePayload{}
	}
	streams := snap.AppStreams
	if streams == nil {
		streams = []transport.AudioAppStreamPayload{}
	}
	micApps := snap.MicActiveApps
	if micApps == nil {
		micApps = []string{}
	}
	return transport.AudioStatePayload{
		Available:         true,
		DefaultSinkName:   snap.DefaultSinkName,
		DefaultSourceName: snap.DefaultSourceName,
		MicVolume:         clampVolume(snap.MicVolume),
		MicMuted:          snap.MicMuted,
		MicAvailable:      snap.MicAvailable,
		MicInUse:          len(micApps) > 0,
		MicActiveApps:     micApps,
		Sinks:             sinks,
		Sources:           sources,
		AppStreams:        streams,
	}
}

func unavailableAudioState() transport.AudioStatePayload {
	return transport.AudioStatePayload{
		Available:     false,
		MicActiveApps: []string{},
		Sinks:         []transport.AudioSinkPayload{},
		Sources:       []transport.AudioSourcePayload{},
		AppStreams:    []transport.AudioAppStreamPayload{},
	}
}

func cloneAudioState(in transport.AudioStatePayload) transport.AudioStatePayload {
	out := in
	out.MicActiveApps = append([]string(nil), in.MicActiveApps...)
	if out.MicActiveApps == nil {
		out.MicActiveApps = []string{}
	}
	out.Sinks = append([]transport.AudioSinkPayload(nil), in.Sinks...)
	if out.Sinks == nil {
		out.Sinks = []transport.AudioSinkPayload{}
	}
	out.Sources = append([]transport.AudioSourcePayload(nil), in.Sources...)
	if out.Sources == nil {
		out.Sources = []transport.AudioSourcePayload{}
	}
	out.AppStreams = append([]transport.AudioAppStreamPayload(nil), in.AppStreams...)
	if out.AppStreams == nil {
		out.AppStreams = []transport.AudioAppStreamPayload{}
	}
	return out
}

func hasSink(sinks []transport.AudioSinkPayload, name string) bool {
	for _, s := range sinks {
		if s.Name == name {
			return true
		}
	}
	return false
}

func hasSource(sources []transport.AudioSourcePayload, name string) bool {
	for _, s := range sources {
		if s.Name == name {
			return true
		}
	}
	return false
}

func findAppStream(streams []transport.AudioAppStreamPayload, id int) (transport.AudioAppStreamPayload, bool) {
	for _, s := range streams {
		if s.ID == id {
			return s, true
		}
	}
	return transport.AudioAppStreamPayload{}, false
}
