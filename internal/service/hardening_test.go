package service

import (
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"encoding/pem"
	"math/big"
	"os"
	"path/filepath"
	"testing"
	"time"

	"ubuntu-control-panel/internal/transport"
)

func TestEnsureCertificateRenewsExpiredOrCorrupted(t *testing.T) {
	dir := t.TempDir()
	certPath := filepath.Join(dir, "cert.pem")
	keyPath := filepath.Join(dir, "key.pem")

	// 1. Seed an expiring certificate (expires in 2 days, below 30-day lead window)
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("rsa key: %v", err)
	}
	expiringTmpl := x509.Certificate{
		SerialNumber: big.NewInt(99),
		Subject:      pkix.Name{CommonName: "Expiring"},
		NotBefore:    time.Now().Add(-24 * time.Hour),
		NotAfter:     time.Now().Add(48 * time.Hour),
	}
	der, err := x509.CreateCertificate(rand.Reader, &expiringTmpl, &expiringTmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("create expiring cert: %v", err)
	}
	if err := os.WriteFile(certPath, pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(keyPath, pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)}), 0600); err != nil {
		t.Fatal(err)
	}

	gotCert, gotKey, err := ensureCertificate(dir)
	if err != nil {
		t.Fatalf("ensureCertificate renewal failed: %v", err)
	}
	pair, err := tls.LoadX509KeyPair(gotCert, gotKey)
	if err != nil {
		t.Fatalf("load renewed cert: %v", err)
	}
	leaf, err := x509.ParseCertificate(pair.Certificate[0])
	if err != nil {
		t.Fatalf("parse renewed cert: %v", err)
	}
	if time.Until(leaf.NotAfter) < 300*24*time.Hour {
		t.Fatalf("expected renewed cert valid > 300 days, got %v", time.Until(leaf.NotAfter))
	}

	// 2. Corrupt cert.pem -> must regenerate cleanly
	if err := os.WriteFile(certPath, []byte("not-a-pem"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, _, err := ensureCertificate(dir); err != nil {
		t.Fatalf("ensureCertificate recovery from corruption failed: %v", err)
	}
	if !isValidLocalCertificate(certPath, keyPath, time.Now()) {
		t.Fatalf("expected regenerated cert to be valid")
	}
}

func TestFullMacroAllowlistPipelineE2E(t *testing.T) {
	audioFake := &fakeAudioBackend{
		snap: AudioSnapshot{
			DefaultSinkName:   "usb_sink",
			DefaultSourceName: "bluez_mic",
			MicVolume:         75,
			MicAvailable:      true,
			Sinks: []transport.AudioSinkPayload{
				{Index: 1, Name: "usb_sink", Description: "USB Audio", DeviceType: "usb", Volume: 60, IsDefault: true},
				{Index: 2, Name: "buds_sink", Description: "Galaxy Buds3 FE", DeviceType: "bluetooth", Volume: 80},
			},
			Sources: []transport.AudioSourcePayload{
				{Index: 11, Name: "bluez_mic", Description: "Galaxy Buds3 FE", DeviceType: "bluetooth", Volume: 75, IsDefault: true},
			},
		},
	}
	appsFake := &fakeAppsBackend{
		apps: []DiscoveredDesktopApp{
			{
				DesktopID:       "google-chrome.desktop",
				DesktopFilePath: "/usr/share/applications/google-chrome.desktop",
				Name:            "Google Chrome",
				Categories:      []string{"Network", "WebBrowser"},
				Source:          "system",
			},
		},
	}

	ctrls := macroControllers{
		audio: NewAudioController(audioFake, nil),
		apps:  NewAppsController(appsFake),
	}

	// Allowlisted audio + apps actions succeed
	if _, err := executeMacroWithServices("audio_get", "e2e-1", nil, ctrls); err != nil {
		t.Fatalf("audio_get failed: %v", err)
	}
	if _, err := executeMacroWithServices("apps_list", "e2e-2", nil, ctrls); err != nil {
		t.Fatalf("apps_list failed: %v", err)
	}
	if _, err := executeMacroWithServices("app_launch", "e2e-3", json.RawMessage(`{"desktop_id":"google-chrome.desktop"}`), ctrls); err != nil {
		t.Fatalf("app_launch failed: %v", err)
	}

	// Non-allowlisted / arbitrary shell action must always fail
	if _, err := executeMacroWithServices("rm -rf /", "e2e-4", nil, ctrls); err == nil {
		t.Fatalf("expected non-allowlisted action to be rejected")
	}
	if _, err := executeMacroWithServices("app_launch", "e2e-5", json.RawMessage(`{"desktop_id":"../../etc/passwd"}`), ctrls); err == nil {
		t.Fatalf("expected path traversal desktop_id to be rejected")
	}
}

func TestMacroRequiredParamPresenceAndSeekBounds(t *testing.T) {
	volCtrl := NewVolumeController(&fakeVolumeBackend{volume: 40}, nil)
	mediaCtrl := NewMediaController(&fakeMediaBackend{}, nil)
	dispCtrl := NewDisplayController(&fakeDisplaySystemBackend{}, nil, t.TempDir(), nil)
	audioCtrl := NewAudioController(&fakeAudioBackend{}, nil)

	ctrls := macroControllers{
		volume:  volCtrl,
		media:   mediaCtrl,
		display: dispCtrl,
		audio:   audioCtrl,
	}

	// Missing required numeric/bool fields must fail rather than defaulting to 0/false.
	missingCases := []struct {
		action string
		params string
	}{
		{"volume_set", `{}`},
		{"volume_set_mute", `{}`},
		{"media_seek_relative", `{}`},
		{"display_set_brightness", `{"display_id":"builtin:eDP-1"}`},
		{"audio_set_mic_volume", `{}`},
		{"audio_set_mic_mute", `{}`},
		{"audio_set_app_volume", `{"stream_id":1}`},
		{"audio_set_app_mute", `{"stream_id":1}`},
		{"audio_move_app_sink", `{"sink_name":"usb_sink"}`},
	}
	for _, tc := range missingCases {
		if _, err := executeMacroWithServices(tc.action, "m-req", json.RawMessage(tc.params), ctrls); err == nil {
			t.Fatalf("expected %s with %s to fail due to missing required param", tc.action, tc.params)
		}
	}

	// Out-of-bounds offset_us (> 24h) must fail.
	if _, err := executeMacroWithServices("media_seek_relative", "m-seek-big", json.RawMessage(`{"offset_us":9999999999999}`), ctrls); err == nil {
		t.Fatalf("expected excessive media_seek_relative offset_us to fail")
	}
}
