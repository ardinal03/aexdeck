package connmanager

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"sync"
	"time"

	"ubuntu-control-panel/internal/discovery"
	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
)

const (
	defaultChallengeTTL      = 30 * time.Second
	defaultPendingPairingTTL = 2 * time.Minute
	defaultHandshakeTimeout  = 10 * time.Second
	maxConcurrentHandshakes  = 16
	maxPendingPairings       = 16
)

type PendingPairing struct {
	DeviceID        string
	DeviceName      string
	PublicKeyBase64 string
	Transport       transport.TransportType
	RemoteAddr      string
	Conn            transport.Conn
	RequestedAt     time.Time
	timer           *time.Timer
}

type Session struct {
	DeviceID        string
	DeviceName      string
	PublicKeyBase64 string
	ActiveTransport transport.TransportType
	RemoteAddr      string
	Conn            transport.Conn
	ConnectedAt     time.Time
	Reconnectable   bool
}

type Callbacks struct {
	OnPendingPairing func(pending PendingPairing)
	OnSessionStart   func(session *Session)
	OnSessionEnd     func(deviceID string)
	OnMacroCommand   func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error)
}

type Manager struct {
	mu                sync.RWMutex
	hostIdentity      *identity.HostIdentity
	store             *identity.Store
	listeners         []transport.Listener
	dialers           map[transport.TransportType]transport.Dialer
	discovery         *discovery.Manager
	udpDiscoveryPort  int
	tcpPort           int
	activeSessions    map[string]*Session        // key: DeviceID
	sessionWaiters    map[string][]chan *Session // key: DeviceID
	pendingPairings   map[string]*PendingPairing // key: DeviceID
	activeChallenges  map[string]time.Time       // key: challengeHex -> expiresAt
	challengeTTL      time.Duration
	pendingPairingTTL time.Duration
	handshakeTimeout  time.Duration
	handshakeSlots    chan struct{}
	callbacks         Callbacks
	stopCh            chan struct{}
	closed            bool
	wg                sync.WaitGroup
}

func NewManager(hostIdentity *identity.HostIdentity, store *identity.Store, callbacks Callbacks) *Manager {
	return &Manager{
		hostIdentity:      hostIdentity,
		store:             store,
		dialers:           make(map[transport.TransportType]transport.Dialer),
		activeSessions:    make(map[string]*Session),
		sessionWaiters:    make(map[string][]chan *Session),
		pendingPairings:   make(map[string]*PendingPairing),
		activeChallenges:  make(map[string]time.Time),
		challengeTTL:      defaultChallengeTTL,
		pendingPairingTTL: defaultPendingPairingTTL,
		handshakeTimeout:  defaultHandshakeTimeout,
		handshakeSlots:    make(chan struct{}, maxConcurrentHandshakes),
		callbacks:         callbacks,
		stopCh:            make(chan struct{}),
	}
}

// SetChallengeTTL overrides the inbound challenge validity duration.
func (m *Manager) SetChallengeTTL(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.challengeTTL = d
	m.mu.Unlock()
}

// SetPendingPairingTTL overrides the pending pairing expiration duration.
func (m *Manager) SetPendingPairingTTL(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.pendingPairingTTL = d
	m.mu.Unlock()
}

// SetHandshakeTimeout overrides the inbound unauthenticated handshake/challenge deadline.
func (m *Manager) SetHandshakeTimeout(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.handshakeTimeout = d
	m.mu.Unlock()
}

func (m *Manager) effectiveHandshakeTimeout() time.Duration {
	m.mu.RLock()
	d := m.handshakeTimeout
	m.mu.RUnlock()
	if d <= 0 {
		return defaultHandshakeTimeout
	}
	return d
}

func setConnDeadline(conn transport.Conn, t time.Time) {
	if dc, ok := conn.(transport.DeadlineConn); ok {
		_ = dc.SetDeadline(t)
	}
}

// AddListener registers and starts accepting connections on a network transport listener.
func (m *Manager) AddListener(l transport.Listener) {
	m.mu.Lock()
	m.listeners = append(m.listeners, l)
	m.mu.Unlock()

	m.wg.Add(1)
	go func() {
		defer m.wg.Done()
		m.listenLoop(l)
	}()
}

func (m *Manager) listenLoop(l transport.Listener) {
	for {
		conn, err := l.Accept()
		if err != nil {
			select {
			case <-m.stopCh:
				return
			default:
				log.Printf("[%s] Accept error: %v", l.TransportType(), err)
				return
			}
		}

		m.mu.RLock()
		closed := m.closed
		m.mu.RUnlock()
		if closed {
			_ = conn.Close()
			return
		}

		m.wg.Add(1)
		go func(c transport.Conn) {
			defer m.wg.Done()
			m.handleIncomingConn(c)
		}(conn)
	}
}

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
		m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake message")
		_ = conn.Close()
		return
	}

	var req transport.HandshakeRequest
	if err := json.Unmarshal(msg.Payload, &req); err != nil {
		m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake payload")
		_ = conn.Close()
		return
	}

	if req.ProtocolVersion != transport.ProtocolVersion {
		m.sendHandshakeResponse(conn, transport.StatusError, "unsupported protocol version")
		_ = conn.Close()
		return
	}

	// 2. Validate Device Identity

	pubKey, err := identity.DecodePublicKey(req.PublicKeyBase64)
	if err != nil {
		m.sendHandshakeResponse(conn, transport.StatusError, "invalid public key")
		_ = conn.Close()
		return
	}

	computedID := identity.DeviceID(pubKey)
	if computedID != req.DeviceID {
		m.sendHandshakeResponse(conn, transport.StatusError, "device ID mismatch")
		_ = conn.Close()
		return
	}

	if req.Timestamp < time.Now().Add(-5*time.Minute).Unix() || req.Timestamp > time.Now().Add(5*time.Minute).Unix() {
		m.sendHandshakeResponse(conn, transport.StatusError, "handshake timestamp outside acceptable window")
		_ = conn.Close()
		return
	}
	requestSignature, err := base64.StdEncoding.DecodeString(req.Signature)
	if err != nil || !identity.Verify(pubKey, handshakeRequestSigningPayload(req), requestSignature) {
		m.sendHandshakeResponse(conn, transport.StatusError, "invalid handshake signature")
		_ = conn.Close()
		return
	}

	// 3. Check if device is trusted in store
	dev, found := m.store.Get(req.DeviceID)
	if found && dev.Trusted {
		trustedPubKey, err := dev.GetPublicKey()
		if err != nil || dev.PublicKeyBase64 != req.PublicKeyBase64 {
			m.sendHandshakeResponse(conn, transport.StatusError, "trusted public key mismatch")
			_ = conn.Close()
			return
		}
		// Authenticated challenge flow for trusted device
		if err := m.authenticateChallenge(conn, trustedPubKey); err != nil {
			m.sendHandshakeResponse(conn, transport.StatusError, "authentication challenge failed")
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
			m.sendHandshakeResponse(conn, transport.StatusRejected, "device trust revoked")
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

		m.sendHandshakeResponse(conn, transport.StatusApproved, "")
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
		m.sendHandshakeResponse(conn, transport.StatusError, "authentication challenge failed")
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
		m.sendHandshakeResponse(conn, transport.StatusError, "too many pending pairing requests")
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
		m.sendHandshakeResponse(conn, transport.StatusError, "too many pending pairing requests")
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

	m.sendHandshakeResponse(target.Conn, transport.StatusError, "pairing request expired")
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

func (m *Manager) registerSession(sess *Session) bool {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return false
	}
	if existing, ok := m.activeSessions[sess.DeviceID]; ok {
		_ = existing.Conn.Close()
	}
	m.activeSessions[sess.DeviceID] = sess
	waiters := m.sessionWaiters[sess.DeviceID]
	delete(m.sessionWaiters, sess.DeviceID)
	m.mu.Unlock()

	for _, ch := range waiters {
		select {
		case ch <- sess:
		default:
		}
	}

	if m.callbacks.OnSessionStart != nil {
		m.callbacks.OnSessionStart(sess)
	}
	return true
}

func (m *Manager) addSessionWaiter(deviceID string) chan *Session {
	ch := make(chan *Session, 1)
	m.mu.Lock()
	m.sessionWaiters[deviceID] = append(m.sessionWaiters[deviceID], ch)
	m.mu.Unlock()
	return ch
}

func (m *Manager) removeSessionWaiter(deviceID string, target chan *Session) {
	m.mu.Lock()
	defer m.mu.Unlock()
	waiters := m.sessionWaiters[deviceID]
	for i, ch := range waiters {
		if ch == target {
			waiters = append(waiters[:i], waiters[i+1:]...)
			break
		}
	}
	if len(waiters) == 0 {
		delete(m.sessionWaiters, deviceID)
	} else {
		m.sessionWaiters[deviceID] = waiters
	}
}

func extractRemoteIP(remoteAddr string) string {
	if remoteAddr == "" {
		return ""
	}
	host, _, err := net.SplitHostPort(remoteAddr)
	if err == nil {
		return host
	}
	if ip := net.ParseIP(remoteAddr); ip != nil {
		return ip.String()
	}
	return ""
}

func (m *Manager) runSessionLoop(sess *Session, async bool) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return
	}
	m.wg.Add(1)
	m.mu.Unlock()

	if async {
		go func() {
			defer m.wg.Done()
			m.sessionLoop(sess)
		}()
		return
	}
	defer m.wg.Done()
	m.sessionLoop(sess)
}

func (m *Manager) sessionLoop(sess *Session) {
	defer func() {
		m.mu.Lock()
		current, ok := m.activeSessions[sess.DeviceID]
		wasCurrent := ok && current == sess
		if wasCurrent {
			delete(m.activeSessions, sess.DeviceID)
		}
		reconnectable := wasCurrent && sess.Reconnectable && !m.closed
		if reconnectable {
			m.wg.Add(1)
		}
		m.mu.Unlock()

		_ = sess.Conn.Close()
		if !wasCurrent {
			return
		}

		_ = m.store.UpdateTransport(sess.DeviceID, "none")

		if m.callbacks.OnSessionEnd != nil {
			m.callbacks.OnSessionEnd(sess.DeviceID)
		}
		if reconnectable {
			go func() {
				defer m.wg.Done()
				m.reconnectSession(sess.DeviceID)
			}()
		}
	}()

	for {
		data, err := sess.Conn.ReadMessage()
		if err != nil {
			return
		}

		var msg transport.Message
		if err := json.Unmarshal(data, &msg); err != nil {
			continue
		}

		switch msg.Type {
		case transport.TypePing:
			pongMsg, _ := json.Marshal(transport.Message{Type: transport.TypePong})
			_ = sess.Conn.WriteMessage(pongMsg)

		case transport.TypeMacroCmd:
			var req transport.MacroCommandRequest
			var resp *transport.MacroCommandResponse
			if err := json.Unmarshal(msg.Payload, &req); err != nil {
				resp = &transport.MacroCommandResponse{Success: false, Error: "invalid macro command payload"}
			} else if m.callbacks.OnMacroCommand != nil {
				out, err := m.callbacks.OnMacroCommand(sess.DeviceID, req)
				if err != nil {
					resp = &transport.MacroCommandResponse{Success: false, Error: err.Error()}
				} else {
					resp = out
				}
			} else {
				resp = &transport.MacroCommandResponse{Success: false, Error: "no macro handler configured"}
			}

			payload, _ := json.Marshal(resp)
			respMsg, _ := json.Marshal(transport.Message{
				Type:    transport.TypeMacroResp,
				Payload: payload,
			})
			_ = sess.Conn.WriteMessage(respMsg)
		}
	}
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

	// Update store to trusted and persist last observed IP
	if err := m.store.SetTrusted(deviceID, true); err != nil {
		_ = pending.Conn.Close()
		return err
	}
	_ = m.store.UpdateLastIP(deviceID, extractRemoteIP(pending.RemoteAddr))

	// Issue approval and register session
	m.sendHandshakeResponse(pending.Conn, transport.StatusApproved, "")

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

	m.sendHandshakeResponse(pending.Conn, transport.StatusRejected, "pairing request rejected by host user")
	_ = pending.Conn.Close()
	return nil
}

// RemoveDevice revokes trust and closes active connection for a device.
func (m *Manager) RemoveDevice(deviceID string) error {
	m.mu.Lock()
	if sess, ok := m.activeSessions[deviceID]; ok {
		delete(m.activeSessions, deviceID)
		sess.Reconnectable = false
		_ = sess.Conn.Close()
	}
	if pending, ok := m.pendingPairings[deviceID]; ok {
		if pending.timer != nil {
			pending.timer.Stop()
		}
		delete(m.pendingPairings, deviceID)
		_ = pending.Conn.Close()
	}
	m.mu.Unlock()

	return m.store.Remove(deviceID)
}

// DisconnectSession closes the active connection for a device without revoking trust.
func (m *Manager) DisconnectSession(deviceID string) error {
	m.mu.Lock()
	sess, ok := m.activeSessions[deviceID]
	if ok {
		delete(m.activeSessions, deviceID)
		if sess != nil {
			sess.Reconnectable = false
		}
	}
	m.mu.Unlock()

	if ok && sess != nil {
		_ = sess.Conn.Close()
		_ = m.store.UpdateTransport(deviceID, "none")
	}
	return nil
}

// ListActiveSessions returns all currently connected sessions.
func (m *Manager) ListActiveSessions() []*Session {
	m.mu.RLock()
	defer m.mu.RUnlock()
	list := make([]*Session, 0, len(m.activeSessions))
	for _, s := range m.activeSessions {
		list = append(list, s)
	}
	return list
}

// ListPendingPairings returns all pending pairing requests.
func (m *Manager) ListPendingPairings() []PendingPairing {
	m.mu.RLock()
	defer m.mu.RUnlock()
	list := make([]PendingPairing, 0, len(m.pendingPairings))
	for _, p := range m.pendingPairings {
		list = append(list, *p)
	}
	return list
}

// AddDialer registers a transport dialer for outbound connections.
func (m *Manager) AddDialer(d transport.Dialer) {
	if d == nil {
		return
	}
	m.mu.Lock()
	m.dialers[d.TransportType()] = d
	m.mu.Unlock()
}

// Dial establishes a transport connection without starting a protocol session.
// Discovery/UI code can supply an endpoint and transport explicitly.
func (m *Manager) Dial(ttype transport.TransportType, address string, timeout time.Duration) (transport.Conn, error) {
	m.mu.RLock()
	dialer, ok := m.dialers[ttype]
	m.mu.RUnlock()
	if !ok {
		return nil, fmt.Errorf("no dialer registered for transport %s", ttype)
	}
	return dialer.Dial(address, timeout)
}

// AddDiscovery registers discovery used by outbound ConnectDevice calls.
func (m *Manager) AddDiscovery(mgr *discovery.Manager, udpPort int) {
	m.mu.Lock()
	m.discovery = mgr
	m.udpDiscoveryPort = udpPort
	m.mu.Unlock()
}

// SetTCPPort records the local TLS listening port advertised in UDP wake connect_req packets.
func (m *Manager) SetTCPPort(port int) {
	m.mu.Lock()
	m.tcpPort = port
	m.mu.Unlock()
}

var transportPriority = []transport.TransportType{
	transport.TransportWiFi,
	transport.TransportLAN,
}

func (m *Manager) orderedDialTransports() []transport.TransportType {
	m.mu.RLock()
	defer m.mu.RUnlock()

	ordered := make([]transport.TransportType, 0, len(m.dialers))
	seen := make(map[transport.TransportType]bool, len(m.dialers))
	for _, ttype := range transportPriority {
		if _, ok := m.dialers[ttype]; ok {
			ordered = append(ordered, ttype)
			seen[ttype] = true
		}
	}
	for ttype := range m.dialers {
		if !seen[ttype] {
			ordered = append(ordered, ttype)
		}
	}
	return ordered
}

// ConnectDevice discovers, dials, or wakes a trusted device (via signed UDP connect_req)
// and returns the active authenticated session.
func (m *Manager) ConnectDevice(ctx context.Context, deviceID string, timeout time.Duration) (*Session, error) {
	m.mu.RLock()
	if existing, ok := m.activeSessions[deviceID]; ok {
		m.mu.RUnlock()
		return existing, nil
	}
	disc := m.discovery
	udpPort := m.udpDiscoveryPort
	tcpPort := m.tcpPort
	m.mu.RUnlock()

	dev, found := m.store.Get(deviceID)
	if !found {
		return nil, fmt.Errorf("device %s not found", deviceID)
	}
	if !dev.Trusted {
		return nil, fmt.Errorf("device %s is not trusted", deviceID)
	}

	remotePub, err := dev.GetPublicKey()
	if err != nil {
		return nil, err
	}

	transports := m.orderedDialTransports()
	canWake := udpPort > 0 && tcpPort > 0
	canOutbound := len(transports) > 0 && ((dev.EndpointAddress != "" && dev.EndpointPort > 0) || disc != nil)

	if !canWake && len(transports) == 0 {
		return nil, fmt.Errorf("could not connect to device %s: no outbound dialers registered", deviceID)
	}

	waiterCh := m.addSessionWaiter(deviceID)
	defer m.removeSessionWaiter(deviceID, waiterCh)

	// Re-check activeSessions after registering waiter to avoid missing a concurrent inbound connect.
	m.mu.RLock()
	if existing, ok := m.activeSessions[deviceID]; ok {
		m.mu.RUnlock()
		return existing, nil
	}
	m.mu.RUnlock()

	subCtx, cancelSub := context.WithCancel(ctx)
	defer cancelSub()

	if canWake {
		go m.sendWakeLoop(subCtx, dev, udpPort, tcpPort)
	}

	type outboundResult struct {
		sess *Session
		err  error
	}
	outboundCh := make(chan outboundResult, 1)
	if canOutbound {
		go func() {
			sess, outErr := m.tryOutboundConnect(subCtx, dev, remotePub, transports, disc, udpPort, timeout)
			outboundCh <- outboundResult{sess: sess, err: outErr}
		}()
	} else if !canWake {
		return nil, fmt.Errorf("could not connect to device %s: no discovered or persisted endpoints", deviceID)
	}

	var outboundErr error
	outboundDone := !canOutbound

	for {
		select {
		case sess := <-waiterCh:
			cancelSub()
			return sess, nil
		case res := <-outboundCh:
			outboundDone = true
			if res.err == nil && res.sess != nil {
				cancelSub()
				return res.sess, nil
			}
			outboundErr = res.err
			if !canWake {
				return nil, outboundErr
			}
		case <-ctx.Done():
			if canWake {
				return nil, fmt.Errorf("device %s did not respond to connect request (ensure the app is open on the same Wi-Fi/LAN)", dev.Name)
			}
			if outboundErr != nil {
				return nil, outboundErr
			}
			return nil, fmt.Errorf("could not connect to device %s: %w", deviceID, ctx.Err())
		case <-m.stopCh:
			return nil, fmt.Errorf("connection manager closed")
		}
		if outboundDone && !canWake {
			return nil, outboundErr
		}
	}
}

func (m *Manager) sendWakeLoop(ctx context.Context, dev identity.Device, udpPort, tcpPort int) {
	sendOnce := func(sweepSubnet bool) {
		ts := time.Now().Unix()
		req := discovery.ConnectRequest{
			Type:            "connect_req",
			ProtocolVersion: transport.ProtocolVersion,
			HostID:          m.hostIdentity.ID,
			HostName:        "Ubuntu Control Panel",
			TargetDeviceID:  dev.ID,
			TCPPort:         tcpPort,
			Timestamp:       ts,
		}
		signFn := func(payload []byte) string {
			sig := identity.Sign(m.hostIdentity.PrivateKey, payload)
			return base64.StdEncoding.EncodeToString(sig)
		}
		unicast := []string{}
		if dev.LastIP != "" {
			unicast = append(unicast, dev.LastIP)
		}
		if err := discovery.SendSignedConnectRequest(unicast, udpPort, req, signFn, sweepSubnet); err != nil {
			log.Printf("UDP wake send failed for %s: %v", dev.Name, err)
		}
	}

	attempt := 0
	sendOnce(false)
	ticker := time.NewTicker(1500 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-m.stopCh:
			return
		case <-ticker.C:
			attempt++
			// On second attempt (and if LastIP is unknown), sweep local /24 unicast to bypass
			// Wi-Fi routers that drop UDP broadcast packets.
			sendOnce(attempt == 1 || (attempt == 3 && dev.LastIP == ""))
		}
	}
}

func (m *Manager) tryOutboundConnect(
	ctx context.Context,
	dev identity.Device,
	remotePub ed25519.PublicKey,
	transports []transport.TransportType,
	disc *discovery.Manager,
	udpPort int,
	timeout time.Duration,
) (*Session, error) {
	candidates := make([]discovery.Endpoint, 0)
	if dev.EndpointAddress != "" && dev.EndpointPort > 0 {
		candidates = append(candidates, discovery.Endpoint{HostID: dev.EndpointHostID, Address: dev.EndpointAddress, Port: dev.EndpointPort})
	}

	if disc != nil {
		if discovered, discoverErr := disc.Discover(ctx, udpPort); discoverErr == nil {
			for _, ep := range discovered {
				if ep.HostID == m.hostIdentity.ID {
					continue
				}
				if ep.HostID != "" && ep.HostID != dev.ID {
					continue
				}
				candidates = append(candidates, ep)
			}
		}
	}

	uniqueEndpoints := make([]discovery.Endpoint, 0, len(candidates))
	seen := make(map[string]bool, len(candidates))
	for _, endpoint := range candidates {
		address := net.JoinHostPort(endpoint.Address, fmt.Sprintf("%d", endpoint.Port))
		if seen[address] {
			continue
		}
		seen[address] = true
		uniqueEndpoints = append(uniqueEndpoints, endpoint)
	}

	var lastErr error
	for _, ttype := range transports {
		for _, endpoint := range uniqueEndpoints {
			if ctx.Err() != nil {
				return nil, fmt.Errorf("could not connect to device %s: %w", dev.ID, ctx.Err())
			}
			address := net.JoinHostPort(endpoint.Address, fmt.Sprintf("%d", endpoint.Port))

			conn, dialErr := m.Dial(ttype, address, timeout)
			if dialErr != nil {
				lastErr = dialErr
				continue
			}

			sess, authErr := m.authenticateOutbound(ctx, conn, dev, remotePub, endpoint)
			if authErr != nil {
				_ = conn.Close()
				lastErr = authErr
				continue
			}
			if ctx.Err() != nil {
				_ = conn.Close()
				return nil, fmt.Errorf("could not connect to device %s: %w", dev.ID, ctx.Err())
			}

			_ = m.store.UpdateEndpoint(dev.ID, endpoint.Address, endpoint.Port, string(sess.ActiveTransport), endpoint.HostID)
			if !m.registerSession(sess) {
				return nil, fmt.Errorf("connection manager closed")
			}
			m.runSessionLoop(sess, true)
			return sess, nil
		}
	}

	if lastErr == nil {
		lastErr = errors.New("no discovered or persisted endpoints")
	}
	return nil, fmt.Errorf("could not connect to device %s: %w", dev.ID, lastErr)
}

func (m *Manager) authenticateOutbound(ctx context.Context, conn transport.Conn, dev identity.Device, remotePub ed25519.PublicKey, endpoint discovery.Endpoint) (*Session, error) {
	deadline := time.Now().Add(m.effectiveHandshakeTimeout())
	if ctxDeadline, ok := ctx.Deadline(); ok && ctxDeadline.Before(deadline) {
		deadline = ctxDeadline
	}
	setConnDeadline(conn, deadline)

	authDone := make(chan struct{})
	cancelDone := make(chan struct{})
	go func() {
		defer close(cancelDone)
		select {
		case <-ctx.Done():
			_ = conn.Close()
		case <-authDone:
		}
	}()
	var stopWatchOnce sync.Once
	stopWatch := func() {
		stopWatchOnce.Do(func() {
			close(authDone)
			<-cancelDone
		})
	}
	defer stopWatch()

	timestamp := time.Now().Unix()
	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        m.hostIdentity.ID,
		DeviceName:      "Ubuntu Control Panel",
		PublicKeyBase64: identity.EncodePublicKey(m.hostIdentity.PublicKey),
		Timestamp:       timestamp,
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(m.hostIdentity.PrivateKey, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	if err := conn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, payload)); err != nil {
		return nil, err
	}

	challengeData, err := conn.ReadMessage()
	if err != nil {
		return nil, err
	}
	var challengeMsg transport.Message
	if err := json.Unmarshal(challengeData, &challengeMsg); err != nil || challengeMsg.Type != transport.TypeChallengeReq {
		return nil, errors.New("invalid challenge request")
	}
	var challenge transport.AuthChallengeRequest
	if err := json.Unmarshal(challengeMsg.Payload, &challenge); err != nil {
		return nil, errors.New("invalid challenge payload")
	}
	if challenge.ProtocolVersion != transport.ProtocolVersion {
		return nil, errors.New("unsupported challenge protocol version")
	}
	if challenge.Timestamp < time.Now().Add(-5*time.Minute).Unix() || challenge.Timestamp > time.Now().Add(5*time.Minute).Unix() {
		return nil, errors.New("challenge timestamp outside acceptable window")
	}

	if challenge.ChallengeHex == "" {
		return nil, errors.New("empty challenge nonce")
	}
	if challenge.HostSignature == "" {
		return nil, errors.New("missing remote host challenge signature")
	}
	challengeSignaturePayload := []byte(fmt.Sprintf("%s\n%s\n%d", transport.ProtocolVersion, challenge.ChallengeHex, challenge.Timestamp))
	hostSig, decodeErr := base64.StdEncoding.DecodeString(challenge.HostSignature)
	if decodeErr != nil || !identity.Verify(remotePub, challengeSignaturePayload, hostSig) {
		return nil, errors.New("invalid remote host challenge signature")
	}

	clientResponseSignature := identity.Sign(m.hostIdentity.PrivateKey, []byte(challenge.ChallengeHex))
	challengeResp, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(clientResponseSignature),
	})
	if err := conn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, challengeResp)); err != nil {
		return nil, err
	}

	responseData, err := conn.ReadMessage()
	if err != nil {
		return nil, err
	}
	var responseMsg transport.Message
	if err := json.Unmarshal(responseData, &responseMsg); err != nil || responseMsg.Type != transport.TypeHandshakeResp {
		return nil, errors.New("invalid handshake response")
	}
	var response transport.HandshakeResponse
	if err := json.Unmarshal(responseMsg.Payload, &response); err != nil {
		return nil, errors.New("invalid handshake response payload")
	}
	if response.ProtocolVersion != transport.ProtocolVersion {
		return nil, errors.New("unsupported handshake protocol version")
	}
	if response.Timestamp < time.Now().Add(-5*time.Minute).Unix() || response.Timestamp > time.Now().Add(5*time.Minute).Unix() {
		return nil, errors.New("handshake timestamp outside acceptable window")
	}

	responsePub, err := identity.DecodePublicKey(response.HostPublicKey)
	if err != nil {
		return nil, err
	}
	if identity.DeviceID(responsePub) != response.HostID {
		return nil, errors.New("host ID mismatch")
	}
	if !identity.Verify(responsePub, handshakeResponseSigningPayload(response), mustDecodeBase64(response.Signature)) {
		return nil, errors.New("invalid handshake response signature")
	}
	if len(remotePub) != ed25519.PublicKeySize {
		return nil, errors.New("invalid trusted device public key")
	}
	if response.HostPublicKey != dev.PublicKeyBase64 {
		return nil, errors.New("remote host public key differs from trusted device key")
	}

	switch response.Status {
	case transport.StatusApproved:
		stopWatch()
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		setConnDeadline(conn, time.Time{})
		return &Session{
			DeviceID:        dev.ID,
			DeviceName:      dev.Name,
			PublicKeyBase64: dev.PublicKeyBase64,
			ActiveTransport: conn.TransportType(),
			RemoteAddr:      conn.RemoteAddr(),
			Conn:            conn,
			ConnectedAt:     time.Now(),
			Reconnectable:   true,
		}, nil
	case transport.StatusRejected:
		return nil, errors.New("connection rejected")
	case transport.StatusPendingApproval:
		return nil, errors.New("remote device requires pairing approval")
	case transport.StatusError:
		return nil, fmt.Errorf("remote handshake error: %s", response.Error)
	default:
		return nil, fmt.Errorf("unknown handshake status: %s", response.Status)
	}
}

func mustMarshalMessage(messageType string, payload []byte) []byte {
	data, _ := json.Marshal(transport.Message{Type: messageType, Payload: payload})
	return data
}

func mustDecodeBase64(value string) []byte {
	decoded, _ := base64.StdEncoding.DecodeString(value)
	return decoded
}

func (m *Manager) Close() {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	m.closed = true
	close(m.stopCh)
	for _, l := range m.listeners {
		_ = l.Close()
	}
	for _, s := range m.activeSessions {
		s.Reconnectable = false
		_ = s.Conn.Close()
	}
	for id, p := range m.pendingPairings {
		if p.timer != nil {
			p.timer.Stop()
		}
		_ = p.Conn.Close()
		delete(m.pendingPairings, id)
	}
	m.mu.Unlock()
	m.wg.Wait()
}

// SendMessage sends an unsolicited protocol message to a specific active session.
func (m *Manager) SendMessage(deviceID string, msgType string, payload any) error {
	m.mu.RLock()
	sess, ok := m.activeSessions[deviceID]
	m.mu.RUnlock()
	if !ok || sess == nil || sess.Conn == nil {
		return fmt.Errorf("no active session for device %s", deviceID)
	}
	return writeEnvelope(sess.Conn, msgType, payload)
}

// BroadcastMessage sends an unsolicited protocol message to all active authenticated sessions.
func (m *Manager) BroadcastMessage(msgType string, payload any) {
	m.mu.RLock()
	sessions := make([]*Session, 0, len(m.activeSessions))
	for _, s := range m.activeSessions {
		if s != nil && s.Conn != nil {
			sessions = append(sessions, s)
		}
	}
	m.mu.RUnlock()

	if len(sessions) == 0 {
		return
	}
	data, err := marshalEnvelope(msgType, payload)
	if err != nil {
		return
	}
	for _, s := range sessions {
		_ = s.Conn.WriteMessage(data)
	}
}

func writeEnvelope(conn transport.Conn, msgType string, payload any) error {
	data, err := marshalEnvelope(msgType, payload)
	if err != nil {
		return err
	}
	return conn.WriteMessage(data)
}

func marshalEnvelope(msgType string, payload any) ([]byte, error) {
	var raw json.RawMessage
	if payload != nil {
		b, err := json.Marshal(payload)
		if err != nil {
			return nil, err
		}
		raw = b
	}
	return json.Marshal(transport.Message{
		Type:    msgType,
		Payload: raw,
	})
}

func handshakeRequestSigningPayload(req transport.HandshakeRequest) []byte {
	return []byte(fmt.Sprintf("%s\n%s\n%s\n%s\n%d", req.ProtocolVersion, req.DeviceID, req.DeviceName, req.PublicKeyBase64, req.Timestamp))
}

func handshakeResponseSigningPayload(resp transport.HandshakeResponse) []byte {
	return []byte(fmt.Sprintf("%s\n%s\n%s\n%s\n%d", resp.ProtocolVersion, resp.Status, resp.HostID, resp.HostPublicKey, resp.Timestamp))
}

// sessionLoopMonitor remains in the existing sessionLoop. Reconnect is attempted only for outbound sessions.
func (m *Manager) reconnectSession(deviceID string) {
	for attempt := 1; attempt <= 3; attempt++ {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_, err := m.ConnectDevice(ctx, deviceID, 2*time.Second)
		cancel()
		if err == nil {
			return
		}
		select {
		case <-m.stopCh:
			return
		case <-time.After(time.Duration(attempt) * time.Second):
		}
	}
}
