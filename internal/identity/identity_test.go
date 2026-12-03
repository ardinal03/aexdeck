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

func TestStoreUpdateIfTrustedAndRemoveIfUntrusted(t *testing.T) {
	store, err := NewStore(t.TempDir())
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	pub, _, _ := ed25519.GenerateKey(rand.Reader)
	devID := DeviceID(pub)
	pubB64 := EncodePublicKey(pub)

	otherPub, _, _ := ed25519.GenerateKey(rand.Reader)
	otherPubB64 := EncodePublicKey(otherPub)

	// Missing device -> returns (false, nil) and does NOT insert.
	ok, err := store.UpdateIfTrusted(Device{
		ID:              devID,
		Name:            "Phone",
		PublicKeyBase64: pubB64,
		Trusted:         true,
		LastIP:          "192.168.1.50",
		ActiveTransport: "wifi",
	})
	if err != nil || ok {
		t.Fatalf("expected UpdateIfTrusted on missing device to return (false, nil), got (%v, %v)", ok, err)
	}
	if _, exists := store.Get(devID); exists {
		t.Fatalf("UpdateIfTrusted must not insert missing device")
	}

	// Untrusted device -> returns (false, nil) and does NOT modify.
	if err := store.AddOrUpdate(Device{
		ID:              devID,
		Name:            "Untrusted Phone",
		PublicKeyBase64: pubB64,
		Trusted:         false,
	}); err != nil {
		t.Fatalf("AddOrUpdate failed: %v", err)
	}
	ok, err = store.UpdateIfTrusted(Device{
		ID:              devID,
		Name:            "Renamed",
		PublicKeyBase64: pubB64,
		Trusted:         true,
		LastIP:          "192.168.1.50",
		ActiveTransport: "wifi",
	})
	if err != nil || ok {
		t.Fatalf("expected UpdateIfTrusted on untrusted device to return (false, nil), got (%v, %v)", ok, err)
	}
	got, _ := store.Get(devID)
	if got.Trusted || got.Name != "Untrusted Phone" || got.LastIP != "" {
		t.Fatalf("untrusted device must not be modified: %+v", got)
	}

	// RemoveIfUntrusted removes untrusted device.
	if err := store.RemoveIfUntrusted(devID); err != nil {
		t.Fatalf("RemoveIfUntrusted failed: %v", err)
	}
	if _, exists := store.Get(devID); exists {
		t.Fatalf("expected untrusted device to be removed")
	}

	// Trusted device -> key mismatch returns (false, nil); matching key updates fields.
	if err := store.AddOrUpdate(Device{
		ID:              devID,
		Name:            "Trusted Phone",
		PublicKeyBase64: pubB64,
		Trusted:         true,
	}); err != nil {
		t.Fatalf("AddOrUpdate trusted failed: %v", err)
	}
	ok, err = store.UpdateIfTrusted(Device{
		ID:              devID,
		Name:            "Spoofed",
		PublicKeyBase64: otherPubB64,
		Trusted:         true,
	})
	if err != nil || ok {
		t.Fatalf("expected key mismatch to return (false, nil), got (%v, %v)", ok, err)
	}

	ok, err = store.UpdateIfTrusted(Device{
		ID:              devID,
		Name:            "Trusted Phone v2",
		PublicKeyBase64: pubB64,
		Trusted:         true,
		LastIP:          "10.0.0.5",
		ActiveTransport: "wifi",
	})
	if err != nil || !ok {
		t.Fatalf("expected UpdateIfTrusted to succeed, got (%v, %v)", ok, err)
	}
	got, _ = store.Get(devID)
	if got.Name != "Trusted Phone v2" || got.LastIP != "10.0.0.5" || got.ActiveTransport != "wifi" || !got.Trusted {
		t.Fatalf("unexpected updated trusted device: %+v", got)
	}

	// RemoveIfUntrusted must NOT remove a trusted device.
	if err := store.RemoveIfUntrusted(devID); err != nil {
		t.Fatalf("RemoveIfUntrusted on trusted failed: %v", err)
	}
	if _, exists := store.Get(devID); !exists {
		t.Fatalf("RemoveIfUntrusted must not remove a trusted device")
	}
}
