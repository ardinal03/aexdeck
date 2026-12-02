package handlers

import (
	"encoding/json"
	"errors"
	"net/http"

	"ubuntu-control-panel/backend/internal/audio"
)

type AudioHandler struct {
	controller *audio.AudioController
}

func NewAudioHandler(controller *audio.AudioController) *AudioHandler {
	return &AudioHandler{controller: controller}
}

func (h *AudioHandler) GetStatusHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	status, err := h.controller.GetStatus()
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "AUDIO_SERVICE_ERROR", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}

func (h *AudioHandler) SetVolumeHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	var req audio.SetVolumeRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Invalid JSON payload")
		return
	}

	status, err := h.controller.SetVolume(req.VolumePercent)
	if err != nil {
		if errors.Is(err, audio.ErrInvalidVolumeRange) {
			WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Volume percent must be between 0 and 100")
			return
		}
		WriteError(w, http.StatusInternalServerError, "AUDIO_SERVICE_ERROR", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}

func (h *AudioHandler) SetMuteHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	var req audio.SetMuteRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Invalid JSON payload")
		return
	}

	status, err := h.controller.SetMute(req.Mute)
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "AUDIO_SERVICE_ERROR", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}
