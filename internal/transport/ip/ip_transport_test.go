package ip

import (
	"net"
	"os"
	"path/filepath"
	"testing"

	"ubuntu-control-panel/internal/transport"
)

func TestClassifyInterface(t *testing.T) {
	sysDir := t.TempDir()

	// Wireless interface (wireless dir)
	if err := os.MkdirAll(filepath.Join(sysDir, "wlp2s0", "wireless"), 0755); err != nil {
		t.Fatal(err)
	}
	// Wireless interface (phy80211 dir)
	if err := os.MkdirAll(filepath.Join(sysDir, "wlan0", "phy80211"), 0755); err != nil {
		t.Fatal(err)
	}
	// Wired Ethernet interface
	if err := os.MkdirAll(filepath.Join(sysDir, "enp3s0"), 0755); err != nil {
		t.Fatal(err)
	}

	cases := []struct {
		iface    string
		fallback transport.TransportType
		want     transport.TransportType
	}{
		{"wlp2s0", transport.TransportLAN, transport.TransportWiFi},
		{"wlan0", transport.TransportLAN, transport.TransportWiFi},
		{"enp3s0", transport.TransportWiFi, transport.TransportLAN},
		{"missing0", transport.TransportWiFi, transport.TransportWiFi},
	}

	for _, tc := range cases {
		if got := classifyInterface(tc.iface, sysDir, tc.fallback); got != tc.want {
			t.Errorf("classifyInterface(%q) = %s, want %s", tc.iface, got, tc.want)
		}
	}
}

func TestDetectTransportForLocalAddrFallback(t *testing.T) {
	if got := detectTransportForLocalAddr(nil, transport.TransportWiFi); got != transport.TransportWiFi {
		t.Fatalf("nil addr = %s, want wifi", got)
	}
	loopback := &net.TCPAddr{IP: net.ParseIP("127.0.0.1"), Port: 8443}
	if got := detectTransportForLocalAddr(loopback, transport.TransportWiFi); got != transport.TransportWiFi {
		t.Fatalf("loopback addr = %s, want wifi", got)
	}
}
