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

type powerSetProfileParams struct {
	Profile string `json:"profile"`
}

type fanSetModeParams struct {
	Mode string `json:"mode"`
}

type powerHandler struct {
	host    *extsdk.HostClient
	backend *service.DBusPowerBackend
	ctrl    *service.PowerController
}

func (h *powerHandler) pushVars(deviceID string, state transport.PowerStatePayload) {
	if h.host == nil {
		return
	}
	boost := strings.EqualFold(state.Fan.Mode, "max")
	fanLabel := "Auto"
	if boost {
		fanLabel = "Max Boost"
	}
	if len(state.Fan.Fans) > 0 && state.Fan.Fans[0].RPM > 0 {
		fanLabel = fmt.Sprintf("%s · %d RPM", fanLabel, state.Fan.Fans[0].RPM)
	}
	profileLabel := "Balanced"
	switch state.ActiveProfile {
	case "power-saver":
		profileLabel = "Power Saver"
	case "performance":
		profileLabel = "Performance"
	case "balanced":
		profileLabel = "Balanced"
	default:
		if state.ActiveProfile != "" {
			profileLabel = state.ActiveProfile
		}
	}
	_ = h.host.SetVariables(deviceID, map[string]any{
		"fan_boost_active": boost,
		"fan_label":        fanLabel,
		"profile_label":    profileLabel,
	})
}

func (h *powerHandler) Start(ctx context.Context, host *extsdk.HostClient, _ extsdk.RuntimeInfo) error {
	h.host = host
	h.backend = service.NewDBusPowerBackend()
	h.ctrl = service.NewPowerController(h.backend, service.NewSysfsHwmonBackend(), func(state transport.PowerStatePayload) {
		_ = host.PushState(transport.TypePowerState, "", state)
		h.pushVars("", state)
	})
	h.ctrl.SetResourcesBackend(service.NewProcSystemResourcesBackend())
	h.ctrl.StartWatcher(ctx)
	return nil
}

func (h *powerHandler) HandleAction(ctx context.Context, action, _ string, params json.RawMessage) (string, error) {
	if h.ctrl == nil {
		return "", fmt.Errorf("power controller unavailable")
	}
	switch strings.TrimSpace(action) {
	case "power_get":
		data, err := json.Marshal(h.ctrl.GetState(ctx))
		return string(data), err

	case "power_refresh":
		data, err := json.Marshal(h.ctrl.Refresh(ctx))
		return string(data), err

	case "power_set_profile":
		var req powerSetProfileParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid power_set_profile params: %w", err)
		}
		state, err := h.ctrl.SetProfile(ctx, req.Profile)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		return string(data), err

	case "power_cycle_profile":
		cur := h.ctrl.GetState(ctx)
		order := cur.AvailableProfiles
		if len(order) == 0 {
			order = []string{"power-saver", "balanced", "performance"}
		}
		nextProfile := order[0]
		for i, p := range order {
			if p == cur.ActiveProfile {
				nextProfile = order[(i+1)%len(order)]
				break
			}
		}
		state, err := h.ctrl.SetProfile(ctx, nextProfile)
		if err != nil {
			return "", err
		}
		h.pushVars("", state)
		data, err := json.Marshal(state)
		return string(data), err

	case "fan_set_mode":
		var req fanSetModeParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid fan_set_mode params: %w", err)
		}
		state, err := h.ctrl.SetFanMode(ctx, req.Mode)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		return string(data), err

	case "fan_toggle_boost":
		cur := h.ctrl.GetState(ctx)
		nextMode := "max"
		if strings.EqualFold(cur.Fan.Mode, "max") {
			nextMode = "auto"
		}
		state, err := h.ctrl.SetFanMode(ctx, nextMode)
		if err != nil {
			return "", err
		}
		h.pushVars("", state)
		data, err := json.Marshal(state)
		return string(data), err

	case "power_suspend":
		return h.ctrl.ExecutePowerAction(ctx, service.PowerActionSuspend)

	case "power_restart":
		return h.ctrl.ExecutePowerAction(ctx, service.PowerActionRestart)

	case "power_shutdown":
		return h.ctrl.ExecutePowerAction(ctx, service.PowerActionShutdown)

	default:
		return "", fmt.Errorf("unsupported power action %q", action)
	}
}

func (h *powerHandler) SyncState(ctx context.Context, deviceID string) {
	if h.ctrl == nil || h.host == nil {
		return
	}
	state := h.ctrl.GetState(ctx)
	if ctx.Err() != nil {
		return
	}
	_ = h.host.PushState(transport.TypePowerState, deviceID, state)
	h.pushVars(deviceID, state)
}

func (h *powerHandler) Close() {
	if h.backend != nil {
		_ = h.backend.Close()
	}
}

func main() {
	if err := extsdk.Serve("power", buildinfo.Version, &powerHandler{}); err != nil {
		log.Printf("aexdeck-ext-power error: %v", err)
		os.Exit(1)
	}
}
