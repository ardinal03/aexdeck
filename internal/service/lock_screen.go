package service

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"strings"

	"github.com/godbus/dbus/v5"
)

const (
	gnomeScreenSaverDest   = "org.gnome.ScreenSaver"
	gnomeScreenSaverPath   = dbus.ObjectPath("/org/gnome/ScreenSaver")
	gnomeScreenSaverMethod = "org.gnome.ScreenSaver.Lock"

	fdoScreenSaverDest   = "org.freedesktop.ScreenSaver"
	fdoScreenSaverPath   = dbus.ObjectPath("/org/freedesktop/ScreenSaver")
	fdoScreenSaverMethod = "org.freedesktop.ScreenSaver.Lock"

	login1UserIface    = "org.freedesktop.login1.User"
	login1SessionIface = "org.freedesktop.login1.Session"
)

type logindSessionInfo struct {
	ID   string
	UID  uint32
	User string
	Seat string
	Path dbus.ObjectPath
}

type logindDisplayRef struct {
	ID   string
	Path dbus.ObjectPath
}

type screenLocker struct {
	callSessionMethod func(ctx context.Context, dest string, path dbus.ObjectPath, method string) error
	findUserSessionID func(ctx context.Context) (string, error)
	lockLogindSession func(ctx context.Context, sessionID string) error
	runLoginctlLock   func(ctx context.Context, sessionID string) error
}

var defaultScreenLocker = screenLocker{
	callSessionMethod: defaultCallSessionDBusMethod,
	findUserSessionID: defaultFindCurrentUserSessionID,
	lockLogindSession: defaultLockLogindSession,
	runLoginctlLock:   defaultRunLoginctlLockSession,
}

func lockScreen(ctx context.Context) error {
	return defaultScreenLocker.Lock(ctx)
}

func (l screenLocker) Lock(ctx context.Context) error {
	var errs []string

	if l.callSessionMethod != nil {
		if err := l.callSessionMethod(ctx, gnomeScreenSaverDest, gnomeScreenSaverPath, gnomeScreenSaverMethod); err == nil {
			return nil
		} else {
			errs = append(errs, fmt.Sprintf("gnome screensaver: %v", err))
		}
		if ctx.Err() != nil {
			return fmt.Errorf("macro action timed out")
		}

		if err := l.callSessionMethod(ctx, fdoScreenSaverDest, fdoScreenSaverPath, fdoScreenSaverMethod); err == nil {
			return nil
		} else {
			errs = append(errs, fmt.Sprintf("freedesktop screensaver: %v", err))
		}
		if ctx.Err() != nil {
			return fmt.Errorf("macro action timed out")
		}
	}

	var sessionID string
	if l.findUserSessionID != nil {
		id, err := l.findUserSessionID(ctx)
		if err != nil {
			errs = append(errs, fmt.Sprintf("find user session: %v", err))
		} else {
			sessionID = sanitizeSessionID(id)
		}
	}
	if ctx.Err() != nil {
		return fmt.Errorf("macro action timed out")
	}

	if sessionID != "" {
		if l.lockLogindSession != nil {
			if err := l.lockLogindSession(ctx, sessionID); err == nil {
				return nil
			} else {
				errs = append(errs, fmt.Sprintf("logind LockSession(%s): %v", sessionID, err))
			}
			if ctx.Err() != nil {
				return fmt.Errorf("macro action timed out")
			}
		}

		if l.runLoginctlLock != nil {
			if err := l.runLoginctlLock(ctx, sessionID); err == nil {
				return nil
			} else {
				errs = append(errs, fmt.Sprintf("loginctl lock-session %s: %v", sessionID, err))
			}
			if ctx.Err() != nil {
				return fmt.Errorf("macro action timed out")
			}
		}
	} else {
		errs = append(errs, "no active user session ID found for logind fallback")
	}

	return fmt.Errorf("lock_screen failed (%s)", strings.Join(errs, "; "))
}

func sanitizeSessionID(raw string) string {
	id := strings.TrimSpace(raw)
	if id == "" || len(id) > 64 || id[0] == '-' {
		return ""
	}
	for i := 0; i < len(id); i++ {
		c := id[i]
		isAlphaNum := (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
		if !isAlphaNum && c != '-' && c != '_' && c != '.' {
			return ""
		}
	}
	return id
}

func defaultCallSessionDBusMethod(ctx context.Context, dest string, path dbus.ObjectPath, method string) error {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return fmt.Errorf("connect session bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	obj := conn.Object(dest, path)
	if callErr := obj.CallWithContext(ctx, method, 0).Err; callErr != nil {
		return callErr
	}
	return nil
}

func defaultFindCurrentUserSessionID(ctx context.Context) (string, error) {
	if envID := sanitizeSessionID(os.Getenv("XDG_SESSION_ID")); envID != "" {
		return envID, nil
	}

	conn, err := dbus.ConnectSystemBus()
	if err != nil {
		return "", fmt.Errorf("connect system bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	uid := uint32(os.Getuid())
	mgr := conn.Object(login1Dest, login1Path)

	// Prefer logind User.Display (the primary graphical session for this UID).
	var userPath dbus.ObjectPath
	if err := mgr.CallWithContext(ctx, login1Iface+".GetUser", 0, uid).Store(&userPath); err == nil && userPath != "" {
		var displayVariant dbus.Variant
		if err := conn.Object(login1Dest, userPath).CallWithContext(ctx, dbusPropsIface+".Get", 0, login1UserIface, "Display").Store(&displayVariant); err == nil {
			if id := extractDisplaySessionID(displayVariant); id != "" {
				return id, nil
			}
		}
	}

	// Fallback: inspect ListSessions for this UID, preferring an active seated session.
	var sessions []logindSessionInfo
	if err := mgr.CallWithContext(ctx, login1Iface+".ListSessions", 0).Store(&sessions); err != nil {
		return "", fmt.Errorf("logind ListSessions: %w", err)
	}

	var bestSeated string
	var bestAny string
	for _, s := range sessions {
		if s.UID != uid {
			continue
		}
		id := sanitizeSessionID(s.ID)
		if id == "" {
			continue
		}
		if bestAny == "" {
			bestAny = id
		}
		if s.Seat != "" && bestSeated == "" {
			bestSeated = id
		}
		if s.Path != "" {
			var stateVar dbus.Variant
			if err := conn.Object(login1Dest, s.Path).CallWithContext(ctx, dbusPropsIface+".Get", 0, login1SessionIface, "State").Store(&stateVar); err == nil {
				if strings.EqualFold(variantString(stateVar), "active") && s.Seat != "" {
					return id, nil
				}
			}
		}
	}
	if bestSeated != "" {
		return bestSeated, nil
	}
	if bestAny != "" {
		return bestAny, nil
	}
	return "", fmt.Errorf("no logind session found for uid %d", uid)
}

func extractDisplaySessionID(v dbus.Variant) string {
	switch val := v.Value().(type) {
	case logindDisplayRef:
		return sanitizeSessionID(val.ID)
	case []interface{}:
		if len(val) > 0 {
			if s, ok := val[0].(string); ok {
				return sanitizeSessionID(s)
			}
		}
	}
	return ""
}

func defaultLockLogindSession(ctx context.Context, sessionID string) error {
	conn, err := dbus.ConnectSystemBus()
	if err != nil {
		return fmt.Errorf("connect system bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	obj := conn.Object(login1Dest, login1Path)
	if callErr := obj.CallWithContext(ctx, login1Iface+".LockSession", 0, sessionID).Err; callErr != nil {
		return callErr
	}
	return nil
}

func defaultRunLoginctlLockSession(ctx context.Context, sessionID string) error {
	id := sanitizeSessionID(sessionID)
	if id == "" {
		return fmt.Errorf("invalid session id")
	}
	cmd := exec.CommandContext(ctx, "loginctl", "lock-session", id) //nolint:gosec // id is strictly allowlisted by sanitizeSessionID
	output, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("%w: %s", err, strings.TrimSpace(string(output)))
	}
	return nil
}
