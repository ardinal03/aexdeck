package service

import (
	"context"
	"fmt"
	"hash/fnv"
	"html"
	"log"
	"os/exec"
	"strings"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
)

const (
	fdoNotificationsIface        = "org.freedesktop.Notifications"
	fdoNotificationsObjectPath   = dbus.ObjectPath("/org/freedesktop/Notifications")
	fdoNotificationsNotifyMethod = "org.freedesktop.Notifications.Notify"
	gtkNotificationsIface        = "org.gtk.Notifications"
	dbusMonitoringMethod         = "org.freedesktop.DBus.Monitoring.BecomeMonitor"
	dndCacheTTL                  = 2 * time.Second
	desktopNotifyTimeout         = 2 * time.Second
	desktopNotifyExpireMs int32  = 4000
)

// DBusNotificationMonitor monitors org.freedesktop.Notifications.Notify via a dedicated
// private Session D-Bus connection using BecomeMonitor (never touches the shared session bus).
type DBusNotificationMonitor struct{}

func NewDBusNotificationMonitor() *DBusNotificationMonitor {
	return &DBusNotificationMonitor{}
}

func (m *DBusNotificationMonitor) Monitor(ctx context.Context, onNotify func(RawDesktopNotification)) error {
	conn, err := dbus.SessionBusPrivate()
	if err != nil {
		return fmt.Errorf("connect private session bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	if err := conn.Auth(nil); err != nil {
		return fmt.Errorf("private session bus auth: %w", err)
	}
	if err := conn.Hello(); err != nil {
		return fmt.Errorf("private session bus hello: %w", err)
	}

	matchRules := []string{
		"type='method_call',interface='org.freedesktop.Notifications',member='Notify'",
		"type='method_call',interface='org.gtk.Notifications',member='AddNotification'",
	}
	if err := conn.BusObject().CallWithContext(ctx, dbusMonitoringMethod, 0, matchRules, uint32(0)).Store(); err != nil {
		return fmt.Errorf("dbus BecomeMonitor: %w", err)
	}

	msgCh := make(chan *dbus.Message, 64)
	conn.Eavesdrop(msgCh)
	defer conn.Eavesdrop(nil)
	log.Printf("Desktop notification monitor active (private session bus)")

	// Close the private connection immediately when ctx is canceled so any blocked read unwinds cleanly.
	done := make(chan struct{})
	defer close(done)
	go func() {
		select {
		case <-ctx.Done():
			_ = conn.Close()
		case <-done:
		}
	}()

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case msg, ok := <-msgCh:
			if !ok {
				return fmt.Errorf("notification monitor eavesdrop channel closed")
			}
			if raw, valid := parseNotifyDBusMessage(msg); valid && onNotify != nil {
				onNotify(raw)
			}
		}
	}
}

func parseNotifyDBusMessage(msg *dbus.Message) (RawDesktopNotification, bool) {
	if msg == nil || msg.Type != dbus.TypeMethodCall {
		return RawDesktopNotification{}, false
	}
	iface, _ := msg.Headers[dbus.FieldInterface].Value().(string)
	member, _ := msg.Headers[dbus.FieldMember].Value().(string)
	if iface == gtkNotificationsIface && member == "AddNotification" {
		return parseGtkAddNotificationMessage(msg)
	}
	if iface != fdoNotificationsIface || member != "Notify" {
		return RawDesktopNotification{}, false
	}
	// org.freedesktop.Notifications.Notify signature: susssasa{sv}i
	// 0: app_name (s), 1: replaces_id (u), 2: app_icon (s), 3: summary (s),
	// 4: body (s), 5: actions (as), 6: hints (a{sv}), 7: expire_timeout (i)
	if len(msg.Body) < 5 {
		return RawDesktopNotification{}, false
	}
	appName, _ := msg.Body[0].(string)
	replacesID, _ := msg.Body[1].(uint32)
	summary, _ := msg.Body[3].(string)
	body, _ := msg.Body[4].(string)

	var desktopEntry string
	urgency := "normal"
	isSyncOSD := false

	if len(msg.Body) >= 7 {
		if hints, ok := msg.Body[6].(map[string]dbus.Variant); ok {
			if v, exists := hints["desktop-entry"]; exists {
				desktopEntry = variantString(v)
			}
			if _, exists := hints["x-canonical-private-synchronous"]; exists {
				isSyncOSD = true
			}
			if v, exists := hints["urgency"]; exists {
				urgency = parseUrgencyVariant(v)
			}
		}
	}

	return RawDesktopNotification{
		AppName:      appName,
		ReplacesID:   replacesID,
		Summary:      summary,
		Body:         body,
		DesktopEntry: desktopEntry,
		Urgency:      urgency,
		IsSyncOSD:    isSyncOSD,
	}, true
}

func parseGtkAddNotificationMessage(msg *dbus.Message) (RawDesktopNotification, bool) {
	// org.gtk.Notifications.AddNotification signature: ssa{sv}
	// 0: application_id (s), 1: notification_id (s), 2: notification_dict (a{sv})
	if len(msg.Body) < 3 {
		return RawDesktopNotification{}, false
	}
	appID, _ := msg.Body[0].(string)
	notifID, _ := msg.Body[1].(string)
	props, ok := msg.Body[2].(map[string]dbus.Variant)
	if !ok {
		return RawDesktopNotification{}, false
	}

	var summary, body string
	urgency := "normal"
	if v, exists := props["title"]; exists {
		summary = variantString(v)
	}
	if v, exists := props["body"]; exists {
		body = variantString(v)
	}
	if v, exists := props["priority"]; exists {
		switch strings.ToLower(strings.TrimSpace(variantString(v))) {
		case "urgent", "high":
			urgency = "critical"
		case "low":
			urgency = "low"
		}
	}

	var replacesID uint32
	if trimmedID := strings.TrimSpace(notifID); trimmedID != "" {
		h := fnv.New32a()
		_, _ = h.Write([]byte(strings.ToLower(strings.TrimSpace(appID)) + ":" + trimmedID))
		replacesID = h.Sum32()
		if replacesID == 0 {
			replacesID = 1
		}
	}

	return RawDesktopNotification{
		AppName:      friendlyGtkAppName(appID),
		ReplacesID:   replacesID,
		Summary:      summary,
		Body:         body,
		DesktopEntry: strings.TrimSpace(appID),
		Urgency:      urgency,
	}, true
}

func friendlyGtkAppName(appID string) string {
	clean := strings.TrimSpace(appID)
	clean = strings.TrimSuffix(clean, ".desktop")
	if clean == "" {
		return "Ubuntu"
	}
	if idx := strings.LastIndex(clean, "."); idx >= 0 && idx+1 < len(clean) {
		return clean[idx+1:]
	}
	return clean
}

func parseUrgencyVariant(v dbus.Variant) string {
	switch val := v.Value().(type) {
	case byte:
		switch val {
		case 0:
			return "low"
		case 2:
			return "critical"
		default:
			return "normal"
		}
	case int32:
		switch val {
		case 0:
			return "low"
		case 2:
			return "critical"
		default:
			return "normal"
		}
	case uint32:
		switch val {
		case 0:
			return "low"
		case 2:
			return "critical"
		default:
			return "normal"
		}
	default:
		return "normal"
	}
}

// GSettingsDNDChecker checks GNOME Do Not Disturb (org.gnome.desktop.notifications show-banners)
// with a short TTL cache so burst notifications never spawn repeated subprocesses.
type GSettingsDNDChecker struct {
	mu       sync.Mutex
	cachedAt time.Time
	dnd      bool
	hasCache bool
	queryFn  func(ctx context.Context) (string, error)
}

func NewGSettingsDNDChecker() *GSettingsDNDChecker {
	return &GSettingsDNDChecker{}
}

func (g *GSettingsDNDChecker) IsDoNotDisturb(ctx context.Context) bool {
	g.mu.Lock()
	if g.hasCache && time.Since(g.cachedAt) < dndCacheTTL {
		val := g.dnd
		g.mu.Unlock()
		return val
	}
	query := g.queryFn
	g.mu.Unlock()

	var (
		out string
		err error
	)
	if query != nil {
		out, err = query(ctx)
	} else {
		cmdCtx, cancel := context.WithTimeout(ctx, 800*time.Millisecond)
		defer cancel()
		var raw []byte
		raw, err = exec.CommandContext(
			cmdCtx,
			"gsettings",
			"get",
			"org.gnome.desktop.notifications",
			"show-banners",
		).Output()
		out = string(raw)
	}
	if err != nil {
		// Fail open and cache fallback for dndCacheTTL to avoid subprocess storms on non-GNOME sessions.
		g.mu.Lock()
		g.dnd = false
		g.cachedAt = time.Now()
		g.hasCache = true
		g.mu.Unlock()
		return false
	}

	// GNOME DND is ON when show-banners is "false".
	dndActive := strings.EqualFold(strings.TrimSpace(out), "false")
	g.mu.Lock()
	g.dnd = dndActive
	g.cachedAt = time.Now()
	g.hasCache = true
	g.mu.Unlock()
	return dndActive
}

// HostConnectionNotifier emits non-intrusive Freedesktop desktop toast notifications
// when a trusted client connects, replacing any previous toast for the same deviceID.
type HostConnectionNotifier struct {
	sendMu           sync.Mutex
	mu               sync.Mutex
	replacesByDevice map[string]uint32
	sendFn           func(ctx context.Context, replacesID uint32, summary, body string) (uint32, error)
}

func NewHostConnectionNotifier() *HostConnectionNotifier {
	return &HostConnectionNotifier{
		replacesByDevice: make(map[string]uint32),
		sendFn:           sendFdoDesktopNotification,
	}
}

func (n *HostConnectionNotifier) NotifyConnected(ctx context.Context, deviceID, deviceName, activeTransport string) {
	if n == nil || ctx.Err() != nil {
		return
	}
	summary, body := formatDeviceConnectedNotification(deviceName, activeTransport)

	n.sendMu.Lock()
	defer n.sendMu.Unlock()

	if ctx.Err() != nil {
		return
	}

	n.mu.Lock()
	replacesID := n.replacesByDevice[deviceID]
	sendFn := n.sendFn
	n.mu.Unlock()
	if sendFn == nil {
		return
	}

	notifyCtx, cancel := context.WithTimeout(ctx, desktopNotifyTimeout)
	defer cancel()

	id, err := sendFn(notifyCtx, replacesID, summary, body)
	if err != nil {
		log.Printf("Desktop connected notification skipped: %v", err)
		return
	}
	if id != 0 && deviceID != "" {
		n.mu.Lock()
		n.replacesByDevice[deviceID] = id
		n.mu.Unlock()
	}
}

func formatDeviceConnectedNotification(deviceName, activeTransport string) (string, string) {
	safeName := sanitizeNotificationField(deviceName, notifMaxAppNameRunes)
	if safeName == "" {
		safeName = "Device"
	}
	escapedName := html.EscapeString(safeName)

	var transportLabel string
	switch strings.ToLower(strings.TrimSpace(activeTransport)) {
	case "wifi":
		transportLabel = "Wi-Fi"
	case "lan":
		transportLabel = "LAN"
	}

	if transportLabel != "" {
		return "Device Connected", fmt.Sprintf("%s connected via %s", escapedName, transportLabel)
	}
	return "Device Connected", fmt.Sprintf("%s connected", escapedName)
}

func sendFdoDesktopNotification(ctx context.Context, replacesID uint32, summary, body string) (uint32, error) {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return 0, fmt.Errorf("connect session bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	hints := map[string]dbus.Variant{
		"desktop-entry": dbus.MakeVariant("aexdeck"),
		"category":      dbus.MakeVariant("device.added"),
		"urgency":       dbus.MakeVariant(byte(1)),
		"transient":     dbus.MakeVariant(true),
	}

	obj := conn.Object(fdoNotificationsIface, fdoNotificationsObjectPath)
	var id uint32
	err = obj.CallWithContext(
		ctx,
		fdoNotificationsNotifyMethod,
		0,
		"AEXDeck",
		replacesID,
		"aexdeck",
		summary,
		body,
		[]string{},
		hints,
		desktopNotifyExpireMs,
	).Store(&id)
	if err != nil {
		return 0, err
	}
	return id, nil
}
