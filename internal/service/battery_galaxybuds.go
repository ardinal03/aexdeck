package service

import (
	"bufio"
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"log"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/sys/unix"
)

const (
	// Samsung Galaxy Buds SPP / GEARMANAGER control UUIDs (RFCOMM).
	galaxyBudsSppNewUUID    = "2e73a4ad-332d-41fc-90e2-16bef06523f2"
	galaxyBudsSppLegacyUUID = "00001102-0000-1000-8000-00805f9b34fd"

	galaxyBudsDefaultRFCOMMChannel uint8 = 27

	galaxyBudsFrameSOM byte = 0xFD
	galaxyBudsFrameEOM byte = 0xDD

	galaxyBudsMsgStatusUpdated         byte = 0x60
	galaxyBudsMsgExtendedStatusUpdated byte = 0x61

	galaxyBudsPlacementDisconnected uint8 = 0
	galaxyBudsPlacementWearing      uint8 = 1
	galaxyBudsPlacementIdle         uint8 = 2
	galaxyBudsPlacementInOpenCase   uint8 = 3
	galaxyBudsPlacementInClosedCase uint8 = 4
	galaxyBudsPlacementCharging     uint8 = 5

	galaxyBudsSDPTimeout               = 4 * time.Second
	galaxyBudsDialTimeout              = 5 * time.Second
	galaxyBudsReadTimeout              = 1500 * time.Millisecond
	galaxyBudsFastPathMaxSilentTimeout = 4
	galaxyBudsMinRetryBackoff          = 3 * time.Second
	galaxyBudsMaxRetryBackoff          = 30 * time.Second
	galaxyBudsRefreshWaitLimit         = 2 * time.Second
	galaxyBudsMaxFrameBufSize          = 16 * 1024
)

// GalaxyBudsBatterySnapshot holds per-earbud and charging-case telemetry parsed from
// Samsung's RFCOMM SPP status frames (0x60 STATUS_UPDATED / 0x61 EXTENDED_STATUS_UPDATED).
type GalaxyBudsBatterySnapshot struct {
	MAC            string
	LeftPercent    int // 0..100, or -1 if unavailable
	RightPercent   int // 0..100, or -1 if unavailable
	CasePercent    int // 0..100, or -1 if never reported in this session
	CaseStale      bool
	LeftCharging   bool
	RightCharging  bool
	CaseCharging   bool
	LeftPlacement  string
	RightPlacement string
	UpdatedAt      int64
	CaseUpdatedAt  int64
}

// GalaxyBudsBatteryProvider abstracts live Galaxy Buds RFCOMM monitoring for BatteryController.
type GalaxyBudsBatteryProvider interface {
	Start(ctx context.Context)
	Reconcile(devices []BlueZDeviceSnapshot)
	Refresh(ctx context.Context, devices []BlueZDeviceSnapshot)
	GetSnapshots() map[string]GalaxyBudsBatterySnapshot
	SetOnUpdate(fn func())
}

type galaxyBudsFrame struct {
	MsgID    byte
	IsResp   bool
	IsFrag   bool
	Payload  []byte
	RawCRC16 uint16
}

type galaxyBudsSession struct {
	mac        string
	sppUUID    string
	cancel     context.CancelFunc
	retryCh    chan struct{}
	readyCh    chan struct{}
	readyOnce  sync.Once
	connected  bool
	hasReading bool
}

// GalaxyBudsBatteryMonitor maintains lightweight RFCOMM reader sessions for connected
// Samsung Galaxy Buds peripherals and preserves last-known charging case levels while connected.
type GalaxyBudsBatteryMonitor struct {
	mu           sync.Mutex
	parentCtx    context.Context
	onUpdate     func()
	sessions     map[string]*galaxyBudsSession
	snapshots    map[string]GalaxyBudsBatterySnapshot
	channelCache map[string]uint8

	// Injectable hooks for tests.
	resolveChannelFn func(ctx context.Context, mac, sppUUID string) (uint8, bool)
	dialRFCOMMFn     func(ctx context.Context, mac string, channel uint8) (*rfcommConn, error)
	nowFn            func() time.Time
}

func NewGalaxyBudsBatteryMonitor() *GalaxyBudsBatteryMonitor {
	return &GalaxyBudsBatteryMonitor{
		parentCtx:        context.Background(),
		sessions:         make(map[string]*galaxyBudsSession),
		snapshots:        make(map[string]GalaxyBudsBatterySnapshot),
		channelCache:     make(map[string]uint8),
		resolveChannelFn: resolveGalaxyBudsRFCOMMChannel,
		dialRFCOMMFn:     dialGalaxyBudsRFCOMM,
		nowFn:            time.Now,
	}
}

func (m *GalaxyBudsBatteryMonitor) Start(ctx context.Context) {
	m.mu.Lock()
	m.parentCtx = ctx
	m.mu.Unlock()

	go func() {
		<-ctx.Done()
		m.mu.Lock()
		for mac, sess := range m.sessions {
			sess.cancel()
			delete(m.sessions, mac)
			delete(m.snapshots, mac)
			delete(m.channelCache, mac)
		}
		m.mu.Unlock()
	}()
}

func (m *GalaxyBudsBatteryMonitor) SetOnUpdate(fn func()) {
	m.mu.Lock()
	m.onUpdate = fn
	m.mu.Unlock()
}

func (m *GalaxyBudsBatteryMonitor) GetSnapshots() map[string]GalaxyBudsBatterySnapshot {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make(map[string]GalaxyBudsBatterySnapshot, len(m.snapshots))
	for k, v := range m.snapshots {
		out[k] = v
	}
	return out
}

// Reconcile starts RFCOMM monitors for newly connected Galaxy Buds and stops/clears
// sessions (including cached last-known case levels) for disconnected ones.
func (m *GalaxyBudsBatteryMonitor) Reconcile(devices []BlueZDeviceSnapshot) {
	desired := make(map[string]string) // mac -> sppUUID
	for _, dev := range devices {
		if !dev.Connected {
			continue
		}
		sppUUID, ok := matchGalaxyBudsSPPUUID(dev.UUIDs)
		if !ok {
			continue
		}
		mac := normalizeBluetoothMAC(dev.Address)
		if mac == "" {
			mac = extractBluetoothMAC(dev.ObjectPath)
		}
		if mac != "" {
			desired[mac] = sppUUID
		}
	}

	m.mu.Lock()
	baseCtx := m.parentCtx
	if baseCtx == nil {
		baseCtx = context.Background()
	}

	// Stop sessions for disconnected Galaxy Buds and clear their cached state.
	for mac, sess := range m.sessions {
		if _, stillConnected := desired[mac]; !stillConnected {
			sess.cancel()
			delete(m.sessions, mac)
			delete(m.snapshots, mac)
			delete(m.channelCache, mac)
		}
	}

	// Start sessions for newly connected Galaxy Buds.
	if baseCtx.Err() == nil {
		for mac, sppUUID := range desired {
			if _, exists := m.sessions[mac]; exists {
				continue
			}
			sessCtx, cancel := context.WithCancel(baseCtx)
			sess := &galaxyBudsSession{
				mac:     mac,
				sppUUID: sppUUID,
				cancel:  cancel,
				retryCh: make(chan struct{}, 1),
				readyCh: make(chan struct{}),
			}
			m.sessions[mac] = sess
			go m.runSession(sessCtx, sess)
		}
	}
	m.mu.Unlock()
}

// Refresh reconciles active Galaxy Buds and, if any connected Buds session has not yet
// received a battery reading or is retrying, nudges an immediate reconnect and waits briefly.
func (m *GalaxyBudsBatteryMonitor) Refresh(ctx context.Context, devices []BlueZDeviceSnapshot) {
	m.Reconcile(devices)

	waiters := make([]<-chan struct{}, 0)
	m.mu.Lock()
	for _, sess := range m.sessions {
		if !sess.connected {
			select {
			case sess.retryCh <- struct{}{}:
			default:
			}
		}
		if !sess.hasReading {
			waiters = append(waiters, sess.readyCh)
		}
	}
	m.mu.Unlock()

	if len(waiters) == 0 {
		return
	}

	waitCtx, cancel := context.WithTimeout(ctx, galaxyBudsRefreshWaitLimit)
	defer cancel()
	for _, ch := range waiters {
		select {
		case <-ch:
		case <-waitCtx.Done():
			return
		}
	}
}

func (m *GalaxyBudsBatteryMonitor) runSession(ctx context.Context, sess *galaxyBudsSession) {
	backoff := galaxyBudsMinRetryBackoff
	triedDefaultFastPath := false
	for {
		if ctx.Err() != nil {
			return
		}

		ch, fromFastPath, fromCache := m.pickChannel(ctx, sess.mac, sess.sppUUID, !triedDefaultFastPath)
		if fromFastPath {
			triedDefaultFastPath = true
		}
		if ctx.Err() != nil {
			return
		}

		conn, err := m.dialRFCOMMFn(ctx, sess.mac, ch)
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			if fromCache {
				m.mu.Lock()
				delete(m.channelCache, sess.mac)
				m.mu.Unlock()
			}
			// If default fast-path channel failed, immediately resolve via SDP before backing off.
			if fromFastPath {
				resolved, ok := m.resolveAndCacheChannel(ctx, sess.mac, sess.sppUUID)
				if ok && resolved > 0 && resolved != ch {
					continue
				}
			}
			log.Printf("Galaxy Buds RFCOMM dial failed (%s ch %d): %v", sess.mac, ch, err)
			m.waitBackoff(ctx, sess.retryCh, backoff)
			backoff = nextBackoff(backoff, galaxyBudsMaxRetryBackoff)
			continue
		}

		m.mu.Lock()
		sess.connected = true
		m.mu.Unlock()
		backoff = galaxyBudsMinRetryBackoff

		gotValidFrame, readErr := m.readLoopWithTimeout(ctx, sess, conn, fromFastPath)
		_ = conn.Close()

		m.mu.Lock()
		sess.connected = false
		m.mu.Unlock()

		if gotValidFrame {
			m.mu.Lock()
			if ctx.Err() == nil && m.sessions[sess.mac] == sess {
				m.channelCache[sess.mac] = ch
			}
			m.mu.Unlock()
		} else {
			if fromCache {
				m.mu.Lock()
				delete(m.channelCache, sess.mac)
				m.mu.Unlock()
			}
			if fromFastPath && ctx.Err() == nil {
				// Connected on fast-path channel but received no valid SPP frame; resolve via SDP.
				resolved, ok := m.resolveAndCacheChannel(ctx, sess.mac, sess.sppUUID)
				if ok && resolved > 0 && resolved != ch {
					continue
				}
			}
		}

		if ctx.Err() != nil {
			return
		}
		if readErr != nil {
			log.Printf("Galaxy Buds RFCOMM stream ended (%s): %v", sess.mac, readErr)
		}
		m.waitBackoff(ctx, sess.retryCh, backoff)
		backoff = nextBackoff(backoff, galaxyBudsMaxRetryBackoff)
	}
}

func (m *GalaxyBudsBatteryMonitor) readLoop(ctx context.Context, sess *galaxyBudsSession, conn *rfcommConn) (bool, error) {
	return m.readLoopWithTimeout(ctx, sess, conn, false)
}

func (m *GalaxyBudsBatteryMonitor) readLoopWithTimeout(ctx context.Context, sess *galaxyBudsSession, conn *rfcommConn, failOnSilentFastPath bool) (bool, error) {
	// Ensure socket unblocks promptly on context cancellation without closing fd concurrently.
	stopCancel := make(chan struct{})
	cancelDone := make(chan struct{})
	go func() {
		defer close(cancelDone)
		select {
		case <-ctx.Done():
			conn.Shutdown()
		case <-stopCancel:
		}
	}()
	defer func() {
		close(stopCancel)
		<-cancelDone
	}()

	tmp := make([]byte, 1024)
	buf := make([]byte, 0, 2048)
	gotValidFrame := false
	consecutiveTimeouts := 0

	for {
		if ctx.Err() != nil {
			return gotValidFrame, ctx.Err()
		}
		n, err := conn.Read(tmp)
		if err != nil {
			if errors.Is(err, unix.EINTR) {
				continue
			}
			if errors.Is(err, unix.EAGAIN) || errors.Is(err, unix.EWOULDBLOCK) {
				if failOnSilentFastPath && !gotValidFrame {
					consecutiveTimeouts++
					if consecutiveTimeouts >= galaxyBudsFastPathMaxSilentTimeout {
						return false, fmt.Errorf("rfcomm fast-path channel silent after %d read timeouts", consecutiveTimeouts)
					}
				}
				continue
			}
			return gotValidFrame, err
		}
		if n == 0 {
			return gotValidFrame, errors.New("rfcomm EOF")
		}
		consecutiveTimeouts = 0

		buf = append(buf, tmp[:n]...)
		if len(buf) > galaxyBudsMaxFrameBufSize {
			buf = buf[len(buf)-galaxyBudsMaxFrameBufSize:]
		}

		frames, remaining := parseGalaxyBudsFrames(buf)
		buf = remaining

		for _, frame := range frames {
			gotValidFrame = true
			m.handleFrame(sess, frame)
		}
	}
}

func (m *GalaxyBudsBatteryMonitor) handleFrame(sess *galaxyBudsSession, frame galaxyBudsFrame) {
	if frame.MsgID != galaxyBudsMsgStatusUpdated && frame.MsgID != galaxyBudsMsgExtendedStatusUpdated {
		return
	}

	nowSec := m.nowFn().Unix()

	m.mu.Lock()
	// Ignore updates if session was already removed/disconnected.
	if active, ok := m.sessions[sess.mac]; !ok || active != sess {
		m.mu.Unlock()
		return
	}
	prev, hasPrev := m.snapshots[sess.mac]
	next, ok := decodeGalaxyBudsBatteryFrame(sess.mac, frame, prev, hasPrev, nowSec)
	if !ok {
		m.mu.Unlock()
		return
	}
	changed := !hasPrev || !galaxyBudsSnapshotsEquivalent(prev, next)
	m.snapshots[sess.mac] = next
	sess.hasReading = true
	sess.readyOnce.Do(func() { close(sess.readyCh) })
	onUpdate := m.onUpdate
	m.mu.Unlock()

	if changed && onUpdate != nil {
		onUpdate()
	}
}

func (m *GalaxyBudsBatteryMonitor) pickChannel(ctx context.Context, mac, sppUUID string, allowFastPath bool) (uint8, bool, bool) {
	m.mu.Lock()
	if ch, ok := m.channelCache[mac]; ok && ch > 0 {
		m.mu.Unlock()
		return ch, false, true
	}
	m.mu.Unlock()

	// Fast-path: modern Galaxy Buds (SppNew UUID) almost universally host GEARMANAGER on RFCOMM channel 27.
	if allowFastPath && strings.EqualFold(sppUUID, galaxyBudsSppNewUUID) {
		return galaxyBudsDefaultRFCOMMChannel, true, false
	}
	ch, _ := m.resolveAndCacheChannel(ctx, mac, sppUUID)
	return ch, false, false
}

func (m *GalaxyBudsBatteryMonitor) resolveAndCacheChannel(ctx context.Context, mac, sppUUID string) (uint8, bool) {
	ch, resolved := m.resolveChannelFn(ctx, mac, sppUUID)
	if resolved && ch > 0 && ctx.Err() == nil {
		m.mu.Lock()
		m.channelCache[mac] = ch
		m.mu.Unlock()
		return ch, true
	}
	return galaxyBudsDefaultRFCOMMChannel, false
}

func (m *GalaxyBudsBatteryMonitor) waitBackoff(ctx context.Context, retryCh <-chan struct{}, d time.Duration) {
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-ctx.Done():
	case <-retryCh:
	case <-timer.C:
	}
}

func nextBackoff(current, max time.Duration) time.Duration {
	next := current * 2
	if next > max {
		return max
	}
	return next
}

func matchGalaxyBudsSPPUUID(uuids []string) (string, bool) {
	for _, raw := range uuids {
		u := strings.ToLower(strings.TrimSpace(raw))
		if u == galaxyBudsSppNewUUID || u == galaxyBudsSppLegacyUUID {
			return u, true
		}
	}
	return "", false
}

// parseGalaxyBudsFrames extracts complete Samsung SPP frames (0xFD ... 0xDD) with valid
// CRC16-CCITT checksums from buf and returns any trailing incomplete bytes.
func parseGalaxyBudsFrames(buf []byte) ([]galaxyBudsFrame, []byte) {
	var frames []galaxyBudsFrame
	i := 0
	for i < len(buf) {
		if buf[i] != galaxyBudsFrameSOM {
			i++
			continue
		}
		if i+3 > len(buf) {
			break
		}
		hdr := uint16(buf[i+1]) | (uint16(buf[i+2]) << 8)
		bodyLen := int(hdr & 0x03FF)
		// Body must at least contain 1-byte MsgID + 2-byte CRC16.
		if bodyLen < 3 || bodyLen > 1023 {
			i++
			continue
		}
		totalLen := 3 + bodyLen + 1
		if i+totalLen > len(buf) {
			break
		}
		if buf[i+totalLen-1] != galaxyBudsFrameEOM {
			i++
			continue
		}

		body := buf[i+3 : i+3+bodyLen]
		msgAndPayload := body[:bodyLen-2]
		crcLE := uint16(body[bodyLen-2]) | (uint16(body[bodyLen-1]) << 8)
		if crc16CCITT(msgAndPayload) != crcLE {
			i++
			continue
		}

		payloadCopy := make([]byte, len(msgAndPayload)-1)
		copy(payloadCopy, msgAndPayload[1:])
		frames = append(frames, galaxyBudsFrame{
			MsgID:    msgAndPayload[0],
			IsFrag:   (hdr & 0x0800) != 0,
			IsResp:   (hdr & 0x1000) != 0,
			Payload:  payloadCopy,
			RawCRC16: crcLE,
		})
		i += totalLen
	}

	if i >= len(buf) {
		return frames, nil
	}
	rem := make([]byte, len(buf)-i)
	copy(rem, buf[i:])
	return frames, rem
}

// crc16CCITT computes CRC-16/XMODEM (poly 0x1021, init 0x0000) used by Samsung Galaxy Buds SPP.
func crc16CCITT(data []byte) uint16 {
	var crc uint16 = 0x0000
	for _, b := range data {
		crc ^= uint16(b) << 8
		for bit := 0; bit < 8; bit++ {
			if crc&0x8000 != 0 {
				crc = (crc << 1) ^ 0x1021
			} else {
				crc <<= 1
			}
		}
	}
	return crc
}

// decodeGalaxyBudsBatteryFrame decodes 0x60 (STATUS_UPDATED) or 0x61 (EXTENDED_STATUS_UPDATED)
// payloads into a normalized GalaxyBudsBatterySnapshot, preserving last-known CasePercent
// when the charging case is closed/unavailable.
func decodeGalaxyBudsBatteryFrame(
	mac string,
	frame galaxyBudsFrame,
	prev GalaxyBudsBatterySnapshot,
	hasPrev bool,
	nowSec int64,
) (GalaxyBudsBatterySnapshot, bool) {
	var (
		rawBatL       int
		rawBatR       int
		rawBatCase    int
		placementByte byte
		hasCharging   bool
		leftCharging  bool
		rightCharging bool
		caseCharging  bool
	)

	switch frame.MsgID {
	case galaxyBudsMsgExtendedStatusUpdated:
		// Layout (Buds+ / Live / Pro / Buds2 / Buds2 Pro / FE / Buds3 / Buds3 FE / Buds4):
		// [0] Revision, [1] EarType, [2] BatteryL, [3] BatteryR, [4] IsCoupled,
		// [5] MainConnection, [6] Placement (hi=L, lo=R), [7] BatteryCase
		if len(frame.Payload) < 8 {
			return GalaxyBudsBatterySnapshot{}, false
		}
		rawBatL = int(frame.Payload[2])
		rawBatR = int(frame.Payload[3])
		placementByte = frame.Payload[6]
		rawBatCase = int(frame.Payload[7])
	case galaxyBudsMsgStatusUpdated:
		// Layout (Buds+ and newer):
		// [0] Revision, [1] BatteryL, [2] BatteryR, [3] IsCoupled,
		// [4] MainConnection, [5] Placement (hi=L, lo=R), [6] BatteryCase, [7] ChargingStatus (Buds2+)
		if len(frame.Payload) < 7 {
			return GalaxyBudsBatterySnapshot{}, false
		}
		rawBatL = int(frame.Payload[1])
		rawBatR = int(frame.Payload[2])
		placementByte = frame.Payload[5]
		rawBatCase = int(frame.Payload[6])
		if len(frame.Payload) >= 8 {
			chargingStatus := frame.Payload[7]
			hasCharging = true
			leftCharging = (chargingStatus & 0x10) != 0
			rightCharging = (chargingStatus & 0x04) != 0
			caseCharging = (chargingStatus & 0x01) != 0
		}
	default:
		return GalaxyBudsBatterySnapshot{}, false
	}

	plL := (placementByte >> 4) & 0x0F
	plR := placementByte & 0x0F

	if !hasCharging {
		leftCharging = plL == galaxyBudsPlacementCharging
		rightCharging = plR == galaxyBudsPlacementCharging
		if hasPrev {
			// Preserve previous known charging flags when an extended update omits them
			// only if placement still indicates the bud is in-case.
			if prev.LeftCharging && isPlacementInCase(plL) {
				leftCharging = true
			}
			if prev.RightCharging && isPlacementInCase(plR) {
				rightCharging = true
			}
		}
	}

	leftPct := normalizeEarbudBattery(rawBatL, plL)
	rightPct := normalizeEarbudBattery(rawBatR, plR)

	leftPlacement := mapGalaxyBudsPlacement(plL, leftCharging)
	rightPlacement := mapGalaxyBudsPlacement(plR, rightCharging)

	// Case battery is unavailable when firmware reports >100 (typically 101), or 0 while
	// neither earbud is docked in the case and the case is not charging.
	anyBudInCase := isPlacementInCase(plL) || isPlacementInCase(plR) || leftCharging || rightCharging
	caseLiveValid := rawBatCase >= 0 && rawBatCase <= 100 && (rawBatCase != 0 || anyBudInCase || caseCharging)

	casePct := -1
	caseStale := false
	caseUpdatedAt := int64(0)
	if caseLiveValid {
		casePct = rawBatCase
		caseStale = false
		caseUpdatedAt = nowSec
	} else if hasPrev && prev.CasePercent >= 0 {
		casePct = prev.CasePercent
		caseStale = true
		caseUpdatedAt = prev.CaseUpdatedAt
		caseCharging = false
	} else {
		caseCharging = false
	}

	return GalaxyBudsBatterySnapshot{
		MAC:            mac,
		LeftPercent:    leftPct,
		RightPercent:   rightPct,
		CasePercent:    casePct,
		CaseStale:      caseStale,
		LeftCharging:   leftCharging && leftPct >= 0,
		RightCharging:  rightCharging && rightPct >= 0,
		CaseCharging:   caseCharging && casePct >= 0 && !caseStale,
		LeftPlacement:  leftPlacement,
		RightPlacement: rightPlacement,
		UpdatedAt:      nowSec,
		CaseUpdatedAt:  caseUpdatedAt,
	}, true
}

func normalizeEarbudBattery(raw int, placement uint8) int {
	if raw < 0 || raw > 100 {
		return -1
	}
	if placement == galaxyBudsPlacementDisconnected && raw == 0 {
		return -1
	}
	return raw
}

func isPlacementInCase(placement uint8) bool {
	return placement == galaxyBudsPlacementInOpenCase ||
		placement == galaxyBudsPlacementInClosedCase ||
		placement == galaxyBudsPlacementCharging
}

func mapGalaxyBudsPlacement(placement uint8, charging bool) string {
	if charging {
		return "charging"
	}
	switch placement {
	case galaxyBudsPlacementWearing:
		return "wearing"
	case galaxyBudsPlacementIdle:
		return "idle"
	case galaxyBudsPlacementInOpenCase:
		return "in_open_case"
	case galaxyBudsPlacementInClosedCase:
		return "in_closed_case"
	case galaxyBudsPlacementCharging:
		return "charging"
	default:
		return ""
	}
}

func galaxyBudsSnapshotsEquivalent(a, b GalaxyBudsBatterySnapshot) bool {
	return a.MAC == b.MAC &&
		a.LeftPercent == b.LeftPercent &&
		a.RightPercent == b.RightPercent &&
		a.CasePercent == b.CasePercent &&
		a.CaseStale == b.CaseStale &&
		a.LeftCharging == b.LeftCharging &&
		a.RightCharging == b.RightCharging &&
		a.CaseCharging == b.CaseCharging &&
		a.LeftPlacement == b.LeftPlacement &&
		a.RightPlacement == b.RightPlacement
}

// resolveGalaxyBudsRFCOMMChannel queries SDP via sdptool to find the RFCOMM channel
// for sppUUID, returning (channel, true) only when SDP genuinely resolved a channel.
func resolveGalaxyBudsRFCOMMChannel(ctx context.Context, mac, sppUUID string) (uint8, bool) {
	normMAC := normalizeBluetoothMAC(mac)
	if normMAC == "" {
		return 0, false
	}

	sdpCtx, cancel := context.WithTimeout(ctx, galaxyBudsSDPTimeout)
	defer cancel()

	cmd := exec.CommandContext(sdpCtx, "sdptool", "records", strings.ToUpper(normMAC))
	out, err := cmd.Output()
	if err == nil {
		if ch, ok := parseSDPToolRFCOMMChannel(string(out), sppUUID); ok {
			return ch, true
		}
	}
	return 0, false
}

// parseSDPToolRFCOMMChannel parses `sdptool records <MAC>` output to locate the RFCOMM
// channel associated with targetUUID.
func parseSDPToolRFCOMMChannel(output, targetUUID string) (uint8, bool) {
	want := strings.ToLower(strings.TrimSpace(targetUUID))
	if want == "" {
		return 0, false
	}

	var matchedUUID bool
	var inRFCOMM bool

	scanner := bufio.NewScanner(strings.NewReader(output))
	for scanner.Scan() {
		raw := scanner.Text()
		trimmed := strings.TrimSpace(raw)
		if trimmed == "" {
			matchedUUID = false
			inRFCOMM = false
			continue
		}
		if strings.HasPrefix(trimmed, "Service Name:") || strings.HasPrefix(trimmed, "Service RecHandle:") {
			if strings.HasPrefix(trimmed, "Service Name:") {
				matchedUUID = false
				inRFCOMM = false
			}
			continue
		}
		lower := strings.ToLower(trimmed)
		if strings.Contains(lower, want) {
			matchedUUID = true
			continue
		}
		if !matchedUUID {
			continue
		}
		if strings.Contains(lower, `"rfcomm"`) {
			inRFCOMM = true
			continue
		}
		if inRFCOMM && strings.HasPrefix(lower, "channel:") {
			val := strings.TrimSpace(strings.TrimPrefix(lower, "channel:"))
			ch, err := strconv.Atoi(val)
			if err == nil && ch >= 1 && ch <= 30 {
				return uint8(ch), true
			}
			inRFCOMM = false
		}
	}
	return 0, false
}

// parseRFCOMMMAC converts "AA:BB:CC:DD:EE:FF" into Linux's little-endian bdaddr_t order.
func parseRFCOMMMAC(mac string) ([6]uint8, error) {
	var addr [6]uint8
	clean := strings.ReplaceAll(strings.TrimSpace(mac), ":", "")
	if len(clean) != 12 {
		return addr, fmt.Errorf("invalid bluetooth MAC: %q", mac)
	}
	raw, err := hex.DecodeString(clean)
	if err != nil || len(raw) != 6 {
		return addr, fmt.Errorf("invalid bluetooth MAC hex: %q", mac)
	}
	// Linux SockaddrRFCOMM expects little-endian byte ordering.
	for i := 0; i < 6; i++ {
		addr[i] = raw[5-i]
	}
	return addr, nil
}

type rfcommConn struct {
	mu        sync.Mutex
	fd        int
	closed    bool
	closeOnce sync.Once
}

func dialGalaxyBudsRFCOMM(ctx context.Context, mac string, channel uint8) (*rfcommConn, error) {
	addr, err := parseRFCOMMMAC(mac)
	if err != nil {
		return nil, err
	}

	fd, err := unix.Socket(unix.AF_BLUETOOTH, unix.SOCK_STREAM|unix.SOCK_CLOEXEC|unix.SOCK_NONBLOCK, unix.BTPROTO_RFCOMM)
	if err != nil {
		return nil, fmt.Errorf("rfcomm socket: %w", err)
	}
	conn := &rfcommConn{fd: fd}

	err = unix.Connect(fd, &unix.SockaddrRFCOMM{
		Addr:    addr,
		Channel: channel,
	})
	if err != nil {
		if !errors.Is(err, unix.EINPROGRESS) && !errors.Is(err, unix.EALREADY) {
			_ = conn.Close()
			return nil, fmt.Errorf("rfcomm connect: %w", err)
		}
		deadline := time.Now().Add(galaxyBudsDialTimeout)
		if ctxDeadline, ok := ctx.Deadline(); ok && ctxDeadline.Before(deadline) {
			deadline = ctxDeadline
		}
		pfd := []unix.PollFd{{Fd: int32(fd), Events: unix.POLLOUT}}
		for {
			if ctx.Err() != nil {
				_ = conn.Close()
				return nil, ctx.Err()
			}
			rem := time.Until(deadline)
			if rem <= 0 {
				_ = conn.Close()
				return nil, fmt.Errorf("rfcomm connect timed out")
			}
			waitMs := 200
			if remMs := int(rem.Milliseconds()); remMs < waitMs {
				if remMs <= 0 {
					waitMs = 1
				} else {
					waitMs = remMs
				}
			}
			n, pollErr := unix.Poll(pfd, waitMs)
			if pollErr != nil {
				if errors.Is(pollErr, unix.EINTR) {
					continue
				}
				_ = conn.Close()
				return nil, fmt.Errorf("rfcomm connect poll: %w", pollErr)
			}
			if n == 0 {
				continue
			}
			soErr, sockErr := unix.GetsockoptInt(fd, unix.SOL_SOCKET, unix.SO_ERROR)
			if sockErr != nil {
				_ = conn.Close()
				return nil, fmt.Errorf("rfcomm connect status: %w", sockErr)
			}
			if soErr != 0 {
				_ = conn.Close()
				return nil, fmt.Errorf("rfcomm connect: %w", unix.Errno(soErr))
			}
			break
		}
	}

	if ctx.Err() != nil {
		_ = conn.Close()
		return nil, ctx.Err()
	}

	// Switch back to blocking mode with bounded SO_RCVTIMEO/SO_SNDTIMEO for readLoop.
	if err := unix.SetNonblock(fd, false); err != nil {
		_ = conn.Close()
		return nil, fmt.Errorf("rfcomm blocking mode: %w", err)
	}
	tv := unix.NsecToTimeval(galaxyBudsReadTimeout.Nanoseconds())
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_RCVTIMEO, &tv)
	_ = unix.SetsockoptTimeval(fd, unix.SOL_SOCKET, unix.SO_SNDTIMEO, &tv)

	return conn, nil
}

func (c *rfcommConn) Read(p []byte) (int, error) {
	return unix.Read(c.fd, p)
}

// Shutdown unblocks in-flight Read syscalls without closing the underlying fd.
func (c *rfcommConn) Shutdown() {
	c.mu.Lock()
	defer c.mu.Unlock()
	if !c.closed && c.fd >= 0 {
		_ = unix.Shutdown(c.fd, unix.SHUT_RDWR)
	}
}

func (c *rfcommConn) Close() error {
	var closeErr error
	c.closeOnce.Do(func() {
		c.mu.Lock()
		defer c.mu.Unlock()
		c.closed = true
		if c.fd >= 0 {
			_ = unix.Shutdown(c.fd, unix.SHUT_RDWR)
			closeErr = unix.Close(c.fd)
			c.fd = -1
		}
	})
	return closeErr
}
