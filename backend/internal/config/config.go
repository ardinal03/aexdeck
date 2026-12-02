package config

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"sync"
)

type PairedClient struct {
	ClientID      string `json:"client_id"`
	ClientName    string `json:"client_name"`
	AuthTokenHash string `json:"auth_token_hash"`
	PairedAt      int64  `json:"paired_at"`
	LastSeenAt    int64  `json:"last_seen_at,omitempty"`
	PairingMethod string `json:"pairing_method,omitempty"`
}

type AgentConfig struct {
	ServerPort     int            `json:"server_port"`
	ListenHost     string         `json:"listen_host,omitempty"`
	TLSCertPath    string         `json:"tls_cert_path,omitempty"`
	TLSKeyPath     string         `json:"tls_key_path,omitempty"`
	TLSFingerprint string         `json:"tls_fingerprint,omitempty"`
	PairingPIN     string         `json:"pairing_pin"`
	PinExpiresAt   int64          `json:"pin_expires_at,omitempty"`
	PairedClients  []PairedClient `json:"paired_clients"`
}

var (
	mu sync.RWMutex

	ErrInvalidPairingPIN = errors.New("INVALID_PAIRING_PIN")
	ErrPairingPINExpired = errors.New("PAIRING_PIN_EXPIRED")
	ErrDeviceNotFound    = errors.New("DEVICE_NOT_FOUND")
)

// GetConfigDir resolves static configuration.
func GetConfigDir() (string, error) {
	if envPath := os.Getenv("UCP_CONFIG_PATH"); envPath != "" {
		return filepath.Dir(envPath), nil
	}
	if envDir := os.Getenv("UCP_CONFIG_DIR"); envDir != "" {
		if err := os.MkdirAll(envDir, 0700); err != nil {
			return "", err
		}
		return envDir, nil
	}
	if os.Getenv("UCP_MODE") == "system" {
		dir := "/etc/ubuntu-control-panel"
		if err := os.MkdirAll(dir, 0700); err != nil {
			return "", err
		}
		return dir, nil
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	base := os.Getenv("XDG_CONFIG_HOME")
	if base == "" {
		base = filepath.Join(home, ".config")
	}
	dir := filepath.Join(base, "ubuntu-control-panel")
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", err
	}
	return dir, nil
}

// GetStateDir resolves persistent pairing, token, and TLS state.
func GetStateDir() (string, error) {
	if stateDir := os.Getenv("UCP_STATE_DIR"); stateDir != "" {
		if err := os.MkdirAll(stateDir, 0700); err != nil {
			return "", err
		}
		return stateDir, nil
	}
	if os.Getenv("UCP_MODE") == "system" {
		dir := "/var/lib/ubuntu-control-panel"
		if err := os.MkdirAll(dir, 0700); err != nil {
			return "", err
		}
		return dir, nil
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	base := os.Getenv("XDG_STATE_HOME")
	if base == "" {
		base = filepath.Join(home, ".local", "state")
	}
	dir := filepath.Join(base, "ubuntu-control-panel")
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", err
	}
	return dir, nil
}

// GetConfigPath resolves the persistent state file. Static configuration remains
// in UCP_CONFIG_DIR; pairing/PIN/token state is persistent runtime data.
func GetConfigPath() (string, error) {
	if envPath := os.Getenv("UCP_CONFIG_PATH"); envPath != "" {
		return envPath, nil
	}

	dir, err := GetStateDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, "agent.json"), nil
}

func LoadConfig() (*AgentConfig, error) {
	mu.RLock()
	defer mu.RUnlock()

	path, err := GetConfigPath()
	if err != nil {
		return nil, err
	}

	data, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			// Default configuration
			return &AgentConfig{
				ServerPort:    8080,
				PairedClients: []PairedClient{},
			}, nil
		}
		return nil, err
	}

	var cfg AgentConfig
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, err
	}
	if cfg.ServerPort == 0 {
		cfg.ServerPort = 8080
	}
	if cfg.PairedClients == nil {
		cfg.PairedClients = []PairedClient{}
	}
	return &cfg, nil
}

func SaveConfig(cfg *AgentConfig) error {
	mu.Lock()
	defer mu.Unlock()

	path, err := GetConfigPath()
	if err != nil {
		return err
	}

	return saveConfigLocked(path, cfg)
}

// ConsumePairingPIN retains the backward-compatible PIN behavior.
func ConsumePairingPIN(pin, clientID, clientName, authTokenHash string, now int64) (*PairedClient, error) {
	return ConsumePairingPINForMethod(pin, clientID, clientName, authTokenHash, "PIN", now)
}

// ConsumePairingPINForMethod atomically validates and consumes the active PIN.
// It records whether the pairing was initiated manually (PIN) or from QR.
func ConsumePairingPINForMethod(pin, clientID, clientName, authTokenHash, pairingMethod string, now int64) (*PairedClient, error) {
	mu.Lock()
	defer mu.Unlock()

	path, err := GetConfigPath()
	if err != nil {
		return nil, err
	}

	cfg, err := loadConfigLocked(path)
	if err != nil {
		return nil, err
	}

	if cfg.PairingPIN == "" || pin != cfg.PairingPIN {
		return nil, ErrInvalidPairingPIN
	}
	if cfg.PinExpiresAt <= 0 || now >= cfg.PinExpiresAt {
		cfg.PairingPIN = ""
		cfg.PinExpiresAt = 0
		if err := saveConfigLocked(path, cfg); err != nil {
			return nil, err
		}
		return nil, ErrPairingPINExpired
	}

	if pairingMethod != "QR" {
		pairingMethod = "PIN"
	}
	client := PairedClient{
		ClientID:      clientID,
		ClientName:    clientName,
		AuthTokenHash: authTokenHash,
		PairedAt:      now,
		LastSeenAt:    now,
		PairingMethod: pairingMethod,
	}
	cfg.PairedClients = append(cfg.PairedClients, client)
	cfg.PairingPIN = ""
	cfg.PinExpiresAt = 0

	if err := saveConfigLocked(path, cfg); err != nil {
		return nil, err
	}
	return &client, nil
}

func ListPairedClients() ([]PairedClient, error) {
	cfg, err := LoadConfig()
	if err != nil {
		return nil, err
	}
	clients := make([]PairedClient, len(cfg.PairedClients))
	for i, client := range cfg.PairedClients {
		clients[i] = client
		clients[i].AuthTokenHash = ""
	}
	return clients, nil
}

func RenamePairedClient(clientID, name string) (*PairedClient, error) {
	mu.Lock()
	defer mu.Unlock()
	path, err := GetConfigPath()
	if err != nil {
		return nil, err
	}
	cfg, err := loadConfigLocked(path)
	if err != nil {
		return nil, err
	}
	for i := range cfg.PairedClients {
		if cfg.PairedClients[i].ClientID == clientID {
			cfg.PairedClients[i].ClientName = name
			if err := saveConfigLocked(path, cfg); err != nil {
				return nil, err
			}
			client := cfg.PairedClients[i]
			client.AuthTokenHash = ""
			return &client, nil
		}
	}
	return nil, ErrDeviceNotFound
}

func RevokePairedClient(clientID string) (*PairedClient, error) {
	mu.Lock()
	defer mu.Unlock()
	path, err := GetConfigPath()
	if err != nil {
		return nil, err
	}
	cfg, err := loadConfigLocked(path)
	if err != nil {
		return nil, err
	}
	filtered := make([]PairedClient, 0, len(cfg.PairedClients))
	var revoked *PairedClient
	for i := range cfg.PairedClients {
		if cfg.PairedClients[i].ClientID == clientID {
			client := cfg.PairedClients[i]
			revoked = &client
			continue
		}
		filtered = append(filtered, cfg.PairedClients[i])
	}
	if revoked == nil {
		return nil, ErrDeviceNotFound
	}
	cfg.PairedClients = filtered
	if err := saveConfigLocked(path, cfg); err != nil {
		return nil, err
	}
	revoked.AuthTokenHash = ""
	return revoked, nil
}

func RevokePairedClientByTokenHash(authTokenHash string) (bool, error) {
	mu.Lock()
	defer mu.Unlock()
	path, err := GetConfigPath()
	if err != nil {
		return false, err
	}
	cfg, err := loadConfigLocked(path)
	if err != nil {
		return false, err
	}
	filtered := make([]PairedClient, 0, len(cfg.PairedClients))
	found := false
	for _, client := range cfg.PairedClients {
		if client.AuthTokenHash == authTokenHash {
			found = true
			continue
		}
		filtered = append(filtered, client)
	}
	if !found {
		return false, nil
	}
	cfg.PairedClients = filtered
	if err := saveConfigLocked(path, cfg); err != nil {
		return false, err
	}
	return true, nil
}

func loadConfigLocked(path string) (*AgentConfig, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return &AgentConfig{ServerPort: 8080, PairedClients: []PairedClient{}}, nil
		}
		return nil, err
	}
	var cfg AgentConfig
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, err
	}
	if cfg.ServerPort == 0 {
		cfg.ServerPort = 8080
	}
	if cfg.PairedClients == nil {
		cfg.PairedClients = []PairedClient{}
	}
	return &cfg, nil
}

func saveConfigLocked(path string, cfg *AgentConfig) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}
	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(dir, ".agent.json-*")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	defer os.Remove(tmpPath)
	if err := tmp.Chmod(0600); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmpPath, path)
}
