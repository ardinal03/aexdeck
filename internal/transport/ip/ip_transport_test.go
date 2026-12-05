package ip

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"testing"
	"time"

	"ubuntu-control-panel/internal/transport"
)

func selfSignedTLSConfig(t *testing.T) *tls.Config {
	t.Helper()
	priv, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "localhost"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &priv.PublicKey, priv)
	if err != nil {
		t.Fatal(err)
	}
	return &tls.Config{
		Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: priv}},
		MinVersion:   tls.VersionTLS12,
	}
}

func TestClassifyInterface(t *testing.T) {
	sysDir := t.TempDir()

	if err := os.MkdirAll(filepath.Join(sysDir, "wlp2s0", "wireless"), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(sysDir, "wlan0", "phy80211"), 0755); err != nil {
		t.Fatal(err)
	}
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

func TestListenAcceptDialPlainTCP(t *testing.T) {
	listener, err := Listen("127.0.0.1:0", nil, "")
	if err != nil {
		t.Fatalf("Listen error: %v", err)
	}
	defer listener.Close()

	if listener.TransportType() != transport.TransportWiFi {
		t.Fatalf("default transport = %q, want wifi", listener.TransportType())
	}
	if listener.Addr() == "" {
		t.Fatalf("expected non-empty Addr")
	}

	dialer := NewDialer(nil, "")
	if dialer.TransportType() != transport.TransportWiFi {
		t.Fatalf("default dialer transport = %q, want wifi", dialer.TransportType())
	}

	acceptedCh := make(chan transport.Conn, 1)
	go func() {
		conn, err := listener.Accept()
		if err == nil {
			acceptedCh <- conn
		}
	}()

	clientConn, err := dialer.Dial(listener.Addr(), 2*time.Second)
	if err != nil {
		t.Fatalf("Dial error: %v", err)
	}
	defer clientConn.Close()

	serverConn := <-acceptedCh
	defer serverConn.Close()

	want := []byte(`{"type":"ping"}`)
	if err := clientConn.WriteMessage(want); err != nil {
		t.Fatalf("client WriteMessage error: %v", err)
	}
	got, err := serverConn.ReadMessage()
	if err != nil {
		t.Fatalf("server ReadMessage error: %v", err)
	}
	if !bytes.Equal(got, want) {
		t.Fatalf("got %q, want %q", got, want)
	}
}

func TestListenAcceptDialTLS(t *testing.T) {
	serverTLS := selfSignedTLSConfig(t)
	listener, err := Listen("127.0.0.1:0", serverTLS, transport.TransportLAN)
	if err != nil {
		t.Fatalf("TLS Listen error: %v", err)
	}
	defer listener.Close()

	if listener.TransportType() != transport.TransportLAN {
		t.Fatalf("transport = %q, want lan", listener.TransportType())
	}

	want := []byte(`{"type":"pong"}`)
	serverErrCh := make(chan error, 1)
	go func() {
		conn, err := listener.Accept()
		if err != nil {
			serverErrCh <- err
			return
		}
		defer conn.Close()
		serverErrCh <- conn.WriteMessage(want)
	}()

	dialer := NewDialer(&tls.Config{}, transport.TransportLAN)
	clientConn, err := dialer.Dial(listener.Addr(), 2*time.Second)
	if err != nil {
		t.Fatalf("TLS Dial error: %v", err)
	}
	defer clientConn.Close()

	got, err := clientConn.ReadMessage()
	if err != nil {
		t.Fatalf("client ReadMessage error: %v", err)
	}
	if err := <-serverErrCh; err != nil {
		t.Fatalf("server WriteMessage error: %v", err)
	}
	if !bytes.Equal(got, want) {
		t.Fatalf("got %q, want %q", got, want)
	}
}

func TestNilListenerSafetyAndBadDial(t *testing.T) {
	nilL := &IPListener{}
	if nilL.Addr() != "" {
		t.Fatalf("expected empty Addr for nil listener")
	}
	if err := nilL.Close(); err != nil {
		t.Fatalf("expected nil Close error, got %v", err)
	}

	dialer := NewDialer(nil, transport.TransportWiFi)
	if _, err := dialer.Dial("127.0.0.1:1", 200*time.Millisecond); err == nil {
		t.Fatalf("expected error dialing closed port")
	}
}

func TestListenClonesTLSConfigAndEnforcesTLS12(t *testing.T) {
	cfg := selfSignedTLSConfig(t)
	cfg.MinVersion = tls.VersionTLS10 // below TLS 1.2

	listener, err := Listen("127.0.0.1:0", cfg, transport.TransportWiFi)
	if err != nil {
		t.Fatalf("Listen error: %v", err)
	}
	defer listener.Close()

	// Caller's TLSConfig must not be mutated.
	if cfg.MinVersion != tls.VersionTLS10 {
		t.Fatalf("expected caller tls.Config to remain unmutated, got MinVersion=%x", cfg.MinVersion)
	}

	// Accept one connection and verify TLS 1.0 client is rejected.
	done := make(chan struct{})
	go func() {
		defer close(done)
		conn, err := listener.Accept()
		if err != nil {
			return
		}
		defer conn.Close()
		_, _ = conn.ReadMessage()
	}()

	legacyConn, err := tls.Dial("tcp", listener.Addr(), &tls.Config{
		InsecureSkipVerify: true,
		MinVersion:         tls.VersionTLS10,
		MaxVersion:         tls.VersionTLS10,
	})
	if err == nil {
		_ = legacyConn.Close()
		t.Fatalf("expected TLS 1.0 handshake to be rejected by listener enforcing TLS 1.2+")
	}
	<-done
}

func TestDialerClonesTLSConfigAndDialContextCancel(t *testing.T) {
	orig := &tls.Config{MinVersion: tls.VersionTLS12}
	dialer := NewDialer(orig, transport.TransportWiFi)
	orig.MinVersion = tls.VersionTLS13
	if dialer.tlsConfig.MinVersion != tls.VersionTLS12 {
		t.Fatalf("expected NewDialer to clone tlsConfig, got %x", dialer.tlsConfig.MinVersion)
	}

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := dialer.DialContext(ctx, "127.0.0.1:1"); err == nil {
		t.Fatalf("expected DialContext to fail immediately on cancelled context")
	}
}
