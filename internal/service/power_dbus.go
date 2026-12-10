package service

import (
	"context"
	"errors"
	"fmt"
	"os/exec"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
	"ubuntu-control-panel/internal/transport"
)

const (
	upowerPowerProfilesDest  = "org.freedesktop.UPower.PowerProfiles"
	upowerPowerProfilesPath  = dbus.ObjectPath("/org/freedesktop/UPower/PowerProfiles")
	upowerPowerProfilesIface = "org.freedesktop.UPower.PowerProfiles"

	hadessPowerProfilesDest  = "net.hadess.PowerProfiles"
	hadessPowerProfilesPath  = dbus.ObjectPath("/net/hadess/PowerProfiles")
	hadessPowerProfilesIface = "net.hadess.PowerProfiles"

	login1Dest  = "org.freedesktop.login1"
	login1Path  = dbus.ObjectPath("/org/freedesktop/login1")
	login1Iface = "org.freedesktop.login1.Manager"
)

type powerProfilesEndpoint struct {
	dest  string
	path  dbus.ObjectPath
	iface string
}

var powerProfilesEndpoints = []powerProfilesEndpoint{
	{dest: upowerPowerProfilesDest, path: upowerPowerProfilesPath, iface: upowerPowerProfilesIface},
	{dest: hadessPowerProfilesDest, path: hadessPowerProfilesPath, iface: hadessPowerProfilesIface},
}

// DBusPowerBackend interacts with PowerProfiles and systemd-logind over System D-Bus.
type DBusPowerBackend struct {
	mu   sync.Mutex
	conn *dbus.Conn
}

func NewDBusPowerBackend() *DBusPowerBackend {
	return &DBusPowerBackend{}
}

func (b *DBusPowerBackend) getConn() (*dbus.Conn, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.conn != nil && b.conn.Connected() {
		return b.conn, nil
	}
	conn, err := dbus.ConnectSystemBus()
	if err != nil {
		return nil, fmt.Errorf("connect system bus: %w", err)
	}
	b.conn = conn
	return conn, nil
}

func (b *DBusPowerBackend) resetConn(failed *dbus.Conn) {
	b.mu.Lock()
	if b.conn != nil && (failed == nil || b.conn == failed) {
		_ = b.conn.Close()
		b.conn = nil
	}
	b.mu.Unlock()
}

func (b *DBusPowerBackend) Close() error {
	b.mu.Lock()
	conn := b.conn
	b.conn = nil
	b.mu.Unlock()
	if conn != nil {
		return conn.Close()
	}
	return nil
}

func (b *DBusPowerBackend) GetPowerProfile(ctx context.Context) (PowerProfileSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return PowerProfileSnapshot{}, err
	}

	var lastErr error
	for _, ep := range powerProfilesEndpoints {
		obj := conn.Object(ep.dest, ep.path)
		var props map[string]dbus.Variant
		if err := obj.CallWithContext(ctx, dbusPropsIface+".GetAll", 0, ep.iface).Store(&props); err != nil {
			lastErr = err
			continue
		}

		active := variantString(props["ActiveProfile"])
		degraded := variantString(props["PerformanceDegraded"])
		if degraded == "" {
			degraded = variantString(props["PerformanceInhibited"])
		}
		profiles := extractPowerProfileNames(props["Profiles"])
		if len(profiles) == 0 && active != "" {
			profiles = []string{active}
		}
		return PowerProfileSnapshot{
			Available:           true,
			ActiveProfile:       active,
			AvailableProfiles:   profiles,
			PerformanceDegraded: degraded,
		}, nil
	}

	if !conn.Connected() {
		b.resetConn(conn)
	}
	return PowerProfileSnapshot{}, fmt.Errorf("power profiles unavailable: %w", lastErr)
}

func isDBusServiceUnavailableErr(err error) bool {
	if err == nil {
		return false
	}
	var dbusErr dbus.Error
	if errors.As(err, &dbusErr) {
		switch dbusErr.Name {
		case "org.freedesktop.DBus.Error.ServiceUnknown",
			"org.freedesktop.DBus.Error.NameHasNoOwner",
			"org.freedesktop.DBus.Error.UnknownObject":
			return true
		}
		return false
	}
	msg := err.Error()
	return strings.Contains(msg, "ServiceUnknown") ||
		strings.Contains(msg, "NameHasNoOwner") ||
		strings.Contains(msg, "UnknownObject")
}

func (b *DBusPowerBackend) SetPowerProfile(ctx context.Context, profile string) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}

	var lastErr error
	for _, ep := range powerProfilesEndpoints {
		obj := conn.Object(ep.dest, ep.path)
		call := obj.CallWithContext(ctx, dbusPropsIface+".Set", 0, ep.iface, "ActiveProfile", dbus.MakeVariant(profile))
		if call.Err == nil {
			return nil
		}
		lastErr = call.Err
		if !isDBusServiceUnavailableErr(call.Err) {
			if !conn.Connected() {
				b.resetConn(conn)
			}
			return fmt.Errorf("set power profile %q: %w", profile, call.Err)
		}
	}

	if !conn.Connected() {
		b.resetConn(conn)
	}
	return fmt.Errorf("set power profile %q: %w", profile, lastErr)
}

func (b *DBusPowerBackend) GetPowerActions(ctx context.Context) (transport.PowerActionsPayload, error) {
	conn, err := b.getConn()
	if err != nil {
		return transport.PowerActionsPayload{}, err
	}

	obj := conn.Object(login1Dest, login1Path)
	canCall := func(method string) (bool, error) {
		var result string
		if err := obj.CallWithContext(ctx, login1Iface+"."+method, 0).Store(&result); err != nil {
			return false, err
		}
		res := strings.ToLower(strings.TrimSpace(result))
		return res == "yes" || res == "challenge", nil
	}

	canSuspend, err1 := canCall("CanSuspend")
	canReboot, err2 := canCall("CanReboot")
	canPowerOff, err3 := canCall("CanPowerOff")
	if (err1 != nil || err2 != nil || err3 != nil) && !conn.Connected() {
		b.resetConn(conn)
	}
	if err1 != nil && err2 != nil && err3 != nil {
		return transport.PowerActionsPayload{}, fmt.Errorf("logind capabilities unavailable: %w", err1)
	}

	return transport.PowerActionsPayload{
		CanSuspend:  canSuspend,
		CanRestart:  canReboot,
		CanShutdown: canPowerOff,
	}, nil
}

func (b *DBusPowerBackend) ExecutePowerAction(ctx context.Context, action string) error {
	var dbusMethod string
	var systemctlArg string
	switch action {
	case PowerActionSuspend:
		dbusMethod = "Suspend"
		systemctlArg = "suspend"
	case PowerActionRestart:
		dbusMethod = "Reboot"
		systemctlArg = "reboot"
	case PowerActionShutdown:
		dbusMethod = "PowerOff"
		systemctlArg = "poweroff"
	default:
		return fmt.Errorf("unsupported power action %q", action)
	}

	if conn, err := b.getConn(); err == nil {
		obj := conn.Object(login1Dest, login1Path)
		if callErr := obj.CallWithContext(ctx, login1Iface+"."+dbusMethod, 0, false).Err; callErr == nil {
			return nil
		} else if !conn.Connected() {
			b.resetConn(conn)
		}
	}

	cmd := exec.CommandContext(ctx, "systemctl", "--no-ask-password", systemctlArg)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("systemctl %s failed: %w: %s", systemctlArg, err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (b *DBusPowerBackend) SubscribeProfileChanges(ctx context.Context, onEvent func()) error {
	conn, err := dbus.SystemBusPrivate()
	if err != nil {
		return fmt.Errorf("private system bus: %w", err)
	}
	defer conn.Close()

	if err := conn.Auth(nil); err != nil {
		return fmt.Errorf("system dbus auth: %w", err)
	}
	if err := conn.Hello(); err != nil {
		return fmt.Errorf("system dbus hello: %w", err)
	}

	for _, ep := range powerProfilesEndpoints {
		if err := conn.AddMatchSignalContext(
			ctx,
			dbus.WithMatchSender(ep.dest),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
			dbus.WithMatchArg(0, ep.iface),
		); err != nil {
			return fmt.Errorf("add power profiles match signal: %w", err)
		}
	}

	sigCh := make(chan *dbus.Signal, 16)
	conn.Signal(sigCh)
	defer conn.RemoveSignal(sigCh)

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case sig, ok := <-sigCh:
			if !ok {
				return fmt.Errorf("power profiles dbus signal channel closed")
			}
			if sig != nil && onEvent != nil {
				onEvent()
			}
		}
	}
}

func extractPowerProfileNames(v dbus.Variant) []string {
	var out []string
	switch list := v.Value().(type) {
	case []map[string]dbus.Variant:
		for _, item := range list {
			if name := variantString(item["Profile"]); name != "" {
				out = append(out, name)
			}
		}
	case []interface{}:
		for _, raw := range list {
			if m, ok := raw.(map[string]dbus.Variant); ok {
				if name := variantString(m["Profile"]); name != "" {
					out = append(out, name)
				}
			}
		}
	}
	return out
}
