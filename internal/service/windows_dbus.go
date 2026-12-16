package service

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
)

const (
	windowBridgeBus            = "com.aexdeck.WindowBridge"
	windowBridgePath           = dbus.ObjectPath("/com/aexdeck/WindowBridge")
	windowBridgeIface          = "com.aexdeck.WindowBridge"
	maxWindowsBridgePayloadBytes = 512 * 1024
)

// DBusWindowBackend talks to the bundled GNOME Shell extension over Session D-Bus.
type DBusWindowBackend struct {
	mu   sync.Mutex
	conn *dbus.Conn
}

func NewDBusWindowBackend() *DBusWindowBackend {
	return &DBusWindowBackend{}
}

func (b *DBusWindowBackend) getConn() (*dbus.Conn, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.conn != nil && b.conn.Connected() {
		return b.conn, nil
	}
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return nil, fmt.Errorf("connect session bus: %w", err)
	}
	b.conn = conn
	return conn, nil
}

func (b *DBusWindowBackend) resetConn(failed *dbus.Conn) {
	b.mu.Lock()
	if b.conn != nil && (failed == nil || b.conn == failed) {
		_ = b.conn.Close()
		b.conn = nil
	}
	b.mu.Unlock()
}

func (b *DBusWindowBackend) Close() error {
	b.mu.Lock()
	conn := b.conn
	b.conn = nil
	b.mu.Unlock()
	if conn != nil {
		return conn.Close()
	}
	return nil
}

func (b *DBusWindowBackend) GetVersion(ctx context.Context) (string, error) {
	conn, err := b.getConn()
	if err != nil {
		return "", err
	}
	var version string
	call := conn.Object(windowBridgeBus, windowBridgePath).CallWithContext(ctx, windowBridgeIface+".GetVersion", 0)
	if err := call.Store(&version); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return "", fmt.Errorf("window bridge GetVersion: %w", err)
	}
	return strings.TrimSpace(version), nil
}

func (b *DBusWindowBackend) ListWindows(ctx context.Context) (RawWindowsSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return RawWindowsSnapshot{}, err
	}
	var rawJSON string
	call := conn.Object(windowBridgeBus, windowBridgePath).CallWithContext(ctx, windowBridgeIface+".ListWindows", 0)
	if err := call.Store(&rawJSON); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return RawWindowsSnapshot{}, fmt.Errorf("window bridge ListWindows: %w", err)
	}
	if len(rawJSON) > maxWindowsBridgePayloadBytes {
		return RawWindowsSnapshot{}, fmt.Errorf("window bridge payload too large (%d bytes)", len(rawJSON))
	}

	var snap RawWindowsSnapshot
	if err := json.Unmarshal([]byte(rawJSON), &snap); err != nil {
		return RawWindowsSnapshot{}, fmt.Errorf("decode window bridge ListWindows: %w", err)
	}
	return snap, nil
}

func (b *DBusWindowBackend) FocusWindow(ctx context.Context, windowID string) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}
	var ok bool
	var errMsg string
	call := conn.Object(windowBridgeBus, windowBridgePath).CallWithContext(ctx, windowBridgeIface+".FocusWindow", 0, windowID)
	if err := call.Store(&ok, &errMsg); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return fmt.Errorf("window bridge FocusWindow: %w", err)
	}
	if !ok {
		msg := strings.TrimSpace(errMsg)
		if msg == "" {
			msg = "focus failed"
		}
		return fmt.Errorf("%s", msg)
	}
	return nil
}

func (b *DBusWindowBackend) Subscribe(ctx context.Context, onEvent func()) error {
	conn, err := dbus.SessionBusPrivate()
	if err != nil {
		return fmt.Errorf("private session bus: %w", err)
	}
	defer func() { _ = conn.Close() }()

	if err := conn.Auth(nil); err != nil {
		return fmt.Errorf("dbus auth: %w", err)
	}
	if err := conn.Hello(); err != nil {
		return fmt.Errorf("dbus hello: %w", err)
	}

	rules := [][]dbus.MatchOption{
		{
			dbus.WithMatchObjectPath(windowBridgePath),
			dbus.WithMatchInterface(windowBridgeIface),
			dbus.WithMatchMember("WindowsChanged"),
		},
		{
			dbus.WithMatchSender("org.freedesktop.DBus"),
			dbus.WithMatchInterface("org.freedesktop.DBus"),
			dbus.WithMatchMember("NameOwnerChanged"),
			dbus.WithMatchArg(0, windowBridgeBus),
		},
	}
	for _, rule := range rules {
		if err := conn.AddMatchSignalContext(ctx, rule...); err != nil {
			return fmt.Errorf("dbus add match: %w", err)
		}
	}

	sigCh := make(chan *dbus.Signal, 32)
	conn.Signal(sigCh)
	defer conn.RemoveSignal(sigCh)

	for {
		select {
		case <-ctx.Done():
			return nil
		case sig, ok := <-sigCh:
			if !ok {
				return fmt.Errorf("dbus signal channel closed")
			}
			if sig == nil {
				continue
			}
			if onEvent != nil {
				onEvent()
			}
		}
	}
}
