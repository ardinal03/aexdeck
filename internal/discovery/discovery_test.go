package discovery

import (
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

	responder, err := StartUDPResponder("127.0.0.1", udpPort, hostID, tcpPort)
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

	if resp.Type != "discover_resp" || resp.HostID != hostID || resp.TCPPort != tcpPort {
		t.Fatalf("unexpected discovery response: %+v", resp)
	}
}

func TestSendConnectRequestAndSigningPayload(t *testing.T) {
	payload := ConnectRequestSigningPayload("ucp-1", "host-abc", "dev-xyz", 18443, 1700000000)
	want := "ucp-1\nconnect_req\nhost-abc\ndev-xyz\n18443\n1700000000"
	if string(payload) != want {
		t.Fatalf("unexpected signing payload: got %q want %q", string(payload), want)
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
		Signature:       "c2ln",
	}
	if err := SendConnectRequest([]string{"127.0.0.1"}, udpPort, req); err != nil {
		t.Fatalf("SendConnectRequest failed: %v", err)
	}

	_ = udpConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	buf := make([]byte, 2048)
	n, _, err := udpConn.ReadFromUDP(buf)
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
}
