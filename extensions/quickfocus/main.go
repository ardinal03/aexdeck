package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"strings"
	"sync"
	"time"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/extsdk"
	"aexdeck/internal/service"
	"aexdeck/internal/transport"
)

const (
	appResolveCacheTTL = 30 * time.Second
	monitorCacheTTL    = 5 * time.Second
)

type cachedResolvedApp struct {
	val       service.ResolvedWindowApp
	fetchedAt time.Time
}

type resolveWindowAppReq struct {
	AppID           string `json:"app_id"`
	WMClass         string `json:"wm_class"`
	WMClassInstance string `json:"wm_class_instance"`
}

type windowFocusParams struct {
	WindowID string `json:"window_id"`
}

type quickFocusHandler struct {
	host        *extsdk.HostClient
	winBackend  service.WindowBackend
	dispBackend *service.DBusDisplayBackend
	ctrl        *service.WindowsController

	cacheMu  sync.Mutex
	appCache map[string]cachedResolvedApp

	monMu        sync.Mutex
	activeMons   []service.MonitorDescriptor
	monFetchedAt time.Time
}

func (h *quickFocusHandler) Start(ctx context.Context, host *extsdk.HostClient, info extsdk.RuntimeInfo) error {
	h.host = host
	h.appCache = make(map[string]cachedResolvedApp)
	h.winBackend = service.NewDBusWindowBackend()
	h.dispBackend = service.NewDBusDisplayBackend()

	h.ctrl = service.NewWindowsController(h.winBackend, nil, nil, info.Development, func(state transport.WindowsStatePayload) {
		_ = host.PushState(transport.TypeWindowsState, "", state)
	})
	h.ctrl.SetAppResolver(h.resolveWindowApp)
	h.ctrl.SetMonitorSnapshotFunc(h.snapshotActiveMonitors)
	h.ctrl.StartWatcher(ctx)
	return nil
}

func (h *quickFocusHandler) snapshotActiveMonitors(callCtx context.Context) []service.MonitorDescriptor {
	now := time.Now()
	h.monMu.Lock()
	if h.activeMons != nil && now.Sub(h.monFetchedAt) < monitorCacheTTL {
		cached := append([]service.MonitorDescriptor(nil), h.activeMons...)
		h.monMu.Unlock()
		return cached
	}
	h.monMu.Unlock()

	mons, err := h.dispBackend.GetMonitors(callCtx)
	if err != nil {
		return nil
	}
	active := make([]service.MonitorDescriptor, 0, len(mons))
	for _, mon := range mons {
		if mon.Active {
			active = append(active, mon)
		}
	}
	h.monMu.Lock()
	h.activeMons = active
	h.monFetchedAt = now
	h.monMu.Unlock()
	return append([]service.MonitorDescriptor(nil), active...)
}

func (h *quickFocusHandler) resolveWindowApp(ctx context.Context, appID, wmClass, wmClassInstance string) service.ResolvedWindowApp {
	key := appID + "\x00" + wmClass + "\x00" + wmClassInstance
	now := time.Now()

	h.cacheMu.Lock()
	if entry, ok := h.appCache[key]; ok && now.Sub(entry.fetchedAt) < appResolveCacheTTL {
		h.cacheMu.Unlock()
		return entry.val
	}
	h.cacheMu.Unlock()

	raw, err := h.host.CallHost(ctx, "apps.resolve_window_app", resolveWindowAppReq{
		AppID:           appID,
		WMClass:         wmClass,
		WMClassInstance: wmClassInstance,
	})
	if err != nil {
		return service.ResolvedWindowApp{}
	}
	var resolved service.ResolvedWindowApp
	if json.Unmarshal(raw, &resolved) != nil {
		return service.ResolvedWindowApp{}
	}

	h.cacheMu.Lock()
	if len(h.appCache) >= 256 {
		h.appCache = make(map[string]cachedResolvedApp)
	}
	h.appCache[key] = cachedResolvedApp{val: resolved, fetchedAt: now}
	h.cacheMu.Unlock()
	return resolved
}

func (h *quickFocusHandler) HandleAction(ctx context.Context, action, _ string, params json.RawMessage) (string, error) {
	if h.ctrl == nil {
		return "", fmt.Errorf("windows controller unavailable")
	}
	switch strings.TrimSpace(action) {
	case "windows_get":
		state := h.ctrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "window_focus":
		var req windowFocusParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid window_focus params: %w", err)
		}
		if strings.TrimSpace(req.WindowID) == "" {
			return "", fmt.Errorf("invalid window_focus params: window_id is required")
		}
		state, err := h.ctrl.FocusWindow(ctx, req.WindowID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	default:
		return "", fmt.Errorf("unsupported quickfocus action %q", action)
	}
}

func (h *quickFocusHandler) SyncState(ctx context.Context, deviceID string) {
	if h.ctrl == nil || h.host == nil {
		return
	}
	state := h.ctrl.GetState(ctx)
	if ctx.Err() != nil {
		return
	}
	_ = h.host.PushState(transport.TypeWindowsState, deviceID, state)
}

func (h *quickFocusHandler) Close() {
	if h.winBackend != nil {
		_ = h.winBackend.Close()
	}
	if h.dispBackend != nil {
		_ = h.dispBackend.Close()
	}
}

func main() {
	if err := extsdk.Serve("quickfocus", buildinfo.Version, &quickFocusHandler{}); err != nil {
		log.Printf("aexdeck-ext-quickfocus error: %v", err)
		os.Exit(1)
	}
}
