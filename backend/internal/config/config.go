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
}

type AgentConfig struct {
	ServerPort     int            `json:"server_port"`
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
)

// GetConfigDir resolves the directory used for storing configuration and persistent state.
func GetConfigDir() (string, error) {
	if envPath := os.Getenv("UCP_CONFIG_PATH"); envPath != "" {
		return filepath.Dir(envPath), nil
	}
	if envDir := os.Getenv("UCP_CONFIG_DIR"); envDir != "" {
		if err := os.MkdirAll(envDir, 0700); err == nil {
			return envDir, nil
		}
	}

	// 1. Check system config dir /etc/ubuntu-control-panel
	sysEtcDir := "/etc/ubuntu-control-panel"
	if fi, err := os.Stat(sysEtcDir); err == nil && fi.IsDir() {
		if isWritableDir(sysEtcDir) {
			return sysEtcDir, nil
		}
	}

	// 2. Check system state dir /var/lib/ubuntu-control-panel
	sysVarDir := "/var/lib/ubuntu-control-panel"
	if fi, err := os.Stat(sysVarDir); err == nil && fi.IsDir() {
		if isWritableDir(sysVarDir) {
			return sysVarDir, nil
		}
	}

	// 3. Fallback to user home directory ~/.config/ubuntu-control-panel
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	userDir := filepath.Join(home, ".config", "ubuntu-control-panel")
	if err := os.MkdirAll(userDir, 0700); err != nil {
		return "", err
	}
	return userDir, nil
}

func isWritableDir(dir string) bool {
	testFile := filepath.Join(dir, ".perm_test")
	if err := os.WriteFile(testFile, []byte(""), 0600); err == nil {
		_ = os.Remove(testFile)
		return true
	}
	return false
}

// GetConfigPath resolves the absolute file path for agent.json.
func GetConfigPath() (string, error) {
	if envPath := os.Getenv("UCP_CONFIG_PATH"); envPath != "" {
		return envPath, nil
	}

	// Check if file already exists in /etc/ubuntu-control-panel/agent.json
	etcPath := "/etc/ubuntu-control-panel/agent.json"
	if _, err := os.Stat(etcPath); err == nil {
		return etcPath, nil
	}

	// Check if file already exists in /var/lib/ubuntu-control-panel/agent.json
	varPath := "/var/lib/ubuntu-control-panel/agent.json"
	if _, err := os.Stat(varPath); err == nil {
		return varPath, nil
	}

	dir, err := GetConfigDir()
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

	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}

	data, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		return err
	}

	return os.WriteFile(path, data, 0600)
}

// ConsumePairingPIN atomically validates and consumes the active PIN.
// It also clears an expired PIN so it cannot be reused.
func ConsumePairingPIN(pin, clientID, clientName, authTokenHash string, now int64) (*PairedClient, error) {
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

	client := PairedClient{
		ClientID:      clientID,
		ClientName:    clientName,
		AuthTokenHash: authTokenHash,
		PairedAt:      now,
	}
	cfg.PairedClients = append(cfg.PairedClients, client)
	cfg.PairingPIN = ""
	cfg.PinExpiresAt = 0

	if err := saveConfigLocked(path, cfg); err != nil {
		return nil, err
	}
	return &client, nil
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
	return os.WriteFile(path, data, 0600)
}
