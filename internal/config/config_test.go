package config

import (
	"os"
	"path/filepath"
	"testing"
)

func TestLoadProduction(t *testing.T) {
	os.Unsetenv("UCP_DEV")
	os.Unsetenv("UCP_HTTPS_PORT")

	cfg := Load()

	if cfg.Development {
		t.Errorf("expected Development to be false, got true")
	}
	if cfg.RuntimeName != "ubuntu-control-panel" {
		t.Errorf("expected RuntimeName 'ubuntu-control-panel', got '%s'", cfg.RuntimeName)
	}
	if cfg.HTTPSPort != 8443 {
		t.Errorf("expected HTTPSPort 8443, got %d", cfg.HTTPSPort)
	}
	if cfg.MDNSPort != 8443 {
		t.Errorf("expected MDNSPort 8443, got %d", cfg.MDNSPort)
	}
	if !filepath.IsAbs(cfg.ConfigDir) {
		t.Errorf("expected ConfigDir to be absolute path, got '%s'", cfg.ConfigDir)
	}
	if !filepath.IsAbs(cfg.DataDir) {
		t.Errorf("expected DataDir to be absolute path, got '%s'", cfg.DataDir)
	}
}

func TestLoadDevelopment(t *testing.T) {
	t.Setenv("UCP_DEV", "1")
	t.Setenv("UCP_HTTPS_PORT", "19443")

	cfg := Load()

	if !cfg.Development {
		t.Errorf("expected Development to be true, got false")
	}
	if cfg.RuntimeName != "ubuntu-control-panel-dev" {
		t.Errorf("expected RuntimeName 'ubuntu-control-panel-dev', got '%s'", cfg.RuntimeName)
	}
	if cfg.HTTPSPort != 19443 {
		t.Errorf("expected HTTPSPort 19443, got %d", cfg.HTTPSPort)
	}
	if cfg.MDNSPort != 19443 {
		t.Errorf("expected MDNSPort 19443, got %d", cfg.MDNSPort)
	}
}

func TestLoadPortBoundsAndDirPermissions(t *testing.T) {
	cfgRoot := filepath.Join(t.TempDir(), "cfg")
	dataRoot := filepath.Join(t.TempDir(), "data")
	t.Setenv("XDG_CONFIG_HOME", cfgRoot)
	t.Setenv("XDG_DATA_HOME", dataRoot)
	t.Setenv("UCP_DEV", "")

	for _, badPort := range []string{"0", "-5", "64536", "70000", "not-a-port", "8443extra"} {
		t.Setenv("UCP_HTTPS_PORT", badPort)
		cfg := Load()
		if cfg.HTTPSPort != 8443 || cfg.MDNSPort != 8443 {
			t.Errorf("bad port %q should fallback to 8443, got HTTPS=%d MDNS=%d", badPort, cfg.HTTPSPort, cfg.MDNSPort)
		}
	}

	t.Setenv("UCP_HTTPS_PORT", "64535")
	cfg := Load()
	if cfg.HTTPSPort != 64535 || cfg.MDNSPort != 64535 {
		t.Fatalf("expected valid max port 64535, got HTTPS=%d MDNS=%d", cfg.HTTPSPort, cfg.MDNSPort)
	}

	for _, dir := range []string{cfg.ConfigDir, cfg.DataDir} {
		info, err := os.Stat(dir)
		if err != nil {
			t.Fatalf("stat %s: %v", dir, err)
		}
		if info.Mode().Perm() != 0700 {
			t.Fatalf("expected 0700 on %s, got %04o", dir, info.Mode().Perm())
		}
	}
}
