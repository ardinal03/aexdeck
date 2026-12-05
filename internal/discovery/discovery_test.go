package discovery

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"testing"
	"time"
)

func TestUDPFallbackDiscovery(t *testing.T) {
	hostID := "test-host-12345"
	tcpPort := 8443
	udpListener, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 0})
	if err != nil {
		t.Fatalf("failed to reserve UDP port: %v", err)
	}
	udpPort := udpListener.LocalAddr().(*net.UDPAddr).Port
	_ = udpListener.Close()

	responder, err := StartUDPResponder("127.0.0.1", udpPort, hostID, tcpPort, "Ubuntu Control Panel Development")
	if err != nil {
		t.Fatalf("StartUDPResponder failed: %v", err)
	}
	defer responder.Stop()

	clientAddr, err := net.ResolveUDPAddr("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("failed to resolve client UDP addr: %v", err)
	}

	conn, err := net.ListenUDP("udp", clientAddr)
	if err != nil {
		t.Fatalf("failed to listen client UDP: %v", err)
	}
	defer conn.Close()

	serverUDPAddr, err := net.ResolveUDPAddr("udp", fmt.Sprintf("127.0.0.1:%d", udpPort))
	if err != nil {
		t.Fatalf("failed to resolve server UDP addr: %v", err)
	}

	reqPayload, _ := json.Marshal(DiscoverRequest{Type: "discover_req"})
	_, err = conn.WriteToUDP(reqPayload, serverUDPAddr)
	if err != nil {
		t.Fatalf("failed to send discovery request: %v", err)
	}

	_ = conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	buf := make([]byte, 2048)
	n, _, err := conn.ReadFromUDP(buf)
	if err != nil {
		t.Fatalf("failed to receive discovery response: %v", err)
	}

	var resp DiscoverResponse
	if err := json.Unmarshal(buf[:n], &resp); err != nil {
		t.Fatalf("failed to unmarshal discovery response: %v", err)
	}

	if resp.Type != "discover_resp" || resp.Service != "ubuntu-control-panel" || resp.HostID != hostID || resp.HostName != "Ubuntu Control Panel Development" || resp.TCPPort != tcpPort {
		t.Fatalf("unexpected discovery response: %+v", resp)
	}
}

func TestIsValidDiscoveryTCPPort(t *testing.T) {
	for _, bad := range []int{-1, 0, 65536, 99999} {
		if isValidDiscoveryTCPPort(bad) {
			t.Errorf("expected port %d to be rejected", bad)
		}
	}
	for _, good := range []int{1, 8443, 18443, 65535} {
		if !isValidDiscoveryTCPPort(good) {
			t.Errorf("expected port %d to be accepted", good)
		}
	}
}

func TestSendConnectRequestAndSigningPayload(t *testing.T) {
	payload := ConnectRequestSigningPayload("ucp-1", "host-abc", "dev-xyz", 18443, 1700000000)
	want := "ucp-1\nconnect_req\nhost-abc\ndev-xyz\n18443\n1700000000"
	if string(payload) != want {
		t.Fatalf("unexpected signing payload: got %q want %q", string(payload), want)
	}

	payloadWithIP := ConnectRequestSigningPayload("ucp-1", "host-abc", "dev-xyz", 18443, 1700000000, "192.168.1.42")
	wantWithIP := "ucp-1\nconnect_req\nhost-abc\ndev-xyz\n18443\n1700000000\n192.168.1.42"
	if string(payloadWithIP) != wantWithIP {
		t.Fatalf("unexpected host_ip signing payload: got %q want %q", string(payloadWithIP), wantWithIP)
	}

	udpConn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 0})
	if err != nil {
		t.Fatalf("failed to bind loopback UDP listener: %v", err)
	}
	defer udpConn.Close()
	udpPort := udpConn.LocalAddr().(*net.UDPAddr).Port

	req := ConnectRequest{
		Type:            "connect_req",
		ProtocolVersion: "ucp-1",
		HostID:          "host-abc",
		HostName:        "Ubuntu Control Panel",
		TargetDeviceID:  "dev-xyz",
		TCPPort:         18443,
		Timestamp:       1700000000,
	}
	var signedPayloads []string
	signFn := func(p []byte) string {
		signedPayloads = append(signedPayloads, string(p))
		return "sig:" + string(p)
	}
	if err := SendSignedConnectRequest([]string{"127.0.0.1"}, udpPort, req, signFn); err != nil {
		t.Fatalf("SendSignedConnectRequest failed: %v", err)
	}

	_ = udpConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	buf := make([]byte, 2048)
	n, remoteAddr, err := udpConn.ReadFromUDP(buf)
	if err != nil {
		t.Fatalf("failed to receive connect_req: %v", err)
	}
	var got ConnectRequest
	if err := json.Unmarshal(buf[:n], &got); err != nil {
		t.Fatalf("failed to unmarshal connect_req: %v", err)
	}
	if got.Type != "connect_req" || got.HostID != req.HostID || got.TargetDeviceID != req.TargetDeviceID || got.TCPPort != req.TCPPort {
		t.Fatalf("unexpected connect_req received: %+v", got)
	}
	if got.HostIP != remoteAddr.IP.String() {
		t.Fatalf("expected HostIP=%q to match UDP source IP %q", got.HostIP, remoteAddr.IP.String())
	}
	expectedSigned := string(ConnectRequestSigningPayload(got.ProtocolVersion, got.HostID, got.TargetDeviceID, got.TCPPort, got.Timestamp, got.HostIP))
	if got.Signature != "sig:"+expectedSigned {
		t.Fatalf("expected signature over host_ip-bound payload %q, got %q", expectedSigned, got.Signature)
	}
}

func TestStopIdempotencyAndDiscoverUDPValidation(t *testing.T) {
	udpListener, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.ParseIP("127.0.0.1"), Port: 0})
	if err != nil {
		t.Fatal(err)
	}
	port := udpListener.LocalAddr().(*net.UDPAddr).Port
	_ = udpListener.Close()

	responder, err := StartUDPResponder("127.0.0.1", port, "host-1", 8443, "Host")
	if err != nil {
		t.Fatal(err)
	}
	// Double Stop() must not panic.
	responder.Stop()
	responder.Stop()

	var nilMgr *Manager
	nilMgr.Stop()
	mgr := &Manager{fallback: responder}
	mgr.Stop()
	mgr.Stop()

	for _, badPort := range []int{0, -1, 65536} {
		if _, err := DiscoverUDP(context.Background(), badPort); err == nil {
			t.Fatalf("expected DiscoverUDP to reject port %d", badPort)
		}
	}

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := DiscoverUDP(ctx, 8444); err == nil {
		t.Fatalf("expected DiscoverUDP to fail immediately on cancelled context")
	}
}
