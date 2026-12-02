package handlers

import (
	"net/http"

	"ubuntu-control-panel/backend/internal/metrics"
)

type SystemHandler struct {
	collector metrics.MetricsCollector
}

func NewSystemHandler(collector metrics.MetricsCollector) *SystemHandler {
	return &SystemHandler{
		collector: collector,
	}
}

func (h *SystemHandler) SnapshotHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Method tidak diizinkan.")
		return
	}

	snapshot, err := h.collector.CollectSnapshot(r.Context())
	if err != nil {
		WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", "Gagal mengambil metrik sistem.")
		return
	}

	WriteSuccess(w, http.StatusOK, snapshot)
}
