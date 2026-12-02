package handlers

import (
	"net/http"
	"time"
)

var startTime = time.Now()

type HealthData struct {
	Status        string `json:"status"`
	Version       string `json:"version"`
	UptimeSeconds int64  `json:"uptime_seconds"`
}

func HealthHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}

	data := HealthData{
		Status:        "online",
		Version:       "1.0.0",
		UptimeSeconds: int64(time.Since(startTime).Seconds()),
	}

	WriteSuccess(w, http.StatusOK, data)
}
