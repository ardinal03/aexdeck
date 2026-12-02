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
	PIN           string `json:"pin"`
	ClientName    string `json:"client_name"`
	PairingMethod string `json:"pairing_method,omitempty"`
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

type DeviceNameRequest struct {
	ClientName string `json:"client_name"`
}

type DeviceResponse struct {
	ClientID      string `json:"client_id"`
	ClientName    string `json:"client_name"`
	PairedAt      int64  `json:"paired_at"`
	LastSeenAt    int64  `json:"last_seen_at,omitempty"`
	PairingMethod string `json:"pairing_method,omitempty"`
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

	pairingMethod := strings.ToUpper(strings.TrimSpace(req.PairingMethod))
	if pairingMethod == "" {
		pairingMethod = "PIN"
	}
	if pairingMethod != "PIN" && pairingMethod != "QR" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Metode pairing tidak valid.")
		return
	}

	pin := strings.TrimSpace(req.PIN)
	if !isSixDigitPIN(pin) {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "PIN pairing harus 6 digit angka.")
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

	pairedClient, err := config.ConsumePairingPINForMethod(pin, clientID, clientName, tokenHash, pairingMethod, now)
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

	found, err := config.RevokePairedClientByTokenHash(hash)
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal menyimpan pencabutan pairing.")
		return
	}
	if !found {
		WriteError(w, http.StatusUnauthorized, "UNAUTHORIZED", "Token tidak terdaftar.")
		return
	}

	WriteSuccess(w, http.StatusOK, UnpairResponse{Message: "Client successfully unpaired"})
}

func DevicesHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}
	clients, err := config.ListPairedClients()
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal memuat perangkat.")
		return
	}
	devices := make([]DeviceResponse, 0, len(clients))
	for _, client := range clients {
		devices = append(devices, DeviceResponse{client.ClientID, client.ClientName, client.PairedAt, client.LastSeenAt, client.PairingMethod})
	}
	WriteSuccess(w, http.StatusOK, devices)
}

func RenameDeviceHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPatch {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}
	clientID := r.PathValue("id")
	var req DeviceNameRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil || strings.TrimSpace(req.ClientName) == "" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Nama perangkat tidak valid.")
		return
	}
	client, err := config.RenamePairedClient(clientID, strings.TrimSpace(req.ClientName))
	if err == config.ErrDeviceNotFound {
		WriteError(w, http.StatusNotFound, "DEVICE_NOT_FOUND", "Perangkat tidak ditemukan.")
		return
	}
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal menyimpan nama perangkat.")
		return
	}
	WriteSuccess(w, http.StatusOK, DeviceResponse{client.ClientID, client.ClientName, client.PairedAt, client.LastSeenAt, client.PairingMethod})
}

func RevokeDeviceHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodDelete {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}
	client, err := config.RevokePairedClient(r.PathValue("id"))
	if err == config.ErrDeviceNotFound {
		WriteError(w, http.StatusNotFound, "DEVICE_NOT_FOUND", "Perangkat tidak ditemukan.")
		return
	}
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal mencabut perangkat.")
		return
	}
	WriteSuccess(w, http.StatusOK, DeviceResponse{client.ClientID, client.ClientName, client.PairedAt, client.LastSeenAt, client.PairingMethod})
}

func cfgFingerprint() string {
	cfg, err := config.LoadConfig()
	if err != nil {
		return ""
	}
	return cfg.TLSFingerprint
}

func isSixDigitPIN(pin string) bool {
	if len(pin) != 6 {
		return false
	}
	for _, ch := range pin {
		if ch < '0' || ch > '9' {
			return false
		}
	}
	return true
}
