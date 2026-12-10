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

	if resp.Type != "discover_resp" || resp.Service != "aexdeck" || resp.HostID != hostID || resp.HostName != "Ubuntu Control Panel Development" || resp.TCPPort != tcpPort || resp.ProtocolVersion != "aexdeck-1" {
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
	payload := ConnectRequestSigningPayload("aexdeck-1", "host-abc", "dev-xyz", 18443, 1700000000)
	want := "aexdeck-1\nconnect_req\nhost-abc\ndev-xyz\n18443\n1700000000"
	if string(payload) != want {
		t.Fatalf("unexpected signing payload: got %q want %q", string(payload), want)
	}

	payloadWithIP := ConnectRequestSigningPayload("aexdeck-1", "host-abc", "dev-xyz", 18443, 1700000000, "192.168.1.42")
	wantWithIP := "aexdeck-1\nconnect_req\nhost-abc\ndev-xyz\n18443\n1700000000\n192.168.1.42"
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
		ProtocolVersion: "aexdeck-1",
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
		t.Fatalf("expected DiscoverUDP to fail immediately on canceled context")
	}
}

func TestLocalIPv4FingerprintDeterminism(t *testing.T) {
	ifacesA := []net.Interface{
		{Name: "lo", Flags: net.FlagUp | net.FlagLoopback},
		{Name: "wlan0", Flags: net.FlagUp},
	}
	// Verify localIPv4FingerprintFrom handles empty/down interfaces cleanly.
	if got := localIPv4FingerprintFrom(func() ([]net.Interface, error) { return ifacesA, nil }); got != "" {
		t.Fatalf("expected empty fingerprint for interfaces without Addrs, got %q", got)
	}
	if got := localIPv4FingerprintFrom(func() ([]net.Interface, error) { return nil, fmt.Errorf("err") }); got != "" {
		t.Fatalf("expected empty fingerprint on error, got %q", got)
	}
}

func TestCheckAndRefreshNetworkTriggersMDNSAndCallback(t *testing.T) {
	mdnsCalls := 0
	cbCh := make(chan struct{}, 2)

	mgr := &Manager{
		cfg: Config{
			InstanceName: "Test Host",
			HostID:       "host-1",
			TCPPort:      18443,
		},
		stopCh:          make(chan struct{}),
		lastFingerprint: "wlan0=192.168.1.10/24",
		startMDNSFn: func(instanceName, hostID string, port int) (*MDNSAnnouncer, error) {
			mdnsCalls++
			return &MDNSAnnouncer{}, nil
		},
	}
	mgr.SetOnNetworkChange(func() {
		cbCh <- struct{}{}
	})

	// Same fingerprint -> no refresh.
	mgr.checkAndRefreshNetwork("wlan0=192.168.1.10/24")
	if mdnsCalls != 0 {
		t.Fatalf("expected 0 mDNS refreshes when fingerprint unchanged, got %d", mdnsCalls)
	}

	// Empty fingerprint -> updates lastFingerprint, does not start mDNS or callback.
	mgr.checkAndRefreshNetwork("")
	if mdnsCalls != 0 {
		t.Fatalf("expected 0 mDNS refreshes on empty fingerprint, got %d", mdnsCalls)
	}

	// New fingerprint -> refreshes mDNS and fires callback.
	mgr.checkAndRefreshNetwork("wlan0=10.0.0.42/24")
	if mdnsCalls != 1 {
		t.Fatalf("expected 1 mDNS refresh on new fingerprint, got %d", mdnsCalls)
	}
	select {
	case <-cbCh:
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for onNetworkChange callback")
	}
	mgr.Stop()
}

func TestIsVirtualOrTunnelInterfaceFiltering(t *testing.T) {
	ignored := []string{"docker0", "br-a1b2c3", "veth1234", "virbr0", "tun0", "wg0", "tailscale0", "podman0", "ppp0", ""}
	for _, name := range ignored {
		if !isVirtualOrTunnelInterface(name) {
			t.Errorf("expected virtual/tunnel interface %q to be ignored", name)
		}
	}
	allowed := []string{"wlan0", "wlp0s20f3", "eth0", "enp3s0", "eno1"}
	for _, name := range allowed {
		if isVirtualOrTunnelInterface(name) {
			t.Errorf("expected physical interface %q to be allowed", name)
		}
	}
}

func TestCheckAndRefreshNetworkRetriesTransientMDNSFailureWithoutDuplicateCallback(t *testing.T) {
	mdnsCalls := 0
	cbCalls := 0
	cbCh := make(chan struct{}, 4)

	mgr := &Manager{
		cfg: Config{
			InstanceName: "Test Host",
			HostID:       "host-1",
			TCPPort:      18443,
		},
		stopCh:          make(chan struct{}),
		lastFingerprint: "wlan0=192.168.1.10/24",
		startMDNSFn: func(instanceName, hostID string, port int) (*MDNSAnnouncer, error) {
			mdnsCalls++
			if mdnsCalls == 1 {
				return nil, fmt.Errorf("transient multicast error")
			}
			return &MDNSAnnouncer{}, nil
		},
	}
	mgr.SetOnNetworkChange(func() {
		cbCh <- struct{}{}
	})

	// Network switches -> first StartMDNS fails, callback fires once, mdnsNeedsRetry becomes true.
	mgr.checkAndRefreshNetwork("wlan0=10.0.0.50/24")
	if mdnsCalls != 1 {
		t.Fatalf("expected 1 mDNS call, got %d", mdnsCalls)
	}
	select {
	case <-cbCh:
		cbCalls++
	case <-time.After(1 * time.Second):
		t.Fatalf("expected onNetworkChange callback on initial switch")
	}

	// Same fingerprint on next tick -> retries mDNS and succeeds, without firing callback again.
	mgr.checkAndRefreshNetwork("wlan0=10.0.0.50/24")
	if mdnsCalls != 2 {
		t.Fatalf("expected mDNS retry on next tick, got %d calls", mdnsCalls)
	}
	// Next tick with same fingerprint -> no more mDNS retries.
	mgr.checkAndRefreshNetwork("wlan0=10.0.0.50/24")
	if mdnsCalls != 2 {
		t.Fatalf("expected no further mDNS retries after success, got %d calls", mdnsCalls)
	}
	select {
	case <-cbCh:
		cbCalls++
	case <-time.After(50 * time.Millisecond):
	}
	if cbCalls != 1 {
		t.Fatalf("expected exactly 1 onNetworkChange callback, got %d", cbCalls)
	}
	mgr.Stop()
}
