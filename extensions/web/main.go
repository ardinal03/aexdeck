package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"strings"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/extsdk"
	"aexdeck/internal/service"
)

type webOpenURLParams struct {
	URL        string `json:"url"`
	ProfileDir string `json:"profile_dir"`
	OpenMode   string `json:"open_mode"`
}

type webHandler struct {
	ctrl *service.WebController
}

func (h *webHandler) Start(_ context.Context, _ *extsdk.HostClient, _ extsdk.RuntimeInfo) error {
	h.ctrl = service.NewWebController(service.NewChromeWebBackend())
	return nil
}

func (h *webHandler) HandleAction(ctx context.Context, action, _ string, params json.RawMessage) (string, error) {
	if h.ctrl == nil {
		return "", fmt.Errorf("web controller unavailable")
	}
	switch strings.TrimSpace(action) {
	case "web_profiles_get":
		res, err := h.ctrl.GetProfiles(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(res)
		return string(data), err

	case "web_open_url":
		var req webOpenURLParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid web_open_url params: %w", err)
		}
		res, err := h.ctrl.OpenURL(ctx, req.URL, req.ProfileDir, req.OpenMode)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(res)
		return string(data), err

	default:
		return "", fmt.Errorf("unsupported web action %q", action)
	}
}

func (h *webHandler) SyncState(_ context.Context, _ string) {}

func (h *webHandler) Close() {}

func main() {
	if err := extsdk.Serve("web", buildinfo.Version, &webHandler{}); err != nil {
		log.Printf("aexdeck-ext-web error: %v", err)
		os.Exit(1)
	}
}
