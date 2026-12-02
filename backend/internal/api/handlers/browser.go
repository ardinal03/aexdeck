package handlers

import (
	"encoding/json"
	"errors"
	"net/http"
	"strconv"

	"ubuntu-control-panel/backend/internal/browser"
)

type BrowserHandler struct {
	client *browser.ChromeClient
}

func NewBrowserHandler(client *browser.ChromeClient) *BrowserHandler {
	return &BrowserHandler{client: client}
}

func (h *BrowserHandler) handleError(w http.ResponseWriter, err error) {
	if errors.Is(err, browser.ErrCDPUnavailable) {
		WriteError(w, http.StatusServiceUnavailable, "CHROME_CDP_UNAVAILABLE", "Chrome CDP (port 9222) is unavailable.")
		return
	}
	if errors.Is(err, browser.ErrTabNotFound) {
		WriteError(w, http.StatusNotFound, "TAB_NOT_FOUND", "Target Chrome tab was not found.")
		return
	}
	if errors.Is(err, browser.ErrInvalidIndex) {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Invalid Chrome tab index.")
		return
	}
	WriteError(w, http.StatusInternalServerError, "COMMAND_FAILED", err.Error())
}

func (h *BrowserHandler) GetTabsHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	status, err := h.client.GetTabs()
	if err != nil {
		h.handleError(w, err)
		return
	}

	WriteSuccess(w, http.StatusOK, status)
}

func (h *BrowserHandler) ActivateTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	tabID := r.PathValue("id")
	if tabID == "" {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Tab ID is required")
		return
	}

	if err := h.client.ActivateTab(tabID); err != nil {
		h.handleError(w, err)
		return
	}

	WriteSuccess(w, http.StatusOK, map[string]string{
		"active_tab_id": tabID,
		"message":       "Tab activated successfully",
	})
}

func (h *BrowserHandler) ActivateTabIndexHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	idxStr := r.PathValue("index")
	idx, err := strconv.Atoi(idxStr)
	if err != nil || idx < 1 {
		WriteError(w, http.StatusBadRequest, "INVALID_PARAMETER", "Invalid tab index format")
		return
	}

	if err := h.client.ActivateTabIndex(idx); err != nil {
		h.handleError(w, err)
		return
	}

	status, _ := h.client.GetTabs()
	activeID := ""
	if status != nil {
		activeID = status.ActiveTabID
	}

	WriteSuccess(w, http.StatusOK, map[string]any{
		"active_tab_id": activeID,
		"index":         idx,
		"message":       "Tab index activated successfully",
	})
}

func (h *BrowserHandler) NextTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	if err := h.client.NextTab(); err != nil {
		h.handleError(w, err)
		return
	}

	status, _ := h.client.GetTabs()
	WriteSuccess(w, http.StatusOK, status)
}

func (h *BrowserHandler) PreviousTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	if err := h.client.PreviousTab(); err != nil {
		h.handleError(w, err)
		return
	}

	status, _ := h.client.GetTabs()
	WriteSuccess(w, http.StatusOK, status)
}

func (h *BrowserHandler) NewTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	var req browser.NewTabRequest
	if r.ContentLength > 0 {
		_ = json.NewDecoder(r.Body).Decode(&req)
	}

	newTab, err := h.client.NewTab(req.URL)
	if err != nil {
		h.handleError(w, err)
		return
	}

	WriteSuccess(w, http.StatusCreated, newTab)
}

func (h *BrowserHandler) CloseActiveTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	if err := h.client.CloseActiveTab(); err != nil {
		h.handleError(w, err)
		return
	}

	WriteSuccess(w, http.StatusOK, map[string]string{
		"message": "Active tab closed successfully",
	})
}

func (h *BrowserHandler) ReloadActiveTabHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		WriteError(w, http.StatusMethodNotAllowed, "INVALID_PARAMETER", "Method not allowed")
		return
	}

	if err := h.client.ReloadActiveTab(); err != nil {
		h.handleError(w, err)
		return
	}

	WriteSuccess(w, http.StatusOK, map[string]string{
		"message": "Active tab reloaded successfully",
	})
}
