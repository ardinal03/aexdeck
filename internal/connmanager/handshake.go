package connmanager

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"sync"
	"time"

	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
)

func (m *Manager) handleIncomingConn(conn transport.Conn) {
	// Bound concurrent unauthenticated handshakes to protect against LAN connection floods.
	select {
	case m.handshakeSlots <- struct{}{}:
	default:
		log.Printf("Rejecting incoming connection from %s: too many concurrent handshakes", conn.RemoteAddr())
		_ = conn.Close()
		return
	}
	slotReleased := false
	releaseSlot := func() {
		if !slotReleased {
			slotReleased = true
			<-m.handshakeSlots
		}
	}
	defer releaseSlot()

	// Unblock in-flight handshake reads/writes immediately if Manager.Close() is called.
	hsDone := make(chan struct{})
	stopWatchDone := make(chan struct{})
	go func() {
		defer close(stopWatchDone)
		select {
		case <-m.stopCh:
			_ = conn.Close()
		case <-hsDone:
		}
	}()
	var stopHsWatchOnce sync.Once
	stopHsWatch := func() {
		stopHsWatchOnce.Do(func() {
			close(hsDone)
			<-stopWatchDone
		})
	}
	defer stopHsWatch()

	// Enforce a strict deadline and pre-auth frame size cap across the entire unauthenticated handshake + challenge phase.
	setConnMaxMessageSize(conn, transport.PreAuthMaxMessageSize)
	setConnDeadline(conn, time.Now().Add(m.effectiveHandshakeTimeout()))

	// 1. Read HandshakeRequest
	data, err := conn.ReadMessage()
	if err != nil {
		_ = conn.Close()
		return
	}

	var msg transport.Message
	if err := json.Unmarshal(data, &msg); err != nil || msg.Type != transport.TypeHandshakeReq {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake message")
		_ = conn.Close()
		return
	}

	var req transport.HandshakeRequest
	if err := json.Unmarshal(msg.Payload, &req); err != nil {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake payload")
		_ = conn.Close()
		return
	}

	if req.ProtocolVersion != transport.ProtocolVersion {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "unsupported protocol version")
		_ = conn.Close()
		return
	}
	if len(req.DeviceName) > maxDeviceNameLen {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "device name exceeds maximum length")
		_ = conn.Close()
		return
	}

	// 2. Validate Device Identity
	pubKey, err := identity.DecodePublicKey(req.PublicKeyBase64)
	if err != nil {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "invalid public key")
		_ = conn.Close()
		return
	}

	computedID := identity.DeviceID(pubKey)
	if computedID != req.DeviceID {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "device ID mismatch")
		_ = conn.Close()
		return
	}

	if req.Timestamp < time.Now().Add(-5*time.Minute).Unix() || req.Timestamp > time.Now().Add(5*time.Minute).Unix() {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "handshake timestamp outside acceptable window")
		_ = conn.Close()
		return
	}
	requestSignature, err := base64.StdEncoding.DecodeString(req.Signature)
	if err != nil || !identity.Verify(pubKey, handshakeRequestSigningPayload(req), requestSignature) {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake signature")
		_ = conn.Close()
		return
	}

	deviceName := sanitizeDeviceName(req.DeviceName)

	// 3. Check if device is trusted in store
	dev, found := m.store.Get(req.DeviceID)
	if found && dev.Trusted {
		trustedPubKey, err := dev.GetPublicKey()
		if err != nil || dev.PublicKeyBase64 != req.PublicKeyBase64 {
			_ = m.sendHandshakeResponse(conn, transport.StatusError, "trusted public key mismatch")
			_ = conn.Close()
			return
		}
		if err := m.authenticateChallenge(conn, trustedPubKey); err != nil {
			_ = m.sendHandshakeResponse(conn, transport.StatusError, "authentication challenge failed")
			_ = conn.Close()
			return
		}

		stillTrusted, err := m.store.UpdateIfTrusted(identity.Device{
			ID:              req.DeviceID,
			Name:            deviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			Trusted:         true,
			ActiveTransport: string(conn.TransportType()),
			LastIP:          extractRemoteIP(conn.RemoteAddr()),
			LastSeen:        time.Now(),
		})
		if err != nil || !stillTrusted {
			_ = m.sendHandshakeResponse(conn, transport.StatusRejected, "device trust revoked")
			_ = conn.Close()
			return
		}

		sess := &Session{
			DeviceID:        req.DeviceID,
			DeviceName:      deviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			ActiveTransport: conn.TransportType(),
			RemoteAddr:      conn.RemoteAddr(),
			Conn:            conn,
			ConnectedAt:     time.Now(),
			Reconnectable:   true,
		}

		if err := m.sendHandshakeResponse(conn, transport.StatusApproved, ""); err != nil {
			_ = conn.Close()
			return
		}
		stopHsWatch()
		setConnDeadline(conn, time.Time{})
		setConnMaxMessageSize(conn, transport.MaxMessageSize)
		releaseSlot()
		if !m.registerSession(sess) {
			return
		}
		m.runSessionLoop(sess, false)
		return
	}

	// Unknown or untrusted devices must prove key ownership before they enter pairing approval.
	if err := m.authenticateChallenge(conn, pubKey); err != nil {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "authentication challenge failed")
		_ = conn.Close()
		return
	}

	// Re-check whether the device became trusted while the challenge was in flight.
	if devNow, foundNow := m.store.Get(req.DeviceID); foundNow && devNow.Trusted {
		if devNow.PublicKeyBase64 != req.PublicKeyBase64 {
			_ = m.sendHandshakeResponse(conn, transport.StatusError, "trusted public key mismatch")
			_ = conn.Close()
			return
		}
		stillTrusted, err := m.store.UpdateIfTrusted(identity.Device{
			ID:              req.DeviceID,
			Name:            deviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			Trusted:         true,
			ActiveTransport: string(conn.TransportType()),
			LastIP:          extractRemoteIP(conn.RemoteAddr()),
			LastSeen:        time.Now(),
		})
		if err != nil || !stillTrusted {
			_ = m.sendHandshakeResponse(conn, transport.StatusRejected, "device trust revoked")
			_ = conn.Close()
			return
		}
		sess := &Session{
			DeviceID:        req.DeviceID,
			DeviceName:      deviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			ActiveTransport: conn.TransportType(),
			RemoteAddr:      conn.RemoteAddr(),
			Conn:            conn,
			ConnectedAt:     time.Now(),
			Reconnectable:   true,
		}
		if err := m.sendHandshakeResponse(conn, transport.StatusApproved, ""); err != nil {
			_ = conn.Close()
			return
		}
		stopHsWatch()
		setConnDeadline(conn, time.Time{})
		setConnMaxMessageSize(conn, transport.MaxMessageSize)
		releaseSlot()
		if !m.registerSession(sess) {
			return
		}
		m.runSessionLoop(sess, false)
		return
	}

	// Pre-check manager shutdown, per-device replacement cooldown, and pending queue cap
	// before sending pending_approval or touching store.
	m.mu.RLock()
	closed := m.closed
	existingPre, hasExistingPre := m.pendingPairings[req.DeviceID]
	replaceTooSoonPre := hasExistingPre && time.Since(existingPre.RequestedAt) < m.effectivePendingReplaceCooldown()
	queueFull := !hasExistingPre && len(m.pendingPairings) >= maxPendingPairings
	m.mu.RUnlock()
	if closed {
		_ = conn.Close()
		return
	}
	if replaceTooSoonPre {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "pairing request already pending")
		_ = conn.Close()
		return
	}
	if queueFull {
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "too many pending pairing requests")
		_ = conn.Close()
		return
	}

	// Send pending_approval and clear the handshake deadline BEFORE inserting into m.pendingPairings
	// and starting pending.timer so Approve/Reject/Expire can never write ahead of pending_approval.
	if err := m.sendHandshakeResponse(conn, transport.StatusPendingApproval, "waiting for user approval on host"); err != nil {
		_ = conn.Close()
		return
	}
	stopHsWatch()
	setConnDeadline(conn, time.Time{})

	pending := &PendingPairing{
		DeviceID:        req.DeviceID,
		DeviceName:      deviceName,
		PublicKeyBase64: req.PublicKeyBase64,
		Transport:       conn.TransportType(),
		RemoteAddr:      conn.RemoteAddr(),
		Conn:            conn,
		RequestedAt:     time.Now(),
	}

	var replacedConn transport.Conn
	remoteIP := extractRemoteIP(conn.RemoteAddr())
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = conn.Close()
		return
	}
	// Re-verify device did not become trusted concurrently before inserting into pendingPairings.
	if devNow, foundNow := m.store.Get(req.DeviceID); foundNow && devNow.Trusted {
		m.mu.Unlock()
		_ = conn.Close()
		return
	}
	// Disconnect existing pending pairing if past cooldown, otherwise enforce pending queue cap
	// BEFORE persisting to m.store so rejected floods cannot pollute known_devices.json.
	existing, hasExisting := m.pendingPairings[req.DeviceID]
	if hasExisting && time.Since(existing.RequestedAt) < m.effectivePendingReplaceCooldown() {
		m.mu.Unlock()
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "pairing request already pending")
		_ = conn.Close()
		return
	}
	if !hasExisting && len(m.pendingPairings) >= maxPendingPairings {
		m.mu.Unlock()
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "too many pending pairing requests")
		_ = conn.Close()
		return
	}
	needStoreUpdate := !hasExisting ||
		existing.DeviceName != deviceName ||
		existing.PublicKeyBase64 != req.PublicKeyBase64 ||
		extractRemoteIP(existing.RemoteAddr) != remoteIP ||
		existing.Transport != conn.TransportType()
	notifyDialog := !hasExisting || existing.DeviceName != deviceName
	if hasExisting {
		if existing.timer != nil {
			existing.timer.Stop()
		}
		replacedConn = existing.Conn
	}

	// Store pending record in known_devices store (untrusted state) only after admission checks pass.
	if needStoreUpdate {
		if err := m.store.AddOrUpdate(identity.Device{
			ID:              req.DeviceID,
			Name:            deviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			Trusted:         false,
			ActiveTransport: string(conn.TransportType()),
			LastIP:          remoteIP,
			LastSeen:        time.Now(),
		}); err != nil {
			if hasExisting {
				delete(m.pendingPairings, req.DeviceID)
			}
			m.mu.Unlock()
			if replacedConn != nil {
				_ = replacedConn.Close()
			}
			_ = m.sendHandshakeResponse(conn, transport.StatusError, "failed to record pending pairing")
			_ = conn.Close()
			return
		}
	}

	ttl := m.pendingPairingTTL
	if ttl <= 0 {
		ttl = defaultPendingPairingTTL
	}
	pending.timer = time.AfterFunc(ttl, func() {
		m.expirePendingPairing(req.DeviceID, pending)
	})
	m.pendingPairings[req.DeviceID] = pending
	m.mu.Unlock()

	if replacedConn != nil {
		_ = replacedConn.Close()
	}

	releaseSlot()
	if notifyDialog && m.callbacks.OnPendingPairing != nil {
		m.mu.RLock()
		stillCurrent := !m.closed && m.pendingPairings[req.DeviceID] == pending
		m.mu.RUnlock()
		if stillCurrent {
			m.callbacks.OnPendingPairing(*pending)
		}
	}
}

func (m *Manager) effectivePendingReplaceCooldown() time.Duration {
	if m.pendingReplaceCooldown > 0 {
		return m.pendingReplaceCooldown
	}
	return defaultPendingReplaceCooldown
}

func (m *Manager) registerChallenge(nonce string) {
	now := time.Now()
	m.mu.Lock()
	defer m.mu.Unlock()
	for k, exp := range m.activeChallenges {
		if now.After(exp) {
			delete(m.activeChallenges, k)
		}
	}
	ttl := m.challengeTTL
	if ttl <= 0 {
		ttl = defaultChallengeTTL
	}
	m.activeChallenges[nonce] = now.Add(ttl)
}

func (m *Manager) consumeChallenge(nonce string) bool {
	now := time.Now()
	m.mu.Lock()
	defer m.mu.Unlock()
	exp, ok := m.activeChallenges[nonce]
	if !ok {
		return false
	}
	delete(m.activeChallenges, nonce)
	return !now.After(exp)
}

func (m *Manager) deleteChallenge(nonce string) {
	m.mu.Lock()
	delete(m.activeChallenges, nonce)
	m.mu.Unlock()
}

func (m *Manager) expirePendingPairing(deviceID string, target *PendingPairing) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	current, ok := m.pendingPairings[deviceID]
	if !ok || current != target {
		m.mu.Unlock()
		return
	}
	delete(m.pendingPairings, deviceID)
	onExpired := m.callbacks.OnPendingPairingExpired
	m.wg.Add(1)
	m.mu.Unlock()
	defer m.wg.Done()

	_ = m.store.RemoveIfUntrusted(deviceID)

	done := make(chan struct{})
	stopWatchDone := make(chan struct{})
	go func() {
		defer close(stopWatchDone)
		select {
		case <-m.stopCh:
			_ = target.Conn.Close()
		case <-done:
		}
	}()
	_ = m.sendHandshakeResponseWithTimeout(target.Conn, transport.StatusError, "pairing request expired", expiryWriteTimeout)
	close(done)
	<-stopWatchDone
	_ = target.Conn.Close()
	if onExpired != nil {
		onExpired(deviceID)
	}
}

func (m *Manager) authenticateChallenge(conn transport.Conn, clientPubKey []byte) error {
	challenge := make([]byte, 32)
	if _, err := rand.Read(challenge); err != nil {
		return err
	}
	challengeHex := hex.EncodeToString(challenge)
	timestamp := time.Now().Unix()
	hostSignature := identity.Sign(m.hostIdentity.PrivateKey, []byte(fmt.Sprintf("%s\n%s\n%d", transport.ProtocolVersion, challengeHex, timestamp)))

	m.registerChallenge(challengeHex)
	defer m.deleteChallenge(challengeHex)

	reqPayload, _ := json.Marshal(transport.AuthChallengeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		ChallengeHex:    challengeHex,
		Timestamp:       timestamp,
		HostSignature:   base64.StdEncoding.EncodeToString(hostSignature),
	})
	msgData, _ := json.Marshal(transport.Message{
		Type:    transport.TypeChallengeReq,
		Payload: reqPayload,
	})

	if err := writeMessageWithDeadline(conn, msgData, defaultWriteTimeout); err != nil {
		return err
	}

	respData, err := conn.ReadMessage()
	if err != nil {
		return err
	}

	if !m.consumeChallenge(challengeHex) {
		return errors.New("challenge expired or already consumed")
	}

	var msg transport.Message
	if err := json.Unmarshal(respData, &msg); err != nil || msg.Type != transport.TypeChallengeResp {
		return errors.New("invalid challenge response format")
	}

	var challengeResp transport.AuthChallengeResponse
	if err := json.Unmarshal(msg.Payload, &challengeResp); err != nil {
		return errors.New("invalid challenge response payload")
	}
	if challengeResp.ProtocolVersion != transport.ProtocolVersion {
		return errors.New("unsupported challenge protocol version")
	}

	sigBytes, err := base64.StdEncoding.DecodeString(challengeResp.SignatureBase64)
	if err != nil {
		return errors.New("invalid signature encoding")
	}

	if !identity.Verify(clientPubKey, []byte(challengeHex), sigBytes) {
		return errors.New("challenge signature verification failed")
	}

	return nil
}

func (m *Manager) sendHandshakeResponse(conn transport.Conn, status string, errMsg string) error {
	return m.sendHandshakeResponseWithTimeout(conn, status, errMsg, defaultWriteTimeout)
}

func (m *Manager) sendHandshakeResponseWithTimeout(conn transport.Conn, status string, errMsg string, timeout time.Duration) error {
	resp := transport.HandshakeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		Status:          status,
		HostID:          m.hostIdentity.ID,
		HostPublicKey:   identity.EncodePublicKey(m.hostIdentity.PublicKey),
		HostVersion:     m.currentHostVersion(),
		Timestamp:       time.Now().Unix(),
		Error:           errMsg,
	}
	responseSignature := identity.Sign(m.hostIdentity.PrivateKey, handshakeResponseSigningPayload(resp))
	resp.Signature = base64.StdEncoding.EncodeToString(responseSignature)

	payload, _ := json.Marshal(resp)
	msgData, _ := json.Marshal(transport.Message{
		Type:    transport.TypeHandshakeResp,
		Payload: payload,
	})
	return writeMessageWithDeadline(conn, msgData, timeout)
}

// ApprovePairing approves a pending pairing request for a device.
func (m *Manager) ApprovePairing(deviceID string) error {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return fmt.Errorf("connection manager closed")
	}
	pending, ok := m.pendingPairings[deviceID]
	if !ok {
		m.mu.Unlock()
		return fmt.Errorf("no pending pairing for device %s", deviceID)
	}
	if pending.timer != nil {
		pending.timer.Stop()
	}
	delete(m.pendingPairings, deviceID)
	m.wg.Add(1)
	m.mu.Unlock()
	defer m.wg.Done()

	done := make(chan struct{})
	go func() {
		select {
		case <-m.stopCh:
			_ = pending.Conn.Close()
		case <-done:
		}
	}()
	stopWatch := func() {
		select {
		case <-done:
		default:
			close(done)
		}
	}
	defer stopWatch()

	if err := m.store.SetTrusted(deviceID, true); err != nil {
		_ = pending.Conn.Close()
		return err
	}
	_ = m.store.UpdateLastIP(deviceID, extractRemoteIP(pending.RemoteAddr))

	if err := m.sendHandshakeResponse(pending.Conn, transport.StatusApproved, ""); err != nil {
		_ = pending.Conn.Close()
		m.mu.RLock()
		_, hasActive := m.activeSessions[deviceID]
		m.mu.RUnlock()
		if !hasActive {
			_ = m.store.SetTrusted(deviceID, false)
			_ = m.store.RemoveIfUntrusted(deviceID)
		}
		return fmt.Errorf("failed to send pairing approval: %w", err)
	}
	stopWatch()
	setConnMaxMessageSize(pending.Conn, transport.MaxMessageSize)

	sess := &Session{
		DeviceID:        pending.DeviceID,
		DeviceName:      pending.DeviceName,
		PublicKeyBase64: pending.PublicKeyBase64,
		ActiveTransport: pending.Transport,
		RemoteAddr:      pending.RemoteAddr,
		Conn:            pending.Conn,
		ConnectedAt:     time.Now(),
		Reconnectable:   true,
	}

	if !m.registerSession(sess) {
		return fmt.Errorf("connection manager closed or device trust revoked")
	}
	m.runSessionLoop(sess, true)
	return nil
}

// RejectPairing rejects a pending pairing request.
func (m *Manager) RejectPairing(deviceID string) error {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return fmt.Errorf("connection manager closed")
	}
	pending, ok := m.pendingPairings[deviceID]
	if !ok {
		m.mu.Unlock()
		return fmt.Errorf("no pending pairing for device %s", deviceID)
	}
	if pending.timer != nil {
		pending.timer.Stop()
	}
	delete(m.pendingPairings, deviceID)
	m.wg.Add(1)
	m.mu.Unlock()
	defer m.wg.Done()

	done := make(chan struct{})
	defer close(done)
	go func() {
		select {
		case <-m.stopCh:
			_ = pending.Conn.Close()
		case <-done:
		}
	}()

	_ = m.store.RemoveIfUntrusted(deviceID)
	_ = m.sendHandshakeResponse(pending.Conn, transport.StatusRejected, "pairing request rejected by host user")
	_ = pending.Conn.Close()
	return nil
}

func handshakeRequestSigningPayload(req transport.HandshakeRequest) []byte {
	return []byte(fmt.Sprintf("%s\n%s\n%s\n%s\n%d", req.ProtocolVersion, req.DeviceID, req.DeviceName, req.PublicKeyBase64, req.Timestamp))
}

func handshakeResponseSigningPayload(resp transport.HandshakeResponse) []byte {
	return []byte(fmt.Sprintf("%s\n%s\n%s\n%s\n%d", resp.ProtocolVersion, resp.Status, resp.HostID, resp.HostPublicKey, resp.Timestamp))
}
