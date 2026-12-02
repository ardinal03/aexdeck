package config

import (
	"errors"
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

func TestConsumePairingPIN(t *testing.T) {
	tempDir := t.TempDir()
	configPath := filepath.Join(tempDir, "agent.json")
	t.Setenv("UCP_CONFIG_PATH", configPath)

	cfg := &AgentConfig{
		ServerPort:    8080,
		PairingPIN:    "123456",
		PinExpiresAt:  200,
		PairedClients: []PairedClient{},
	}
	if err := SaveConfig(cfg); err != nil {
		t.Fatalf("SaveConfig failed: %v", err)
	}

	client, err := ConsumePairingPIN("123456", "client-1", "Test Device", "hash-1", 100)
	if err != nil {
		t.Fatalf("ConsumePairingPIN failed: %v", err)
	}
	if client.ClientID != "client-1" {
		t.Errorf("Unexpected client ID: %s", client.ClientID)
	}

	loaded, err := LoadConfig()
	if err != nil {
		t.Fatalf("LoadConfig failed: %v", err)
	}
	if loaded.PairingPIN != "" || loaded.PinExpiresAt != 0 {
		t.Errorf("PIN was not consumed: %+v", loaded)
	}
	if len(loaded.PairedClients) != 1 {
		t.Errorf("Expected one paired client, got %d", len(loaded.PairedClients))
	}

	if _, err := ConsumePairingPIN("123456", "client-2", "Second Device", "hash-2", 101); !errors.Is(err, ErrInvalidPairingPIN) {
		t.Errorf("Expected invalid PIN after consumption, got %v", err)
	}
}

func TestConsumePairingPINExpired(t *testing.T) {
	tempDir := t.TempDir()
	configPath := filepath.Join(tempDir, "agent.json")
	t.Setenv("UCP_CONFIG_PATH", configPath)

	cfg := &AgentConfig{
		ServerPort:    8080,
		PairingPIN:    "654321",
		PinExpiresAt:  100,
		PairedClients: []PairedClient{},
	}
	if err := SaveConfig(cfg); err != nil {
		t.Fatalf("SaveConfig failed: %v", err)
	}

	if _, err := ConsumePairingPIN("654321", "client-1", "Test Device", "hash-1", 100); !errors.Is(err, ErrPairingPINExpired) {
		t.Errorf("Expected expired PIN error, got %v", err)
	}

	loaded, err := LoadConfig()
	if err != nil {
		t.Fatalf("LoadConfig failed: %v", err)
	}
	if loaded.PairingPIN != "" || loaded.PinExpiresAt != 0 {
		t.Errorf("Expired PIN was not cleared: %+v", loaded)
	}
}

func TestRenameAndRevokePairedClient(t *testing.T) {
	tempDir := t.TempDir()
	t.Setenv("UCP_CONFIG_PATH", filepath.Join(tempDir, "agent.json"))
	cfg := &AgentConfig{ServerPort: 8080, PairedClients: []PairedClient{{
		ClientID: "client-1", ClientName: "Old Name", AuthTokenHash: "hash-1", PairingMethod: "PIN",
	}}}
	if err := SaveConfig(cfg); err != nil {
		t.Fatal(err)
	}
	client, err := RenamePairedClient("client-1", "Tablet")
	if err != nil || client.ClientName != "Tablet" {
		t.Fatalf("RenamePairedClient failed: client=%+v err=%v", client, err)
	}
	revoked, err := RevokePairedClient("client-1")
	if err != nil || revoked.ClientID != "client-1" {
		t.Fatalf("RevokePairedClient failed: client=%+v err=%v", revoked, err)
	}
	clients, err := ListPairedClients()
	if err != nil || len(clients) != 0 {
		t.Fatalf("Expected empty device registry: clients=%+v err=%v", clients, err)
	}
}

func TestRevokePairedClientByTokenHash(t *testing.T) {
	tempDir := t.TempDir()
	t.Setenv("UCP_CONFIG_PATH", filepath.Join(tempDir, "agent.json"))
	cfg := &AgentConfig{ServerPort: 8080, PairedClients: []PairedClient{{
		ClientID: "client-1", ClientName: "Tablet", AuthTokenHash: "hash-1",
	}}}
	if err := SaveConfig(cfg); err != nil {
		t.Fatal(err)
	}
	found, err := RevokePairedClientByTokenHash("hash-1")
	if err != nil || !found {
		t.Fatalf("token revocation failed: found=%v err=%v", found, err)
	}
	found, err = RevokePairedClientByTokenHash("hash-1")
	if err != nil || found {
		t.Fatalf("second revocation should not find token: found=%v err=%v", found, err)
	}
}
