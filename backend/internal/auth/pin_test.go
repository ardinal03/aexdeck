package auth

import (
	"testing"

	"ubuntu-control-panel/backend/internal/config"
)

func TestGeneratePIN(t *testing.T) {
	pin := GeneratePIN()
	if len(pin) != 6 {
		t.Errorf("Expected 6 digit PIN, got %s", pin)
	}
}

func TestVerifyToken(t *testing.T) {
	token := GenerateToken()
	hash := HashToken(token)

	cfg := &config.AgentConfig{
		PairedClients: []config.PairedClient{
			{
				ClientID:      "test-01",
				AuthTokenHash: hash,
			},
		},
	}

	if !VerifyToken(token, cfg) {
		t.Errorf("VerifyToken failed for valid token")
	}

	if VerifyToken("invalid-token", cfg) {
		t.Errorf("VerifyToken succeeded for invalid token")
	}
}
