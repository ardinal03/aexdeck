package handlers

import (
	"errors"
	"fmt"
	"net/http"

	"ubuntu-control-panel/backend/internal/applications"
)

type ApplicationsHandler struct{}

func NewApplicationsHandler() *ApplicationsHandler {
	return &ApplicationsHandler{}
}

func (h *ApplicationsHandler) LaunchHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	appID := r.PathValue("appID")
	if appID == "" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "App ID is required")
		return
	}

	pid, err := applications.LaunchApp(appID)
	if err != nil {
		if errors.Is(err, applications.ErrAppNotAllowed) {
			WriteError(w, http.StatusForbidden, "APP_NOT_ALLOWED", fmt.Sprintf("Aplikasi '%s' tidak diizinkan untuk dijalankan.", appID))
			return
		}
		WriteError(w, http.StatusInternalServerError, "APP_LAUNCH_FAILED", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, map[string]any{
		"app_id": appID,
		"status": "launched",
		"pid":    pid,
	})
}
