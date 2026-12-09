package service

import (
	"context"
	"errors"
	"strings"
	"testing"

	"github.com/godbus/dbus/v5"
)

func TestScreenLockerPrioritizesGnomeScreenSaver(t *testing.T) {
	var calls []string
	locker := screenLocker{
		callSessionMethod: func(_ context.Context, dest string, _ dbus.ObjectPath, method string) error {
			calls = append(calls, dest+":"+method)
			return nil
		},
		findUserSessionID: func(context.Context) (string, error) {
			t.Fatalf("logind fallback should not be called when GNOME ScreenSaver succeeds")
			return "", nil
		},
		lockLogindSession: func(context.Context, string) error {
			t.Fatalf("logind LockSession should not be called when GNOME ScreenSaver succeeds")
			return nil
		},
		runLoginctlLock: func(context.Context, string) error {
			t.Fatalf("loginctl fallback should not be called when GNOME ScreenSaver succeeds")
			return nil
		},
	}

	if err := locker.Lock(context.Background()); err != nil {
		t.Fatalf("Lock failed: %v", err)
	}
	if len(calls) != 1 || calls[0] != gnomeScreenSaverDest+":"+gnomeScreenSaverMethod {
		t.Fatalf("expected only GNOME ScreenSaver call, got %v", calls)
	}
}

func TestScreenLockerFallsBackToFreedesktopThenLogindSession(t *testing.T) {
	var calls []string
	locker := screenLocker{
		callSessionMethod: func(_ context.Context, dest string, _ dbus.ObjectPath, method string) error {
			calls = append(calls, dest+":"+method)
			return errors.New("not available")
		},
		findUserSessionID: func(context.Context) (string, error) {
			calls = append(calls, "find_session")
			return "42", nil
		},
		lockLogindSession: func(_ context.Context, sessionID string) error {
			calls = append(calls, "logind_lock:"+sessionID)
			return nil
		},
		runLoginctlLock: func(context.Context, string) error {
			t.Fatalf("loginctl should not be called when logind D-Bus LockSession succeeds")
			return nil
		},
	}

	if err := locker.Lock(context.Background()); err != nil {
		t.Fatalf("Lock failed: %v", err)
	}

	expected := []string{
		gnomeScreenSaverDest + ":" + gnomeScreenSaverMethod,
		fdoScreenSaverDest + ":" + fdoScreenSaverMethod,
		"find_session",
		"logind_lock:42",
	}
	if strings.Join(calls, ",") != strings.Join(expected, ",") {
		t.Fatalf("unexpected fallback call order:\n got: %v\nwant: %v", calls, expected)
	}
}

func TestScreenLockerFallsBackToLoginctlSingularSession(t *testing.T) {
	var lockedSession string
	locker := screenLocker{
		callSessionMethod: func(context.Context, string, dbus.ObjectPath, string) error {
			return errors.New("no session bus")
		},
		findUserSessionID: func(context.Context) (string, error) {
			return "c2", nil
		},
		lockLogindSession: func(context.Context, string) error {
			return errors.New("dbus failed")
		},
		runLoginctlLock: func(_ context.Context, sessionID string) error {
			lockedSession = sessionID
			return nil
		},
	}

	if err := locker.Lock(context.Background()); err != nil {
		t.Fatalf("Lock failed: %v", err)
	}
	if lockedSession != "c2" {
		t.Fatalf("expected singular loginctl lock-session for c2, got %q", lockedSession)
	}
}

func TestScreenLockerReturnsErrorWhenAllMechanismsFail(t *testing.T) {
	locker := screenLocker{
		callSessionMethod: func(context.Context, string, dbus.ObjectPath, string) error {
			return errors.New("unavailable")
		},
		findUserSessionID: func(context.Context) (string, error) {
			return "", errors.New("no session")
		},
	}

	err := locker.Lock(context.Background())
	if err == nil {
		t.Fatalf("expected error when all lock mechanisms fail")
	}
	if !strings.Contains(err.Error(), "gnome screensaver") || !strings.Contains(err.Error(), "find user session") {
		t.Fatalf("expected diagnostic details in error, got: %v", err)
	}
}

func TestSanitizeSessionID(t *testing.T) {
	valid := []string{"1", "42", "c2", "session-1_a.0"}
	for _, id := range valid {
		if got := sanitizeSessionID("  " + id + "  "); got != id {
			t.Fatalf("expected %q to be valid, got %q", id, got)
		}
	}

	invalid := []string{"", "   ", "../etc", "c2; rm -rf /", "a b", strings.Repeat("a", 65)}
	for _, id := range invalid {
		if got := sanitizeSessionID(id); got != "" {
			t.Fatalf("expected %q to be rejected, got %q", id, got)
		}
	}
}

func TestExtractDisplaySessionID(t *testing.T) {
	vStruct := dbus.MakeVariant(logindDisplayRef{ID: "7", Path: "/org/freedesktop/login1/session/_37"})
	if got := extractDisplaySessionID(vStruct); got != "7" {
		t.Fatalf("expected 7 from struct variant, got %q", got)
	}

	vSlice := dbus.MakeVariant([]interface{}{"c3", dbus.ObjectPath("/org/freedesktop/login1/session/c3")})
	if got := extractDisplaySessionID(vSlice); got != "c3" {
		t.Fatalf("expected c3 from slice variant, got %q", got)
	}

	vInvalid := dbus.MakeVariant([]interface{}{"bad id;!", dbus.ObjectPath("/")})
	if got := extractDisplaySessionID(vInvalid); got != "" {
		t.Fatalf("expected invalid session id to be rejected, got %q", got)
	}
}
