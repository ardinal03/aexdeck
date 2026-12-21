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

type batteryHandler struct {
	host    *extsdk.HostClient
	backend *service.DBusBatteryBackend
	ctrl    *service.BatteryController
}

func (h *batteryHandler) Start(ctx context.Context, host *extsdk.HostClient, _ extsdk.RuntimeInfo) error {
	h.host = host
	h.backend = service.NewDBusBatteryBackend()
	h.ctrl = service.NewBatteryController(h.backend, func(state transport.BatteryStatePayload) {
		_ = host.PushState(transport.TypeBatteryState, "", state)
	})
	h.ctrl.SetGalaxyBudsProvider(service.NewGalaxyBudsBatteryMonitor())
	h.ctrl.StartWatcher(ctx)
	return nil
}

func (h *batteryHandler) HandleAction(ctx context.Context, action, _ string, _ json.RawMessage) (string, error) {
	if h.ctrl == nil {
		return "", fmt.Errorf("battery controller unavailable")
	}
	switch strings.TrimSpace(action) {
	case "battery_get":
		data, err := json.Marshal(h.ctrl.GetState(ctx))
		return string(data), err

	case "battery_refresh":
		data, err := json.Marshal(h.ctrl.Refresh(ctx))
		return string(data), err

	default:
		return "", fmt.Errorf("unsupported battery action %q", action)
	}
}

func (h *batteryHandler) SyncState(ctx context.Context, deviceID string) {
	if h.ctrl == nil || h.host == nil {
		return
	}
	state := h.ctrl.GetState(ctx)
	if ctx.Err() != nil {
		return
	}
	_ = h.host.PushState(transport.TypeBatteryState, deviceID, state)
}

func (h *batteryHandler) Close() {
	if h.backend != nil {
		_ = h.backend.Close()
	}
}

func main() {
	if err := extsdk.Serve("battery", buildinfo.Version, &batteryHandler{}); err != nil {
		log.Printf("aexdeck-ext-battery error: %v", err)
		os.Exit(1)
	}
}
