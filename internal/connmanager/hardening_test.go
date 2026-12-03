package connmanager

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"math/big"
	"net"
	"testing"
	"time"

	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
	"ubuntu-control-panel/internal/transport/ip"
)

func generateTestLoopbackTLSConfig(t *testing.T) *tls.Config {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("rsa key: %v", err)
	}
	tmpl := x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "ucp-test"},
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
