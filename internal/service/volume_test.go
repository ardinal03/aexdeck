package service

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"sync"
	"testing"

	"aexdeck/internal/transport"
)

type fakeVolumeBackend struct {
	mu             sync.Mutex
	volume         int
	muted          bool
	sinkName       string
	err            error
	getStateCalls  int
	setVolumeCalls []int
	setMuteCalls   []bool
}

func (f *fakeVolumeBackend) GetState(_ context.Context) (int, bool, string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.getStateCalls++
	if f.err != nil {
		return 0, true, "", f.err
	}
	return f.volume, f.muted, f.sinkName, nil
}

func (f *fakeVolumeBackend) SetVolume(_ context.Context, percent int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.err != nil {
		return f.err
	}
	f.volume = percent
	f.setVolumeCalls = append(f.setVolumeCalls, percent)
	return nil
}

func (f *fakeVolumeBackend) SetMute(_ context.Context, muted bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.err != nil {
		return f.err
	}
	f.muted = muted
	f.setMuteCalls = append(f.setMuteCalls, muted)
	return nil
}

func (f *fakeVolumeBackend) Subscribe(ctx context.Context, _ func()) error {
	<-ctx.Done()
	return ctx.Err()
}

func TestParsePactlOutputs(t *testing.T) {
	vol, err := parsePactlVolume("Volume: front-left: 7207 /  11% / -57.52 dB,   front-right: 7207 /  11% / -57.52 dB\n        balance 0.00\n")
	if err != nil || vol != 11 {
		t.Fatalf("expected 11, got vol=%d err=%v", vol, err)
	}
	over, err := parsePactlVolume("Volume: front-left: 98304 / 150% / 10.57 dB")
	if err != nil || over != 100 {
		t.Fatalf("expected clamped 100, got vol=%d err=%v", over, err)
	}

	muted, err := parsePactlMute("Mute: yes\n")
	if err != nil || !muted {
		t.Fatalf("expected muted=true, got %v err=%v", muted, err)
	}
	muted, err = parsePactlMute("Mute: no\n")
	if err != nil || muted {
		t.Fatalf("expected muted=false, got %v err=%v", muted, err)
	}

	desc := parseSinkDescription(
		"alsa_output.usb-0c76",
		"\tName: alsa_output.hdmi\n\tDescription: HDMI Out\n\tName: alsa_output.usb-0c76\n\tDescription: USB PnP Audio Device\n",
	)
	if desc != "USB PnP Audio Device" {
		t.Fatalf("expected USB PnP Audio Device, got %q", desc)
	}
}

func TestVolumeControllerRules(t *testing.T) {
	ctx := context.Background()
	fake := &fakeVolumeBackend{volume: 60, muted: false, sinkName: "Speakers"}
	var broadcasts []transport.VolumeStatePayload
	ctrl := NewVolumeController(fake, func(s transport.VolumeStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	// Setting volume to 0 must save 60 and activate mute.
	s, err := ctrl.SetVolume(ctx, 0)
	if err != nil {
		t.Fatalf("SetVolume(0) error: %v", err)
	}
	if s.Volume != 0 || !s.Muted || s.LastNonZeroVolume != 60 {
		t.Fatalf("unexpected state after SetVolume(0): %+v", s)
	}

	// Unmuting after volume 0 must restore 60 and deactivate mute.
	s, err = ctrl.ToggleMute(ctx)
	if err != nil {
		t.Fatalf("ToggleMute() error: %v", err)
	}
	if s.Volume != 60 || s.Muted {
		t.Fatalf("expected restore to 60 unmuted, got %+v", s)
	}

	// Setting same volume again must not issue redundant backend commands.
	prevVolCalls := len(fake.setVolumeCalls)
	prevMuteCalls := len(fake.setMuteCalls)
	_, err = ctrl.SetVolume(ctx, 60)
	if err != nil {
		t.Fatalf("SetVolume(60) error: %v", err)
	}
	if len(fake.setVolumeCalls) != prevVolCalls || len(fake.setMuteCalls) != prevMuteCalls {
		t.Fatalf("expected no redundant backend calls for unchanged volume")
	}

	// Explicit mute preserves hardware volume separately, then moving slider > 0 unmutes automatically.
	s, err = ctrl.ToggleMute(ctx)
	if err != nil || !s.Muted || s.Volume != 60 {
		t.Fatalf("expected muted with preserved volume 60, got %+v err=%v", s, err)
	}
	s, err = ctrl.SetVolume(ctx, 35)
	if err != nil || s.Muted || s.Volume != 35 {
		t.Fatalf("expected auto-unmute at 35, got %+v err=%v", s, err)
	}
}

func TestVolumeControllerFallbackAndUnavailable(t *testing.T) {
	ctx := context.Background()
	fake := &fakeVolumeBackend{volume: 0, muted: true, sinkName: "Headphones"}
	ctrl := NewVolumeController(fake, nil)
	ctrl.lastNonZeroVolume = 0

	// Unmuting when previous volume was 0 must fall back to 50%.
	s, err := ctrl.ToggleMute(ctx)
	if err != nil {
		t.Fatalf("ToggleMute() error: %v", err)
	}
	if s.Volume != 50 || s.Muted {
		t.Fatalf("expected 50%% fallback unmuted, got %+v", s)
	}

	// Audio service unavailable must not crash and must return Available=false.
	fake.err = errors.New("connection refused")
	unavail := ctrl.GetState(ctx)
	if unavail.Available {
		t.Fatalf("expected Available=false when backend fails, got %+v", unavail)
	}

	// Macro execution route returns JSON state cleanly.
	fake.err = nil
	fake.volume = 42
	fake.muted = false
	out, err := executeMacroWithVolume("volume_get", "m1", nil, ctrl)
	if err != nil {
		t.Fatalf("volume_get macro failed: %v", err)
	}
	var decoded transport.VolumeStatePayload
	if err := json.Unmarshal([]byte(out), &decoded); err != nil {
		t.Fatalf("invalid json output %q: %v", out, err)
	}
	if decoded.Volume != 42 || decoded.Muted || !decoded.Available || decoded.SinkName != "Headphones" {
		t.Fatalf("unexpected decoded macro state: %+v", decoded)
	}
}

func TestVolumeControllerRapidSetVolumeUsesWarmCacheFastPath(t *testing.T) {
	ctx := context.Background()
	fake := &fakeVolumeBackend{volume: 50, muted: false, sinkName: "Speakers"}
	ctrl := NewVolumeController(fake, nil)

	// Warm initial state via GetState.
	_ = ctrl.GetState(ctx)
	if fake.getStateCalls != 1 {
		t.Fatalf("expected 1 GetState call, got %d", fake.getStateCalls)
	}

	// Rapid consecutive SetVolume calls must NOT re-query GetState on every step.
	for _, target := range []int{55, 65, 80, 40, 25} {
		s, err := ctrl.SetVolume(ctx, target)
		if err != nil {
			t.Fatalf("SetVolume(%d) error: %v", target, err)
		}
		if s.Volume != target || s.Muted || s.SinkName != "Speakers" {
			t.Fatalf("unexpected state after SetVolume(%d): %+v", target, s)
		}
	}
	if fake.getStateCalls != 1 {
		t.Fatalf("expected rapid SetVolume calls to reuse warm cache (1 GetState), got %d", fake.getStateCalls)
	}
}

func TestPactlCommandForcesCLocale(t *testing.T) {
	t.Setenv("LC_ALL", "de_DE.UTF-8")
	t.Setenv("LANG", "fr_FR.UTF-8")

	cmd := newPactlCommand(context.Background(), "get-sink-mute", "@DEFAULT_SINK@")
	var lastLCAll, lastLang string
	for _, kv := range cmd.Env {
		if strings.HasPrefix(kv, "LC_ALL=") {
			lastLCAll = kv
		}
		if strings.HasPrefix(kv, "LANG=") {
			lastLang = kv
		}
	}
	if lastLCAll != "LC_ALL=C" {
		t.Fatalf("expected effective LC_ALL=C in pactl cmd.Env, got %q", lastLCAll)
	}
	if lastLang != "LANG=C" {
		t.Fatalf("expected effective LANG=C in pactl cmd.Env, got %q", lastLang)
	}
}

func TestVolumeControllerNilBackendAndMuteErrorClearsCache(t *testing.T) {
	ctx := context.Background()

	// Nil backend must not panic on any controller method.
	nilCtrl := NewVolumeController(nil, nil)
	if st := nilCtrl.GetState(ctx); st.Available {
		t.Fatalf("expected Available=false for nil backend GetState")
	}
	if st := nilCtrl.SyncNow(ctx); st.Available {
		t.Fatalf("expected Available=false for nil backend SyncNow")
	}
	if _, err := nilCtrl.SetVolume(ctx, 50); err == nil {
		t.Fatalf("expected error for nil backend SetVolume")
	}
	if _, err := nilCtrl.SetMute(ctx, true); err == nil {
		t.Fatalf("expected error for nil backend SetMute")
	}
	if _, err := nilCtrl.ToggleMute(ctx); err == nil {
		t.Fatalf("expected error for nil backend ToggleMute")
	}
	nilCtrl.StartWatcher(ctx)

	// SetMute / ToggleMute backend failure must invalidate hasCachedState so SetVolume won't use stale cache.
	fake := &fakeVolumeBackend{volume: 55, muted: false, sinkName: "Speakers"}
	ctrl := NewVolumeController(fake, nil)
	_ = ctrl.GetState(ctx) // warm cache

	fake.mu.Lock()
	fake.err = errors.New("pipewire disconnected")
	fake.mu.Unlock()

	if _, err := ctrl.SetMute(ctx, true); err == nil {
		t.Fatalf("expected SetMute to fail when backend is down")
	}
	if _, err := ctrl.SetVolume(ctx, 55); err == nil {
		t.Fatalf("expected SetVolume after SetMute error to re-query backend and fail, not reuse stale cache")
	}

	// Recover, warm cache again, then fail via ToggleMute.
	fake.mu.Lock()
	fake.err = nil
	fake.mu.Unlock()
	_ = ctrl.GetState(ctx)

	fake.mu.Lock()
	fake.err = errors.New("pipewire disconnected")
	fake.mu.Unlock()
	if _, err := ctrl.ToggleMute(ctx); err == nil {
		t.Fatalf("expected ToggleMute to fail when backend is down")
	}
	if _, err := ctrl.SetVolume(ctx, 55); err == nil {
		t.Fatalf("expected SetVolume after ToggleMute error to re-query backend and fail, not reuse stale cache")
	}
}

func TestIsMasterVolumePactlEventExcludesSinkInput(t *testing.T) {
	if !isMasterVolumePactlEvent("Event 'change' on sink #52") {
		t.Errorf("expected sink event to match")
	}
	if !isMasterVolumePactlEvent("Event 'change' on server #0") {
		t.Errorf("expected server event to match")
	}
	if isMasterVolumePactlEvent("Event 'change' on sink-input #109") {
		t.Errorf("expected sink-input event to be excluded")
	}
	if isMasterVolumePactlEvent("Event 'new' on sink-input #12") {
		t.Errorf("expected new sink-input event to be excluded")
	}
	if isMasterVolumePactlEvent("Event 'change' on source #3") {
		t.Errorf("expected source event to be excluded")
	}
}

func TestVolumeControllerSyncNowCanceledPreservesCachedState(t *testing.T) {
	fake := &fakeVolumeBackend{volume: 65, muted: false, sinkName: "Speakers"}
	var broadcasts []transport.VolumeStatePayload
	ctrl := NewVolumeController(fake, func(s transport.VolumeStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	initial := ctrl.SyncNow(context.Background())
	if !initial.Available || initial.Volume != 65 || initial.SinkName != "Speakers" {
		t.Fatalf("expected healthy volume state, got %+v", initial)
	}
	beforeCount := len(broadcasts)

	// 1. Pre-canceled context preserves cached state and does not broadcast.
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	gotPre := ctrl.SyncNow(canceledCtx)
	if !gotPre.Available || gotPre.Volume != 65 || gotPre.SinkName != "Speakers" {
		t.Fatalf("expected pre-canceled SyncNow to preserve cached state, got %+v", gotPre)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on canceled SyncNow, count went %d -> %d", beforeCount, len(broadcasts))
	}

	// 2. Backend returning context.Canceled preserves cached state and hasCachedState.
	fake.mu.Lock()
	fake.err = context.Canceled
	fake.mu.Unlock()
	gotErr := ctrl.SyncNow(context.Background())
	if !gotErr.Available || gotErr.Volume != 65 || gotErr.SinkName != "Speakers" {
		t.Fatalf("expected backend context.Canceled to preserve cached state, got %+v", gotErr)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on backend context.Canceled, count went %d -> %d", beforeCount, len(broadcasts))
	}

	ctrl.mu.Lock()
	stillCached := ctrl.hasCachedState
	ctrl.mu.Unlock()
	if !stillCached {
		t.Fatalf("expected hasCachedState to remain true after context.Canceled")
	}
}
