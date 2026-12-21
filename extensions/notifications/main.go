package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"os"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/extsdk"
	"aexdeck/internal/service"
	"aexdeck/internal/transport"
)

type notificationsHandler struct {
	ctrl *service.NotificationController
}

func (h *notificationsHandler) Start(ctx context.Context, host *extsdk.HostClient, _ extsdk.RuntimeInfo) error {
	h.ctrl = service.NewNotificationController(
		service.NewDBusNotificationMonitor(),
		service.NewGSettingsDNDChecker(),
		func(ev transport.NotificationEventPayload) {
			_ = host.PushState(transport.TypeNotificationEvent, "", ev)
		},
	)
	h.ctrl.StartWatcher(ctx)
	return nil
}

func (h *notificationsHandler) HandleAction(_ context.Context, action, _ string, _ json.RawMessage) (string, error) {
	return "", fmt.Errorf("notifications extension does not accept action %q", action)
}

func (h *notificationsHandler) SyncState(_ context.Context, _ string) {}

func (h *notificationsHandler) Close() {}

func main() {
	if err := extsdk.Serve("notifications", buildinfo.Version, &notificationsHandler{}); err != nil {
		log.Printf("aexdeck-ext-notifications error: %v", err)
		os.Exit(1)
	}
}
