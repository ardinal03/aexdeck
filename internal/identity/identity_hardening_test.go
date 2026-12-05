package identity

import (
	"crypto/ed25519"
	"crypto/rand"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestEnsureHostIdentityRejectsOverlyPermissiveKeyFile(t *testing.T) {
	dir := t.TempDir()
	first, err := EnsureHostIdentity(dir)
	if err != nil {
		t.Fatalf("initial EnsureHostIdentity failed: %v", err)
	}
	keyPath := filepath.Join(dir, "host_key.pem")
	info, err := os.Stat(keyPath)
	if err != nil {
		t.Fatalf("stat host_key.pem: %v", err)
	}
	if perm := info.Mode().Perm(); perm != 0600 {
		t.Fatalf("expected 0600 permission, got %04o", perm)
	}

	// Simulate leaked group/world readable permission -> must be rejected.
	if err := os.Chmod(keyPath, 0644); err != nil {
		t.Fatalf("chmod 0644: %v", err)
	}
	if _, err := EnsureHostIdentity(dir); err == nil {
		t.Fatalf("expected EnsureHostIdentity to reject 0644 key file")
	}

	// Restoring 0600 succeeds and reloads the same host identity.
	if err := os.Chmod(keyPath, 0600); err != nil {
		t.Fatalf("chmod 0600: %v", err)
	}
	reloaded, err := EnsureHostIdentity(dir)
	if err != nil {
		t.Fatalf("reloaded EnsureHostIdentity failed: %v", err)
	}
	if reloaded.ID != first.ID {
		t.Fatalf("host ID mismatch after reload: %s != %s", reloaded.ID, first.ID)
	}
}

func TestStoreRejectsPermissiveAndSymlinkKnownDevices(t *testing.T) {
	dir := t.TempDir()
	kdPath := filepath.Join(dir, "known_devices.json")
	if err := os.WriteFile(kdPath, []byte(`{"devices":{}}`), 0644); err != nil {
		t.Fatal(err)
	}
	if _, err := NewStore(dir); err == nil || !strings.Contains(err.Error(), "permissive") {
		t.Fatalf("expected NewStore to reject 0644 known_devices.json, got %v", err)
	}

	// Symlink known_devices.json must be rejected via O_NOFOLLOW.
	symDir := t.TempDir()
	target := filepath.Join(symDir, "target.json")
	if err := os.WriteFile(target, []byte(`{"devices":{}}`), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(target, filepath.Join(symDir, "known_devices.json")); err != nil {
		t.Fatal(err)
	}
	if _, err := NewStore(symDir); err == nil {
		t.Fatalf("expected NewStore to reject symlink known_devices.json")
	}
}

func TestStoreRollsBackInMemoryOnSaveFailure(t *testing.T) {
	dir := t.TempDir()
	store, err := NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}

	pub1, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	id1 := DeviceID(pub1)
	dev := Device{
		ID:              id1,
		Name:            "Phone",
		PublicKeyBase64: EncodePublicKey(pub1),
		Trusted:         true,
	}
	if err := store.AddOrUpdate(dev); err != nil {
		t.Fatal(err)
	}

	// Force saveLocked() to fail by making dir read-only.
	if err := os.Chmod(dir, 0500); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = os.Chmod(dir, 0700) })

	if err := store.SetTrusted(id1, false); err == nil {
		t.Fatalf("expected SetTrusted to fail on read-only dir")
	}
	if got, ok := store.Get(id1); !ok || !got.Trusted {
		t.Fatalf("expected SetTrusted failure to roll back Trusted=true, got %+v ok=%v", got, ok)
	}

	if err := store.Remove(id1); err == nil {
		t.Fatalf("expected Remove to fail on read-only dir")
	}
	if _, ok := store.Get(id1); !ok {
		t.Fatalf("expected Remove failure to roll back device presence")
	}

	pub2, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	id2 := DeviceID(pub2)
	if err := store.AddOrUpdate(Device{
		ID:              id2,
		Name:            "Tablet",
		PublicKeyBase64: EncodePublicKey(pub2),
		Trusted:         false,
	}); err == nil {
		t.Fatalf("expected AddOrUpdate to fail on read-only dir")
	}
	if _, ok := store.Get(id2); ok {
		t.Fatalf("expected AddOrUpdate failure to roll back dev-2")
	}
}
