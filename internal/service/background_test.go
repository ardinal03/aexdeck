package service

import (
	"crypto/tls"
	"io"
	"net/http"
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
}
