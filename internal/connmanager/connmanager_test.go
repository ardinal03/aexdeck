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
	"math/big"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"aexdeck/internal/discovery"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
	"aexdeck/internal/transport/ip"
)

func TestPairingAndTrustedReconnect(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "aexdeck-cm-test-*")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	hostIdent, err := identity.EnsureHostIdentity(tempDir)
	if err != nil {
		t.Fatalf("EnsureHostIdentity failed: %v", err)
	}

	store, err := identity.NewStore(tempDir)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	var pendingWg sync.WaitGroup
	pendingWg.Add(1)

	var lastPending PendingPairing
	callbacks := Callbacks{
		OnPendingPairing: func(p PendingPairing) {
			lastPending = p
			pendingWg.Done()
		},
	}

	mgr := NewManager(hostIdent, store, callbacks)
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("failed to listen: %v", err)
	}
	mgr.AddListener(listener)

	// Client keypair
	clientPub, clientPriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("failed to generate client key: %v", err)
	}

	clientID := identity.DeviceID(clientPub)
	clientPubBase64 := identity.EncodePublicKey(clientPub)

	// 1. First Connection (Untrusted)
	netConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("failed to dial: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)

	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Huawei P40 Pro",
		PublicKeyBase64: clientPubBase64,
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	msgData, _ := json.Marshal(transport.Message{
		Type:    transport.TypeHandshakeReq,
		Payload: payload,
	})

	if err := clientConn.WriteMessage(msgData); err != nil {
		t.Fatalf("client failed to write handshake: %v", err)
	}

	// Unknown device must prove private-key ownership before pending approval.
	firstChallengeData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("client failed to read first challenge: %v", err)
	}
	var firstChallengeMsg transport.Message
	if err := json.Unmarshal(firstChallengeData, &firstChallengeMsg); err != nil || firstChallengeMsg.Type != transport.TypeChallengeReq {
		t.Fatalf("invalid first challenge message")
	}
	var firstChallengeReq transport.AuthChallengeRequest
	_ = json.Unmarshal(firstChallengeMsg.Payload, &firstChallengeReq)
	firstSig := identity.Sign(clientPriv, []byte(firstChallengeReq.ChallengeHex))
	firstRespPayload, _ := json.Marshal(transport.AuthChallengeResponse{ProtocolVersion: transport.ProtocolVersion, SignatureBase64: base64.StdEncoding.EncodeToString(firstSig)})
	firstRespMsg, _ := json.Marshal(transport.Message{Type: transport.TypeChallengeResp, Payload: firstRespPayload})
	if err := clientConn.WriteMessage(firstRespMsg); err != nil {
		t.Fatalf("client failed to answer first challenge: %v", err)
	}

	respData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("client failed to read handshake response: %v", err)
	}

	var msg transport.Message
	if err := json.Unmarshal(respData, &msg); err != nil || msg.Type != transport.TypeHandshakeResp {
		t.Fatalf("invalid handshake response msg: %s", string(respData))
	}

	var handshakeResp transport.HandshakeResponse
	_ = json.Unmarshal(msg.Payload, &handshakeResp)

	if handshakeResp.Status != transport.StatusPendingApproval {
		t.Fatalf("expected status %s, got %s", transport.StatusPendingApproval, handshakeResp.Status)
	}

	// Wait for OnPendingPairing callback
	pendingWg.Wait()

	if lastPending.DeviceID != clientID {
		t.Fatalf("pending device ID mismatch: %s vs %s", lastPending.DeviceID, clientID)
	}

	// Host approves pairing
	if err := mgr.ApprovePairing(clientID); err != nil {
		t.Fatalf("ApprovePairing failed: %v", err)
	}

	// Read approval response on client
	approvalData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("failed to read approval response: %v", err)
	}

	var approvalMsg transport.Message
	_ = json.Unmarshal(approvalData, &approvalMsg)

	var approvalResp transport.HandshakeResponse
	_ = json.Unmarshal(approvalMsg.Payload, &approvalResp)

	if approvalResp.Status != transport.StatusApproved {
		t.Fatalf("expected status %s after approval, got %s", transport.StatusApproved, approvalResp.Status)
	}

	_ = clientConn.Close()
	time.Sleep(50 * time.Millisecond)

	// 2. Subsequent Connection (Already Trusted -> Auto Auth via Challenge)
	netConn2, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("failed to dial 2nd time: %v", err)
	}
	clientConn2 := transport.NewFrameConn(netConn2, transport.TransportWiFi)

	if err := clientConn2.WriteMessage(msgData); err != nil {
		t.Fatalf("client 2 failed to write handshake: %v", err)
	}

	// Client expects challenge request from server
	challengeData, err := clientConn2.ReadMessage()
	if err != nil {
		t.Fatalf("failed to read challenge req: %v", err)
	}

	var challengeMsg transport.Message
	_ = json.Unmarshal(challengeData, &challengeMsg)

	if challengeMsg.Type != transport.TypeChallengeReq {
		t.Fatalf("expected msg type %s, got %s", transport.TypeChallengeReq, challengeMsg.Type)
	}

	var challengeReq transport.AuthChallengeRequest
	_ = json.Unmarshal(challengeMsg.Payload, &challengeReq)

	// Client signs challenge
	sig := identity.Sign(clientPriv, []byte(challengeReq.ChallengeHex))
	sigBase64 := base64.StdEncoding.EncodeToString(sig)

	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{ProtocolVersion: transport.ProtocolVersion, SignatureBase64: sigBase64})
	respMsgData, _ := json.Marshal(transport.Message{
		Type:    transport.TypeChallengeResp,
		Payload: respPayload,
	})

	if err := clientConn2.WriteMessage(respMsgData); err != nil {
		t.Fatalf("client 2 failed to write challenge resp: %v", err)
	}

	// Read final handshake approval response
	finalData, err := clientConn2.ReadMessage()
	if err != nil {
		t.Fatalf("failed to read final handshake resp: %v", err)
	}

	var finalMsg transport.Message
	_ = json.Unmarshal(finalData, &finalMsg)

	var finalResp transport.HandshakeResponse
	_ = json.Unmarshal(finalMsg.Payload, &finalResp)

	if finalResp.Status != transport.StatusApproved {
		t.Fatalf("expected status approved on reconnect, got %s", finalResp.Status)
	}

	// Verify session is active (server calls registerSession immediately after writing StatusApproved).
	deadline := time.Now().Add(2 * time.Second)
	for {
		sessions := mgr.ListActiveSessions()
		if len(sessions) == 1 && sessions[0].DeviceID == clientID {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("expected 1 active session for client %s, got %+v", clientID, sessions)
		}
		time.Sleep(5 * time.Millisecond)
	}

	_ = clientConn2.Close()
}

func TestMacroCommandExecution(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "aexdeck-macro-test-*")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	hostIdent, _ := identity.EnsureHostIdentity(tempDir)
	store, _ := identity.NewStore(tempDir)

	// Pre-trust client in store
	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Huawei Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
	})

	callbacks := Callbacks{
		OnMacroCommand: func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error) {
			if cmd.Action == "lock_screen" {
				return &transport.MacroCommandResponse{Success: true, Output: "screen locked"}, nil
			}
			return &transport.MacroCommandResponse{Success: false, Error: "unknown action"}, nil
		},
	}

	mgr := NewManager(hostIdent, store, callbacks)
	defer mgr.Close()

	listener, _ := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	mgr.AddListener(listener)

	netConn, _ := net.Dial("tcp", listener.Addr())
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)
	defer clientConn.Close()

	// Handshake
	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Huawei Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	mData, _ := json.Marshal(transport.Message{Type: transport.TypeHandshakeReq, Payload: payload})
	_ = clientConn.WriteMessage(mData)

	// Handle Challenge
	cData, _ := clientConn.ReadMessage()
	var cMsg transport.Message
	_ = json.Unmarshal(cData, &cMsg)
	var cReq transport.AuthChallengeRequest
	_ = json.Unmarshal(cMsg.Payload, &cReq)

	sig := identity.Sign(clientPriv, []byte(cReq.ChallengeHex))
	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{ProtocolVersion: transport.ProtocolVersion, SignatureBase64: base64.StdEncoding.EncodeToString(sig)})
	respMsgData, _ := json.Marshal(transport.Message{Type: transport.TypeChallengeResp, Payload: respPayload})
	_ = clientConn.WriteMessage(respMsgData)

	// Read handshake approval
	_, _ = clientConn.ReadMessage()

	// Send Macro Command Request
	macroReqPayload, _ := json.Marshal(transport.MacroCommandRequest{
		MacroID: "macro-1",
		Action:  "lock_screen",
	})
	macroMsg, _ := json.Marshal(transport.Message{
		Type:    transport.TypeMacroCmd,
		Payload: macroReqPayload,
	})

	if err := clientConn.WriteMessage(macroMsg); err != nil {
		t.Fatalf("failed to write macro command: %v", err)
	}

	// Read Macro Command Response
	respData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("failed to read macro response: %v", err)
	}

	var resMsg transport.Message
	_ = json.Unmarshal(respData, &resMsg)

	if resMsg.Type != transport.TypeMacroResp {
		t.Fatalf("expected msg type %s, got %s", transport.TypeMacroResp, resMsg.Type)
	}

	var macroResp transport.MacroCommandResponse
	_ = json.Unmarshal(resMsg.Payload, &macroResp)

	if !macroResp.Success || macroResp.Output != "screen locked" {
		t.Fatalf("macro execution failed or unexpected output: %+v", macroResp)
	}
}

func newSelfSignedTLSConfig(t *testing.T) *tls.Config {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("rsa key gen failed: %v", err)
	}
	tmpl := x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "test-aexdeck"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("cert gen failed: %v", err)
	}
	return &tls.Config{
		Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}},
		MinVersion:   tls.VersionTLS12,
	}
}

func TestOutboundConnectOverTLS(t *testing.T) {
	hostDir := t.TempDir()
	remoteDir := t.TempDir()

	hostIdent, err := identity.EnsureHostIdentity(hostDir)
	if err != nil {
		t.Fatalf("host identity failed: %v", err)
	}
	remoteIdent, err := identity.EnsureHostIdentity(remoteDir)
	if err != nil {
		t.Fatalf("remote identity failed: %v", err)
	}

	hostStore, err := identity.NewStore(hostDir)
	if err != nil {
		t.Fatalf("host store failed: %v", err)
	}
	remoteStore, err := identity.NewStore(remoteDir)
	if err != nil {
		t.Fatalf("remote store failed: %v", err)
	}

	// Remote peer trusts host
	_ = remoteStore.AddOrUpdate(identity.Device{
		ID:              hostIdent.ID,
		Name:            "AEXDeck",
		PublicKeyBase64: identity.EncodePublicKey(hostIdent.PublicKey),
		Trusted:         true,
	})

	tlsCfg := newSelfSignedTLSConfig(t)
	remoteMgr := NewManager(remoteIdent, remoteStore, Callbacks{})
	defer remoteMgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", tlsCfg, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("TLS listen failed: %v", err)
	}
	remoteMgr.AddListener(listener)

	host, portStr, err := net.SplitHostPort(listener.Addr())
	if err != nil {
		t.Fatalf("split host port failed: %v", err)
	}
	port, _ := strconv.Atoi(portStr)

	// Host trusts remote peer with persisted endpoint
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              remoteIdent.ID,
		Name:            "Huawei Client",
		PublicKeyBase64: identity.EncodePublicKey(remoteIdent.PublicKey),
		Trusted:         true,
		EndpointAddress: host,
		EndpointPort:    port,
		EndpointHostID:  remoteIdent.ID,
	})

	hostMgr := NewManager(hostIdent, hostStore, Callbacks{})
	defer hostMgr.Close()
	hostMgr.AddDialer(ip.NewDialer(tlsCfg, transport.TransportWiFi))

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	sess, err := hostMgr.ConnectDevice(ctx, remoteIdent.ID, 3*time.Second)
	if err != nil {
		t.Fatalf("ConnectDevice over TLS failed: %v", err)
	}
	if sess.DeviceID != remoteIdent.ID || sess.ActiveTransport != transport.TransportWiFi {
		t.Fatalf("unexpected TLS session: %+v", sess)
	}

	// Verify mismatched pinned public key is rejected even over valid TLS
	wrongPub, _, _ := ed25519.GenerateKey(rand.Reader)
	wrongID := identity.DeviceID(wrongPub)
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              wrongID,
		Name:            "Impostor",
		PublicKeyBase64: identity.EncodePublicKey(wrongPub),
		Trusted:         true,
		EndpointAddress: host,
		EndpointPort:    port,
	})
	if _, err := hostMgr.ConnectDevice(ctx, wrongID, 3*time.Second); err == nil {
		t.Fatalf("expected ConnectDevice to reject peer with mismatched Ed25519 key")
	}
}

func TestOutboundRejectsEmptyHostSignature(t *testing.T) {
	hostDir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(hostDir)
	if err != nil {
		t.Fatalf("host identity failed: %v", err)
	}
	hostStore, err := identity.NewStore(hostDir)
	if err != nil {
		t.Fatalf("host store failed: %v", err)
	}

	remotePub, _, _ := ed25519.GenerateKey(rand.Reader)
	remoteID := identity.DeviceID(remotePub)

	// Stub TCP listener returning a challenge_req with empty host_signature
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	defer ln.Close()

	go func() {
		raw, err := ln.Accept()
		if err != nil {
			return
		}
		defer raw.Close()
		fc := transport.NewFrameConn(raw, transport.TransportWiFi)
		_, _ = fc.ReadMessage() // handshake_req
		chPayload, _ := json.Marshal(transport.AuthChallengeRequest{
			ProtocolVersion: transport.ProtocolVersion,
			ChallengeHex:    "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
			Timestamp:       time.Now().Unix(),
			HostSignature:   "",
		})
		_ = fc.WriteMessage(mustMarshalMessage(transport.TypeChallengeReq, chPayload))
	}()

	host, portStr, _ := net.SplitHostPort(ln.Addr().String())
	port, _ := strconv.Atoi(portStr)
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              remoteID,
		Name:            "Unsigned Peer",
		PublicKeyBase64: identity.EncodePublicKey(remotePub),
		Trusted:         true,
		EndpointAddress: host,
		EndpointPort:    port,
	})

	hostMgr := NewManager(hostIdent, hostStore, Callbacks{})
	defer hostMgr.Close()
	hostMgr.AddDialer(ip.NewDialer(nil, transport.TransportWiFi))

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	_, err = hostMgr.ConnectDevice(ctx, remoteID, 2*time.Second)
	if err == nil || !strings.Contains(err.Error(), "missing remote host challenge signature") {
		t.Fatalf("expected missing remote host challenge signature error, got: %v", err)
	}
}

func TestChallengeExpiry(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	mgr := NewManager(hostIdent, store, Callbacks{})
	mgr.SetChallengeTTL(40 * time.Millisecond)
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)

	netConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)
	defer clientConn.Close()

	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Slow Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	_ = clientConn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, payload))

	chData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge failed: %v", err)
	}
	var chMsg transport.Message
	_ = json.Unmarshal(chData, &chMsg)
	var chReq transport.AuthChallengeRequest
	_ = json.Unmarshal(chMsg.Payload, &chReq)

	// Wait past challenge TTL before replying
	time.Sleep(70 * time.Millisecond)

	sig := identity.Sign(clientPriv, []byte(chReq.ChallengeHex))
	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(sig),
	})
	_ = clientConn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, respPayload))

	respData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("expected handshake error response, got err: %v", err)
	}
	var respMsg transport.Message
	_ = json.Unmarshal(respData, &respMsg)
	var hsResp transport.HandshakeResponse
	_ = json.Unmarshal(respMsg.Payload, &hsResp)
	if hsResp.Status != transport.StatusError {
		t.Fatalf("expected status %s for expired challenge, got %s", transport.StatusError, hsResp.Status)
	}
}

func TestPendingPairingTimeout(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	pendingReady := make(chan struct{}, 1)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnPendingPairing: func(p PendingPairing) {
			pendingReady <- struct{}{}
		},
	})
	mgr.SetPendingPairingTTL(80 * time.Millisecond)
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)

	netConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)
	defer clientConn.Close()

	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Unapproved Device",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	_ = clientConn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, payload))

	// Answer challenge promptly
	chData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge failed: %v", err)
	}
	var chMsg transport.Message
	_ = json.Unmarshal(chData, &chMsg)
	var chReq transport.AuthChallengeRequest
	_ = json.Unmarshal(chMsg.Payload, &chReq)

	sig := identity.Sign(clientPriv, []byte(chReq.ChallengeHex))
	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(sig),
	})
	_ = clientConn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, respPayload))

	// First handshake_resp should be pending_approval
	pendingData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read pending_approval failed: %v", err)
	}
	var pendingMsg transport.Message
	_ = json.Unmarshal(pendingData, &pendingMsg)
	var pendingResp transport.HandshakeResponse
	_ = json.Unmarshal(pendingMsg.Payload, &pendingResp)
	if pendingResp.Status != transport.StatusPendingApproval {
		t.Fatalf("expected pending_approval, got %s", pendingResp.Status)
	}
	<-pendingReady

	// Next handshake_resp should be error ("pairing request expired") after TTL
	expData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("expected expiration message, got err: %v", err)
	}
	var expMsg transport.Message
	_ = json.Unmarshal(expData, &expMsg)
	var expResp transport.HandshakeResponse
	_ = json.Unmarshal(expMsg.Payload, &expResp)
	if expResp.Status != transport.StatusError || !strings.Contains(expResp.Error, "expired") {
		t.Fatalf("expected expired error response, got status=%s err=%q", expResp.Status, expResp.Error)
	}

	if got := mgr.ListPendingPairings(); len(got) != 0 {
		t.Fatalf("expected 0 pending pairings after timeout, got %d", len(got))
	}
	if _, exists := store.Get(clientID); exists {
		t.Fatalf("expected expired untrusted pairing record to be removed from store")
	}
	if err := mgr.ApprovePairing(clientID); err == nil {
		t.Fatalf("expected ApprovePairing on expired device to return error")
	}
}

type switchableDialer struct {
	mu     sync.Mutex
	ttype  transport.TransportType
	fail   bool
	inner  transport.Dialer
}

func (d *switchableDialer) Dial(address string, timeout time.Duration) (transport.Conn, error) {
	d.mu.Lock()
	shouldFail := d.fail
	d.mu.Unlock()
	if shouldFail {
		return nil, errors.New("simulated transport unavailable")
	}
	return d.inner.Dial(address, timeout)
}

func (d *switchableDialer) TransportType() transport.TransportType {
	return d.ttype
}

func (d *switchableDialer) setFail(fail bool) {
	d.mu.Lock()
	d.fail = fail
	d.mu.Unlock()
}

func TestTransportPriorityAndFailover(t *testing.T) {
	hostDir := t.TempDir()
	remoteDir := t.TempDir()

	hostIdent, _ := identity.EnsureHostIdentity(hostDir)
	remoteIdent, _ := identity.EnsureHostIdentity(remoteDir)
	hostStore, _ := identity.NewStore(hostDir)
	remoteStore, _ := identity.NewStore(remoteDir)

	_ = remoteStore.AddOrUpdate(identity.Device{
		ID:              hostIdent.ID,
		Name:            "AEXDeck",
		PublicKeyBase64: identity.EncodePublicKey(hostIdent.PublicKey),
		Trusted:         true,
	})

	remoteMgr := NewManager(remoteIdent, remoteStore, Callbacks{})
	defer remoteMgr.Close()
	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	remoteMgr.AddListener(listener)

	host, portStr, _ := net.SplitHostPort(listener.Addr())
	port, _ := strconv.Atoi(portStr)
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              remoteIdent.ID,
		Name:            "Huawei Client",
		PublicKeyBase64: identity.EncodePublicKey(remoteIdent.PublicKey),
		Trusted:         true,
		EndpointAddress: host,
		EndpointPort:    port,
	})

	reconnectedCh := make(chan transport.TransportType, 4)
	hostMgr := NewManager(hostIdent, hostStore, Callbacks{
		OnSessionStart: func(s *Session) {
			reconnectedCh <- s.ActiveTransport
		},
	})
	defer hostMgr.Close()

	wifiDialer := &switchableDialer{ttype: transport.TransportWiFi, inner: ip.NewDialer(nil, transport.TransportWiFi)}
	lanDialer := &switchableDialer{ttype: transport.TransportLAN, inner: ip.NewDialer(nil, transport.TransportLAN)}
	// Register LAN before Wi-Fi to prove priority does not depend on insertion order.
	hostMgr.AddDialer(lanDialer)
	hostMgr.AddDialer(wifiDialer)

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	// 1. Both available -> must prefer Wi-Fi over LAN
	sess, err := hostMgr.ConnectDevice(ctx, remoteIdent.ID, 2*time.Second)
	if err != nil {
		t.Fatalf("ConnectDevice failed: %v", err)
	}
	if sess.ActiveTransport != transport.TransportWiFi {
		t.Fatalf("expected Wi-Fi priority, got %s", sess.ActiveTransport)
	}
	<-reconnectedCh

	// 2. Simulate Wi-Fi failure + active connection drop -> must automatically fail over to LAN
	wifiDialer.setFail(true)
	_ = sess.Conn.Close()

	select {
	case gotTransport := <-reconnectedCh:
		if gotTransport != transport.TransportLAN {
			t.Fatalf("expected automatic failover to LAN, got %s", gotTransport)
		}
	case <-time.After(3 * time.Second):
		t.Fatalf("timed out waiting for automatic reconnect failover to LAN")
	}

	dev, ok := hostStore.Get(remoteIdent.ID)
	if !ok || dev.ActiveTransport != string(transport.TransportLAN) {
		t.Fatalf("expected persisted active transport %s, got %+v", transport.TransportLAN, dev)
	}
}

func TestConnectDeviceViaUDPWake(t *testing.T) {
	hostDir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(hostDir)
	if err != nil {
		t.Fatalf("host identity failed: %v", err)
	}
	hostStore, err := identity.NewStore(hostDir)
	if err != nil {
		t.Fatalf("host store failed: %v", err)
	}

	// Simulate an Android client-only identity (no TCP server, listens on UDP wake port).
	clientPub, clientPriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("client keypair failed: %v", err)
	}
	clientID := identity.DeviceID(clientPub)

	// Bind Android simulated UDP wake listener on loopback.
	wakeConn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 0})
	if err != nil {
		t.Fatalf("wake UDP listen failed: %v", err)
	}
	defer wakeConn.Close()
	wakePort := wakeConn.LocalAddr().(*net.UDPAddr).Port

	// Store Android as trusted with LastIP=127.0.0.1 and NO EndpointPort (client-only).
	if err := hostStore.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "HUAWEI DBR-W19",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		LastIP:          "127.0.0.1",
	}); err != nil {
		t.Fatalf("AddOrUpdate failed: %v", err)
	}

	hostMgr := NewManager(hostIdent, hostStore, Callbacks{})
	defer hostMgr.Close()

	tlsCfg := newSelfSignedTLSConfig(t)
	listener, err := ip.Listen("127.0.0.1:0", tlsCfg, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("host TLS listen failed: %v", err)
	}
	hostMgr.AddListener(listener)
	_, portStr, _ := net.SplitHostPort(listener.Addr())
	tcpPort, _ := strconv.Atoi(portStr)

	hostMgr.AddDiscovery(nil, wakePort)
	hostMgr.SetTCPPort(tcpPort)

	// Simulated Android client goroutine: wait for signed UDP connect_req, verify it, then dial Ubuntu TLS.
	clientErrCh := make(chan error, 1)
	go func() {
		_ = wakeConn.SetReadDeadline(time.Now().Add(4 * time.Second))
		buf := make([]byte, 2048)
		n, remoteAddr, readErr := wakeConn.ReadFromUDP(buf)
		if readErr != nil {
			clientErrCh <- readErr
			return
		}
		var wakeReq discovery.ConnectRequest
		if unmarshalErr := json.Unmarshal(buf[:n], &wakeReq); unmarshalErr != nil {
			clientErrCh <- unmarshalErr
			return
		}
		if wakeReq.Type != "connect_req" || wakeReq.TargetDeviceID != clientID || wakeReq.TCPPort != tcpPort {
			clientErrCh <- errors.New("unexpected connect_req fields")
			return
		}
		if wakeReq.HostIP == "" || wakeReq.HostIP != remoteAddr.IP.String() {
			clientErrCh <- fmt.Errorf("connect_req host_ip %q does not match UDP source IP %q", wakeReq.HostIP, remoteAddr.IP.String())
			return
		}
		sigBytes, decErr := base64.StdEncoding.DecodeString(wakeReq.Signature)
		if decErr != nil {
			clientErrCh <- decErr
			return
		}
		signPayload := discovery.ConnectRequestSigningPayload(wakeReq.ProtocolVersion, wakeReq.HostID, wakeReq.TargetDeviceID, wakeReq.TCPPort, wakeReq.Timestamp, wakeReq.HostIP)
		if !identity.Verify(hostIdent.PublicKey, signPayload, sigBytes) {
			clientErrCh <- errors.New("invalid host signature on connect_req")
			return
		}
		legacyPayload := discovery.ConnectRequestSigningPayload(wakeReq.ProtocolVersion, wakeReq.HostID, wakeReq.TargetDeviceID, wakeReq.TCPPort, wakeReq.Timestamp)
		if identity.Verify(hostIdent.PublicKey, legacyPayload, sigBytes) {
			clientErrCh <- errors.New("connect_req signature must bind host_ip")
			return
		}

		// Dial back to Ubuntu host via TLS and run normal aexdeck-1 trusted client handshake.
		dialer := ip.NewDialer(tlsCfg, transport.TransportWiFi)
		conn, dialErr := dialer.Dial("127.0.0.1:"+strconv.Itoa(wakeReq.TCPPort), 2*time.Second)
		if dialErr != nil {
			clientErrCh <- dialErr
			return
		}
		defer conn.Close()

		ts := time.Now().Unix()
		hsReq := transport.HandshakeRequest{
			ProtocolVersion: transport.ProtocolVersion,
			DeviceID:        clientID,
			DeviceName:      "HUAWEI DBR-W19",
			PublicKeyBase64: identity.EncodePublicKey(clientPub),
			Timestamp:       ts,
		}
		hsReq.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(hsReq)))
		hsPayload, _ := json.Marshal(hsReq)
		if err := conn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, hsPayload)); err != nil {
			clientErrCh <- err
			return
		}

		chRaw, err := conn.ReadMessage()
		if err != nil {
			clientErrCh <- err
			return
		}
		var chMsg transport.Message
		_ = json.Unmarshal(chRaw, &chMsg)
		var chReq transport.AuthChallengeRequest
		_ = json.Unmarshal(chMsg.Payload, &chReq)

		chResp, _ := json.Marshal(transport.AuthChallengeResponse{
			ProtocolVersion: transport.ProtocolVersion,
			SignatureBase64: base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, []byte(chReq.ChallengeHex))),
		})
		if err := conn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, chResp)); err != nil {
			clientErrCh <- err
			return
		}

		if _, err := conn.ReadMessage(); err != nil {
			clientErrCh <- err
			return
		}
		clientErrCh <- nil
		// Hold connection open briefly until test finishes
		time.Sleep(500 * time.Millisecond)
	}()

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	sess, err := hostMgr.ConnectDevice(ctx, clientID, 2*time.Second)
	if err != nil {
		t.Fatalf("ConnectDevice via UDP wake failed: %v", err)
	}
	if sess.DeviceID != clientID {
		t.Fatalf("expected session for %s, got %s", clientID, sess.DeviceID)
	}
	if clientErr := <-clientErrCh; clientErr != nil {
		t.Fatalf("simulated Android client failed: %v", clientErr)
	}
	dev, ok := hostStore.Get(clientID)
	if !ok || dev.LastIP != "127.0.0.1" {
		t.Fatalf("expected LastIP persisted as 127.0.0.1, got %+v", dev)
	}
}

func waitForActiveSession(t *testing.T, mgr *Manager, deviceID string) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for {
		for _, s := range mgr.ListActiveSessions() {
			if s.DeviceID == deviceID {
				return
			}
		}
		if time.Now().After(deadline) {
			t.Fatalf("timed out waiting for active session for device %s", deviceID)
		}
		time.Sleep(5 * time.Millisecond)
	}
}

func dialAndCompleteTrustedHandshake(t *testing.T, addr string, pub ed25519.PublicKey, priv ed25519.PrivateKey, name string) (transport.Conn, transport.HandshakeResponse) {
	t.Helper()
	netConn, err := net.Dial("tcp", addr)
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)
	setConnDeadline(clientConn, time.Now().Add(5*time.Second))
	defer setConnDeadline(clientConn, time.Time{})

	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        identity.DeviceID(pub),
		DeviceName:      name,
		PublicKeyBase64: identity.EncodePublicKey(pub),
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(priv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	if err := clientConn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, payload)); err != nil {
		t.Fatalf("write handshake_req failed: %v", err)
	}

	chData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge_req failed: %v", err)
	}
	var chMsg transport.Message
	if err := json.Unmarshal(chData, &chMsg); err != nil || chMsg.Type != transport.TypeChallengeReq {
		t.Fatalf("expected challenge_req, got %s", string(chData))
	}
	var chReq transport.AuthChallengeRequest
	_ = json.Unmarshal(chMsg.Payload, &chReq)

	sig := identity.Sign(priv, []byte(chReq.ChallengeHex))
	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(sig),
	})
	if err := clientConn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, respPayload)); err != nil {
		t.Fatalf("write challenge_resp failed: %v", err)
	}

	hsData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read handshake_resp failed: %v", err)
	}
	var hsMsg transport.Message
	if err := json.Unmarshal(hsData, &hsMsg); err != nil || hsMsg.Type != transport.TypeHandshakeResp {
		t.Fatalf("expected handshake_resp, got %s", string(hsData))
	}
	var hsResp transport.HandshakeResponse
	_ = json.Unmarshal(hsMsg.Payload, &hsResp)
	return clientConn, hsResp
}

func TestTOCTOUTrustRevocationDuringChallenge(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(tmpDir)
	if err != nil {
		t.Fatalf("EnsureHostIdentity failed: %v", err)
	}
	store, err := identity.NewStore(tmpDir)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Revoked Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
	}); err != nil {
		t.Fatalf("AddOrUpdate failed: %v", err)
	}

	mgr := NewManager(hostIdent, store, Callbacks{})
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	netConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportWiFi)
	defer clientConn.Close()

	req := transport.HandshakeRequest{
		ProtocolVersion: transport.ProtocolVersion,
		DeviceID:        clientID,
		DeviceName:      "Revoked Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Timestamp:       time.Now().Unix(),
	}
	req.Signature = base64.StdEncoding.EncodeToString(identity.Sign(clientPriv, handshakeRequestSigningPayload(req)))
	payload, _ := json.Marshal(req)
	if err := clientConn.WriteMessage(mustMarshalMessage(transport.TypeHandshakeReq, payload)); err != nil {
		t.Fatalf("write handshake_req failed: %v", err)
	}

	// Receive challenge_req (authenticateChallenge is now in flight on host).
	chData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read challenge_req failed: %v", err)
	}
	var chMsg transport.Message
	_ = json.Unmarshal(chData, &chMsg)
	var chReq transport.AuthChallengeRequest
	_ = json.Unmarshal(chMsg.Payload, &chReq)

	// Revoke trust while challenge is in flight!
	if err := mgr.RemoveDevice(clientID); err != nil {
		t.Fatalf("RemoveDevice failed: %v", err)
	}

	// Client replies with a valid challenge signature.
	sig := identity.Sign(clientPriv, []byte(chReq.ChallengeHex))
	respPayload, _ := json.Marshal(transport.AuthChallengeResponse{
		ProtocolVersion: transport.ProtocolVersion,
		SignatureBase64: base64.StdEncoding.EncodeToString(sig),
	})
	if err := clientConn.WriteMessage(mustMarshalMessage(transport.TypeChallengeResp, respPayload)); err != nil {
		t.Fatalf("write challenge_resp failed: %v", err)
	}

	hsData, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("read handshake_resp failed: %v", err)
	}
	var hsMsg transport.Message
	_ = json.Unmarshal(hsData, &hsMsg)
	var hsResp transport.HandshakeResponse
	_ = json.Unmarshal(hsMsg.Payload, &hsResp)

	if hsResp.Status != transport.StatusRejected {
		t.Fatalf("expected status %s after trust revocation, got %s (err=%q)", transport.StatusRejected, hsResp.Status, hsResp.Error)
	}
	if got := mgr.ListActiveSessions(); len(got) != 0 {
		t.Fatalf("expected 0 active sessions after trust revocation, got %d", len(got))
	}
	if _, exists := store.Get(clientID); exists {
		t.Fatalf("revoked device must NOT be re-inserted into store")
	}
}

func TestSupersededSessionDoesNotClobberNewSession(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
	})

	startCh := make(chan *Session, 4)
	endCh := make(chan string, 4)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnSessionStart: func(s *Session) { startCh <- s },
		OnSessionEnd:   func(id string) { endCh <- id },
	})
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conn1, resp1 := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Phone")
	defer conn1.Close()
	if resp1.Status != transport.StatusApproved {
		t.Fatalf("expected first session approved, got %s", resp1.Status)
	}
	<-startCh

	// Supersede first session with a second connection from the same trusted device.
	conn2, resp2 := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Phone")
	defer conn2.Close()
	if resp2.Status != transport.StatusApproved {
		t.Fatalf("expected second session approved, got %s", resp2.Status)
	}
	<-startCh

	// Wait briefly for the superseded sessionLoop goroutine to exit.
	select {
	case endedID := <-endCh:
		t.Fatalf("superseded session must NOT fire OnSessionEnd (got %s)", endedID)
	case <-time.After(150 * time.Millisecond):
	}

	dev, ok := store.Get(clientID)
	if !ok || dev.ActiveTransport != string(transport.TransportWiFi) {
		t.Fatalf("expected ActiveTransport to remain %q, got %q", transport.TransportWiFi, dev.ActiveTransport)
	}
	if sessions := mgr.ListActiveSessions(); len(sessions) != 1 || sessions[0].DeviceID != clientID {
		t.Fatalf("expected 1 active session after superseding, got %d", len(sessions))
	}

	// Closing the second (current) session MUST now fire OnSessionEnd and set transport to "none".
	_ = conn2.Close()
	select {
	case endedID := <-endCh:
		if endedID != clientID {
			t.Fatalf("expected OnSessionEnd for %s, got %s", clientID, endedID)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for OnSessionEnd when current session closed")
	}
	dev, _ = store.Get(clientID)
	if dev.ActiveTransport != "none" {
		t.Fatalf("expected ActiveTransport 'none' after current session closed, got %q", dev.ActiveTransport)
	}
}

func TestPendingPairingCapAndCleanupDoNotPolluteStore(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	mgr := NewManager(hostIdent, store, Callbacks{})
	mgr.SetPendingPairingTTL(5 * time.Second)
	defer mgr.Close()

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conns := make([]transport.Conn, 0, maxPendingPairings)
	pendingIDs := make([]string, 0, maxPendingPairings)
	defer func() {
		for _, c := range conns {
			_ = c.Close()
		}
	}()

	// Fill up to maxPendingPairings.
	for i := 0; i < maxPendingPairings; i++ {
		pub, priv, _ := ed25519.GenerateKey(rand.Reader)
		c, resp := dialAndCompleteTrustedHandshake(t, listener.Addr(), pub, priv, fmt.Sprintf("Device-%d", i))
		if resp.Status != transport.StatusPendingApproval {
			t.Fatalf("device %d expected pending_approval, got %s (err=%q)", i, resp.Status, resp.Error)
		}
		conns = append(conns, c)
		pendingIDs = append(pendingIDs, identity.DeviceID(pub))
	}

	deadline := time.Now().Add(1 * time.Second)
	for len(store.List()) < maxPendingPairings && time.Now().Before(deadline) {
		time.Sleep(5 * time.Millisecond)
	}
	if got := len(store.List()); got != maxPendingPairings {
		t.Fatalf("expected %d devices in store, got %d", maxPendingPairings, got)
	}

	// Next unauthenticated pairing attempt exceeds maxPendingPairings and must NOT grow store.List().
	extraPub, extraPriv, _ := ed25519.GenerateKey(rand.Reader)
	extraID := identity.DeviceID(extraPub)
	extraConn, extraResp := dialAndCompleteTrustedHandshake(t, listener.Addr(), extraPub, extraPriv, "Flood-Device")
	_ = extraConn.Close()
	if extraResp.Status != transport.StatusError || !strings.Contains(extraResp.Error, "too many pending") {
		t.Fatalf("expected too many pending error, got status=%s err=%q", extraResp.Status, extraResp.Error)
	}
	if _, exists := store.Get(extraID); exists {
		t.Fatalf("rejected flood device %s must NOT be persisted in store", extraID)
	}
	if got := len(store.List()); got != maxPendingPairings {
		t.Fatalf("store.List() grew past maxPendingPairings: got %d want %d", got, maxPendingPairings)
	}

	// Rejecting a pending pairing must remove its untrusted record from store.
	if err := mgr.RejectPairing(pendingIDs[0]); err != nil {
		t.Fatalf("RejectPairing failed: %v", err)
	}
	if _, exists := store.Get(pendingIDs[0]); exists {
		t.Fatalf("rejected untrusted device %s must be removed from store", pendingIDs[0])
	}
}

func TestAuthenticateOutboundRespectsContextCancel(t *testing.T) {
	hostDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(hostDir)
	hostStore, _ := identity.NewStore(hostDir)

	remotePub, _, _ := ed25519.GenerateKey(rand.Reader)
	remoteID := identity.DeviceID(remotePub)

	// Stalled TCP listener that accepts and never replies to handshake_req.
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	defer ln.Close()
	acceptedDone := make(chan struct{})
	go func() {
		defer close(acceptedDone)
		c, err := ln.Accept()
		if err != nil {
			return
		}
		defer c.Close()
		buf := make([]byte, 1024)
		_, _ = c.Read(buf)
		time.Sleep(2 * time.Second)
	}()

	host, portStr, _ := net.SplitHostPort(ln.Addr().String())
	port, _ := strconv.Atoi(portStr)
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              remoteID,
		Name:            "Stalled Peer",
		PublicKeyBase64: identity.EncodePublicKey(remotePub),
		Trusted:         true,
		EndpointAddress: host,
		EndpointPort:    port,
	})

	mgr := NewManager(hostIdent, hostStore, Callbacks{})
	defer mgr.Close()
	mgr.AddDialer(ip.NewDialer(nil, transport.TransportWiFi))

	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Millisecond)
	defer cancel()

	start := time.Now()
	if _, err := mgr.ConnectDevice(ctx, remoteID, time.Second); err == nil {
		t.Fatalf("expected ConnectDevice to fail when context times out")
	}
	if elapsed := time.Since(start); elapsed > 1*time.Second {
		t.Fatalf("ConnectDevice took too long to cancel stalled outbound auth: %v", elapsed)
	}
}

func TestManagerCloseWithInFlightHandshake(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	mgr := NewManager(hostIdent, store, Callbacks{})
	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	// Open a TCP connection and stall without sending handshake_req.
	rawConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("dial failed: %v", err)
	}
	defer rawConn.Close()
	time.Sleep(30 * time.Millisecond)

	closed := make(chan struct{})
	go func() {
		mgr.Close()
		close(closed)
	}()

	select {
	case <-closed:
	case <-time.After(1 * time.Second):
		t.Fatalf("Manager.Close() hung waiting on in-flight handshake")
	}
}

func TestMalformedMacroCommandReturnsErrorResponse(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
	})

	mgr := NewManager(hostIdent, store, Callbacks{})
	defer mgr.Close()
	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conn, resp := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Client")
	defer conn.Close()
	if resp.Status != transport.StatusApproved {
		t.Fatalf("expected approved, got %s", resp.Status)
	}

	// Send macro_cmd with malformed JSON payload (a string instead of MacroCommandRequest object).
	badMsg, _ := json.Marshal(transport.Message{
		Type:    transport.TypeMacroCmd,
		Payload: json.RawMessage(`"not-an-object"`),
	})
	if err := conn.WriteMessage(badMsg); err != nil {
		t.Fatalf("write malformed macro_cmd failed: %v", err)
	}

	respData, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("expected error macro_resp for malformed payload, got err: %v", err)
	}
	var outMsg transport.Message
	if err := json.Unmarshal(respData, &outMsg); err != nil || outMsg.Type != transport.TypeMacroResp {
		t.Fatalf("expected macro_resp, got %s", string(respData))
	}
	var macroResp transport.MacroCommandResponse
	_ = json.Unmarshal(outMsg.Payload, &macroResp)
	if macroResp.Success || macroResp.Error != "invalid macro command payload" {
		t.Fatalf("unexpected macro_resp: %+v", macroResp)
	}
}

type testDialerFunc func(ctx context.Context, addr string) (transport.Conn, error)

func (f testDialerFunc) Dial(addr string, timeout time.Duration) (transport.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	return f(ctx, addr)
}

func (f testDialerFunc) DialContext(ctx context.Context, addr string) (transport.Conn, error) {
	return f(ctx, addr)
}

func (f testDialerFunc) TransportType() transport.TransportType {
	return transport.TransportWiFi
}

func TestDisconnectSessionSendsManualReasonAndSuppressesReconnect(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		EndpointAddress: "127.0.0.1",
		EndpointPort:    19999,
	})

	mgr := NewManager(hostIdent, store, Callbacks{})
	mgr.reconnectBackoff = []time.Duration{10 * time.Millisecond, 10 * time.Millisecond}
	defer mgr.Close()

	var dialCalls int
	var mu sync.Mutex
	mgr.AddDialer(testDialerFunc(func(context.Context, string) (transport.Conn, error) {
		mu.Lock()
		dialCalls++
		mu.Unlock()
		return nil, errors.New("should not reconnect")
	}))

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conn, _ := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Client")
	defer conn.Close()
	waitForActiveSession(t, mgr, clientID)

	if err := mgr.DisconnectSession(clientID); err != nil {
		t.Fatalf("DisconnectSession failed: %v", err)
	}

	setConnDeadline(conn, time.Now().Add(3*time.Second))
	raw, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("expected disconnect frame before close, got err: %v", err)
	}
	var msg transport.Message
	if err := json.Unmarshal(raw, &msg); err != nil || msg.Type != transport.TypeDisconnect {
		t.Fatalf("expected type=%q, got %s", transport.TypeDisconnect, string(raw))
	}
	var payload transport.DisconnectPayload
	_ = json.Unmarshal(msg.Payload, &payload)
	if payload.Reason != transport.DisconnectReasonManual {
		t.Fatalf("expected reason=%q, got %q", transport.DisconnectReasonManual, payload.Reason)
	}

	time.Sleep(50 * time.Millisecond)
	mu.Lock()
	gotDials := dialCalls
	mu.Unlock()
	if gotDials != 0 {
		t.Fatalf("expected 0 reconnect dials after manual DisconnectSession, got %d", gotDials)
	}
}

func TestManagerCloseSendsHostShutdownDisconnect(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
	})

	mgr := NewManager(hostIdent, store, Callbacks{})
	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conn, _ := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Client")
	defer conn.Close()
	waitForActiveSession(t, mgr, clientID)

	mgr.Close()

	setConnDeadline(conn, time.Now().Add(3*time.Second))
	raw, err := conn.ReadMessage()
	if err != nil {
		t.Fatalf("expected host_shutdown disconnect frame, got err: %v", err)
	}
	var msg transport.Message
	if err := json.Unmarshal(raw, &msg); err != nil || msg.Type != transport.TypeDisconnect {
		t.Fatalf("expected type=%q, got %s", transport.TypeDisconnect, string(raw))
	}
	var payload transport.DisconnectPayload
	_ = json.Unmarshal(msg.Payload, &payload)
	if payload.Reason != transport.DisconnectReasonHostShutdown {
		t.Fatalf("expected reason=%q, got %q", transport.DisconnectReasonHostShutdown, payload.Reason)
	}
}

func TestUnexpectedInboundDropTriggersBoundedReconnect(t *testing.T) {
	hostDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(hostDir)
	hostStore, _ := identity.NewStore(hostDir)

	remoteDir := t.TempDir()
	remoteIdent, _ := identity.EnsureHostIdentity(remoteDir)
	remoteStore, _ := identity.NewStore(remoteDir)

	_ = remoteStore.AddOrUpdate(identity.Device{
		ID:              hostIdent.ID,
		Name:            "AEXDeck",
		PublicKeyBase64: identity.EncodePublicKey(hostIdent.PublicKey),
		Trusted:         true,
	})

	remoteMgr := NewManager(remoteIdent, remoteStore, Callbacks{})
	defer remoteMgr.Close()
	remoteListener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("remote listen failed: %v", err)
	}
	remoteMgr.AddListener(remoteListener)

	remoteHost, portStr, _ := net.SplitHostPort(remoteListener.Addr())
	remotePort, _ := strconv.Atoi(portStr)
	_ = hostStore.AddOrUpdate(identity.Device{
		ID:              remoteIdent.ID,
		Name:            "Client",
		PublicKeyBase64: identity.EncodePublicKey(remoteIdent.PublicKey),
		Trusted:         true,
		EndpointAddress: remoteHost,
		EndpointPort:    remotePort,
	})

	reconnectedCh := make(chan struct{}, 2)
	mgr := NewManager(hostIdent, hostStore, Callbacks{
		OnSessionStart: func(s *Session) {
			select {
			case reconnectedCh <- struct{}{}:
			default:
			}
		},
	})
	mgr.reconnectBackoff = []time.Duration{15 * time.Millisecond, 15 * time.Millisecond}
	defer mgr.Close()
	mgr.AddDialer(ip.NewDialer(nil, transport.TransportWiFi))

	hostListener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("host listen failed: %v", err)
	}
	mgr.AddListener(hostListener)

	conn, _ := dialAndCompleteTrustedHandshake(t, hostListener.Addr(), remoteIdent.PublicKey, remoteIdent.PrivateKey, "Client")
	select {
	case <-reconnectedCh:
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for initial OnSessionStart")
	}

	// Simulate unexpected network drop by closing client socket directly.
	_ = conn.Close()

	select {
	case <-reconnectedCh:
	case <-time.After(3 * time.Second):
		t.Fatalf("timed out waiting for automatic reconnect after unexpected inbound drop")
	}
}

func TestClientManualDisconnectSuppressesHostReconnect(t *testing.T) {
	tmpDir := t.TempDir()
	hostIdent, _ := identity.EnsureHostIdentity(tmpDir)
	store, _ := identity.NewStore(tmpDir)

	clientPub, clientPriv, _ := ed25519.GenerateKey(rand.Reader)
	clientID := identity.DeviceID(clientPub)
	_ = store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Client",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		EndpointAddress: "127.0.0.1",
		EndpointPort:    19999,
	})

	sessionEnded := make(chan struct{}, 1)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnSessionEnd: func(string) {
			select {
			case sessionEnded <- struct{}{}:
			default:
			}
		},
	})
	mgr.reconnectBackoff = []time.Duration{10 * time.Millisecond, 10 * time.Millisecond}
	defer mgr.Close()

	var dialCalls int
	var mu sync.Mutex
	mgr.AddDialer(testDialerFunc(func(context.Context, string) (transport.Conn, error) {
		mu.Lock()
		dialCalls++
		mu.Unlock()
		return nil, errors.New("should not reconnect after client manual disconnect")
	}))

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("listen failed: %v", err)
	}
	mgr.AddListener(listener)

	conn, _ := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Client")
	defer conn.Close()
	waitForActiveSession(t, mgr, clientID)

	payload, _ := json.Marshal(transport.DisconnectPayload{Reason: transport.DisconnectReasonManual})
	msg, _ := json.Marshal(transport.Message{Type: transport.TypeDisconnect, Payload: payload})
	if err := conn.WriteMessage(msg); err != nil {
		t.Fatalf("write client disconnect failed: %v", err)
	}
	_ = conn.Close()

	select {
	case <-sessionEnded:
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for OnSessionEnd after client disconnect")
	}

	time.Sleep(60 * time.Millisecond)
	mu.Lock()
	gotDials := dialCalls
	mu.Unlock()
	if gotDials != 0 {
		t.Fatalf("expected 0 reconnect dials after client manual_disconnect, got %d", gotDials)
	}
}

func TestOnNetworkChangedWakesTrustedDeviceAndRespectsClose(t *testing.T) {
	store, err := identity.NewStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	hostIdent, err := identity.EnsureHostIdentity(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	clientPub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	clientID := identity.DeviceID(clientPub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		EndpointAddress: "127.0.0.1",
		EndpointPort:    19999,
	}); err != nil {
		t.Fatal(err)
	}

	mgr := NewManager(hostIdent, store, Callbacks{})
	dialCh := make(chan string, 2)
	mgr.AddDialer(testDialerFunc(func(_ context.Context, addr string) (transport.Conn, error) {
		dialCh <- addr
		return nil, errors.New("unreachable")
	}))

	mgr.OnNetworkChanged()

	select {
	case addr := <-dialCh:
		if addr != "127.0.0.1:19999" {
			t.Fatalf("unexpected dial address: %s", addr)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for OnNetworkChanged to dial trusted device")
	}

	// Closing manager must cancel in-flight OnNetworkChanged work and ignore future calls.
	mgr.Close()
	mgr.OnNetworkChanged()
}

type localAddrTestConn struct {
	localAddr string
	closed    bool
	mu        sync.Mutex
}

func (c *localAddrTestConn) ReadMessage() ([]byte, error)         { return nil, errors.New("eof") }
func (c *localAddrTestConn) WriteMessage([]byte) error            { return nil }
func (c *localAddrTestConn) RemoteAddr() string                   { return "10.0.0.99:55555" }
func (c *localAddrTestConn) TransportType() transport.TransportType { return transport.TransportWiFi }
func (c *localAddrTestConn) LocalAddr() string                    { return c.localAddr }
func (c *localAddrTestConn) Close() error {
	c.mu.Lock()
	c.closed = true
	c.mu.Unlock()
	return nil
}
func (c *localAddrTestConn) isClosed() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.closed
}

func TestOnNetworkChangedCooldownAndDeterministicStaleSessionClose(t *testing.T) {
	store, err := identity.NewStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	hostIdent, err := identity.EnsureHostIdentity(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	clientPub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	clientID := identity.DeviceID(clientPub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		EndpointAddress: "127.0.0.1",
		EndpointPort:    19998,
	}); err != nil {
		t.Fatal(err)
	}

	mgr := NewManager(hostIdent, store, Callbacks{})
	defer mgr.Close()
	mgr.netWakeCooldown = 2 * time.Second
	mgr.localIPsFn = func() map[string]bool {
		return map[string]bool{"10.0.0.5": true}
	}

	staleConn := &localAddrTestConn{localAddr: "192.168.1.10:8443"}
	freshConn := &localAddrTestConn{localAddr: "10.0.0.5:8443"}
	mgr.mu.Lock()
	mgr.activeSessions["stale-dev"] = &Session{DeviceID: "stale-dev", Conn: staleConn}
	mgr.activeSessions["fresh-dev"] = &Session{DeviceID: "fresh-dev", Conn: freshConn}
	mgr.mu.Unlock()

	var dialCount int
	var dialMu sync.Mutex
	dialCh := make(chan struct{}, 4)
	mgr.AddDialer(testDialerFunc(func(_ context.Context, _ string) (transport.Conn, error) {
		dialMu.Lock()
		dialCount++
		dialMu.Unlock()
		dialCh <- struct{}{}
		return nil, errors.New("unreachable")
	}))

	// First network change closes stale session (192.168.1.10 gone), keeps fresh session (10.0.0.5 present), and dials once.
	mgr.OnNetworkChanged()
	if !staleConn.isClosed() {
		t.Fatalf("expected stale session on disappeared local IP to be closed")
	}
	if freshConn.isClosed() {
		t.Fatalf("expected fresh session on active local IP to remain open")
	}
	select {
	case <-dialCh:
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for initial OnNetworkChanged wake dial")
	}

	// Immediate flapping calls within cooldown must NOT trigger extra wake dials.
	mgr.OnNetworkChanged()
	mgr.OnNetworkChanged()
	time.Sleep(100 * time.Millisecond)

	dialMu.Lock()
	gotDials := dialCount
	dialMu.Unlock()
	if gotDials != 1 {
		t.Fatalf("expected cooldown to cap wake dials at 1, got %d", gotDials)
	}
}

func TestOnNetworkChangedEvictsSameDeviceStaleSessionBeforeDial(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	clientPub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	clientID := identity.DeviceID(clientPub)
	if err := store.AddOrUpdate(identity.Device{
		ID:              clientID,
		Name:            "Phone",
		PublicKeyBase64: identity.EncodePublicKey(clientPub),
		Trusted:         true,
		EndpointAddress: "127.0.0.1",
		EndpointPort:    19997,
	}); err != nil {
		t.Fatal(err)
	}

	endedCh := make(chan string, 2)
	mgr := NewManager(hostIdent, store, Callbacks{
		OnSessionEnd: func(id string) {
			endedCh <- id
		},
	})
	defer mgr.Close()
	mgr.netWakeCooldown = 2 * time.Second
	mgr.localIPsFn = func() map[string]bool {
		return map[string]bool{"10.0.0.5": true}
	}

	// Put the SAME trusted clientID into activeSessions on a disappeared local IP.
	staleConn := &localAddrTestConn{localAddr: "192.168.1.10:8443"}
	mgr.mu.Lock()
	mgr.activeSessions[clientID] = &Session{DeviceID: clientID, Conn: staleConn, Reconnectable: false}
	mgr.mu.Unlock()

	dialCh := make(chan struct{}, 2)
	mgr.AddDialer(testDialerFunc(func(_ context.Context, _ string) (transport.Conn, error) {
		dialCh <- struct{}{}
		return nil, errors.New("unreachable")
	}))

	mgr.OnNetworkChanged()

	if !staleConn.isClosed() {
		t.Fatalf("expected stale session conn to be closed")
	}
	select {
	case id := <-endedCh:
		if id != clientID {
			t.Fatalf("OnSessionEnd id = %q, want %q", id, clientID)
		}
	case <-time.After(1 * time.Second):
		t.Fatalf("expected OnSessionEnd to fire for evicted stale session")
	}
	select {
	case <-dialCh:
	case <-time.After(2 * time.Second):
		t.Fatalf("expected OnNetworkChanged to evict stale activeSession before ConnectDevice so dial runs immediately")
	}
}

func TestPendingPairingReplaceCooldownAndApproveActiveRollbackGuard(t *testing.T) {
	dir := t.TempDir()
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		t.Fatal(err)
	}
	store, err := identity.NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}

	var pendingCallbacks int
	var cbMu sync.Mutex
	mgr := NewManager(hostIdent, store, Callbacks{
		OnPendingPairing: func(PendingPairing) {
			cbMu.Lock()
			pendingCallbacks++
			cbMu.Unlock()
		},
	})
	defer mgr.Close()
	mgr.pendingReplaceCooldown = 5 * time.Second

	listener, err := ip.Listen("127.0.0.1:0", nil, transport.TransportWiFi)
	if err != nil {
		t.Fatal(err)
	}
	mgr.AddListener(listener)

	clientPub, clientPriv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	clientID := identity.DeviceID(clientPub)

	// First inbound pairing enters pendingPairings.
	cli1, resp1 := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Pixel")
	defer cli1.Close()
	if resp1.Status != transport.StatusPendingApproval {
		t.Fatalf("first pairing status = %q, want pending_approval", resp1.Status)
	}

	// Wait briefly for host goroutine to finish inserting pending entry & firing OnPendingPairing.
	deadline := time.Now().Add(1 * time.Second)
	for len(mgr.ListPendingPairings()) == 0 && time.Now().Before(deadline) {
		time.Sleep(10 * time.Millisecond)
	}

	// Immediate second reconnect with same DeviceID within cooldown must be rejected with StatusError
	// and must not re-fire OnPendingPairing.
	cli2, resp2 := dialAndCompleteTrustedHandshake(t, listener.Addr(), clientPub, clientPriv, "Pixel")
	defer cli2.Close()
	if resp2.Status != transport.StatusError {
		t.Fatalf("immediate repeat pairing status = %q, want error", resp2.Status)
	}

	time.Sleep(50 * time.Millisecond)
	cbMu.Lock()
	gotCallbacks := pendingCallbacks
	cbMu.Unlock()
	if gotCallbacks != 1 {
		t.Fatalf("expected exactly 1 OnPendingPairing callback during cooldown, got %d", gotCallbacks)
	}

	// Simulate a concurrent active session already established for clientID while the stale pending conn is closed.
	_ = cli1.Close()
	mgr.mu.Lock()
	if p := mgr.pendingPairings[clientID]; p != nil && p.Conn != nil {
		_ = p.Conn.Close()
	}
	activeConn := &localAddrTestConn{localAddr: "10.0.0.5:8443"}
	mgr.activeSessions[clientID] = &Session{DeviceID: clientID, Conn: activeConn}
	mgr.mu.Unlock()

	if err := mgr.ApprovePairing(clientID); err == nil {
		t.Fatalf("expected ApprovePairing on closed pending conn to fail")
	}
	// Trust must NOT be rolled back because an active session already exists for clientID.
	dev, ok := store.Get(clientID)
	if !ok || !dev.Trusted {
		t.Fatalf("expected ApprovePairing rollback guard to preserve Trusted=true when active session exists; got ok=%v dev=%+v", ok, dev)
	}
}
