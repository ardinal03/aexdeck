package connmanager

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"aexdeck/internal/discovery"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
	"aexdeck/internal/transport/ip"
)

func generateTestLoopbackTLSConfig(t *testing.T) *tls.Config {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("rsa key: %v", err)
	}
	tmpl := x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "aexdeck-test"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("create cert: %v", err)
	}
	return &tls.Config{
		MinVersion: tls.VersionTLS12,
		Certificates: []tls.Certificate{{
			Certificate: [][]byte{der},
			PrivateKey:  key,
		}},
	}
}

func TestInboundHandshakeDeadlineClosesStalledClient(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatalf("host identity: %v", err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatalf("store: %v", err)
	}

	mgr := NewManager(hostIdent, store, Callbacks{})
	mgr.SetHandshakeTimeout(150 * time.Millisecond)
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	mgr.AddListener(listener)

	rawConn, err := net.DialTimeout("tcp", listener.Addr(), 2*time.Second)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	defer rawConn.Close()

	// Do not send anything; server must enforce handshake deadline and close.
	_ = rawConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	buf := make([]byte, 16)
	start := time.Now()
	_, readErr := rawConn.Read(buf)
	elapsed := time.Since(start)
	if readErr == nil {
		t.Fatalf("expected stalled client connection to be closed by server")
	}
	if elapsed > 1500*time.Millisecond {
		t.Fatalf("expected server to close stalled connection quickly, took %v", elapsed)
	}
}

func TestLoopbackTLSMutualAuthAndMacroE2E(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatalf("host identity: %v", err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatalf("store: %v", err)
	}

	clientPub, clientPriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("client key: %v", err)
	}
	clientID := identity.DeviceID(clientPub)
	clientPubB64 := identity.EncodePublicKey(clientPub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Test Android",
		PublicKeyBase64: clientPubB64,
		Trusted:         true,
	}); err != nil {
		t.Fatalf("seed trusted client: %v", err)
	}

	mgr := NewManager(hostIdent, store, Callbacks{
		OnMacroCommand: func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error) {
			if deviceID != clientID {
				return &transport.MacroCommandResponse{Success: false, Error: "unexpected device"}, nil
			}
			return &transport.MacroCommandResponse{
				Success: true,
				Output:  fmt.Sprintf(`{"echo_action":%q}`, cmd.Action),
			}, nil
		},
	})
	defer mgr.Close()

	tlsCfg := generateTestLoopbackTLSConfig(t)
	listener, err := ip.Listen("127.0.0.1:0", tlsCfg, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("tls listen: %v", err)
	}
	mgr.AddListener(listener)

	dialer := ip.NewDialer(&tls.Config{MinVersion: tls.VersionTLS12}, transport.TransportWiFi)
	conn, err := dialer.Dial(listener.Addr(), 3*time.Second)
	if err != nil {
		t.Fatalf("tls dial: %v", err)
	}
	defer conn.Close()

	// 1. Send signed handshake_req
	now := time.Now().Unix()
	hsReq := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Test Android",
		PublicKeyBase64: clientPubB64,
		Timestamp:       now,
	}
	hsReq.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(hsReq)))
	hsPayload, _ := json.Marshal(hsReq)
	hsEnv, _ := json.Marshal(transport.Message{Type: transport.TypeHandshakeReq, Payload: hsPayload})
	if err := conn.WriteMessage(hsEnv); err != nil {
		t.Fatalf("write handshake_req: %v", err)
	}

	// 2. Receive challenge_req & verify host_signature
	rawChallenge, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge_req: %v", err)
	}
	var chMsg transport.Message
	if err := json.Unmarshal(rawChallenge, &chMsg); err != nil || chMsg.Type != transport.TypeChallengeReq {
		t.Fatalf("expected challenge_req, got type=%q err=%v", chMsg.Type, err)
	}
	var chReq transport.AuthChallengeRequest
	if err := json.Unmarshal(chMsg.Payload, &chReq); err != nil {
		t.Fatalf("unmarshal challenge_req: %v", err)
	}
	hostSig, err := base64.StdEncoding.DecodeString(chReq.HostSignature)
	if err != nil || !identity.Verify(hostIdent.PublicKey, []byte(fmt.Sprintf("%s\n%s\n%d", transport.ProtocolVersion, chReq.ChallengeHex, chReq.Timestamp)), hostSig) {
		t.Fatalf("invalid host_signature in challenge_req")
	}

	// 3. Reply challenge_resp
	chResp := transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, []byte(chReq.ChallengeHex))),
	}
	chRespPayload, _ := json.Marshal(chResp)
	chRespEnv, _ := json.Marshal(transport.Message{Type: transport.TypeChallengeResp, Payload: chRespPayload})
	if err := conn.WriteMessage(chRespEnv); err != nil {
		t.Fatalf("write challenge_resp: %v", err)
	}

	// 4. Receive handshake_resp (approved)
	rawHSResp, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("read handshake_resp: %v", err)
	}
	var hsRespMsg transport.Message
	if err := json.Unmarshal(rawHSResp, &hsRespMsg); err != nil || hsRespMsg.Type != transport.TypeHandshakeResp {
		t.Fatalf("expected handshake_resp, got %q err=%v", hsRespMsg.Type, err)
	}
	var hsResp transport.HandshakeResponse
	if err := json.Unmarshal(hsRespMsg.Payload, &hsResp); err != nil || hsResp.Status != transport.StatusApproved {
		t.Fatalf("expected approved handshake_resp, got %+v err=%v", hsResp, err)
	}

	// 5. Ping -> Pong
	pingEnv, _ := json.Marshal(transport.Message{Type: transport.TypePing})
	if err := conn.WriteMessage(pingEnv); err != nil {
		t.Fatalf("write ping: %v", err)
	}
	rawPong, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("read pong: %v", err)
	}
	var pongMsg transport.Message
	if err := json.Unmarshal(rawPong, &pongMsg); err != nil || pongMsg.Type != transport.TypePong {
		t.Fatalf("expected pong, got %q err=%v", pongMsg.Type, err)
	}

	// 6. Authenticated macro_cmd -> macro_resp
	macroPayload, _ := json.Marshal(transport.MacroCommandRequest{
		MacroID: "e2e-audio-1",
		Action:  "audio_get",
	})
	macroEnv, _ := json.Marshal(transport.Message{Type: transport.TypeMacroCmd, Payload: macroPayload})
	if err := conn.WriteMessage(macroEnv); err != nil {
		t.Fatalf("write macro_cmd: %v", err)
	}
	rawMacroResp, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("read macro_resp: %v", err)
	}
	var macroRespMsg transport.Message
	if err := json.Unmarshal(rawMacroResp, &macroRespMsg); err != nil || macroRespMsg.Type != transport.TypeMacroResp {
		t.Fatalf("expected macro_resp, got %q err=%v", macroRespMsg.Type, err)
	}
	var macroResp transport.MacroCommandResponse
	if err := json.Unmarshal(macroRespMsg.Payload, &macroResp); err != nil || !macroResp.Success {
		t.Fatalf("expected successful macro_resp, got %+v err=%v", macroResp, err)
	}
}

func TestOutboundRejectsNonHexChallengeOracle(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatalf("host identity: %v", err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatalf("store: %v", err)
	}
	mgr := NewManager(hostIdent, store, Callbacks{})
	defer mgr.Close()

	remotePub, remotePriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	remoteID := identity.DeviceID(remotePub)
	dev := identity.Device{
		ID:              remoteID,
		Name:            "Remote Peer",
		PublicKeyBase64: identity.EncodePublicKey(remotePub),
		Trusted:         true,
	}

	cases := []struct {
		name      string
		challenge string
	}{
		{"too short", "0123456789abcdef"},
		{"non-hex chars", strings.Repeat("z", 64)},
		{"newline injection", "aexdeck-1\nconnect_req\n" + strings.Repeat("a", 42)},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			c1, c2 := net.Pipe()
			defer c1.Close()
			defer c2.Close()

			fcClient := transport.NewFrameConn(c1, transport.TransportWiFi)
			fcServer := transport.NewFrameConn(c2, transport.TransportWiFi)

			var signedOracleAttempt atomic.Bool
			errCh := make(chan error, 1)
			go func() {
				// Read handshake_req
				if _, err := fcServer.ReadMessage(); err != nil {
					errCh <- err
					return
				}
				now := time.Now().Unix()
				sigPayload := []byte(fmt.Sprintf("%s\n%s\n%d", transport.ProtocolVersion, tc.challenge, now))
				chPayload, _ := json.Marshal(transport.AuthChallengeRequest{
					ProtocolVersion: transport.ProtocolVersion,
					ChallengeHex:    tc.challenge,
					Timestamp:       now,
					HostSignature:   base64.StdEncoding.EncodeToString(identity.Sign(remotePriv, sigPayload)),
				})
				chEnv, _ := json.Marshal(transport.Message{Type: transport.TypeChallengeReq, Payload: chPayload})
				if err := fcServer.WriteMessage(chEnv); err != nil {
					errCh <- err
					return
				}
				// Client must NOT reply with a signed challenge_resp.
				_ = c2.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
				if _, err := fcServer.ReadMessage(); err == nil {
					signedOracleAttempt.Store(true)
				}
				errCh <- nil
			}()

			ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
			defer cancel()
			_, authErr := mgr.authenticateOutbound(ctx, fcClient, dev, remotePub, discovery.Endpoint{Address: "127.0.0.1", Port: 8443})
			if authErr == nil {
				t.Fatalf("expected authenticateOutbound to reject invalid challenge %q", tc.challenge)
			}
			<-errCh
			if signedOracleAttempt.Load() {
				t.Fatalf("client sent challenge_resp for non-hex challenge %q", tc.challenge)
			}
		})
	}
}

func TestRemoveDeviceRevokesSessionFiresOnSessionEndAndBlocksRegister(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	pub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	devID := identity.DeviceID(pub)
	devPubB64 := identity.EncodePublicKey(pub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              devID,
		Name:            "Phone",
		PublicKeyBase64: devPubB64,
		Trusted:         true,
	}); err != nil {
		t.Fatal(err)
	}

	ended := make(chan string, 4)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnSessionEnd: func(id string) {
			ended <- id
		},
	})

	c1, c2 := net.Pipe()
	defer c2.Close()
	sess := &Session{
		DeviceID:        devID,
		DeviceName:      "Phone",
		PublicKeyBase64: devPubB64,
		ActiveTransport: transport.TransportWiFi,
		Conn:            transport.NewFrameConn(c1, transport.TransportWiFi),
		ConnectedAt:     time.Now(),
	}
	if !mgr.registerSession(sess) {
		t.Fatalf("expected initial registerSession to succeed")
	}

	if err := mgr.RemoveDevice(devID); err != nil {
		t.Fatalf("RemoveDevice failed: %v", err)
	}
	select {
	case id := <-ended:
		if id != devID {
			t.Fatalf("OnSessionEnd id = %q, want %q", id, devID)
		}
	case <-time.After(time.Second):
		t.Fatalf("expected OnSessionEnd to fire on RemoveDevice")
	}

	// Revoked device must not be allowed back via registerSession or registerSessionIfAbsent.
	c3, c4 := net.Pipe()
	defer c4.Close()
	revokedSess := &Session{
		DeviceID:        devID,
		DeviceName:      "Phone",
		PublicKeyBase64: devPubB64,
		ActiveTransport: transport.TransportWiFi,
		Conn:            transport.NewFrameConn(c3, transport.TransportWiFi),
	}
	if mgr.registerSession(revokedSess) {
		t.Fatalf("expected registerSession to reject revoked device")
	}
	c5, c6 := net.Pipe()
	defer c6.Close()
	revokedSess2 := &Session{
		DeviceID:        devID,
		DeviceName:      "Phone",
		PublicKeyBase64: devPubB64,
		ActiveTransport: transport.TransportWiFi,
		Conn:            transport.NewFrameConn(c5, transport.TransportWiFi),
	}
	if got, started := mgr.registerSessionIfAbsent(revokedSess2); got != nil || started {
		t.Fatalf("expected registerSessionIfAbsent to reject revoked device")
	}

	mgr.Close()
	if err := mgr.ApprovePairing(devID); err == nil {
		t.Fatalf("expected ApprovePairing on closed manager to fail")
	}
}

func TestInboundRejectsOversizedDeviceNameAndSanitizesControlChars(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}

	pendingCh := make(chan PendingPairing, 2)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnPendingPairing: func(p PendingPairing) {
			pendingCh <- p
		},
	})
	defer mgr.Close()

	// 1. Oversized DeviceName (> 128 bytes) must be rejected before challenge.
	pub1, priv1, _ := ed25519.GenerateKey(rand.Reader)
	id1 := identity.DeviceID(pub1)
	b64_1 := identity.EncodePublicKey(pub1)
	s1, c1 := net.Pipe()
	defer c1.Close()
	go mgr.handleIncomingConn(transport.NewFrameConn(s1, transport.TransportWiFi))

	fc1 := transport.NewFrameConn(c1, transport.TransportWiFi)
	req1 := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        id1,
		DeviceName:      strings.Repeat("X", maxDeviceNameLen+1),
		PublicKeyBase64: b64_1,
		Timestamp:       time.Now().Unix(),
	}
	req1.Signature = base64.StdEncoding.EncodeToString(identity.Sign(priv1, handshakeRequestSigningPayload(req1)))
	p1, _ := json.Marshal(req1)
	e1, _ := json.Marshal(transport.Message{Type: transport.TypeHandshakeReq, Payload: p1})
	if err := fc1.WriteMessage(e1); err != nil {
		t.Fatal(err)
	}
	rawResp, err := fc1.ReadMessage()
	if err != nil {
		t.Fatalf("expected error handshake_resp for oversized DeviceName, got err=%v", err)
	}
	var respMsg transport.Message
	_ = json.Unmarshal(rawResp, &respMsg)
	var hsResp transport.HandshakeResponse
	_ = json.Unmarshal(respMsg.Payload, &hsResp)
	if hsResp.Status != transport.StatusError {
		t.Fatalf("expected StatusError, got %+v", hsResp)
	}

	// 2. Valid length with control/Bidi chars must be sanitized before OnPendingPairing & Store.
	pub2, priv2, _ := ed25519.GenerateKey(rand.Reader)
	id2 := identity.DeviceID(pub2)
	b64_2 := identity.EncodePublicKey(pub2)
	s2, c2 := net.Pipe()
	defer c2.Close()
	go mgr.handleIncomingConn(transport.NewFrameConn(s2, transport.TransportWiFi))

	fc2 := transport.NewFrameConn(c2, transport.TransportWiFi)
	req2 := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        id2,
		DeviceName:      "Pixel\x00\u202e\n9",
		PublicKeyBase64: b64_2,
		Timestamp:       time.Now().Unix(),
	}
	req2.Signature = base64.StdEncoding.EncodeToString(identity.Sign(priv2, handshakeRequestSigningPayload(req2)))
	p2, _ := json.Marshal(req2)
	e2, _ := json.Marshal(transport.Message{Type: transport.TypeHandshakeReq, Payload: p2})
	if err := fc2.WriteMessage(e2); err != nil {
		t.Fatal(err)
	}

	// Complete challenge
	rawCh, err := fc2.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge: %v", err)
	}
	var chMsg transport.Message
	_ = json.Unmarshal(rawCh, &chMsg)
	var chReq transport.AuthChallengeRequest
	_ = json.Unmarshal(chMsg.Payload, &chReq)
	chResp, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(identity.Sign(priv2, []byte(chReq.ChallengeHex))),
	})
	chRespEnv, _ := json.Marshal(transport.Message{Type: transport.TypeChallengeResp, Payload: chResp})
	if err := fc2.WriteMessage(chRespEnv); err != nil {
		t.Fatal(err)
	}
	// Read pending_approval
	if _, err := fc2.ReadMessage(); err != nil {
		t.Fatalf("read pending_approval: %v", err)
	}

	select {
	case p := <-pendingCh:
		if p.DeviceName != "Pixel9" {
			t.Fatalf("expected sanitized DeviceName %q, got %q", "Pixel9", p.DeviceName)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for OnPendingPairing")
	}
}

type blockingWriteConn struct {
	mu       sync.Mutex
	closed   bool
	blockCh  chan struct{}
	deadline atomic.Int64
}

func newBlockingWriteConn() *blockingWriteConn {
	return &blockingWriteConn{blockCh: make(chan struct{})}
}

func (b *blockingWriteConn) ReadMessage() ([]byte, error)     { <-b.blockCh; return nil, errors.New("closed") }
func (b *blockingWriteConn) RemoteAddr() string               { return "127.0.0.1:9999" }
func (b *blockingWriteConn) TransportType() transport.TransportType { return transport.TransportWiFi }
func (b *blockingWriteConn) SetReadDeadline(time.Time) error  { return nil }
func (b *blockingWriteConn) SetWriteDeadline(t time.Time) error {
	if t.IsZero() {
		b.deadline.Store(0)
	} else {
		b.deadline.Store(t.UnixNano())
	}
	return nil
}
func (b *blockingWriteConn) WriteMessage([]byte) error {
	d := b.deadline.Load()
	if d == 0 {
		<-b.blockCh
		return errors.New("closed")
	}
	wait := time.Until(time.Unix(0, d))
	if wait > 50*time.Millisecond {
		wait = 50 * time.Millisecond
	}
	timer := time.NewTimer(wait)
	defer timer.Stop()
	select {
	case <-b.blockCh:
		return errors.New("closed")
	case <-timer.C:
		return net.ErrClosed
	}
}
func (b *blockingWriteConn) Close() error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if !b.closed {
		b.closed = true
		close(b.blockCh)
	}
	return nil
}

func TestSlowMacroDoesNotBlockPongAndBroadcastEvictsStalledPeer(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}

	macroStarted := make(chan struct{})
	releaseMacro := make(chan struct{})
	pub, _, _ := ed25519.GenerateKey(rand.Reader)
	devID := identity.DeviceID(pub)
	devPubB64 := identity.EncodePublicKey(pub)
	_ = store.AddOrUpdate(identity.Device{ID: devID, Name: "Client", PublicKeyBase64: devPubB64, Trusted: true})

	mgr := NewManager(hostIdent, store, Callbacks{
		OnMacroCommand: func(_ string, _ transport.MacroCommandRequest) (*transport.MacroCommandResponse, error) {
			close(macroStarted)
			<-releaseMacro
			return &transport.MacroCommandResponse{Success: true}, nil
		},
	})
	defer mgr.Close()

	s, c := net.Pipe()
	defer c.Close()
	sess := &Session{
		DeviceID:        devID,
		DeviceName:      "Client",
		PublicKeyBase64: devPubB64,
		ActiveTransport: transport.TransportWiFi,
		Conn:            transport.NewFrameConn(s, transport.TransportWiFi),
		ConnectedAt:     time.Now(),
	}
	if !mgr.registerSession(sess) {
		t.Fatal("registerSession failed")
	}
	mgr.runSessionLoop(sess, true)

	fc := transport.NewFrameConn(c, transport.TransportWiFi)
	macroPayload, _ := json.Marshal(transport.MacroCommandRequest{MacroID: "slow-1", Action: "display_refresh"})
	macroEnv, _ := json.Marshal(transport.Message{Type: transport.TypeMacroCmd, Payload: macroPayload})
	if err := fc.WriteMessage(macroEnv); err != nil {
		t.Fatal(err)
	}
	<-macroStarted

	// While slow macro is blocked, ping must still receive pong immediately.
	pingEnv, _ := json.Marshal(transport.Message{Type: transport.TypePing})
	if err := fc.WriteMessage(pingEnv); err != nil {
		t.Fatal(err)
	}
	_ = c.SetReadDeadline(time.Now().Add(1 * time.Second))
	pongRaw, err := fc.ReadMessage()
	if err != nil {
		t.Fatalf("expected pong while slow macro is running: %v", err)
	}
	var pongMsg transport.Message
	_ = json.Unmarshal(pongRaw, &pongMsg)
	if pongMsg.Type != transport.TypePong {
		t.Fatalf("expected TypePong, got %q", pongMsg.Type)
	}
	close(releaseMacro)
	// Drain macro_resp and disconnect first session cleanly before testing BroadcastMessage eviction.
	_, _ = fc.ReadMessage()
	_ = mgr.DisconnectSession(devID)

	// BroadcastMessage with a stalled peer must hit write deadline and close the stalled conn.
	stalledConn := newBlockingWriteConn()
	pub2, _, _ := ed25519.GenerateKey(rand.Reader)
	id2 := identity.DeviceID(pub2)
	b64_2 := identity.EncodePublicKey(pub2)
	_ = store.AddOrUpdate(identity.Device{ID: id2, Name: "Stalled", PublicKeyBase64: b64_2, Trusted: true})
	stalledSess := &Session{
		DeviceID:        id2,
		DeviceName:      "Stalled",
		PublicKeyBase64: b64_2,
		ActiveTransport: transport.TransportWiFi,
		Conn:            stalledConn,
	}
	if !mgr.registerSession(stalledSess) {
		t.Fatal("registerSession stalled failed")
	}
	start := time.Now()
	mgr.BroadcastMessage(transport.TypePong, struct{}{})
	if time.Since(start) > 2*time.Second {
		t.Fatalf("BroadcastMessage took too long: %v", time.Since(start))
	}
	stalledConn.mu.Lock()
	closed := stalledConn.closed
	stalledConn.mu.Unlock()
	if !closed {
		t.Fatalf("expected stalled peer connection to be closed on write timeout")
	}
}

func TestApprovePairingRollsBackTrustWhenResponseWriteFails(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	pub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	devID := identity.DeviceID(pub)
	devPubB64 := identity.EncodePublicKey(pub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              devID,
		Name:            "CanceledPhone",
		PublicKeyBase64: devPubB64,
		Trusted:         false,
	}); err != nil {
		t.Fatal(err)
	}

	c1, c2 := net.Pipe()
	_ = c1.Close() // Simulate client already disconnected before host user clicks Approve.
	defer c2.Close()

	mgr := NewManager(hostIdent, store, Callbacks{})
	mgr.mu.Lock()
	mgr.pendingPairings[devID] = &PendingPairing{
		DeviceID:        devID,
		DeviceName:      "CanceledPhone",
		PublicKeyBase64: devPubB64,
		Transport:       transport.TransportWiFi,
		RemoteAddr:      "192.168.1.50:55555",
		Conn:            transport.NewFrameConn(c2, transport.TransportWiFi),
	}
	mgr.mu.Unlock()

	if err := mgr.ApprovePairing(devID); err == nil {
		t.Fatalf("expected ApprovePairing to fail when response write fails on closed client conn")
	}

	if dev, exists := store.Get(devID); exists && dev.Trusted {
		t.Fatalf("expected trust to be rolled back when ApprovePairing write fails, got %+v", dev)
	}
}

func TestApprovePairingSetsReconnectableAndExpireFiresCallback(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}

	// 1. Verify expirePendingPairing invokes OnPendingPairingExpired.
	pub1, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	devID1 := identity.DeviceID(pub1)
	devPub1 := identity.EncodePublicKey(pub1)
	if err := store.AddOrUpdate(identity.Device{ID: devID1, Name: "ExpirePhone", PublicKeyBase64: devPub1}); err != nil {
		t.Fatal(err)
	}
	expiredCh := make(chan string, 1)
	startedCh := make(chan *Session, 1)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnPendingPairingExpired: func(deviceID string) {
			expiredCh <- deviceID
		},
		OnSessionStart: func(sess *Session) {
			startedCh <- sess
		},
	})
	defer mgr.Close()

	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()
	go func() {
		_, _ = io.Copy(io.Discard, c1)
	}()
	pending1 := &PendingPairing{
		DeviceID:        devID1,
		DeviceName:      "ExpirePhone",
		PublicKeyBase64: devPub1,
		Transport:       transport.TransportWiFi,
		Conn:            transport.NewFrameConn(c2, transport.TransportWiFi),
	}
	mgr.mu.Lock()
	mgr.pendingPairings[devID1] = pending1
	mgr.mu.Unlock()
	mgr.expirePendingPairing(devID1, pending1)

	select {
	case got := <-expiredCh:
		if got != devID1 {
			t.Fatalf("OnPendingPairingExpired id = %q, want %q", got, devID1)
		}
	case <-time.After(time.Second):
		t.Fatalf("expected OnPendingPairingExpired callback to fire")
	}

	// 2. Verify ApprovePairing creates a Reconnectable session.
	pub2, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	devID2 := identity.DeviceID(pub2)
	devPub2 := identity.EncodePublicKey(pub2)
	if err := store.AddOrUpdate(identity.Device{ID: devID2, Name: "ApprovedPhone", PublicKeyBase64: devPub2}); err != nil {
		t.Fatal(err)
	}
	a1, a2 := net.Pipe()
	defer a1.Close()
	defer a2.Close()
	go func() {
		_, _ = transport.NewFrameConn(a1, transport.TransportWiFi).ReadMessage()
	}()
	mgr.mu.Lock()
	mgr.pendingPairings[devID2] = &PendingPairing{
		DeviceID:        devID2,
		DeviceName:      "ApprovedPhone",
		PublicKeyBase64: devPub2,
		Transport:       transport.TransportWiFi,
		RemoteAddr:      "192.168.1.51:55555",
		Conn:            transport.NewFrameConn(a2, transport.TransportWiFi),
	}
	mgr.mu.Unlock()
	if err := mgr.ApprovePairing(devID2); err != nil {
		t.Fatalf("ApprovePairing failed: %v", err)
	}
	select {
	case sess := <-startedCh:
		if !sess.Reconnectable {
			t.Fatalf("expected ApprovePairing session to have Reconnectable=true")
		}
	case <-time.After(time.Second):
		t.Fatalf("expected OnSessionStart after ApprovePairing")
	}
}
