package connmanager

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"net"
	"os"
	"sync"
	"testing"
	"time"

	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
	"ubuntu-control-panel/internal/transport/ip"
)

func TestPairingAndTrustedReconnect(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "ucp-cm-test-*")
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

	// Verify session is active
	sessions := mgr.ListActiveSessions()
	if len(sessions) != 1 || sessions[0].DeviceID != clientID {
		t.Fatalf("expected 1 active session for client %s", clientID)
	}

	_ = clientConn2.Close()
}

func TestMacroCommandExecution(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "ucp-macro-test-*")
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
