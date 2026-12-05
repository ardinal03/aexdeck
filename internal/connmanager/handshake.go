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

	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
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

	// Enforce a strict deadline across the entire unauthenticated handshake + challenge phase.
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
			Name:            req.DeviceName,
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
			DeviceName:      req.DeviceName,
			PublicKeyBase64: req.PublicKeyBase64,
			ActiveTransport: conn.TransportType(),
			RemoteAddr:      conn.RemoteAddr(),
			Conn:            conn,
			ConnectedAt:     time.Now(),
		}

		_ = m.sendHandshakeResponse(conn, transport.StatusApproved, "")
		stopHsWatch()
		setConnDeadline(conn, time.Time{})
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

	// Pre-check manager shutdown and pending queue cap before sending pending_approval or touching store.
	m.mu.RLock()
	closed := m.closed
	_, hasExistingPre := m.pendingPairings[req.DeviceID]
	queueFull := !hasExistingPre && len(m.pendingPairings) >= maxPendingPairings
	m.mu.RUnlock()
	if closed {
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
		DeviceName:      req.DeviceName,
		PublicKeyBase64: req.PublicKeyBase64,
		Transport:       conn.TransportType(),
		RemoteAddr:      conn.RemoteAddr(),
		Conn:            conn,
		RequestedAt:     time.Now(),
	}

	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = conn.Close()
		return
	}
	// Disconnect existing pending pairing if any, otherwise enforce pending queue cap
	// BEFORE persisting to m.store so rejected floods cannot pollute known_devices.json.
	existing, hasExisting := m.pendingPairings[req.DeviceID]
	if !hasExisting && len(m.pendingPairings) >= maxPendingPairings {
		m.mu.Unlock()
		_ = m.sendHandshakeResponse(conn, transport.StatusError, "too many pending pairing requests")
		_ = conn.Close()
		return
	}
	if hasExisting {
		if existing.timer != nil {
			existing.timer.Stop()
		}
		_ = existing.Conn.Close()
	}

	// Store pending record in known_devices store (untrusted state) only after admission checks pass.
	_ = m.store.AddOrUpdate(identity.Device{
		ID:              req.DeviceID,
		Name:            req.DeviceName,
		PublicKeyBase64: req.PublicKeyBase64,
		Trusted:         false,
		ActiveTransport: string(conn.TransportType()),
		LastIP:          extractRemoteIP(conn.RemoteAddr()),
		LastSeen:        time.Now(),
	})

	ttl := m.pendingPairingTTL
	if ttl <= 0 {
		ttl = defaultPendingPairingTTL
	}
	pending.timer = time.AfterFunc(ttl, func() {
		m.expirePendingPairing(req.DeviceID, pending)
	})
	m.pendingPairings[req.DeviceID] = pending
	m.mu.Unlock()

	if m.callbacks.OnPendingPairing != nil {
		m.callbacks.OnPendingPairing(*pending)
	}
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
	current, ok := m.pendingPairings[deviceID]
	if !ok || current != target {
		m.mu.Unlock()
		return
	}
	delete(m.pendingPairings, deviceID)
	_ = m.store.RemoveIfUntrusted(deviceID)
	m.mu.Unlock()

	_ = m.sendHandshakeResponse(target.Conn, transport.StatusError, "pairing request expired")
	_ = target.Conn.Close()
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

	if err := conn.WriteMessage(msgData); err != nil {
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
	return conn.WriteMessage(msgData)
}

// ApprovePairing approves a pending pairing request for a device.
func (m *Manager) ApprovePairing(deviceID string) error {
	m.mu.Lock()
	pending, ok := m.pendingPairings[deviceID]
	if ok {
		if pending.timer != nil {
			pending.timer.Stop()
		}
		delete(m.pendingPairings, deviceID)
	}
	m.mu.Unlock()

	if !ok {
		return fmt.Errorf("no pending pairing for device %s", deviceID)
	}

	if err := m.store.SetTrusted(deviceID, true); err != nil {
		_ = pending.Conn.Close()
		return err
	}
	_ = m.store.UpdateLastIP(deviceID, extractRemoteIP(pending.RemoteAddr))

	_ = m.sendHandshakeResponse(pending.Conn, transport.StatusApproved, "")

	sess := &Session{
		DeviceID:        pending.DeviceID,
		DeviceName:      pending.DeviceName,
		PublicKeyBase64: pending.PublicKeyBase64,
		ActiveTransport: pending.Transport,
		RemoteAddr:      pending.RemoteAddr,
		Conn:            pending.Conn,
		ConnectedAt:     time.Now(),
	}

	if !m.registerSession(sess) {
		return fmt.Errorf("connection manager closed")
	}
	m.runSessionLoop(sess, true)
	return nil
}

// RejectPairing rejects a pending pairing request.
func (m *Manager) RejectPairing(deviceID string) error {
	m.mu.Lock()
	pending, ok := m.pendingPairings[deviceID]
	if ok {
		if pending.timer != nil {
			pending.timer.Stop()
		}
		delete(m.pendingPairings, deviceID)
		_ = m.store.RemoveIfUntrusted(deviceID)
	}
	m.mu.Unlock()

	if !ok {
		return fmt.Errorf("no pending pairing for device %s", deviceID)
	}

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
