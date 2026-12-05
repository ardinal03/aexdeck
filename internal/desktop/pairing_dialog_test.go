package desktop

import (
	"strings"
	"testing"
)

func TestSanitizeDisplayNameAndTruncateID(t *testing.T) {
	// Control characters and Unicode Bidi overrides must be stripped.
	raw := "My\x00Phone\u202e\r\nEvil"
	got := sanitizeDisplayName(raw)
	if strings.ContainsAny(got, "\x00\r\n\u202e") {
		t.Fatalf("sanitizeDisplayName left control/bidi chars: %q", got)
	}
	if got != "MyPhoneEvil" {
		t.Fatalf("sanitizeDisplayName = %q, want %q", got, "MyPhoneEvil")
	}

	if empty := sanitizeDisplayName("\x00\u202e\n\t"); empty != "Unknown Device" {
		t.Fatalf("expected fallback Unknown Device, got %q", empty)
	}

	longName := strings.Repeat("a", 200)
	if len(sanitizeDisplayName(longName)) != maxDisplayDeviceNameRunes {
		t.Fatalf("expected max %d runes", maxDisplayDeviceNameRunes)
	}

	if gotID := truncateID("0123456789abcdef"); gotID != "0123456789ab" {
		t.Fatalf("truncateID = %q", gotID)
	}
	if short := truncateID("abc"); short != "abc" {
		t.Fatalf("truncateID short = %q", short)
	}
}
