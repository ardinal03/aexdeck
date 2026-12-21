package connmanager

import (
	"context"
	"crypto/ed25519"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"sync"
	"time"

	"aexdeck/internal/discovery"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
)

var transportPriority = []transport.TransportType{
	transport.TransportWiFi,
	transport.TransportLAN,
}

// Dial establishes a transport connection without starting a protocol session.
func (m *Manager) Dial(ttype transport.TransportType, address string, timeout time.Duration) (transport.Conn, error) {
	m.mu.RLock()
	dialer, ok := m.dialers[ttype]
	m.mu.RUnlock()
	if !ok {
		return nil, fmt.Errorf("no dialer registered for transport %s", ttype)
	}
	return dialer.Dial(address, timeout)
}

func (m *Manager) dialContext(ctx context.Context, ttype transport.TransportType, address string, timeout time.Duration) (transport.Conn, error) {
	m.mu.RLock()
	dialer, ok := m.dialers[ttype]
	m.mu.RUnlock()
	if !ok {
		return nil, fmt.Errorf("no dialer registered for transport %s", ttype)
	}
	if cd, ok := dialer.(transport.ContextDialer); ok {
		dialCtx := ctx
		var cancel context.CancelFunc
		if timeout > 0 {
			dialCtx, cancel = context.WithTimeout(ctx, timeout)
			defer cancel()
		}
		return cd.DialContext(dialCtx, address)
	}
	return dialer.Dial(address, timeout)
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

func (m *Manager) effectiveNetWakeCooldown() time.Duration {
	if m.netWakeCooldown > 0 {
		return m.netWakeCooldown
	}
	return defaultNetWakeCooldown
}

func (m *Manager) currentLocalIPv4Set() map[string]bool {
	m.mu.RLock()
	fn := m.localIPsFn
	m.mu.RUnlock()
	if fn != nil {
		return fn()
	}
	set := make(map[string]bool)
	ifaces, err := net.Interfaces()
	if err != nil {
		return set
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			if ip4 := ipNet.IP.To4(); ip4 != nil {
				set[ip4.String()] = true
			}
		}
	}
	return set
}

// OnNetworkChanged closes active sessions bound to disappeared local IPv4 addresses
// and triggers a rate-limited, bounded wake batch for disconnected trusted devices.
func (m *Manager) OnNetworkChanged() {
	m.mu.RLock()
	if m.closed {
		m.mu.RUnlock()
		return
	}
	active := make(map[string]*Session, len(m.activeSessions))
	for id, sess := range m.activeSessions {
		active[id] = sess
	}
	m.mu.RUnlock()

	localIPs := m.currentLocalIPv4Set()
	staleTargets := make(map[string]*Session)
	if len(localIPs) > 0 {
		for id, sess := range active {
			if sess == nil || sess.Conn == nil {
				continue
			}
			localConn, ok := sess.Conn.(transport.LocalAddrConn)
			if !ok {
				continue
			}
			localIPStr := extractRemoteIP(localConn.LocalAddr())
			ip := net.ParseIP(localIPStr)
			if ip == nil || ip.IsLoopback() || ip.IsUnspecified() {
				continue
			}
			if ip4 := ip.To4(); ip4 != nil && !localIPs[ip4.String()] {
				staleTargets[id] = sess
			}
		}
	}

	type evictedSession struct {
		id   string
		sess *Session
	}
	evicted := make([]evictedSession, 0, len(staleTargets))
	staleClosed := make(map[string]bool, len(staleTargets))
	staleReconnectable := make(map[string]bool, len(staleTargets))
	if len(staleTargets) > 0 {
		m.mu.Lock()
		for id, sess := range staleTargets {
			if m.activeSessions[id] == sess {
				delete(m.activeSessions, id)
				staleClosed[id] = true
				staleReconnectable[id] = sess.Reconnectable
				sess.Reconnectable = false
				evicted = append(evicted, evictedSession{id: id, sess: sess})
			}
		}
		m.mu.Unlock()

		for _, ev := range evicted {
			_ = ev.sess.Conn.Close()
			if m.store != nil {
				_ = m.store.UpdateTransport(ev.id, "none")
			}
			if m.callbacks.OnSessionEnd != nil {
				m.callbacks.OnSessionEnd(ev.id)
			}
		}
	}

	if m.store == nil {
		return
	}
	candidates := make([]string, 0)
	for _, dev := range m.store.List() {
		if !dev.Trusted {
			continue
		}
		if _, isActive := active[dev.ID]; isActive && !staleClosed[dev.ID] {
			continue
		}
		candidates = append(candidates, dev.ID)
	}
	if len(candidates) == 0 {
		return
	}

	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	now := time.Now()
	if !m.lastNetWakeAt.IsZero() && now.Sub(m.lastNetWakeAt) < m.effectiveNetWakeCooldown() {
		var reconnectIDs []string
		for id, shouldReconnect := range staleReconnectable {
			if shouldReconnect {
				reconnectIDs = append(reconnectIDs, id)
				m.wg.Add(1)
			}
		}
		m.mu.Unlock()
		for _, id := range reconnectIDs {
			go func(devID string) {
				defer m.wg.Done()
				m.reconnectSession(devID)
			}(id)
		}
		return
	}
	m.lastNetWakeAt = now
	if m.netChangeCancel != nil {
		m.netChangeCancel()
	}
	batchCtx, batchCancel := context.WithCancel(context.Background())
	m.netChangeCancel = batchCancel
	m.wg.Add(1)
	m.mu.Unlock()

	go func(deviceIDs []string, reconnectFallback map[string]bool) {
		defer m.wg.Done()
		defer batchCancel()

		var batchWg sync.WaitGroup
		sem := make(chan struct{}, maxConcurrentNetworkWakes)
		for _, devID := range deviceIDs {
			select {
			case <-batchCtx.Done():
				batchWg.Wait()
				return
			case <-m.stopCh:
				batchWg.Wait()
				return
			case sem <- struct{}{}:
			}

			batchWg.Add(1)
			go func(id string) {
				defer func() {
					<-sem
					batchWg.Done()
				}()
				ctx, cancel := context.WithTimeout(batchCtx, 8*time.Second)
				defer cancel()
				if _, err := m.ConnectDevice(ctx, id, 3*time.Second); err != nil && reconnectFallback[id] {
					m.reconnectSession(id)
				}
			}(devID)
		}
		batchWg.Wait()
	}(candidates, staleReconnectable)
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

	for {
		select {
		case sess := <-waiterCh:
			cancelSub()
			return sess, nil
		case res := <-outboundCh:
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
	}
}

func (m *Manager) sendWakeLoop(ctx context.Context, dev identity.Device, udpPort, tcpPort int) {
	sendOnce := func(sweepSubnet bool) {
		ts := time.Now().Unix()
		req := discovery.ConnectRequest{
			Type:            "connect_req",
			ProtocolVersion: transport.ProtocolVersion,
			HostID:          m.hostIdentity.ID,
			HostName:        "AEXDeck",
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
				if ep.HostID != dev.ID {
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
			m.mu.RLock()
			if existing, ok := m.activeSessions[dev.ID]; ok {
				m.mu.RUnlock()
				return existing, nil
			}
			m.mu.RUnlock()

			address := net.JoinHostPort(endpoint.Address, fmt.Sprintf("%d", endpoint.Port))

			conn, dialErr := m.dialContext(ctx, ttype, address, timeout)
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

			registered, startedNew := m.registerSessionIfAbsent(sess)
			if registered == nil {
				return nil, fmt.Errorf("connection manager closed or device trust revoked")
			}
			if !startedNew {
				return registered, nil
			}
			_ = m.store.UpdateEndpoint(dev.ID, endpoint.Address, endpoint.Port, string(registered.ActiveTransport), endpoint.HostID)
			m.runSessionLoop(registered, true)
			return registered, nil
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
	setConnMaxMessageSize(conn, transport.PreAuthMaxMessageSize)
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
		DeviceName:      "AEXDeck",
		PublicKeyBase64: identity.EncodePublicKey(m.hostIdentity.PublicKey),
		Timestamp:       timestamp,
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(m.hostIdentity.PrivateKey, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	if err := writeMessageWithDeadline(conn, mustMarshalMessage(transport.TypeHandshakeReq, payload), defaultWriteTimeout); err != nil {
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

	if len(challenge.ChallengeHex) != 64 {
		return nil, errors.New("invalid challenge nonce length")
	}
	if _, err := hex.DecodeString(challenge.ChallengeHex); err != nil {
		return nil, errors.New("invalid challenge nonce encoding")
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
	if err := writeMessageWithDeadline(conn, mustMarshalMessage(transport.TypeChallengeResp, challengeResp), defaultWriteTimeout); err != nil {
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
		setConnMaxMessageSize(conn, transport.MaxMessageSize)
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
		return nil, fmt.Errorf("remote handshake error: %s", sanitizeText(response.Error, maxRemoteErrorLen))
	default:
		return nil, fmt.Errorf("unknown handshake status: %s", sanitizeText(response.Status, 64))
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
