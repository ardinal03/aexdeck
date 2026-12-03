package service

import (
	"context"
	"encoding/hex"
	"sync"
	"testing"
	"time"

	"golang.org/x/sys/unix"
	"ubuntu-control-panel/internal/transport"
)

func buildTestGalaxyBudsFrame(msgID byte, payload []byte) []byte {
	msgAndPayload := make([]byte, 1+len(payload))
	msgAndPayload[0] = msgID
	copy(msgAndPayload[1:], payload)

	crc := crc16CCITT(msgAndPayload)
	bodyLen := len(msgAndPayload) + 2

	frame := make([]byte, 0, 3+bodyLen+1)
	frame = append(frame, galaxyBudsFrameSOM)
	frame = append(frame, byte(bodyLen&0xFF), byte((bodyLen>>8)&0x03))
	frame = append(frame, msgAndPayload...)
	frame = append(frame, byte(crc&0xFF), byte((crc>>8)&0xFF))
	frame = append(frame, galaxyBudsFrameEOM)
	return frame
}

func TestParseGalaxyBudsFrames_RealCapturedBuds3FEPacket(t *testing.T) {
	// Real EXTENDED_STATUS_UPDATED (0x61) packet captured from Galaxy Buds3 FE (SM-R420):
	// L=100% (in_open_case), R=100% (wearing), Case=38%
	rawHex := "fd3f0061000b6464010131260000df2202005b015b0103000499000404100001000000000000000000000000000000000000000001020000000001010000010027c3dd"
	raw, err := hex.DecodeString(rawHex)
	if err != nil {
		t.Fatalf("decode hex: %v", err)
	}

	// Prepend noise bytes and append a partial trailing frame to verify resync + remainder.
	stream := append([]byte{0x00, 0xFF, 0xFD, 0x01, 0x00}, raw...)
	stream = append(stream, 0xFD, 0x10, 0x00)

	frames, rem := parseGalaxyBudsFrames(stream)
	if len(frames) != 1 {
		t.Fatalf("expected 1 valid frame, got %d", len(frames))
	}
	if frames[0].MsgID != galaxyBudsMsgExtendedStatusUpdated {
		t.Fatalf("expected MsgID 0x61, got 0x%02x", frames[0].MsgID)
	}
	if len(rem) != 3 || rem[0] != 0xFD {
		t.Fatalf("expected 3-byte trailing partial frame, got %x", rem)
	}

	snap, ok := decodeGalaxyBudsBatteryFrame("78:c1:1d:c0:83:4c", frames[0], GalaxyBudsBatterySnapshot{}, false, 1796290500)
	if !ok {
		t.Fatalf("expected frame decode to succeed")
	}
	if snap.LeftPercent != 100 || snap.RightPercent != 100 || snap.CasePercent != 38 {
		t.Fatalf("unexpected percentages: L=%d R=%d Case=%d", snap.LeftPercent, snap.RightPercent, snap.CasePercent)
	}
	if snap.CaseStale {
		t.Fatalf("expected live case reading to have CaseStale=false")
	}
	if snap.LeftPlacement != "in_open_case" || snap.RightPlacement != "wearing" {
		t.Fatalf("unexpected placements: L=%q R=%q", snap.LeftPlacement, snap.RightPlacement)
	}
}

func TestDecodeGalaxyBudsBatteryFrame_StatusUpdatedAndLastKnownCase(t *testing.T) {
	mac := "78:c1:1d:c0:83:4c"

	// 1. Live STATUS_UPDATED (0x60) with L=82% (in_open_case + charging), R=90% (wearing), Case=45% (charging)
	// chargingStatus: 0x10 (L) | 0x01 (Case) = 0x11
	f1 := galaxyBudsFrame{
		MsgID:   galaxyBudsMsgStatusUpdated,
		Payload: []byte{0x0b, 82, 90, 0x01, 0x01, 0x31, 45, 0x11},
	}
	s1, ok := decodeGalaxyBudsBatteryFrame(mac, f1, GalaxyBudsBatterySnapshot{}, false, 1000)
	if !ok {
		t.Fatalf("expected s1 decode ok")
	}
	if s1.LeftPercent != 82 || !s1.LeftCharging || s1.LeftPlacement != "charging" {
		t.Fatalf("unexpected left state: %+v", s1)
	}
	if s1.RightPercent != 90 || s1.RightCharging || s1.RightPlacement != "wearing" {
		t.Fatalf("unexpected right state: %+v", s1)
	}
	if s1.CasePercent != 45 || !s1.CaseCharging || s1.CaseStale || s1.CaseUpdatedAt != 1000 {
		t.Fatalf("unexpected case state: %+v", s1)
	}

	// 2. Both buds removed from case & worn (placement 0x11), firmware reports Case=101 (unavailable)
	// Should retain last-known Case=45%, CaseStale=true, CaseCharging=false, CaseUpdatedAt=1000.
	f2 := galaxyBudsFrame{
		MsgID:   galaxyBudsMsgStatusUpdated,
		Payload: []byte{0x0b, 81, 88, 0x01, 0x01, 0x11, 101, 0x00},
	}
	s2, ok := decodeGalaxyBudsBatteryFrame(mac, f2, s1, true, 1060)
	if !ok {
		t.Fatalf("expected s2 decode ok")
	}
	if s2.LeftPercent != 81 || s2.RightPercent != 88 {
		t.Fatalf("unexpected bud percentages: %+v", s2)
	}
	if s2.CasePercent != 45 || !s2.CaseStale || s2.CaseCharging || s2.CaseUpdatedAt != 1000 {
		t.Fatalf("expected preserved last-known case 45%% (stale=true, charging=false, ts=1000), got: %+v", s2)
	}

	// 3. Re-opening case reports fresh Case=44% -> clears CaseStale and updates timestamp.
	f3 := galaxyBudsFrame{
		MsgID:   galaxyBudsMsgStatusUpdated,
		Payload: []byte{0x0b, 80, 88, 0x01, 0x01, 0x31, 44, 0x00},
	}
	s3, ok := decodeGalaxyBudsBatteryFrame(mac, f3, s2, true, 1120)
	if !ok {
		t.Fatalf("expected s3 decode ok")
	}
	if s3.CasePercent != 44 || s3.CaseStale || s3.CaseUpdatedAt != 1120 {
		t.Fatalf("expected fresh case 44%% (stale=false, ts=1120), got: %+v", s3)
	}

	// 4. Single earbud mode (Left disconnected: placement 0, battery 0; Right wearing: 77%, case unavailable 101)
	f4 := galaxyBudsFrame{
		MsgID:   galaxyBudsMsgStatusUpdated,
		Payload: []byte{0x0b, 0, 77, 0x00, 0x00, 0x01, 101, 0x00},
	}
	s4, ok := decodeGalaxyBudsBatteryFrame(mac, f4, s3, true, 1180)
	if !ok {
		t.Fatalf("expected s4 decode ok")
	}
	if s4.LeftPercent != -1 || s4.RightPercent != 77 {
		t.Fatalf("expected left unavailable (-1) and right 77, got L=%d R=%d", s4.LeftPercent, s4.RightPercent)
	}
	if s4.CasePercent != 44 || !s4.CaseStale {
		t.Fatalf("expected case retained as stale 44%%, got %+v", s4)
	}
}

func TestParseSDPToolRFCOMMChannelAndMAC(t *testing.T) {
	sdpOutput := `
Service Name: Handsfree
Protocol Descriptor List:
  "L2CAP" (0x0100)
  "RFCOMM" (0x0003)
    Channel: 2

Service Name: GEARMANAGER
Service RecHandle: 0xffffffff
Service Class ID List:
  UUID 128: 2e73a4ad-332d-41fc-90e2-16bef06523f2
Protocol Descriptor List:
  "L2CAP" (0x0100)
  "RFCOMM" (0x0003)
    Channel: 27
Profile Descriptor List:
  "" (0x2e73a4ad-332d-41fc-90e2-16bef06523f2)
    Version: 0x0102
`
	ch, ok := parseSDPToolRFCOMMChannel(sdpOutput, galaxyBudsSppNewUUID)
	if !ok || ch != 27 {
		t.Fatalf("expected channel 27, got ch=%d ok=%v", ch, ok)
	}
	if _, ok := parseSDPToolRFCOMMChannel(sdpOutput, "00001102-0000-1000-8000-00805f9b34fd"); ok {
		t.Fatalf("expected non-matching UUID to return ok=false")
	}

	addr, err := parseRFCOMMMAC("78:C1:1D:C0:83:4C")
	if err != nil {
		t.Fatalf("parseRFCOMMMAC failed: %v", err)
	}
	want := [6]uint8{0x4C, 0x83, 0xC0, 0x1D, 0xC1, 0x78}
	if addr != want {
		t.Fatalf("parseRFCOMMMAC got %x, want %x", addr, want)
	}
}

type fakeGalaxyBudsProvider struct {
	mu             sync.Mutex
	snapshots      map[string]GalaxyBudsBatterySnapshot
	reconcileCalls int
	refreshCalls   int
	onUpdate       func()
}

func (f *fakeGalaxyBudsProvider) Start(_ context.Context) {}

func (f *fakeGalaxyBudsProvider) Reconcile(_ []BlueZDeviceSnapshot) {
	f.mu.Lock()
	f.reconcileCalls++
	f.mu.Unlock()
}

func (f *fakeGalaxyBudsProvider) Refresh(_ context.Context, _ []BlueZDeviceSnapshot) {
	f.mu.Lock()
	f.refreshCalls++
	f.mu.Unlock()
}

func (f *fakeGalaxyBudsProvider) GetSnapshots() map[string]GalaxyBudsBatterySnapshot {
	f.mu.Lock()
	defer f.mu.Unlock()
	out := make(map[string]GalaxyBudsBatterySnapshot, len(f.snapshots))
	for k, v := range f.snapshots {
		out[k] = v
	}
	return out
}

func (f *fakeGalaxyBudsProvider) SetOnUpdate(fn func()) {
	f.mu.Lock()
	f.onUpdate = fn
	f.mu.Unlock()
}

func TestBuildBatteryStateWithBuds_MergesComponentsAndSuppressesMissingHint(t *testing.T) {
	mac := "78:c1:1d:c0:83:4c"
	bluez := []BlueZDeviceSnapshot{
		{
			ObjectPath: "/org/bluez/hci0/dev_78_C1_1D_C0_83_4C",
			Address:    "78:C1:1D:C0:83:4C",
			Name:       "Galaxy Buds3 FE",
			Alias:      "Galaxy Buds3 FE",
			Icon:       "audio-headset",
			Connected:  true,
			UUIDs:      []string{galaxyBudsSppNewUUID},
			HasBattery: false, // Even without BlueZ Battery1, RFCOMM should supply full data!
		},
	}
	buds := map[string]GalaxyBudsBatterySnapshot{
		mac: {
			MAC:            mac,
			LeftPercent:    92,
			RightPercent:   87,
			CasePercent:    38,
			CaseStale:      true,
			LeftPlacement:  "wearing",
			RightPlacement: "wearing",
			UpdatedAt:      1796290500,
			CaseUpdatedAt:  1796290400,
		},
	}

	state := buildBatteryStateWithBuds(nil, nil, bluez, nil, false, buds)
	if state.BlueZHint.Show {
		t.Fatalf("expected bluez_hint.show=false when Galaxy Buds RFCOMM supplies battery")
	}
	if len(state.Devices) != 1 {
		t.Fatalf("expected 1 device, got %d", len(state.Devices))
	}
	dev := state.Devices[0]
	if dev.ID != "bt:"+mac || dev.Percentage != 87 || dev.Source != "galaxybuds" {
		t.Fatalf("unexpected merged buds device: %+v", dev)
	}
	if len(dev.Components) != 3 {
		t.Fatalf("expected 3 components (L/R/Case), got %d", len(dev.Components))
	}
	if dev.Components[0].ID != "left" || dev.Components[0].Percentage != 92 || !dev.Components[0].Available {
		t.Errorf("unexpected left component: %+v", dev.Components[0])
	}
	if dev.Components[1].ID != "right" || dev.Components[1].Percentage != 87 || !dev.Components[1].Available {
		t.Errorf("unexpected right component: %+v", dev.Components[1])
	}
	if dev.Components[2].ID != "case" || dev.Components[2].Percentage != 38 || !dev.Components[2].Stale || !dev.Components[2].Available {
		t.Errorf("unexpected case component: %+v", dev.Components[2])
	}
}

func TestBatteryController_BroadcastsWhenGalaxyBudsCaseChanges(t *testing.T) {
	mac := "78:c1:1d:c0:83:4c"
	backend := &fakeBatteryBackend{
		bluezDevices: []BlueZDeviceSnapshot{
			{
				ObjectPath:        "/org/bluez/hci0/dev_78_C1_1D_C0_83_4C",
				Address:           "78:C1:1D:C0:83:4C",
				Alias:             "Galaxy Buds3 FE",
				Icon:              "audio-headset",
				Connected:         true,
				UUIDs:             []string{galaxyBudsSppNewUUID},
				HasBattery:        true,
				BatteryPercentage: 100,
			},
		},
		bluezExp:         true,
		subscribeTrigger: make(chan struct{}, 4),
	}
	buds := &fakeGalaxyBudsProvider{
		snapshots: map[string]GalaxyBudsBatterySnapshot{
			mac: {
				MAC:          mac,
				LeftPercent:  100,
				RightPercent: 100,
				CasePercent:  38,
				UpdatedAt:    1000,
			},
		},
	}

	broadcastCh := make(chan transport.BatteryStatePayload, 8)
	ctrl := NewBatteryController(backend, func(state transport.BatteryStatePayload) {
		broadcastCh <- state
	})
	ctrl.SetGalaxyBudsProvider(buds)

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ctrl.StartWatcher(ctx)

	select {
	case st := <-broadcastCh:
		if len(st.Devices) != 1 || len(st.Devices[0].Components) != 3 || st.Devices[0].Components[2].Percentage != 38 {
			t.Fatalf("unexpected initial buds state: %+v", st)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timed out waiting for initial buds broadcast")
	}

	// Simulate case battery change (38% -> 37%) firing provider onUpdate callback
	buds.mu.Lock()
	snap := buds.snapshots[mac]
	snap.CasePercent = 37
	buds.snapshots[mac] = snap
	cb := buds.onUpdate
	buds.mu.Unlock()
	if cb == nil {
		t.Fatal("expected StartWatcher to register Galaxy Buds onUpdate callback")
	}
	cb()

	select {
	case st := <-broadcastCh:
		if len(st.Devices) != 1 || st.Devices[0].Components[2].Percentage != 37 {
			t.Fatalf("expected case update broadcast (37%%), got: %+v", st)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timed out waiting for updated case broadcast")
	}
}

func TestParseGalaxyBudsFrames_SyntheticFrameRoundTrip(t *testing.T) {
	frameBytes := buildTestGalaxyBudsFrame(galaxyBudsMsgStatusUpdated, []byte{0x0b, 65, 70, 0x01, 0x01, 0x11, 55, 0x00})
	frames, rem := parseGalaxyBudsFrames(frameBytes)
	if len(frames) != 1 || len(rem) != 0 {
		t.Fatalf("expected 1 frame and 0 remainder, got %d frames, %d rem", len(frames), len(rem))
	}
	if frames[0].MsgID != galaxyBudsMsgStatusUpdated || len(frames[0].Payload) != 8 {
		t.Fatalf("unexpected synthetic frame: %+v", frames[0])
	}
}

func TestGalaxyBudsReadLoopCancelUsesShutdownWithoutPrematureClose(t *testing.T) {
	mac := "78:c1:1d:c0:83:4c"
	for iter := 0; iter < 5; iter++ {
		fds, err := unix.Socketpair(unix.AF_UNIX, unix.SOCK_STREAM|unix.SOCK_CLOEXEC, 0)
		if err != nil {
			t.Fatalf("Socketpair failed: %v", err)
		}

		conn := &rfcommConn{fd: fds[0]}
		monitor := NewGalaxyBudsBatteryMonitor()
		ctx, cancel := context.WithCancel(context.Background())
		sess := &galaxyBudsSession{
			mac:     mac,
			sppUUID: galaxyBudsSppNewUUID,
			cancel:  cancel,
			retryCh: make(chan struct{}, 1),
			readyCh: make(chan struct{}),
		}
		monitor.mu.Lock()
		monitor.sessions[mac] = sess
		monitor.mu.Unlock()

		doneCh := make(chan bool, 1)
		go func() {
			gotValid, _ := monitor.readLoop(ctx, sess, conn)
			doneCh <- gotValid
		}()

		// Send one valid frame so readLoop is active and then blocks waiting for next read.
		frame := buildTestGalaxyBudsFrame(galaxyBudsMsgStatusUpdated, []byte{0x0b, 85, 80, 0x01, 0x01, 0x11, 50, 0x00})
		if _, err := unix.Write(fds[1], frame); err != nil {
			cancel()
			_ = unix.Close(fds[1])
			_ = conn.Close()
			t.Fatalf("write frame failed: %v", err)
		}

		select {
		case <-sess.readyCh:
		case <-time.After(2 * time.Second):
			cancel()
			_ = unix.Close(fds[1])
			_ = conn.Close()
			t.Fatal("timed out waiting for frame to be processed")
		}

		// Cancel context while readLoop is blocked in unix.Read.
		cancel()

		select {
		case gotValid := <-doneCh:
			if !gotValid {
				_ = unix.Close(fds[1])
				_ = conn.Close()
				t.Fatal("expected gotValid=true before cancellation")
			}
		case <-time.After(2 * time.Second):
			_ = unix.Close(fds[1])
			_ = conn.Close()
			t.Fatal("readLoop did not unblock promptly on cancellation")
		}

		// fd must STILL be open until the owning goroutine explicitly calls conn.Close().
		if _, err := unix.FcntlInt(uintptr(fds[0]), unix.F_GETFD, 0); err != nil {
			_ = unix.Close(fds[1])
			_ = conn.Close()
			t.Fatalf("fd %d was closed prematurely during readLoop cancel: %v", fds[0], err)
		}

		if err := conn.Close(); err != nil {
			_ = unix.Close(fds[1])
			t.Fatalf("conn.Close failed: %v", err)
		}
		// Calling Close/Shutdown again must be safe and idempotent.
		conn.Shutdown()
		if err := conn.Close(); err != nil {
			_ = unix.Close(fds[1])
			t.Fatalf("second conn.Close failed: %v", err)
		}
		_ = unix.Close(fds[1])
	}
}

func TestGalaxyBudsChannelCacheNotPoisonedAndEvictsOnDisconnect(t *testing.T) {
	mac := "78:c1:1d:c0:83:4c"
	monitor := NewGalaxyBudsBatteryMonitor()

	// 1. Transient SDP failure must return fallback 27 WITHOUT poisoning channelCache.
	sdpCalls := 0
	monitor.resolveChannelFn = func(_ context.Context, _ string, _ string) (uint8, bool) {
		sdpCalls++
		if sdpCalls == 1 {
			return 0, false
		}
		return 15, true
	}

	ch, ok := monitor.resolveAndCacheChannel(context.Background(), mac, galaxyBudsSppLegacyUUID)
	if ok || ch != galaxyBudsDefaultRFCOMMChannel {
		t.Fatalf("expected fallback (27, false) on SDP failure, got (%d, %v)", ch, ok)
	}
	monitor.mu.Lock()
	_, cached := monitor.channelCache[mac]
	monitor.mu.Unlock()
	if cached {
		t.Fatalf("transient SDP failure must NOT populate channelCache")
	}

	// 2. Subsequent genuine SDP resolution caches channel 15.
	ch, ok = monitor.resolveAndCacheChannel(context.Background(), mac, galaxyBudsSppLegacyUUID)
	if !ok || ch != 15 {
		t.Fatalf("expected genuine SDP channel (15, true), got (%d, %v)", ch, ok)
	}
	monitor.mu.Lock()
	cachedCh := monitor.channelCache[mac]
	monitor.mu.Unlock()
	if cachedCh != 15 {
		t.Fatalf("expected channel 15 cached, got %d", cachedCh)
	}

	// 3. Disconnecting the device in Reconcile evicts channelCache[mac].
	monitor.mu.Lock()
	monitor.sessions[mac] = &galaxyBudsSession{mac: mac, cancel: func() {}}
	monitor.mu.Unlock()
	monitor.Reconcile(nil)

	monitor.mu.Lock()
	_, stillCached := monitor.channelCache[mac]
	monitor.mu.Unlock()
	if stillCached {
		t.Fatalf("expected channelCache entry evicted on disconnect in Reconcile")
	}
}
