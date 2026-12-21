package service

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
	"unicode/utf8"

	"github.com/godbus/dbus/v5"
	"aexdeck/internal/transport"
)

type fakeDNDChecker struct {
	dnd bool
}

func (f *fakeDNDChecker) IsDoNotDisturb(context.Context) bool {
	return f.dnd
}

func TestNotificationControllerFiltersAndSanitizes(t *testing.T) {
	var emitted []transport.NotificationEventPayload
	dnd := &fakeDNDChecker{dnd: false}
	now := time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)

	ctrl := NewNotificationController(nil, dnd, func(ev transport.NotificationEventPayload) {
		emitted = append(emitted, ev)
	})
	ctrl.nowFn = func() time.Time { return now }

	// 1. Markup stripping, entity unescaping, and replaces_id pass-through.
	ev, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName:    "Slack",
		ReplacesID: 42,
		Summary:    "<b>New message</b> from &quot;Alice&quot;",
		Body:       "Hello <a href=\"https://example.com\">world</a><br/>Line &amp; 2",
		Urgency:    "critical",
	})
	if !ok {
		t.Fatalf("expected normal notification to be emitted")
	}
	if ev.AppName != "Slack" || ev.ReplacesID != 42 || ev.Urgency != "critical" {
		t.Fatalf("unexpected notification metadata: %+v", ev)
	}
	if ev.Summary != `New message from "Alice"` {
		t.Fatalf("unexpected sanitized summary: %q", ev.Summary)
	}
	if ev.Body != "Hello world Line & 2" {
		t.Fatalf("unexpected sanitized body: %q", ev.Body)
	}

	// 2. Self-loop filter.
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName: "AEXDeck",
		Summary: "Connected",
	}); ok {
		t.Fatalf("expected self-loop notification to be filtered")
	}
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName:      "Daemon",
		DesktopEntry: "aexdeck",
		Summary:      "Connected",
	}); ok {
		t.Fatalf("expected self-loop desktop-entry notification to be filtered")
	}

	// 3. GNOME noise ("is ready" / "ready to launch") & OSD filter.
	noiseCases := []RawDesktopNotification{
		{AppName: "GNOME Shell", Summary: `"Visual Studio Code" is ready`},
		{AppName: "Firefox", Summary: "Firefox is ready"},
		{AppName: "System", Summary: "App", Body: "Application is ready to launch"},
		{AppName: "Volume", Summary: "Volume 80%", IsSyncOSD: true},
		{AppName: "Empty", Summary: "   ", Body: "<b></b>"},
	}
	for _, tc := range noiseCases {
		if _, ok := ctrl.HandleRaw(context.Background(), tc); ok {
			t.Fatalf("expected noise notification %+v to be dropped", tc)
		}
	}

	// 4. GNOME Do Not Disturb filter.
	dnd.dnd = true
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName: "Discord",
		Summary: "Ping",
	}); ok {
		t.Fatalf("expected notification to be dropped while DND is active")
	}
	dnd.dnd = false

	// 5. Length caps.
	longSummary := strings.Repeat("a", 300)
	longBody := strings.Repeat("b", 600)
	evLong, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName: strings.Repeat("x", 100),
		Summary: longSummary,
		Body:    longBody,
	})
	if !ok {
		t.Fatalf("expected long notification to be truncated and emitted")
	}
	if len([]rune(evLong.AppName)) != notifMaxAppNameRunes {
		t.Fatalf("expected app_name truncated to %d runes, got %d", notifMaxAppNameRunes, len([]rune(evLong.AppName)))
	}
	if len([]rune(evLong.Summary)) != notifMaxSummaryRunes {
		t.Fatalf("expected summary truncated to %d runes, got %d", notifMaxSummaryRunes, len([]rune(evLong.Summary)))
	}
	if len([]rune(evLong.Body)) != notifMaxBodyRunes {
		t.Fatalf("expected body truncated to %d runes, got %d", notifMaxBodyRunes, len([]rune(evLong.Body)))
	}

	if len(emitted) != 2 {
		t.Fatalf("expected 2 total emitted notifications, got %d", len(emitted))
	}
}

func TestNotificationControllerRateLimit(t *testing.T) {
	now := time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)
	ctrl := NewNotificationController(nil, nil, nil)
	ctrl.nowFn = func() time.Time { return now }

	// Per-app burst cap: 4 distinct messages within 2s allowed, 5th dropped.
	for i := 0; i < notifPerAppMaxBurst; i++ {
		if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
			AppName: "Discord",
			Summary: fmt.Sprintf("Msg %d", i),
		}); !ok {
			t.Fatalf("expected message %d to pass per-app rate limit", i)
		}
	}
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName: "Discord",
		Summary: "Spam",
	}); ok {
		t.Fatalf("expected 5th message within 2s from same app to be rate-limited")
	}

	// Replacement update (replaces_id > 0) still allowed under global cap.
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName:    "Discord",
		ReplacesID: 7,
		Summary:    "Updated progress",
	}); !ok {
		t.Fatalf("expected replaces_id update to bypass per-app burst cap")
	}

	// After advancing past window, messages pass again.
	now = now.Add(6 * time.Second)
	if _, ok := ctrl.HandleRaw(context.Background(), RawDesktopNotification{
		AppName: "Discord",
		Summary: "After cooldown",
	}); !ok {
		t.Fatalf("expected message after rate-limit window to pass")
	}
}

func TestParseNotifyDBusMessage(t *testing.T) {
	msg := &dbus.Message{
		Type: dbus.TypeMethodCall,
		Headers: map[dbus.HeaderField]dbus.Variant{
			dbus.FieldInterface: dbus.MakeVariant(fdoNotificationsIface),
			dbus.FieldMember:    dbus.MakeVariant("Notify"),
		},
		Body: []interface{}{
			"Telegram",
			uint32(19),
			"telegram",
			"New DM",
			"Hey there",
			[]string{},
			map[string]dbus.Variant{
				"desktop-entry": dbus.MakeVariant("org.telegram.desktop"),
				"urgency":       dbus.MakeVariant(byte(2)),
			},
			int32(5000),
		},
	}

	raw, ok := parseNotifyDBusMessage(msg)
	if !ok {
		t.Fatalf("expected Notify message to parse")
	}
	if raw.AppName != "Telegram" || raw.ReplacesID != 19 || raw.Summary != "New DM" || raw.Body != "Hey there" {
		t.Fatalf("unexpected parsed fields: %+v", raw)
	}
	if raw.DesktopEntry != "org.telegram.desktop" || raw.Urgency != "critical" || raw.IsSyncOSD {
		t.Fatalf("unexpected parsed hints: %+v", raw)
	}
}

func TestNotificationControllerDeduplicatesGnomeDoubleForward(t *testing.T) {
	now := time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)
	ctrl := NewNotificationController(nil, nil, nil)
	ctrl.nowFn = func() time.Time { return now }

	raw := RawDesktopNotification{
		AppName: "TestApp",
		Summary: "Hello",
		Body:    "Same payload forwarded 2ms later by GNOME gjs->gnome-shell",
	}
	if _, ok := ctrl.HandleRaw(context.Background(), raw); !ok {
		t.Fatalf("expected first notification to emit")
	}
	now = now.Add(2 * time.Millisecond)
	if _, ok := ctrl.HandleRaw(context.Background(), raw); ok {
		t.Fatalf("expected duplicate within 1.5s to be suppressed")
	}
	now = now.Add(2 * time.Second)
	if _, ok := ctrl.HandleRaw(context.Background(), raw); !ok {
		t.Fatalf("expected identical notification after dedupe window to emit")
	}
}

func TestParseGtkAddNotificationMessage(t *testing.T) {
	msg := &dbus.Message{
		Type: dbus.TypeMethodCall,
		Headers: map[dbus.HeaderField]dbus.Variant{
			dbus.FieldInterface: dbus.MakeVariant(gtkNotificationsIface),
			dbus.FieldMember:    dbus.MakeVariant("AddNotification"),
		},
		Body: []interface{}{
			"org.gnome.Nautilus",
			"copy-job-1",
			map[string]dbus.Variant{
				"title":    dbus.MakeVariant("Copy complete"),
				"body":     dbus.MakeVariant("12 files copied"),
				"priority": dbus.MakeVariant("urgent"),
			},
		},
	}

	raw, ok := parseNotifyDBusMessage(msg)
	if !ok {
		t.Fatalf("expected GTK AddNotification message to parse")
	}
	if raw.AppName != "Nautilus" || raw.Summary != "Copy complete" || raw.Body != "12 files copied" {
		t.Fatalf("unexpected GTK notification fields: %+v", raw)
	}
	if raw.Urgency != "critical" || raw.ReplacesID == 0 || raw.DesktopEntry != "org.gnome.Nautilus" {
		t.Fatalf("unexpected GTK notification metadata: %+v", raw)
	}
}

func TestLiveHostResourcesAndNotificationMonitor(t *testing.T) {
	if os.Getenv("AEXDECK_LIVE_TEST") != "1" {
		t.Skip("set AEXDECK_LIVE_TEST=1 to run live host probe")
	}

	// 1. Live System Resources probe (2 reads spaced 1.1s apart)
	resBackend := NewProcSystemResourcesBackend()
	r1 := resBackend.ReadResources()
	time.Sleep(1100 * time.Millisecond)
	r2 := resBackend.ReadResources()
	t.Logf("Live Resources #1: avail=%v cpu=%v mem=%.1f%% disk=%.1f%% uptime=%ds",
		r1.Available, r1.CPUPercent, r1.MemoryPercent, r1.DiskPercent, r1.UptimeSec)
	t.Logf("Live Resources #2: avail=%v cpu=%v mem=%.1f%% swap=%d/%d disk=%.1f%% rx=%v tx=%v uptime=%ds",
		r2.Available, r2.CPUPercent, r2.MemoryPercent, r2.SwapUsedBytes, r2.SwapTotalBytes, r2.DiskPercent,
		r2.NetRxBytesPerSec, r2.NetTxBytesPerSec, r2.UptimeSec)
	if !r2.Available || r2.CPUPercent == nil || r2.MemoryTotalBytes == 0 || r2.DiskTotalBytes == 0 || r2.UptimeSec == 0 {
		t.Fatalf("live resources missing expected fields: %+v", r2)
	}

	// 2. Live Notification Monitor probe (BecomeMonitor + notify-send + dedupe)
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()

	gotCh := make(chan transport.NotificationEventPayload, 8)
	ctrl := NewNotificationController(NewDBusNotificationMonitor(), NewGSettingsDNDChecker(), func(ev transport.NotificationEventPayload) {
		gotCh <- ev
	})
	ctrl.StartWatcher(ctx)
	time.Sleep(400 * time.Millisecond)

	if err := exec.CommandContext(ctx, "notify-send", "-a", "LiveProbeApp", "LiveProbeTitle", "Live <b>Body</b>").Run(); err != nil {
		t.Fatalf("notify-send failed: %v", err)
	}

	select {
	case ev := <-gotCh:
		t.Logf("Captured live notification: %+v", ev)
		if ev.AppName != "LiveProbeApp" || ev.Summary != "LiveProbeTitle" || ev.Body != "Live Body" {
			t.Fatalf("unexpected live notification: %+v", ev)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for live BecomeMonitor notification capture")
	}

	// Confirm GNOME's 2ms duplicate forward was suppressed.
	select {
	case dup := <-gotCh:
		t.Fatalf("unexpected duplicate notification leaked through: %+v", dup)
	case <-time.After(300 * time.Millisecond):
	}
}

func TestGSettingsDNDCheckerCachesFallbackOnError(t *testing.T) {
	calls := 0
	checker := &GSettingsDNDChecker{
		queryFn: func(_ context.Context) (string, error) {
			calls++
			return "", context.DeadlineExceeded
		},
	}

	if checker.IsDoNotDisturb(context.Background()) {
		t.Fatalf("expected fail-open false when gsettings query fails")
	}
	if checker.IsDoNotDisturb(context.Background()) {
		t.Fatalf("expected cached false on second call within TTL")
	}
	if calls != 1 {
		t.Fatalf("expected error fallback to be cached for TTL (1 query), got %d", calls)
	}
}

func TestFormatDeviceConnectedNotification(t *testing.T) {
	summary, body := formatDeviceConnectedNotification("samsung SM-S938B", "wifi")
	if summary != "Device Connected" || body != "samsung SM-S938B connected via Wi-Fi" {
		t.Fatalf("unexpected wifi notification: %q / %q", summary, body)
	}

	_, lanBody := formatDeviceConnectedNotification("Pixel 9", "lan")
	if lanBody != "Pixel 9 connected via LAN" {
		t.Fatalf("unexpected lan body: %q", lanBody)
	}

	_, unknownBody := formatDeviceConnectedNotification("Tablet", "other")
	if unknownBody != "Tablet connected" {
		t.Fatalf("unexpected unknown transport body: %q", unknownBody)
	}

	_, fallbackBody := formatDeviceConnectedNotification("   \x00  ", "")
	if fallbackBody != "Device connected" {
		t.Fatalf("unexpected fallback body: %q", fallbackBody)
	}

	_, escapedBody := formatDeviceConnectedNotification("Bob & <b>Alice</b>\nTab", "wifi")
	if escapedBody != "Bob &amp; Alice Tab connected via Wi-Fi" {
		t.Fatalf("unexpected escaped body: %q", escapedBody)
	}
}

func TestHostConnectionNotifierReplacesPerDeviceAndSelfLoopSafe(t *testing.T) {
	type call struct {
		replacesID uint32
		summary    string
		body       string
	}
	var calls []call
	notifier := &HostConnectionNotifier{
		replacesByDevice: make(map[string]uint32),
		sendFn: func(_ context.Context, replacesID uint32, summary, body string) (uint32, error) {
			calls = append(calls, call{replacesID: replacesID, summary: summary, body: body})
			if len(calls) == 1 {
				return 42, nil
			}
			return 43, nil
		},
	}

	notifier.NotifyConnected(context.Background(), "dev-1", "samsung SM-S938B", "wifi")
	notifier.NotifyConnected(context.Background(), "dev-1", "samsung SM-S938B", "wifi")
	notifier.NotifyConnected(context.Background(), "dev-2", "HUAWEI DBR-W19", "lan")

	if len(calls) != 3 {
		t.Fatalf("expected 3 calls, got %d", len(calls))
	}
	if calls[0].replacesID != 0 {
		t.Fatalf("expected first dev-1 replacesID=0, got %d", calls[0].replacesID)
	}
	if calls[1].replacesID != 42 {
		t.Fatalf("expected reconnect dev-1 replacesID=42, got %d", calls[1].replacesID)
	}
	if calls[2].replacesID != 0 {
		t.Fatalf("expected first dev-2 replacesID=0, got %d", calls[2].replacesID)
	}
	if !isSelfLoopNotification("AEXDeck", "aexdeck") {
		t.Fatalf("expected AEXDeck/aexdeck notification to be filtered as self-loop")
	}
}

func TestHostConnectionNotifierSerializesConcurrentSends(t *testing.T) {
	var inFlight int32
	var maxInFlight int32
	var mu sync.Mutex
	var replacesIDs []uint32
	firstStarted := make(chan struct{})

	notifier := &HostConnectionNotifier{
		replacesByDevice: make(map[string]uint32),
		sendFn: func(_ context.Context, replacesID uint32, _, _ string) (uint32, error) {
			cur := atomic.AddInt32(&inFlight, 1)
			defer atomic.AddInt32(&inFlight, -1)
			for {
				prev := atomic.LoadInt32(&maxInFlight)
				if cur <= prev || atomic.CompareAndSwapInt32(&maxInFlight, prev, cur) {
					break
				}
			}

			mu.Lock()
			idx := len(replacesIDs)
			replacesIDs = append(replacesIDs, replacesID)
			mu.Unlock()

			if idx == 0 {
				close(firstStarted)
				time.Sleep(40 * time.Millisecond)
				return 42, nil
			}
			return 43, nil
		},
	}

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		notifier.NotifyConnected(context.Background(), "dev-1", "Pixel 9", "wifi")
	}()
	<-firstStarted
	go func() {
		defer wg.Done()
		notifier.NotifyConnected(context.Background(), "dev-1", "Pixel 9", "wifi")
	}()
	wg.Wait()

	if got := atomic.LoadInt32(&maxInFlight); got != 1 {
		t.Fatalf("expected concurrent NotifyConnected sends to be serialized (maxInFlight=1), got %d", got)
	}
	if len(replacesIDs) != 2 || replacesIDs[0] != 0 || replacesIDs[1] != 42 {
		t.Fatalf("expected serialized replacesIDs [0, 42], got %v", replacesIDs)
	}
}

func TestSanitizeNotificationFieldHugeBodyAndUTF8Boundary(t *testing.T) {
	// Construct a >64 KiB body with a 4-byte UTF-8 emoji straddling the 16 KiB raw cap boundary.
	prefix := "<b>" + strings.Repeat("a", notifMaxRawBytes-5) + "🎉" + "</b>" + strings.Repeat("z", 50*1024)
	out := sanitizeNotificationField(prefix, notifMaxBodyRunes)
	if !utf8.ValidString(out) {
		t.Fatalf("expected valid UTF-8 output after raw cap truncation")
	}
	if len([]rune(out)) != notifMaxBodyRunes {
		t.Fatalf("expected output capped to %d runes, got %d", notifMaxBodyRunes, len([]rune(out)))
	}
	if strings.Contains(out, "<b>") {
		t.Fatalf("expected HTML tags to be stripped, got %q", out[:min(len(out), 20)])
	}

	// Verify UTF-8 boundary helper directly on a multi-byte rune straddling maxBytes.
	boundaryInput := strings.Repeat("x", notifMaxRawBytes-1) + "🎉tail"
	truncated := truncateUTF8Bytes(boundaryInput, notifMaxRawBytes)
	if !utf8.ValidString(truncated) {
		t.Fatalf("truncateUTF8Bytes produced invalid UTF-8")
	}
	if len(truncated) != notifMaxRawBytes-1 {
		t.Fatalf("expected cut cleanly before 4-byte emoji at %d, got %d", notifMaxRawBytes-1, len(truncated))
	}

	// Bidi override/isolate runes must be stripped while preserving ZWJ emoji sequences.
	spoofed := "Hello \u202eSpoof\u2066Test \U0001f468\u200d\U0001f4bb"
	cleanedNotif := sanitizeNotificationField(spoofed, 128)
	if strings.ContainsRune(cleanedNotif, '\u202e') || strings.ContainsRune(cleanedNotif, '\u2066') {
		t.Fatalf("sanitizeNotificationField failed to strip Bidi control runes: %q", cleanedNotif)
	}
	if !strings.ContainsRune(cleanedNotif, '\u200d') {
		t.Fatalf("sanitizeNotificationField unexpectedly stripped ZWJ emoji rune: %q", cleanedNotif)
	}
	cleanedWin := sanitizeWindowText(spoofed, 128)
	if strings.ContainsRune(cleanedWin, '\u202e') || strings.ContainsRune(cleanedWin, '\u2066') {
		t.Fatalf("sanitizeWindowText failed to strip Bidi control runes: %q", cleanedWin)
	}
}
