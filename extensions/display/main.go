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
	"aexdeck/internal/transport"
)

type displaySetBrightnessParams struct {
	DisplayID  string `json:"display_id"`
	Target     string `json:"target"`
	Brightness *int   `json:"brightness"`
}

type displaySetNightLightParams struct {
	Enabled     *bool `json:"enabled,omitempty"`
	Temperature *int  `json:"temperature,omitempty"`
}

type displayHandler struct {
	host    *extsdk.HostClient
	backend *service.DBusDisplayBackend
	ctrl    *service.DisplayController
}

func (h *displayHandler) pushVars(deviceID string, state transport.DisplayStatePayload) {
	if h.host == nil {
		return
	}
	label := "Off"
	if state.NightLight.Enabled {
		label = fmt.Sprintf("On · %dK", state.NightLight.Temperature)
	}
	_ = h.host.SetVariables(deviceID, map[string]any{
		"night_light_enabled": state.NightLight.Enabled,
		"night_light_label":   label,
	})
}

func (h *displayHandler) Start(ctx context.Context, host *extsdk.HostClient, info extsdk.RuntimeInfo) error {
	h.host = host
	h.backend = service.NewDBusDisplayBackend()
	extBackend := service.NewHybridExternalDisplayBackend(service.NewDDCUtilBackend(), h.backend)
	h.ctrl = service.NewDisplayController(h.backend, extBackend, info.DataDir, func(state transport.DisplayStatePayload) {
		_ = host.PushState(transport.TypeDisplayState, "", state)
		h.pushVars("", state)
	})
	h.ctrl.StartWatcher(ctx)
	return nil
}

func (h *displayHandler) HandleAction(ctx context.Context, action, _ string, params json.RawMessage) (string, error) {
	if h.ctrl == nil {
		return "", fmt.Errorf("display controller unavailable")
	}
	switch strings.TrimSpace(action) {
	case "display_get":
		data, err := json.Marshal(h.ctrl.GetState(ctx))
		return string(data), err

	case "display_refresh":
		data, err := json.Marshal(h.ctrl.Refresh(ctx))
		return string(data), err

	case "display_set_brightness":
		var req displaySetBrightnessParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid display_set_brightness params: %w", err)
		}
		if req.Brightness == nil {
			return "", fmt.Errorf("invalid display_set_brightness params: brightness is required")
		}
		state, err := h.ctrl.SetBrightness(ctx, req.DisplayID, req.Target, *req.Brightness)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		return string(data), err

	case "display_set_night_light":
		var req displaySetNightLightParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid display_set_night_light params: %w", err)
		}
		state, err := h.ctrl.SetNightLight(ctx, req.Enabled, req.Temperature)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		return string(data), err

	case "display_toggle_night_light":
		cur := h.ctrl.GetState(ctx)
		next := !cur.NightLight.Enabled
		state, err := h.ctrl.SetNightLight(ctx, &next, nil)
		if err != nil {
			return "", err
		}
		h.pushVars("", state)
		data, err := json.Marshal(state)
		return string(data), err

	default:
		return "", fmt.Errorf("unsupported display action %q", action)
	}
}

func (h *displayHandler) SyncState(ctx context.Context, deviceID string) {
	if h.ctrl == nil || h.host == nil {
		return
	}
	state := h.ctrl.GetState(ctx)
	if ctx.Err() != nil {
		return
	}
	_ = h.host.PushState(transport.TypeDisplayState, deviceID, state)
	h.pushVars(deviceID, state)
}

func (h *displayHandler) Close() {
	if h.backend != nil {
		_ = h.backend.Close()
	}
}

func main() {
	if err := extsdk.Serve("display", buildinfo.Version, &displayHandler{}); err != nil {
		log.Printf("aexdeck-ext-display error: %v", err)
		os.Exit(1)
	}
}
