package auth

import (
	"fmt"
	"testing"

	"ubuntu-control-panel/backend/internal/config"
)

func TestGeneratePIN(t *testing.T) {
	pin, err := GeneratePIN()
	if err != nil {
		t.Fatalf("GeneratePIN failed: %v", err)
	}
	if len(pin) != 6 {
		t.Errorf("Expected 6 digit PIN, got %s", pin)
	}
	if pin != fmt.Sprintf("%06d", mustParseDecimal(t, pin)) {
		t.Errorf("GeneratePIN returned non-numeric or invalid formatting: %s", pin)
	}
}

func mustParseDecimal(t *testing.T, value string) int {
	t.Helper()
	var number int
	if _, err := fmt.Sscanf(value, "%d", &number); err != nil {
		t.Fatalf("PIN is not numeric: %s", value)
	}
	return number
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
