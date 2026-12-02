package handlers

import (
	"errors"
	"net/http"

	"ubuntu-control-panel/backend/internal/media"
)

type MediaHandler struct {
	controller *media.MediaController
}

func NewMediaHandler(controller *media.MediaController) *MediaHandler {
	return &MediaHandler{controller: controller}
}

func (h *MediaHandler) GetStatusHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	status, err := h.controller.GetStatus()
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "MEDIA_SERVICE_ERROR", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}

func (h *MediaHandler) ActionHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	action := r.PathValue("action")
	if action == "" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Action parameter is required")
		return
	}

	status, err := h.controller.ControlMedia(action)
	if err != nil {
		if errors.Is(err, media.ErrMediaService) {
			WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Invalid media action")
			return
		}
		WriteError(w, http.StatusInternalServerError, "MEDIA_SERVICE_ERROR", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}
