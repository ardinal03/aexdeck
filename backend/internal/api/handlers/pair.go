package handlers

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"

	"ubuntu-control-panel/backend/internal/auth"
	"ubuntu-control-panel/backend/internal/config"
)

type PairRequest struct {
	PIN        string `json:"pin"`
	ClientName string `json:"client_name"`
}

type PairResponse struct {
	AuthToken      string `json:"auth_token"`
	ClientID       string `json:"client_id"`
	PairedAt       int64  `json:"paired_at"`
	TLSFingerprint string `json:"tls_fingerprint"`
}

type UnpairResponse struct {
	Message string `json:"message"`
}

func PairHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}

	var req PairRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Format request JSON tidak valid.")
		return
	}

	token := auth.GenerateToken()
	tokenHash := auth.HashToken(token)

	clientID := fmt.Sprintf("client-%d", time.Now().UnixNano()%1000000)
	clientName := req.ClientName
	if clientName == "" {
		clientName = "Android Client"
	}
	now := time.Now().Unix()

	pairedClient, err := config.ConsumePairingPIN(req.PIN, clientID, clientName, tokenHash, now)
	if err != nil {
		switch err {
		case config.ErrPairingPINExpired:
			WriteError(w, http.StatusUnauthorized, "INVALID_PIN", "PIN pairing telah kedaluwarsa.")
		case config.ErrInvalidPairingPIN:
			WriteError(w, http.StatusUnauthorized, "INVALID_PIN", "PIN pairing yang dimasukkan tidak valid.")
		default:
			WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal menyimpan data pairing.")
		}
		return
	}

	resp := PairResponse{
		AuthToken:      token,
		ClientID:       pairedClient.ClientID,
		PairedAt:       pairedClient.PairedAt,
		TLSFingerprint: cfgFingerprint(),
	}

	WriteSuccess(w, http.StatusOK, resp)
}

func UnpairHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}

	authHeader := r.Header.Get("Authorization")
	var token string
	if strings.HasPrefix(authHeader, "Bearer ") {
		token = strings.TrimPrefix(authHeader, "Bearer ")
	}

	if token == "" {
		WriteError(w, http.StatusUnauthorized, "UNAUTHORIZED", "Token Bearer tidak ditemukan.")
		return
	}

	hash := auth.HashToken(token)

	cfg, err := config.LoadConfig()
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal memuat konfigurasi server.")
		return
	}

	filteredClients := make([]config.PairedClient, 0)
	found := false
	for _, c := range cfg.PairedClients {
		if c.AuthTokenHash == hash {
			found = true
			continue
		}
		filteredClients = append(filteredClients, c)
	}

	if !found {
		WriteError(w, http.StatusUnauthorized, "UNAUTHORIZED", "Token tidak terdaftar.")
		return
	}

	cfg.PairedClients = filteredClients
	_ = config.SaveConfig(cfg)

	WriteSuccess(w, http.StatusOK, UnpairResponse{Message: "Client successfully unpaired"})
}

func cfgFingerprint() string {
	cfg, err := config.LoadConfig()
	if err != nil {
		return ""
	}
	return cfg.TLSFingerprint
}
