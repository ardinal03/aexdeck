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
	if cfg.MDNSPort != 18443 {
		t.Errorf("expected MDNSPort 18443, got %d", cfg.MDNSPort)
	}
}
