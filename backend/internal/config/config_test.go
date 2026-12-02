package config

import (
	"os"
	"path/filepath"
	"testing"
)

func TestConfigLoadSaveWithEnvOverride(t *testing.T) {
	tempDir := t.TempDir()
	configPath := filepath.Join(tempDir, "agent.json")

	t.Setenv("UCP_CONFIG_PATH", configPath)

	cfg, err := LoadConfig()
	if err != nil {
		t.Fatalf("LoadConfig failed: %v", err)
	}

	if cfg.ServerPort != 8080 {
		t.Errorf("Expected default ServerPort 8080, got %d", cfg.ServerPort)
	}

	cfg.ServerPort = 9090
	cfg.PairingPIN = "123456"
	if err := SaveConfig(cfg); err != nil {
		t.Fatalf("SaveConfig failed: %v", err)
	}

	if _, err := os.Stat(configPath); os.IsNotExist(err) {
		t.Fatalf("Config file was not created at %s", configPath)
	}

	loadedCfg, err := LoadConfig()
	if err != nil {
		t.Fatalf("LoadConfig after save failed: %v", err)
	}

	if loadedCfg.ServerPort != 9090 {
		t.Errorf("Expected ServerPort 9090, got %d", loadedCfg.ServerPort)
	}
	if loadedCfg.PairingPIN != "123456" {
		t.Errorf("Expected PairingPIN '123456', got %s", loadedCfg.PairingPIN)
	}
}

func TestGetConfigPath(t *testing.T) {
	tempDir := t.TempDir()
	configPath := filepath.Join(tempDir, "sub", "agent.json")
	t.Setenv("UCP_CONFIG_PATH", configPath)

	path, err := GetConfigPath()
	if err != nil {
		t.Fatalf("GetConfigPath failed: %v", err)
	}
	if path != configPath {
		t.Errorf("Expected %s, got %s", configPath, path)
	}
}
