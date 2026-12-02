package identity

import (
	"crypto/ed25519"
	"crypto/rand"
	"os"
	"testing"
)

func TestEnsureHostIdentity(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "ucp-identity-test-*")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	host1, err := EnsureHostIdentity(tempDir)
	if err != nil {
		t.Fatalf("EnsureHostIdentity failed: %v", err)
	}

	if host1.ID == "" {
		t.Errorf("expected non-empty host ID")
	}

	// Verify persistence: loading again from same dir returns identical key
	host2, err := EnsureHostIdentity(tempDir)
	if err != nil {
		t.Fatalf("EnsureHostIdentity second call failed: %v", err)
	}

	if host1.ID != host2.ID {
		t.Errorf("host ID mismatch: %s vs %s", host1.ID, host2.ID)
	}
}

func TestSignAndVerify(t *testing.T) {
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("failed to generate key: %v", err)
	}

	msg := []byte("hello ubuntu control panel")
	sig := Sign(priv, msg)

	if !Verify(pub, msg, sig) {
		t.Errorf("signature verification failed")
	}

	tamperedMsg := []byte("hello ubuntu control panel tampered")
	if Verify(pub, tamperedMsg, sig) {
		t.Errorf("signature verification should fail for tampered message")
	}
}

func TestEncodeDecodePublicKey(t *testing.T) {
	pub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("failed to generate key: %v", err)
	}

	encoded := EncodePublicKey(pub)
	decoded, err := DecodePublicKey(encoded)
	if err != nil {
		t.Fatalf("DecodePublicKey failed: %v", err)
	}

	if DeviceID(pub) != DeviceID(decoded) {
		t.Errorf("device ID mismatch after encoding/decoding public key")
	}
}

func TestStorePersistenceAndRemoval(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "ucp-store-test-*")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	store, err := NewStore(tempDir)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	pub, _, _ := ed25519.GenerateKey(rand.Reader)
	devID := DeviceID(pub)
	pubBase64 := EncodePublicKey(pub)

	dev := Device{
		ID:              devID,
		Name:            "Huawei P40 Pro",
		PublicKeyBase64: pubBase64,
		Trusted:         true,
	}

	if err := store.AddOrUpdate(dev); err != nil {
		t.Fatalf("AddOrUpdate failed: %v", err)
	}

	retrieved, ok := store.Get(devID)
	if !ok || !retrieved.Trusted || retrieved.Name != "Huawei P40 Pro" {
		t.Errorf("failed to retrieve correct device from store: %+v", retrieved)
	}

	// Reload store from disk to test persistence
	reloadedStore, err := NewStore(tempDir)
	if err != nil {
		t.Fatalf("reloading store failed: %v", err)
	}

	reloadedDev, ok := reloadedStore.Get(devID)
	if !ok || reloadedDev.ID != devID {
		t.Errorf("failed to load persistent device from disk")
	}

	// Remove device
	if err := reloadedStore.Remove(devID); err != nil {
		t.Fatalf("Remove device failed: %v", err)
	}

	if _, ok := reloadedStore.Get(devID); ok {
		t.Errorf("expected device to be removed from store")
	}
}
