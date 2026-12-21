package service

import (
	"context"
	"encoding/json"
	"errors"
	"sync"
	"testing"

	"aexdeck/internal/transport"
)

type fakeAudioBackend struct {
	mu               sync.Mutex
	snap             AudioSnapshot
	snapErr          error
	setSourceVolErr  error
	setAppVolErr     error
	setAppMuteErr    error
	movedInputs []struct {
		id   int
		sink string
	}
	movedOutputs []struct {
		id     int
		source string
	}
	sourceVolCalls  []int
	sourceMuteCalls []bool
	appVolCalls     []struct {
		id  int
		vol int
	}
	appMuteCalls []struct {
		id    int
		muted bool
	}
}

func (f *fakeAudioBackend) GetSnapshot(_ context.Context) (AudioSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.snapErr != nil {
		return AudioSnapshot{}, f.snapErr
	}
	return f.snap, nil
}

func (f *fakeAudioBackend) SetDefaultSink(_ context.Context, sinkName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.snap.DefaultSinkName = sinkName
	for i := range f.snap.Sinks {
		f.snap.Sinks[i].IsDefault = f.snap.Sinks[i].Name == sinkName
	}
	return nil
}

func (f *fakeAudioBackend) MoveSinkInput(_ context.Context, streamID int, sinkName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.movedInputs = append(f.movedInputs, struct {
		id   int
		sink string
	}{id: streamID, sink: sinkName})
	for i := range f.snap.AppStreams {
		if f.snap.AppStreams[i].ID == streamID {
			f.snap.AppStreams[i].SinkName = sinkName
		}
	}
	return nil
}

func (f *fakeAudioBackend) SetDefaultSource(_ context.Context, sourceName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.snap.DefaultSourceName = sourceName
	for i := range f.snap.Sources {
		isDef := f.snap.Sources[i].Name == sourceName
		f.snap.Sources[i].IsDefault = isDef
		if isDef {
			f.snap.MicVolume = f.snap.Sources[i].Volume
			f.snap.MicMuted = f.snap.Sources[i].Muted
		}
	}
	return nil
}

func (f *fakeAudioBackend) MoveSourceOutput(_ context.Context, outputID int, sourceName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.movedOutputs = append(f.movedOutputs, struct {
		id     int
		source string
	}{id: outputID, source: sourceName})
	return nil
}

func (f *fakeAudioBackend) SetSourceVolume(_ context.Context, sourceName string, percent int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setSourceVolErr != nil {
		return f.setSourceVolErr
	}
	f.sourceVolCalls = append(f.sourceVolCalls, percent)
	f.snap.MicVolume = percent
	for i := range f.snap.Sources {
		if f.snap.Sources[i].Name == sourceName {
			f.snap.Sources[i].Volume = percent
		}
	}
	return nil
}

func (f *fakeAudioBackend) SetSourceMute(_ context.Context, sourceName string, muted bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.sourceMuteCalls = append(f.sourceMuteCalls, muted)
	f.snap.MicMuted = muted
	for i := range f.snap.Sources {
		if f.snap.Sources[i].Name == sourceName {
			f.snap.Sources[i].Muted = muted
		}
	}
	return nil
}

func (f *fakeAudioBackend) SetSinkInputVolume(_ context.Context, streamID int, percent int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setAppVolErr != nil {
		return f.setAppVolErr
	}
	f.appVolCalls = append(f.appVolCalls, struct {
		id  int
		vol int
	}{id: streamID, vol: percent})
	for i := range f.snap.AppStreams {
		if f.snap.AppStreams[i].ID == streamID {
			f.snap.AppStreams[i].Volume = percent
		}
	}
	return nil
}

func (f *fakeAudioBackend) SetSinkInputMute(_ context.Context, streamID int, muted bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setAppMuteErr != nil {
		return f.setAppMuteErr
	}
	f.appMuteCalls = append(f.appMuteCalls, struct {
		id    int
		muted bool
	}{id: streamID, muted: muted})
	for i := range f.snap.AppStreams {
		if f.snap.AppStreams[i].ID == streamID {
			f.snap.AppStreams[i].Muted = muted
		}
	}
	return nil
}

func (f *fakeAudioBackend) Subscribe(ctx context.Context, _ func()) error {
	<-ctx.Done()
	return ctx.Err()
}

func TestParsePactlAudioSnapshotFiltering(t *testing.T) {
	infoJSON := `{"default_sink_name":"usb_sink","default_source_name":"bluez_mic"}`
	sinksJSON := `[
		{"index":1,"name":"usb_sink","description":"USB PnP Audio","state":"RUNNING","mute":false,"volume":{"front-left":{"value_percent":"64%"},"front-right":{"value_percent":"66%"}},"active_port":"analog","ports":[{"name":"analog","description":"Analog","availability":"availability unknown"}]},
		{"index":2,"name":"hdmi_unplugged","description":"HDMI 2","state":"SUSPENDED","mute":false,"volume":{"front-left":{"value_percent":"100%"}},"active_port":"hdmi2","ports":[{"name":"hdmi2","description":"HDMI 2","availability":"not available"}]},
		{"index":3,"name":"bluez_output.78_C1","description":"Galaxy Buds3 FE","state":"SUSPENDED","mute":false,"volume":{"front-left":{"value_percent":"120%"}},"active_port":"headset","ports":[{"name":"headset","description":"Headphones","availability":"available"}]}
	]`
	sourcesJSON := `[
		{"index":10,"name":"usb_sink.monitor","description":"Monitor of USB","mute":false,"volume":{"front-left":{"value_percent":"100%"}},"monitor_source":"usb_sink"},
		{"index":11,"name":"bluez_mic","description":"Galaxy Buds3 FE","mute":false,"volume":{"mono":{"value_percent":"80%"}}},
		{"index":12,"name":"internal_mic","description":"Digital Microphone","mute":true,"volume":{"front-left":{"value_percent":"55%"}}}
	]`
	sinkInputsJSON := `[
		{"index":100,"sink":1,"mute":false,"volume":{"front-left":{"value_percent":"75%"}},"properties":{"application.name":"Google Chrome","application.process.binary":"chrome","media.name":"YouTube"}},
		{"index":101,"sink":1,"mute":false,"volume":{"front-left":{"value_percent":"100%"}},"properties":{"application.name":"GNOME Shell","media.role":"event","media.name":"bell"}}
	]`
	sourceOutputsJSON := `[
		{"index":200,"source":11,"properties":{"application.name":"Google Chrome","media.name":"Meet Call"}},
		{"index":201,"source":11,"properties":{"application.id":"org.PulseAudio.pavucontrol","media.name":"Peak detect"}},
		{"index":202,"source":10,"properties":{"application.name":"OBS Studio","media.name":"Desktop Audio"}}
	]`

	snap, err := parsePactlAudioSnapshot(
		[]byte(infoJSON),
		[]byte(sinksJSON),
		[]byte(sourcesJSON),
		[]byte(sinkInputsJSON),
		[]byte(sourceOutputsJSON),
	)
	if err != nil {
		t.Fatalf("parsePactlAudioSnapshot failed: %v", err)
	}
	if len(snap.Sinks) != 2 {
		t.Fatalf("expected 2 available sinks (unplugged HDMI filtered), got %d: %+v", len(snap.Sinks), snap.Sinks)
	}
	if snap.Sinks[0].Name != "usb_sink" || !snap.Sinks[0].IsDefault || snap.Sinks[0].Volume != 65 {
		t.Fatalf("unexpected default sink: %+v", snap.Sinks[0])
	}
	if snap.Sinks[1].DeviceType != "bluetooth" || snap.Sinks[1].Volume != 100 {
		t.Fatalf("expected clamped bluetooth sink, got %+v", snap.Sinks[1])
	}
	if len(snap.Sources) != 2 {
		t.Fatalf("expected 2 non-monitor sources, got %d: %+v", len(snap.Sources), snap.Sources)
	}
	if !snap.MicAvailable || snap.MicVolume != 80 || snap.MicMuted {
		t.Fatalf("unexpected default mic state: avail=%v vol=%d muted=%v", snap.MicAvailable, snap.MicVolume, snap.MicMuted)
	}
	if len(snap.AppStreams) != 1 || snap.AppStreams[0].AppName != "Google Chrome" || snap.AppStreams[0].StreamName != "YouTube" {
		t.Fatalf("expected 1 non-event stream (Chrome YouTube), got %+v", snap.AppStreams)
	}
	if len(snap.MicActiveApps) != 1 || snap.MicActiveApps[0] != "Google Chrome" {
		t.Fatalf("expected only Google Chrome as mic consumer (pavucontrol & monitor-source OBS filtered), got %+v", snap.MicActiveApps)
	}
	if len(snap.RecordingOutputIDs) != 1 || snap.RecordingOutputIDs[0] != 200 {
		t.Fatalf("expected only physical-mic recording output 200 (monitor output 202 excluded), got %+v", snap.RecordingOutputIDs)
	}
}

func TestAudioControllerOperationsAndMacroDispatch(t *testing.T) {
	fake := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSinkName:    "usb_sink",
			DefaultSourceName:  "bluez_mic",
			MicVolume:          70,
			MicMuted:           false,
			MicAvailable:       true,
			MicActiveApps:      []string{"Google Chrome"},
			RecordingOutputIDs: []int{200},
			Sinks: []transport.AudioSinkPayload{
				{Index: 1, Name: "usb_sink", Description: "USB Audio", DeviceType: "usb", Volume: 60, IsDefault: true},
				{Index: 2, Name: "buds_sink", Description: "Galaxy Buds3 FE", DeviceType: "bluetooth", Volume: 80, IsDefault: false},
			},
			Sources: []transport.AudioSourcePayload{
				{Index: 11, Name: "bluez_mic", Description: "Galaxy Buds3 FE", DeviceType: "bluetooth", Volume: 70, IsDefault: true},
				{Index: 12, Name: "laptop_mic", Description: "Laptop Mic", DeviceType: "mic", Volume: 85, IsDefault: false},
			},
			AppStreams: []transport.AudioAppStreamPayload{
				{ID: 100, AppName: "Google Chrome", StreamName: "YouTube", SinkIndex: 1, SinkName: "usb_sink", Volume: 75, Muted: false},
			},
		},
	}

	var broadcasts []transport.AudioStatePayload
	ctrl := NewAudioController(fake, func(s transport.AudioStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	// 1. Switch default sink moves active playback stream
	raw, err := executeMacroWithServices("audio_set_default_sink", "m1", json.RawMessage(`{"sink_name":"buds_sink"}`), macroControllers{audio: ctrl})
	if err != nil {
		t.Fatalf("audio_set_default_sink failed: %v", err)
	}
	var st transport.AudioStatePayload
	if err := json.Unmarshal([]byte(raw), &st); err != nil {
		t.Fatalf("unmarshal audio_state: %v", err)
	}
	if st.DefaultSinkName != "buds_sink" {
		t.Fatalf("expected default sink buds_sink, got %q", st.DefaultSinkName)
	}
	if len(fake.movedInputs) != 1 || fake.movedInputs[0].id != 100 || fake.movedInputs[0].sink != "buds_sink" {
		t.Fatalf("expected active stream 100 moved to buds_sink, got %+v", fake.movedInputs)
	}

	// 2. Per-app output routing back to usb_sink
	if _, err := executeMacroWithServices("audio_move_app_sink", "m2", json.RawMessage(`{"stream_id":100,"sink_name":"usb_sink"}`), macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_move_app_sink failed: %v", err)
	}
	if fake.snap.AppStreams[0].SinkName != "usb_sink" {
		t.Fatalf("expected app stream 100 routed to usb_sink")
	}

	// 3. Per-app volume & mute
	if _, err := executeMacroWithServices("audio_set_app_volume", "m3", json.RawMessage(`{"stream_id":100,"volume":45}`), macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_set_app_volume failed: %v", err)
	}
	if fake.snap.AppStreams[0].Volume != 45 {
		t.Fatalf("expected app stream volume 45, got %d", fake.snap.AppStreams[0].Volume)
	}
	if _, err := executeMacroWithServices("audio_set_app_mute", "m4", json.RawMessage(`{"stream_id":100,"muted":true}`), macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_set_app_mute failed: %v", err)
	}
	if !fake.snap.AppStreams[0].Muted {
		t.Fatalf("expected app stream muted")
	}

	// 4. Mic mute toggle & mic volume auto-unmute
	if _, err := executeMacroWithServices("audio_toggle_mic_mute", "m5", nil, macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_toggle_mic_mute failed: %v", err)
	}
	if !fake.snap.MicMuted {
		t.Fatalf("expected mic muted after toggle")
	}
	if _, err := executeMacroWithServices("audio_set_mic_volume", "m6", json.RawMessage(`{"volume":90}`), macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_set_mic_volume failed: %v", err)
	}
	if fake.snap.MicMuted || fake.snap.MicVolume != 90 {
		t.Fatalf("expected mic unmuted at 90%%, got muted=%v vol=%d", fake.snap.MicMuted, fake.snap.MicVolume)
	}

	// 5. Switch default source moves active recording output
	if _, err := executeMacroWithServices("audio_set_default_source", "m7", json.RawMessage(`{"source_name":"laptop_mic"}`), macroControllers{audio: ctrl}); err != nil {
		t.Fatalf("audio_set_default_source failed: %v", err)
	}
	if len(fake.movedOutputs) != 1 || fake.movedOutputs[0].id != 200 || fake.movedOutputs[0].source != "laptop_mic" {
		t.Fatalf("expected recording output 200 moved to laptop_mic, got %+v", fake.movedOutputs)
	}

	// 6. Invalid sink/stream rejected cleanly
	if _, err := ctrl.SetDefaultSink(context.Background(), "nonexistent_sink", true); err == nil {
		t.Errorf("expected error for invalid sink")
	}
	if _, err := ctrl.MoveAppSink(context.Background(), 9999, "usb_sink"); err == nil {
		t.Errorf("expected error for invalid stream ID")
	}
	if len(broadcasts) == 0 {
		t.Errorf("expected audio_state broadcasts on state changes")
	}
}

func TestAudioControllerRefreshErrorClearsStaleCache(t *testing.T) {
	fake := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSinkName: "usb_sink",
			Sinks: []transport.AudioSinkPayload{
				{Index: 1, Name: "usb_sink", Description: "USB Audio", IsDefault: true},
			},
		},
	}
	ctrl := NewAudioController(fake, nil)
	ctx := context.Background()

	// Warm cache with available state.
	st := ctrl.GetState(ctx)
	if !st.Available {
		t.Fatalf("expected initial state available")
	}

	// Simulate PipeWire/PulseAudio going down during Refresh.
	fake.mu.Lock()
	fake.snapErr = errors.New("connection refused")
	fake.mu.Unlock()

	refreshed := ctrl.Refresh(ctx)
	if refreshed.Available {
		t.Fatalf("expected Refresh to return Available=false on error")
	}

	// Subsequent GetState must NOT return stale cached Available=true!
	after := ctrl.GetState(ctx)
	if after.Available {
		t.Fatalf("expected GetState after Refresh error to return Available=false, got %+v", after)
	}
}

func TestAudioControllerPublishIfChangedDropsStaleGen(t *testing.T) {
	var published []string
	ctrl := NewAudioController(&fakeAudioBackend{}, func(s transport.AudioStatePayload) {
		published = append(published, s.DefaultSinkName)
	})

	ctrl.mu.Lock()
	ctrl.appliedSeq = 2
	ctrl.mu.Unlock()

	// Stale generation (1 < 2) must be dropped and must not pollute lastPublishedJSON.
	ctrl.publishIfChanged(1, transport.AudioStatePayload{Available: true, DefaultSinkName: "stale_sink"})
	if len(published) != 0 {
		t.Fatalf("expected stale gen publish to be dropped, got %v", published)
	}

	// Current generation (2 == 2) publishes normally.
	ctrl.publishIfChanged(2, transport.AudioStatePayload{Available: true, DefaultSinkName: "fresh_sink"})
	if len(published) != 1 || published[0] != "fresh_sink" {
		t.Fatalf("expected fresh_sink publish, got %v", published)
	}
}

func TestAudioControllerPropagatesRestoreAndAutoMuteErrors(t *testing.T) {
	ctx := context.Background()

	// 1. Unmute mic from 0% fails when restoring mic volume fails.
	fakeMic := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSourceName: "usb_mic",
			MicAvailable:      true,
			MicVolume:         0,
			MicMuted:          true,
		},
		setSourceVolErr: errors.New("pactl set-source-volume failed"),
	}
	ctrlMic := NewAudioController(fakeMic, nil)
	if _, err := ctrlMic.SetMicMute(ctx, false); err == nil {
		t.Fatalf("expected error when restoring mic volume fails on unmute")
	}

	// 2. Setting app volume to 0% fails when auto-mute fails.
	fakeAppMute := &fakeAudioBackend{
		snap: AudioSnapshot{
			AppStreams: []transport.AudioAppStreamPayload{
				{ID: 42, AppName: "Spotify", Volume: 50, Muted: false},
			},
		},
		setAppMuteErr: errors.New("pactl set-sink-input-mute failed"),
	}
	ctrlAppMute := NewAudioController(fakeAppMute, nil)
	if _, err := ctrlAppMute.SetAppVolume(ctx, 42, 0); err == nil {
		t.Fatalf("expected error when auto-muting app stream at 0%% fails")
	}

	// 3. Unmuting app stream at 0% fails when restoring app volume fails.
	fakeAppVol := &fakeAudioBackend{
		snap: AudioSnapshot{
			AppStreams: []transport.AudioAppStreamPayload{
				{ID: 42, AppName: "Spotify", Volume: 0, Muted: true},
			},
		},
		setAppVolErr: errors.New("pactl set-sink-input-volume failed"),
	}
	ctrlAppVol := NewAudioController(fakeAppVol, nil)
	if _, err := ctrlAppVol.SetAppMute(ctx, 42, false); err == nil {
		t.Fatalf("expected error when restoring app volume from 0%% fails on unmute")
	}
}

func TestMacroAudioSetDefaultSinkSyncsVolumeController(t *testing.T) {
	fakeAudio := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSinkName: "speakers",
			Sinks: []transport.AudioSinkPayload{
				{Index: 1, Name: "speakers", Description: "Speakers", IsDefault: true},
				{Index: 2, Name: "headphones", Description: "Headphones", IsDefault: false},
			},
		},
	}
	fakeVol := &fakeVolumeBackend{volume: 45, muted: false, sinkName: "Speakers"}
	audioCtrl := NewAudioController(fakeAudio, nil)
	var syncedStates []transport.VolumeStatePayload
	volCtrl := NewVolumeController(fakeVol, func(s transport.VolumeStatePayload) {
		syncedStates = append(syncedStates, s)
	})

	// Warm volume cache with old sink.
	_ = volCtrl.GetState(context.Background())

	// Simulate backend now reporting the new sink after switch.
	fakeVol.mu.Lock()
	fakeVol.sinkName = "Headphones"
	fakeVol.volume = 70
	fakeVol.mu.Unlock()

	if _, err := executeMacroWithServices(
		"audio_set_default_sink",
		"m-sync",
		json.RawMessage(`{"sink_name":"headphones"}`),
		macroControllers{audio: audioCtrl, volume: volCtrl},
	); err != nil {
		t.Fatalf("audio_set_default_sink failed: %v", err)
	}
	if len(syncedStates) == 0 || syncedStates[len(syncedStates)-1].SinkName != "Headphones" {
		t.Fatalf("expected VolumeController to sync immediately after sink switch, got %+v", syncedStates)
	}
}

func TestAudioControllerRefreshCanceledPreservesCachedState(t *testing.T) {
	fake := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSinkName: "speakers",
			MicVolume:       75,
			MicAvailable:    true,
			Sinks: []transport.AudioSinkPayload{
				{Index: 1, Name: "speakers", Description: "Speakers", IsDefault: true},
			},
		},
	}
	var broadcasts []transport.AudioStatePayload
	ctrl := NewAudioController(fake, func(s transport.AudioStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	// Warm healthy cache.
	initial := ctrl.Refresh(context.Background())
	if !initial.Available || initial.DefaultSinkName != "speakers" {
		t.Fatalf("expected healthy audio state, got %+v", initial)
	}
	beforeCount := len(broadcasts)

	// 1. Pre-canceled context must return preserved cached state without broadcasting.
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	gotPre := ctrl.Refresh(canceledCtx)
	if !gotPre.Available || gotPre.DefaultSinkName != "speakers" {
		t.Fatalf("expected pre-canceled Refresh to preserve cached state, got %+v", gotPre)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on canceled Refresh, count went %d -> %d", beforeCount, len(broadcasts))
	}

	// 2. Backend returning context.Canceled must also preserve cached state.
	fake.mu.Lock()
	fake.snapErr = context.Canceled
	fake.mu.Unlock()
	gotErr := ctrl.Refresh(context.Background())
	if !gotErr.Available || gotErr.DefaultSinkName != "speakers" {
		t.Fatalf("expected context.Canceled from backend to preserve cached state, got %+v", gotErr)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on backend context.Canceled, count went %d -> %d", beforeCount, len(broadcasts))
	}

	// Cached GetState must still report healthy state.
	cached := ctrl.GetState(context.Background())
	if !cached.Available || cached.DefaultSinkName != "speakers" {
		t.Fatalf("expected GetState to remain healthy after canceled Refresh, got %+v", cached)
	}
}
