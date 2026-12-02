package handlers

import (
	"net/http"
	"ubuntu-control-panel/backend/internal/macro"
)

type MacroHandler struct {
	manager *macro.MacroManager
}

func NewMacroHandler(manager *macro.MacroManager) *MacroHandler {
	return &MacroHandler{manager: manager}
}

func (h *MacroHandler) ListMacrosHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Only GET method is supported")
		return
	}

	macros := h.manager.ListMacros()
	WriteSuccess(w, http.StatusOK, macros)
}

func (h *MacroHandler) ExecuteMacroHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "METHOD_NOT_ALLOWED", "Only POST method is supported")
		return
	}

	macroID := r.PathValue("macroID")
	if macroID == "" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Macro ID is required")
		return
	}

	pid, err := h.manager.ExecuteMacro(macroID)
	if err != nil {
		if err == macro.ErrMacroNotFound {
			WriteError(w, http.StatusNotFound, "MACRO_NOT_FOUND", "Macro ID not found")
			return
		}
		WriteError(w, http.StatusInternalServerError, "MACRO_EXEC_FAILED", err.Error())
		return
	}

	WriteSuccess(w, http.StatusOK, map[string]any{
		"macro_id": macroID,
		"executed": true,
		"pid":      pid,
	})
}
