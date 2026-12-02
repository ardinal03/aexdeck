package middleware

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"ubuntu-control-panel/backend/internal/auth"
	"ubuntu-control-panel/backend/internal/config"
)

func TestAuthMiddleware(t *testing.T) {
	// Setup test handler
	nextHandler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte("OK"))
	})

	handler := AuthMiddleware(nextHandler)

	// 1. Unauthenticated endpoints bypass auth
	reqHealth := httptest.NewRequest("GET", "/api/v1/health", nil)
	rrHealth := httptest.NewRecorder()
	handler.ServeHTTP(rrHealth, reqHealth)
	if rrHealth.Code != http.StatusOK {
		t.Errorf("Expected health status 200, got %d", rrHealth.Code)
	}

	reqPair := httptest.NewRequest("POST", "/api/v1/pair", nil)
	rrPair := httptest.NewRecorder()
	handler.ServeHTTP(rrPair, reqPair)
	if rrPair.Code != http.StatusOK {
		t.Errorf("Expected pair status 200, got %d", rrPair.Code)
	}

	// 2. Protected endpoint without token returns 401
	reqProtected := httptest.NewRequest("GET", "/api/v1/system/snapshot", nil)
	rrProtected := httptest.NewRecorder()
	handler.ServeHTTP(rrProtected, reqProtected)
	if rrProtected.Code != http.StatusUnauthorized {
		t.Errorf("Expected status 401 without token, got %d", rrProtected.Code)
	}

	// 3. Protected endpoint with valid paired token returns 200
	token := auth.GenerateToken()
	tokenHash := auth.HashToken(token)

	cfg, _ := config.LoadConfig()
	cfg.PairedClients = []config.PairedClient{
		{
			ClientID:      "test-client",
			AuthTokenHash: tokenHash,
			PairedAt:      time.Now().Unix(),
		},
	}
	_ = config.SaveConfig(cfg)

	reqValid := httptest.NewRequest("GET", "/api/v1/system/snapshot", nil)
	reqValid.Header.Set("Authorization", "Bearer "+token)
	rrValid := httptest.NewRecorder()
	handler.ServeHTTP(rrValid, reqValid)
	if rrValid.Code != http.StatusOK {
		t.Errorf("Expected status 200 with valid token, got %d", rrValid.Code)
	}

	// 4. Query-string bearer token is rejected.
	reqQuery := httptest.NewRequest("GET", "/api/v1/events?token="+token, nil)
	rrQuery := httptest.NewRecorder()
	handler.ServeHTTP(rrQuery, reqQuery)
	if rrQuery.Code != http.StatusUnauthorized {
		t.Errorf("Expected status 401 for query-string token, got %d", rrQuery.Code)
	}
}