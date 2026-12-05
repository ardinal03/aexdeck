package service

import (
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"encoding/pem"
	"io"
	"math/big"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"testing"
	"time"
)

func TestBackgroundServiceLifecycle(t *testing.T) {
	tmpDir := t.TempDir()
	httpsPort := 18444
	mdnsPort := 18444

	bg, err := Start(tmpDir, httpsPort, mdnsPort, true)
	if err != nil {
		t.Fatalf("Start failed: %v", err)
	}
	defer bg.Shutdown()

	time.Sleep(100 * time.Millisecond)

	// Test HTTPS Status Endpoint
	client := &http.Client{
		Transport: &http.Transport{
			TLSClientConfig: &tls.Config{InsecureSkipVerify: true},
		},
		Timeout: 2 * time.Second,
	}

	url := "https://127.0.0.1:" + strconv.Itoa(httpsPort+1000) + "/"
	resp, err := client.Get(url)
	if err != nil {
		t.Fatalf("HTTPS GET %s failed: %v", url, err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		t.Errorf("expected status 200, got %d", resp.StatusCode)
	}

	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatalf("reading body failed: %v", err)
	}

	if len(body) == 0 {
		t.Errorf("expected non-empty response body")
	}
	var status map[string]string
	if err := json.Unmarshal(body, &status); err != nil {
		t.Fatalf("expected valid JSON from status endpoint: %v", err)
	}
	if status["status"] != "running" || status["service"] != "ubuntu-control-panel" || status["host_id"] == "" {
		t.Fatalf("unexpected status JSON: %+v", status)
	}
}

func TestBackgroundCertHardeningAndLogHelpers(t *testing.T) {
	dir := t.TempDir()
	certPath, keyPath, err := ensureCertificate(dir)
	if err != nil {
		t.Fatalf("ensureCertificate failed: %v", err)
	}
	info, err := os.Stat(keyPath)
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0600 {
		t.Fatalf("expected 0600 key.pem, got %04o", info.Mode().Perm())
	}
	pair, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil {
		t.Fatal(err)
	}
	leaf, err := x509.ParseCertificate(pair.Certificate[0])
	if err != nil {
		t.Fatal(err)
	}
	if leaf.SerialNumber.BitLen() <= 64 {
		// 128-bit random serial should usually exceed 64 bits; at minimum must be positive.
		if leaf.SerialNumber.Sign() <= 0 {
			t.Fatalf("expected positive serial, got %v", leaf.SerialNumber)
		}
	}

	// Overly permissive key.pem (0644) must be rejected.
	if err := os.Chmod(keyPath, 0644); err != nil {
		t.Fatal(err)
	}
	if _, _, err := ensureCertificate(dir); err == nil {
		t.Fatalf("expected ensureCertificate to reject 0644 key.pem")
	}

	// Symlink key.pem must be rejected.
	symDir := t.TempDir()
	key, _ := rsa.GenerateKey(rand.Reader, 2048)
	tmpl := x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "test"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(90 * 24 * time.Hour)}
	der, _ := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	_ = os.WriteFile(filepath.Join(symDir, "cert.pem"), pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}), 0600)
	realKey := filepath.Join(symDir, "real.pem")
	_ = os.WriteFile(realKey, pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)}), 0600)
	_ = os.Symlink(realKey, filepath.Join(symDir, "key.pem"))
	if _, _, err := ensureCertificate(symDir); err == nil {
		t.Fatalf("expected ensureCertificate to reject symlink key.pem")
	}

	if got := shortID("abc", 8); got != "abc" {
		t.Fatalf("shortID = %q", got)
	}
	if got := shortID("0123456789abcdef", 8); got != "01234567" {
		t.Fatalf("shortID = %q", got)
	}
	if got := truncateForLog("hello\n\x00world", 8); got != "hellowor" {
		t.Fatalf("truncateForLog = %q", got)
	}
}
