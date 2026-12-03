package identity

import (
	"os"
	"path/filepath"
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
