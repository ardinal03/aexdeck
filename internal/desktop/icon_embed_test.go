package desktop

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

func TestEmbeddedAppIconsAndFallbackDirPermissions(t *testing.T) {
	if len(embeddedIconSVG) == 0 {
		t.Fatal("embeddedIconSVG must not be empty")
	}
	if !bytes.Contains(embeddedIconSVG, []byte("<svg")) {
		t.Fatal("embeddedIconSVG does not contain <svg root element")
	}
	pngSig := []byte{0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}
	if !bytes.HasPrefix(embeddedIconPNG, pngSig) {
		t.Fatal("embeddedIconPNG does not start with valid PNG signature")
	}

	cacheBase := t.TempDir()
	iconDir, err := prepareFallbackTrayIconDir(cacheBase, "ubuntu-control-panel-dev")
	if err != nil {
		t.Fatalf("prepareFallbackTrayIconDir failed: %v", err)
	}

	dirInfo, err := os.Stat(iconDir)
	if err != nil {
		t.Fatalf("stat iconDir: %v", err)
	}
	if dirInfo.Mode().Perm()&0o077 != 0 {
		t.Fatalf("expected 0700 iconDir permissions, got %o", dirInfo.Mode().Perm())
	}

	for _, ext := range []string{".svg", ".png"} {
		fp := filepath.Join(iconDir, AppIconName+ext)
		fi, statErr := os.Stat(fp)
		if statErr != nil {
			t.Fatalf("expected %s to exist: %v", fp, statErr)
		}
		if fi.Size() == 0 {
			t.Fatalf("expected non-empty %s", fp)
		}
		if fi.Mode().Perm()&0o077 != 0 {
			t.Fatalf("expected 0600 icon file permissions for %s, got %o", fp, fi.Mode().Perm())
		}
	}
}
