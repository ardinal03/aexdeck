package service

import (
	"context"
	"fmt"
	"html"
	"log"
	"regexp"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"aexdeck/internal/transport"
)

const (
	notifMaxAppNameRunes = 64
	notifMaxSummaryRunes = 160
	notifMaxBodyRunes    = 400
	notifMaxRawBytes     = 16 * 1024

	notifGlobalWindow    = 5 * time.Second
	notifGlobalMaxBurst  = 10
	notifPerAppWindow    = 2 * time.Second
	notifPerAppMaxBurst  = 4
	notifDedupeWindow    = 1500 * time.Millisecond
	notifWatcherMinRetry = 2 * time.Second
	notifWatcherMaxRetry = 30 * time.Second
)

// RawDesktopNotification represents an incoming org.freedesktop.Notifications.Notify call.
type RawDesktopNotification struct {
	AppName      string
	ReplacesID   uint32
	Summary      string
	Body         string
	DesktopEntry string
	Urgency      string // "low", "normal", "critical"
	IsSyncOSD    bool
}

// NotificationMonitorBackend observes desktop notifications over a private Session D-Bus monitor connection.
type NotificationMonitorBackend interface {
	Monitor(ctx context.Context, onNotify func(RawDesktopNotification)) error
}

// NotificationDNDChecker reports whether GNOME Do Not Disturb is currently enabled.
type NotificationDNDChecker interface {
	IsDoNotDisturb(ctx context.Context) bool
}

// NotificationController filters, sanitizes, rate-limits, and forwards Ubuntu desktop notifications.
type NotificationController struct {
	monitor  NotificationMonitorBackend
	dnd      NotificationDNDChecker
	onEvent  func(transport.NotificationEventPayload)
	nowFn    func() time.Time
	mu       sync.Mutex
	seq      uint64
	globalTS []time.Time
	appTS    map[string][]time.Time
	recent   map[string]time.Time
}

func NewNotificationController(
	monitor NotificationMonitorBackend,
	dnd NotificationDNDChecker,
	onEvent func(transport.NotificationEventPayload),
) *NotificationController {
	return &NotificationController{
		monitor: monitor,
		dnd:     dnd,
		onEvent: onEvent,
		nowFn:   time.Now,
		appTS:   make(map[string][]time.Time),
		recent:  make(map[string]time.Time),
	}
}

// StartWatcher runs the private D-Bus notification monitor with exponential backoff on disconnect.
func (c *NotificationController) StartWatcher(ctx context.Context) {
	if c.monitor == nil {
		return
	}
	go func() {
		backoff := notifWatcherMinRetry
		for {
			if ctx.Err() != nil {
				return
			}
			startedAt := time.Now()
			err := c.monitor.Monitor(ctx, func(raw RawDesktopNotification) {
				c.HandleRaw(ctx, raw)
			})
			if ctx.Err() != nil {
				return
			}
			if time.Since(startedAt) > 30*time.Second {
				backoff = notifWatcherMinRetry
			}
			if err != nil {
				log.Printf("Desktop notification monitor stopped: %v (retrying in %v)", err, backoff)
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(backoff):
			}
			if backoff < notifWatcherMaxRetry {
				backoff *= 2
				if backoff > notifWatcherMaxRetry {
					backoff = notifWatcherMaxRetry
				}
			}
		}
	}()
}

// HandleRaw validates, filters, sanitizes, rate-limits, and dispatches a single desktop notification.
// Returns the emitted payload and true if forwarded, or false if dropped.
func (c *NotificationController) HandleRaw(
	ctx context.Context,
	raw RawDesktopNotification,
) (transport.NotificationEventPayload, bool) {
	if raw.IsSyncOSD {
		return transport.NotificationEventPayload{}, false
	}
	if isSelfLoopNotification(raw.AppName, raw.DesktopEntry) {
		return transport.NotificationEventPayload{}, false
	}

	appName := sanitizeNotificationField(raw.AppName, notifMaxAppNameRunes)
	if appName == "" {
		appName = "Ubuntu"
	}
	summary := sanitizeNotificationField(raw.Summary, notifMaxSummaryRunes)
	body := sanitizeNotificationField(raw.Body, notifMaxBodyRunes)

	if summary == "" && body == "" {
		return transport.NotificationEventPayload{}, false
	}
	if isGnomeNoiseNotification(appName, summary, body) {
		return transport.NotificationEventPayload{}, false
	}
	if c.dnd != nil && c.dnd.IsDoNotDisturb(ctx) {
		return transport.NotificationEventPayload{}, false
	}

	now := c.nowFn()
	if c.isRecentDuplicate(appName, raw.ReplacesID, summary, body, now) {
		return transport.NotificationEventPayload{}, false
	}
	if !c.allowByRateLimit(appName, raw.ReplacesID, now) {
		return transport.NotificationEventPayload{}, false
	}

	c.mu.Lock()
	c.seq++
	seq := c.seq
	c.mu.Unlock()

	ev := transport.NotificationEventPayload{
		ID:         fmt.Sprintf("notif-%d-%d", now.UnixMilli(), seq),
		AppName:    appName,
		Summary:    summary,
		Body:       body,
		ReplacesID: raw.ReplacesID,
		Urgency:    normalizeNotificationUrgency(raw.Urgency),
		Timestamp:  now.Unix(),
	}

	if c.onEvent != nil {
		c.onEvent(ev)
	}
	return ev, true
}

func (c *NotificationController) isRecentDuplicate(
	appName string,
	replacesID uint32,
	summary string,
	body string,
	now time.Time,
) bool {
	// GNOME 24.04+ often forwards org.freedesktop.Notifications.Notify from gjs -> gnome-shell
	// ~2 ms apart, producing two identical method_call frames on BecomeMonitor.
	key := fmt.Sprintf("%s\x00%d\x00%s\x00%s", strings.ToLower(appName), replacesID, summary, body)
	cutoff := now.Add(-notifDedupeWindow)

	c.mu.Lock()
	defer c.mu.Unlock()

	if prev, ok := c.recent[key]; ok && !prev.Before(cutoff) {
		return true
	}
	if len(c.recent) >= 64 {
		for k, ts := range c.recent {
			if ts.Before(cutoff) {
				delete(c.recent, k)
			}
		}
	}
	if len(c.recent) < 128 {
		c.recent[key] = now
	}
	return false
}

func (c *NotificationController) allowByRateLimit(appName string, replacesID uint32, now time.Time) bool {
	c.mu.Lock()
	defer c.mu.Unlock()

	globalCutoff := now.Add(-notifGlobalWindow)
	c.globalTS = pruneTimestamps(c.globalTS, globalCutoff)
	if len(c.globalTS) >= notifGlobalMaxBurst {
		return false
	}

	// Allow in-place replacements (replaces_id > 0) under the global cap without tripping per-app burst.
	if replacesID == 0 {
		appKey := strings.ToLower(appName)
		appCutoff := now.Add(-notifPerAppWindow)
		list := pruneTimestamps(c.appTS[appKey], appCutoff)
		if len(list) >= notifPerAppMaxBurst {
			c.appTS[appKey] = list
			return false
		}
		c.appTS[appKey] = append(list, now)
		if len(c.appTS) > 64 {
			c.pruneStaleAppsLocked(appCutoff)
		}
	}

	c.globalTS = append(c.globalTS, now)
	return true
}

func (c *NotificationController) pruneStaleAppsLocked(cutoff time.Time) {
	for key, list := range c.appTS {
		pruned := pruneTimestamps(list, cutoff)
		if len(pruned) == 0 {
			delete(c.appTS, key)
		} else {
			c.appTS[key] = pruned
		}
	}
}

func pruneTimestamps(list []time.Time, cutoff time.Time) []time.Time {
	idx := 0
	for idx < len(list) && list[idx].Before(cutoff) {
		idx++
	}
	if idx == 0 {
		return list
	}
	if idx >= len(list) {
		return list[:0]
	}
	copy(list, list[idx:])
	return list[:len(list)-idx]
}

func isSelfLoopNotification(appName, desktopEntry string) bool {
	app := strings.ToLower(strings.TrimSpace(appName))
	entry := strings.ToLower(strings.TrimSpace(desktopEntry))
	if strings.Contains(app, "aexdeck") {
		return true
	}
	if strings.Contains(entry, "aexdeck") {
		return true
	}
	return false
}

func isGnomeNoiseNotification(appName, summary, body string) bool {
	combined := strings.ToLower(strings.TrimSpace(summary + " " + body))
	summaryLower := strings.ToLower(strings.TrimSpace(summary))
	appLower := strings.ToLower(strings.TrimSpace(appName))

	if strings.HasSuffix(summaryLower, " is ready") || strings.Contains(summaryLower, "\" is ready") {
		return true
	}
	if strings.Contains(combined, "ready to launch") {
		return true
	}
	if (appLower == "gnome shell" || appLower == "gnome-shell" || appLower == "ubuntu") &&
		strings.Contains(combined, "is ready") {
		return true
	}
	return false
}

var (
	notifBreakTagRe = regexp.MustCompile(`(?i)<\s*br\s*/?\s*>`)
	notifMarkupRe   = regexp.MustCompile(`</?[a-zA-Z][^>]*>`)
)

func truncateUTF8Bytes(s string, maxBytes int) string {
	if maxBytes <= 0 || len(s) <= maxBytes {
		return s
	}
	cut := maxBytes
	for cut > 0 && !utf8.RuneStart(s[cut]) {
		cut--
	}
	return s[:cut]
}

func sanitizeNotificationField(raw string, maxRunes int) string {
	if raw == "" {
		return ""
	}
	raw = truncateUTF8Bytes(raw, notifMaxRawBytes)
	s := notifBreakTagRe.ReplaceAllString(raw, " ")
	s = notifMarkupRe.ReplaceAllString(s, "")
	s = html.UnescapeString(s)

	var b strings.Builder
	growCap := len(s)
	if maxRunes > 0 && growCap > maxRunes*4 {
		growCap = maxRunes * 4
	}
	b.Grow(growCap)
	prevSpace := false
	count := 0
	for _, r := range s {
		if unicode.IsSpace(r) {
			if !prevSpace && count > 0 {
				if maxRunes > 0 && count >= maxRunes {
					break
				}
				b.WriteByte(' ')
				prevSpace = true
				count++
			}
			continue
		}
		if unicode.IsControl(r) || isBidiControlRune(r) {
			continue
		}
		if maxRunes > 0 && count >= maxRunes {
			break
		}
		b.WriteRune(r)
		prevSpace = false
		count++
	}
	return strings.TrimSpace(b.String())
}

// isBidiControlRune matches Unicode bidirectional override/isolate/mark runes that can spoof display text
// while preserving ZWJ (U+200D) for multi-codepoint emoji sequences.
func isBidiControlRune(r rune) bool {
	return (r >= 0x202A && r <= 0x202E) ||
		(r >= 0x2066 && r <= 0x2069) ||
		r == 0x061C ||
		r == 0x200E ||
		r == 0x200F
}

func normalizeNotificationUrgency(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "low":
		return "low"
	case "critical":
		return "critical"
	default:
		return "normal"
	}
}
