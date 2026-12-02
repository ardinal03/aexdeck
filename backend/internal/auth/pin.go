package auth

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"math/big"

	"ubuntu-control-panel/backend/internal/config"
)

// GeneratePIN creates a secure 6-digit numeric PIN string.
func GeneratePIN() (string, error) {
	n, err := rand.Int(rand.Reader, big.NewInt(1000000))
	if err != nil {
		return "", err
	}
	return fmt.Sprintf("%06d", n.Int64()), nil
}

// GenerateNonce generates a random hex string for QR pairing payloads
func GenerateNonce() (string, error) {
	bytes := make([]byte, 16)
	if _, err := rand.Read(bytes); err != nil {
		return "", err
	}
	return hex.EncodeToString(bytes), nil
}

// GenerateToken generates a random Bearer auth token with "ucp_tok_" prefix
func GenerateToken() string {
	bytes := make([]byte, 16)
	_, _ = rand.Read(bytes)
	return fmt.Sprintf("ucp_tok_%s", hex.EncodeToString(bytes))
}

// HashToken returns the SHA-256 hex string of a token
func HashToken(token string) string {
	hash := sha256.Sum256([]byte(token))
	return hex.EncodeToString(hash[:])
}

// VerifyToken checks if the provided Bearer token matches any paired client in config
func VerifyToken(token string, cfg *config.AgentConfig) bool {
	if token == "" || cfg == nil {
		return false
	}
	hash := HashToken(token)
	for _, client := range cfg.PairedClients {
		if client.AuthTokenHash == hash {
			return true
		}
	}
	return false
}
