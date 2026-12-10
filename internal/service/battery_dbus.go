package service

import (
	"bufio"
	"bytes"
	"context"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
)

const (
	upowerDest        = "org.freedesktop.UPower"
	upowerObjectPath  = dbus.ObjectPath("/org/freedesktop/UPower")
	upowerIface       = "org.freedesktop.UPower"
	upowerDeviceIface = "org.freedesktop.UPower.Device"

	bluezDest         = "org.bluez"
	bluezRootPath     = dbus.ObjectPath("/")
	bluezDeviceIface  = "org.bluez.Device1"
	bluezBatteryIface = "org.bluez.Battery1"

	dbusObjectManagerIface = "org.freedesktop.DBus.ObjectManager"
	bluezMainConfPath      = "/etc/bluetooth/main.conf"
	upowerDeviceRefreshTO  = 1 * time.Second
)

// DBusBatteryBackend queries UPower and BlueZ over System D-Bus and subscribes
// to device/battery property signals with zero background polling.
type DBusBatteryBackend struct {
	mu                sync.Mutex
	conn              *dbus.Conn
	bluezMainConfPath string
	procDir           string
}

func NewDBusBatteryBackend() *DBusBatteryBackend {
	return &DBusBatteryBackend{
		bluezMainConfPath: bluezMainConfPath,
		procDir:           "/proc",
	}
}

func (b *DBusBatteryBackend) getConn() (*dbus.Conn, error) {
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

func (b *DBusBatteryBackend) resetConn(failed *dbus.Conn) {
	b.mu.Lock()
	if b.conn != nil && (failed == nil || b.conn == failed) {
		_ = b.conn.Close()
		b.conn = nil
	}
	b.mu.Unlock()
}

func (b *DBusBatteryBackend) Close() error {
	b.mu.Lock()
	conn := b.conn
	b.conn = nil
	b.mu.Unlock()
	if conn != nil {
		return conn.Close()
	}
	return nil
}

func (b *DBusBatteryBackend) GetUPowerDevices(ctx context.Context, refresh bool) ([]UPowerDeviceSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return nil, err
	}

	rootObj := conn.Object(upowerDest, upowerObjectPath)
	var paths []dbus.ObjectPath
	if err := rootObj.CallWithContext(ctx, upowerIface+".EnumerateDevices", 0).Store(&paths); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return nil, fmt.Errorf("upower EnumerateDevices: %w", err)
	}

	snapshots := make([]UPowerDeviceSnapshot, 0, len(paths))
	for _, devPath := range paths {
		if err := ctx.Err(); err != nil {
			return nil, fmt.Errorf("upower device read canceled: %w", err)
		}
		if strings.HasSuffix(string(devPath), "/DisplayDevice") {
			continue
		}
		devObj := conn.Object(upowerDest, devPath)
		if refresh {
			rCtx, cancel := context.WithTimeout(ctx, upowerDeviceRefreshTO)
			refreshErr := devObj.CallWithContext(rCtx, upowerDeviceIface+".Refresh", 0).Err
			cancel()
			if refreshErr != nil && !conn.Connected() {
				b.resetConn(conn)
				return nil, fmt.Errorf("upower connection lost during refresh: %w", refreshErr)
			}
		}

		var props map[string]dbus.Variant
		if err := devObj.CallWithContext(ctx, dbusPropsIface+".GetAll", 0, upowerDeviceIface).Store(&props); err != nil {
			if !conn.Connected() {
				b.resetConn(conn)
				return nil, fmt.Errorf("upower connection lost: %w", err)
			}
			if ctx.Err() != nil {
				return nil, fmt.Errorf("upower GetAll canceled: %w", ctx.Err())
			}
			continue
		}

		snapshots = append(snapshots, UPowerDeviceSnapshot{
			ObjectPath:   string(devPath),
			NativePath:   variantString(props["NativePath"]),
			Vendor:       variantString(props["Vendor"]),
			Model:        variantString(props["Model"]),
			Serial:       variantString(props["Serial"]),
			Type:         variantUint32(props["Type"]),
			PowerSupply:  variantBool(props["PowerSupply"]),
			IsPresent:    variantBool(props["IsPresent"]),
			Percentage:   variantFloat64(props["Percentage"]),
			BatteryLevel: variantUint32(props["BatteryLevel"]),
			State:        variantUint32(props["State"]),
			WarningLevel: variantUint32(props["WarningLevel"]),
			TimeToEmpty:  variantInt64OrZero(props["TimeToEmpty"]),
			TimeToFull:   variantInt64OrZero(props["TimeToFull"]),
			Capacity:     variantFloat64(props["Capacity"]),
			UpdateTime:   variantUint64(props["UpdateTime"]),
			IconName:     variantString(props["IconName"]),
		})
	}

	return snapshots, nil
}

func (b *DBusBatteryBackend) GetBlueZDevices(ctx context.Context) ([]BlueZDeviceSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return nil, err
	}

	rootObj := conn.Object(bluezDest, bluezRootPath)
	var managed map[dbus.ObjectPath]map[string]map[string]dbus.Variant
	if err := rootObj.CallWithContext(ctx, dbusObjectManagerIface+".GetManagedObjects", 0).Store(&managed); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return nil, fmt.Errorf("bluez GetManagedObjects: %w", err)
	}

	devices := make([]BlueZDeviceSnapshot, 0)
	for objPath, ifaces := range managed {
		devProps, ok := ifaces[bluezDeviceIface]
		if !ok {
			continue
		}
		snap := BlueZDeviceSnapshot{
			ObjectPath: string(objPath),
			Address:    variantString(devProps["Address"]),
			Name:       variantString(devProps["Name"]),
			Alias:      variantString(devProps["Alias"]),
			Icon:       variantString(devProps["Icon"]),
			Connected:  variantBool(devProps["Connected"]),
			UUIDs:      variantStringSlice(devProps["UUIDs"]),
		}
		if batProps, hasBat := ifaces[bluezBatteryIface]; hasBat {
			if pct, ok := variantByteInt(batProps["Percentage"]); ok {
				snap.HasBattery = true
				snap.BatteryPercentage = pct
				snap.BatterySource = variantString(batProps["Source"])
			}
		}
		devices = append(devices, snap)
	}

	return devices, nil
}

func (b *DBusBatteryBackend) IsBlueZExperimentalEnabled(_ context.Context) bool {
	confPath := b.bluezMainConfPath
	if confPath == "" {
		confPath = bluezMainConfPath
	}
	if data, err := os.ReadFile(confPath); err == nil {
		if parseBlueZMainConfExperimental(string(data)) {
			return true
		}
	}

	procDir := b.procDir
	if procDir == "" {
		procDir = "/proc"
	}
	return hasBluetoothdExperimentalArg(procDir)
}

func (b *DBusBatteryBackend) Subscribe(ctx context.Context, onEvent func()) error {
	// Dedicated private system bus connection so watcher teardown never disturbs RPC calls.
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

	rules := [][]dbus.MatchOption{
		{
			dbus.WithMatchSender(upowerDest),
			dbus.WithMatchInterface(upowerIface),
			dbus.WithMatchMember("DeviceAdded"),
		},
		{
			dbus.WithMatchSender(upowerDest),
			dbus.WithMatchInterface(upowerIface),
			dbus.WithMatchMember("DeviceRemoved"),
		},
		{
			dbus.WithMatchSender(upowerDest),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
			dbus.WithMatchArg(0, upowerDeviceIface),
		},
		{
			dbus.WithMatchSender(bluezDest),
			dbus.WithMatchInterface(dbusObjectManagerIface),
			dbus.WithMatchMember("InterfacesAdded"),
		},
		{
			dbus.WithMatchSender(bluezDest),
			dbus.WithMatchInterface(dbusObjectManagerIface),
			dbus.WithMatchMember("InterfacesRemoved"),
		},
		{
			dbus.WithMatchSender(bluezDest),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
			dbus.WithMatchArg(0, bluezDeviceIface),
		},
		{
			dbus.WithMatchSender(bluezDest),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
			dbus.WithMatchArg(0, bluezBatteryIface),
		},
	}

	for _, rule := range rules {
		if err := conn.AddMatchSignalContext(ctx, rule...); err != nil {
			return fmt.Errorf("add system dbus match signal: %w", err)
		}
	}

	sigCh := make(chan *dbus.Signal, 64)
	conn.Signal(sigCh)
	defer conn.RemoveSignal(sigCh)

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case sig, ok := <-sigCh:
			if !ok {
				return fmt.Errorf("system dbus signal channel closed")
			}
			if sig == nil {
				continue
			}
			onEvent()
		}
	}
}

// parseBlueZMainConfExperimental checks whether /etc/bluetooth/main.conf sets
// Experimental = true under the [General] section.
func parseBlueZMainConfExperimental(content string) bool {
	inGeneral := false
	scanner := bufio.NewScanner(strings.NewReader(content))
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section := strings.TrimSpace(line[1 : len(line)-1])
			inGeneral = strings.EqualFold(section, "General")
			continue
		}
		if !inGeneral {
			continue
		}
		parts := strings.SplitN(line, "=", 2)
		if len(parts) != 2 {
			continue
		}
		key := strings.TrimSpace(parts[0])
		val := strings.TrimSpace(parts[1])
		// Strip trailing inline comments if any.
		if idx := strings.IndexAny(val, "#;"); idx >= 0 {
			val = strings.TrimSpace(val[:idx])
		}
		if strings.EqualFold(key, "Experimental") {
			return strings.EqualFold(val, "true") || val == "1"
		}
	}
	return false
}

func hasBluetoothdExperimentalArg(procDir string) bool {
	entries, err := os.ReadDir(procDir)
	if err != nil {
		return false
	}
	for _, entry := range entries {
		if !entry.IsDir() {
			continue
		}
		name := entry.Name()
		if len(name) == 0 || name[0] < '0' || name[0] > '9' {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(procDir, name, "cmdline"))
		if err != nil || len(raw) == 0 {
			continue
		}
		parts := bytes.Split(bytes.TrimRight(raw, "\x00"), []byte{0})
		args := make([]string, 0, len(parts))
		for _, p := range parts {
			if len(p) > 0 {
				args = append(args, string(p))
			}
		}
		if cmdlineHasBluetoothdExperimental(args) {
			return true
		}
	}
	return false
}

func cmdlineHasBluetoothdExperimental(args []string) bool {
	if len(args) == 0 {
		return false
	}
	base := filepath.Base(args[0])
	if base != "bluetoothd" {
		return false
	}
	for _, arg := range args[1:] {
		if arg == "-E" || arg == "--experimental" {
			return true
		}
		// Combined short flags like -dE or -nE
		if strings.HasPrefix(arg, "-") && !strings.HasPrefix(arg, "--") && strings.ContainsRune(arg[1:], 'E') {
			return true
		}
	}
	return false
}

func variantUint32(v dbus.Variant) uint32 {
	switch val := v.Value().(type) {
	case uint32:
		return val
	case int32:
		if val > 0 {
			return uint32(val)
		}
	case uint64:
		return uint32(val)
	case int64:
		if val > 0 {
			return uint32(val)
		}
	}
	return 0
}

func variantUint64(v dbus.Variant) uint64 {
	switch val := v.Value().(type) {
	case uint64:
		return val
	case int64:
		if val > 0 {
			return uint64(val)
		}
	case uint32:
		return uint64(val)
	case int32:
		if val > 0 {
			return uint64(val)
		}
	}
	return 0
}

func variantInt64OrZero(v dbus.Variant) int64 {
	if n, ok := variantInt64(v); ok {
		return n
	}
	return 0
}

func variantFloat64(v dbus.Variant) float64 {
	switch val := v.Value().(type) {
	case float64:
		return val
	case float32:
		return float64(val)
	case int64:
		return float64(val)
	case uint64:
		return float64(val)
	case int32:
		return float64(val)
	case uint32:
		return float64(val)
	case byte:
		return float64(val)
	default:
		return 0
	}
}

func variantByteInt(v dbus.Variant) (int, bool) {
	switch val := v.Value().(type) {
	case byte:
		return int(val), true
	case uint32:
		return int(val), true
	case int32:
		return int(val), true
	case uint64:
		return int(val), true
	case int64:
		return int(val), true
	default:
		return 0, false
	}
}

func variantStringSlice(v dbus.Variant) []string {
	switch val := v.Value().(type) {
	case []string:
		out := make([]string, len(val))
		copy(out, val)
		return out
	case []interface{}:
		out := make([]string, 0, len(val))
		for _, item := range val {
			if s, ok := item.(string); ok {
				out = append(out, s)
			}
		}
		return out
	default:
		return nil
	}
}
