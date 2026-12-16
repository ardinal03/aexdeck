package service

import (
	"context"
	"fmt"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
)

const (
	mutterDisplayBus   = "org.gnome.Mutter.DisplayConfig"
	mutterDisplayPath  = dbus.ObjectPath("/org/gnome/Mutter/DisplayConfig")
	mutterDisplayIface = "org.gnome.Mutter.DisplayConfig"

	gsdPowerBus         = "org.gnome.SettingsDaemon.Power"
	gsdPowerPath        = dbus.ObjectPath("/org/gnome/SettingsDaemon/Power")
	gsdPowerScreenIface = "org.gnome.SettingsDaemon.Power.Screen"

	gsdColorBus   = "org.gnome.SettingsDaemon.Color"
	gsdColorPath  = dbus.ObjectPath("/org/gnome/SettingsDaemon/Color")
	gsdColorIface = "org.gnome.SettingsDaemon.Color"

	gsettingsColorSchema = "org.gnome.settings-daemon.plugins.color"
)

type mutterMonitorSpec struct {
	Connector string
	Vendor    string
	Product   string
	Serial    string
}

type mutterMonitorMode struct {
	ID              string
	Width           int32
	Height          int32
	RefreshRate     float64
	PreferredScale  float64
	SupportedScales []float64
	Props           map[string]dbus.Variant
}

type mutterMonitor struct {
	Spec  mutterMonitorSpec
	Modes []mutterMonitorMode
	Props map[string]dbus.Variant
}

type mutterLogicalMonitor struct {
	X         int32
	Y         int32
	Scale     float64
	Transform uint32
	Primary   bool
	Monitors  []mutterMonitorSpec
	Props     map[string]dbus.Variant
}

// DBusDisplayBackend implements DisplaySystemBackend on Ubuntu GNOME (Wayland & X11)
// using org.gnome.Mutter.DisplayConfig, org.gnome.SettingsDaemon.Color, gsettings,
// and fallbacks to SettingsDaemon.Power.Screen and /sys/class/backlight.
type DBusDisplayBackend struct {
	mu           sync.Mutex
	conn         *dbus.Conn
	backlightDir string // defaults to "/sys/class/backlight"; overridable in tests

	gammaOpMu    sync.Mutex
	gammaMu      sync.Mutex
	gammaBaseLUT map[string]gammaLUT
	gammaPercent map[string]int
}

func NewDBusDisplayBackend() *DBusDisplayBackend {
	return &DBusDisplayBackend{
		backlightDir: "/sys/class/backlight",
		gammaBaseLUT: make(map[string]gammaLUT),
		gammaPercent: make(map[string]int),
	}
}

func (b *DBusDisplayBackend) getConn() (*dbus.Conn, error) {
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

func (b *DBusDisplayBackend) resetConn(failed *dbus.Conn) {
	b.mu.Lock()
	if b.conn != nil && (failed == nil || b.conn == failed) {
		_ = b.conn.Close()
		b.conn = nil
	}
	b.mu.Unlock()
}

func (b *DBusDisplayBackend) Close() error {
	b.mu.Lock()
	conn := b.conn
	b.conn = nil
	b.mu.Unlock()
	if conn != nil {
		return conn.Close()
	}
	return nil
}

func (b *DBusDisplayBackend) GetMonitors(ctx context.Context) ([]MonitorDescriptor, error) {
	conn, err := b.getConn()
	if err != nil {
		return nil, err
	}
	obj := conn.Object(mutterDisplayBus, mutterDisplayPath)

	var serial uint32
	var monitors []mutterMonitor
	var logical []mutterLogicalMonitor
	var props map[string]dbus.Variant

	call := obj.CallWithContext(ctx, mutterDisplayIface+".GetCurrentState", 0)
	if err := call.Store(&serial, &monitors, &logical, &props); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return nil, fmt.Errorf("mutter GetCurrentState: %w", err)
	}

	type logicalPos struct {
		x       int
		y       int
		primary bool
	}
	activeConnectors := make(map[string]logicalPos)
	for _, lm := range logical {
		for _, spec := range lm.Monitors {
			activeConnectors[spec.Connector] = logicalPos{
				x:       int(lm.X),
				y:       int(lm.Y),
				primary: lm.Primary,
			}
		}
	}

	result := make([]MonitorDescriptor, 0, len(monitors))
	for _, m := range monitors {
		isBuiltin := variantBool(m.Props["is-builtin"])
		displayName := strings.TrimSpace(variantString(m.Props["display-name"]))
		pos, isActive := activeConnectors[m.Spec.Connector]
		result = append(result, MonitorDescriptor{
			Connector:   m.Spec.Connector,
			Vendor:      m.Spec.Vendor,
			Product:     m.Spec.Product,
			Serial:      m.Spec.Serial,
			DisplayName: displayName,
			IsBuiltin:   isBuiltin,
			Active:      isActive,
			X:           pos.x,
			Y:           pos.y,
			Primary:     pos.primary,
		})
	}
	return result, nil
}

func (b *DBusDisplayBackend) getMutterBacklights(ctx context.Context) (uint32, []BuiltinBacklightSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return 0, nil, err
	}
	obj := conn.Object(mutterDisplayBus, mutterDisplayPath)
	var v dbus.Variant
	if err := obj.CallWithContext(ctx, dbusPropsIface+".Get", 0, mutterDisplayIface, "Backlight").Store(&v); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return 0, nil, err
	}
	return parseMutterBacklightVariant(v)
}

func parseMutterBacklightVariant(v dbus.Variant) (uint32, []BuiltinBacklightSnapshot, error) {
	tuple, ok := v.Value().([]interface{})
	if !ok || len(tuple) < 2 {
		return 0, nil, fmt.Errorf("unexpected Backlight variant shape %T", v.Value())
	}

	var serial uint32
	switch s := tuple[0].(type) {
	case uint32:
		serial = s
	case int32:
		if s >= 0 {
			serial = uint32(s)
		}
	default:
		return 0, nil, fmt.Errorf("unexpected Backlight serial type %T", tuple[0])
	}

	rawEntries, ok := tuple[1].([]map[string]dbus.Variant)
	if !ok {
		return serial, nil, fmt.Errorf("unexpected Backlight entries type %T", tuple[1])
	}

	snaps := make([]BuiltinBacklightSnapshot, 0, len(rawEntries))
	for _, entry := range rawEntries {
		connector := strings.TrimSpace(variantString(entry["connector"]))
		active := variantBool(entry["active"])
		minVal, okMin := variantInt64(entry["min"])
		maxVal, okMax := variantInt64(entry["max"])
		curVal, okCur := variantInt64(entry["value"])
		if !okMin {
			minVal = 0
		}
		available := active && okMax && okCur && maxVal > minVal
		snaps = append(snaps, BuiltinBacklightSnapshot{
			Connector: connector,
			Active:    active,
			Min:       int(minVal),
			Max:       int(maxVal),
			Value:     int(curVal),
			Backend:   "mutter",
			Available: available,
		})
	}
	return serial, snaps, nil
}

func (b *DBusDisplayBackend) GetBuiltinBacklights(ctx context.Context) ([]BuiltinBacklightSnapshot, error) {
	// 1. Primary: Mutter DisplayConfig Backlight property (GNOME 48+ / Ubuntu 26.04 Wayland).
	if _, snaps, err := b.getMutterBacklights(ctx); err == nil && len(snaps) > 0 {
		return snaps, nil
	}

	// 2. Fallback: org.gnome.SettingsDaemon.Power.Screen.Brightness (older GNOME).
	if snap, err := b.getGsdPowerBacklight(ctx); err == nil {
		return []BuiltinBacklightSnapshot{snap}, nil
	}

	// 3. Fallback: /sys/class/backlight/*
	return b.getSysfsBacklights()
}

func (b *DBusDisplayBackend) SetBuiltinBrightness(ctx context.Context, connector string, percent int) error {
	clamped := clampInt(percent, 0, 100)

	// 1. Primary: Mutter DisplayConfig SetBacklight (with 1 retry on stale serial).
	if err := b.setMutterBrightness(ctx, connector, clamped); err == nil {
		return nil
	}

	// 2. Fallback: org.gnome.SettingsDaemon.Power.Screen.Brightness.
	if err := b.setGsdPowerBrightness(ctx, clamped); err == nil {
		return nil
	}

	// 3. Fallback: systemd-logind / sysfs backlight.
	return b.setSysfsBrightness(ctx, connector, clamped)
}

func (b *DBusDisplayBackend) setMutterBrightness(ctx context.Context, connector string, percent int) error {
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		conn, err := b.getConn()
		if err != nil {
			return err
		}
		obj := conn.Object(mutterDisplayBus, mutterDisplayPath)

		serial, snaps, err := b.getMutterBacklights(ctx)
		if err != nil {
			return err
		}
		var target *BuiltinBacklightSnapshot
		for i := range snaps {
			if snaps[i].Connector == connector || (connector == "" && snaps[i].Active) {
				target = &snaps[i]
				break
			}
		}
		if target == nil {
			return fmt.Errorf("mutter backlight connector %q not found", connector)
		}
		rawVal := percentToRaw(percent, target.Min, target.Max)
		call := obj.CallWithContext(ctx, mutterDisplayIface+".SetBacklight", 0, serial, target.Connector, int32(rawVal))
		if call.Err == nil {
			return nil
		}
		lastErr = call.Err
		if !conn.Connected() {
			b.resetConn(conn)
		}
	}
	return lastErr
}

func (b *DBusDisplayBackend) getGsdPowerBacklight(ctx context.Context) (BuiltinBacklightSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return BuiltinBacklightSnapshot{}, err
	}
	obj := conn.Object(gsdPowerBus, gsdPowerPath)
	var v dbus.Variant
	if err := obj.CallWithContext(ctx, dbusPropsIface+".Get", 0, gsdPowerScreenIface, "Brightness").Store(&v); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return BuiltinBacklightSnapshot{}, err
	}
	val, ok := variantInt64(v)
	if !ok || val < 0 {
		return BuiltinBacklightSnapshot{}, fmt.Errorf("gsd power screen brightness unavailable")
	}
	return BuiltinBacklightSnapshot{
		Connector: "builtin",
		Active:    true,
		Min:       0,
		Max:       100,
		Value:     clampInt(int(val), 0, 100),
		Backend:   "gsd_power",
		Available: true,
	}, nil
}

func (b *DBusDisplayBackend) setGsdPowerBrightness(ctx context.Context, percent int) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}
	obj := conn.Object(gsdPowerBus, gsdPowerPath)
	call := obj.CallWithContext(
		ctx,
		dbusPropsIface+".Set",
		0,
		gsdPowerScreenIface,
		"Brightness",
		dbus.MakeVariant(int32(percent)),
	)
	if call.Err != nil && !conn.Connected() {
		b.resetConn(conn)
	}
	return call.Err
}

func (b *DBusDisplayBackend) getSysfsBacklights() ([]BuiltinBacklightSnapshot, error) {
	dir := b.backlightDir
	if dir == "" {
		dir = "/sys/class/backlight"
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	snaps := make([]BuiltinBacklightSnapshot, 0, len(entries))
	for _, entry := range entries {
		base := filepath.Join(dir, entry.Name())
		maxVal, errMax := readSysfsInt(filepath.Join(base, "max_brightness"))
		curVal, errCur := readSysfsInt(filepath.Join(base, "brightness"))
		if errMax != nil || errCur != nil || maxVal <= 0 {
			continue
		}
		minSafe := int(math.Round(float64(maxVal) * 0.01))
		if minSafe < 1 {
			minSafe = 1
		}
		snaps = append(snaps, BuiltinBacklightSnapshot{
			Connector: entry.Name(),
			Active:    true,
			Min:       minSafe,
			Max:       maxVal,
			Value:     curVal,
			Backend:   "sysfs",
			Available: true,
		})
	}
	if len(snaps) == 0 {
		return nil, fmt.Errorf("no sysfs backlight devices found")
	}
	return snaps, nil
}

func (b *DBusDisplayBackend) setSysfsBrightness(ctx context.Context, connector string, percent int) error {
	snaps, err := b.getSysfsBacklights()
	if err != nil {
		return err
	}
	target := snaps[0]
	for _, s := range snaps {
		if s.Connector == connector {
			target = s
			break
		}
	}
	rawVal := percentToRaw(percent, target.Min, target.Max)

	// Try systemd-logind SetBrightness over system bus first (works without root on Ubuntu).
	if sysConn, err := dbus.ConnectSystemBus(); err == nil {
		defer sysConn.Close()
		sessionObj := sysConn.Object("org.freedesktop.login1", dbus.ObjectPath("/org/freedesktop/login1/session/auto"))
		call := sessionObj.CallWithContext(
			ctx,
			"org.freedesktop.login1.Session.SetBrightness",
			0,
			"backlight",
			target.Connector,
			uint32(rawVal),
		)
		if call.Err == nil {
			return nil
		}
	}

	// Direct sysfs write fallback (works if udev grants video group write access).
	dir := b.backlightDir
	if dir == "" {
		dir = "/sys/class/backlight"
	}
	f, err := os.OpenFile(filepath.Join(dir, target.Connector, "brightness"), os.O_WRONLY, 0)
	if err != nil {
		return err
	}
	defer f.Close()
	_, err = f.WriteString(strconv.Itoa(rawVal))
	return err
}

func readSysfsInt(path string) (int, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return 0, err
	}
	return strconv.Atoi(strings.TrimSpace(string(raw)))
}

// GetNightLight reads GNOME Night Light state from org.gnome.SettingsDaemon.Color + gsettings.
func (b *DBusDisplayBackend) GetNightLight(ctx context.Context) (NightLightSnapshot, error) {
	snap := NightLightSnapshot{
		Temperature: nightLightDefaultTemp,
	}

	// Check Mutter NightLightSupported and SettingsDaemon.Color properties.
	mutterUnsupported := false
	if conn, err := b.getConn(); err == nil {
		mutterObj := conn.Object(mutterDisplayBus, mutterDisplayPath)
		var supportedVar dbus.Variant
		if err := mutterObj.CallWithContext(ctx, dbusPropsIface+".Get", 0, mutterDisplayIface, "NightLightSupported").Store(&supportedVar); err == nil {
			supported := variantBool(supportedVar)
			snap.Supported = supported
			if !supported {
				mutterUnsupported = true
			}
		} else if !conn.Connected() {
			b.resetConn(conn)
		}

		colorObj := conn.Object(gsdColorBus, gsdColorPath)
		var colorProps map[string]dbus.Variant
		if err := colorObj.CallWithContext(ctx, dbusPropsIface+".GetAll", 0, gsdColorIface).Store(&colorProps); err == nil {
			if !mutterUnsupported {
				snap.Supported = true
			}
			snap.Active = variantBool(colorProps["NightLightActive"])
			if t, ok := variantInt64(colorProps["Temperature"]); ok && t > 0 {
				snap.Temperature = int(t)
			}
		} else if !conn.Connected() {
			b.resetConn(conn)
		}
	}

	// Read gsettings keys for enabled, configured target temperature, and schedule.
	if enabled, err := gsettingsGetBool(ctx, gsettingsColorSchema, "night-light-enabled"); err == nil {
		snap.Enabled = enabled
		if !mutterUnsupported {
			snap.Supported = true
		}
	}
	if temp, err := gsettingsGetUint(ctx, gsettingsColorSchema, "night-light-temperature"); err == nil && temp > 0 {
		snap.Temperature = temp
	}
	if auto, err := gsettingsGetBool(ctx, gsettingsColorSchema, "night-light-schedule-automatic"); err == nil {
		snap.Schedule.Automatic = auto
	}
	if from, err := gsettingsGetFloat(ctx, gsettingsColorSchema, "night-light-schedule-from"); err == nil && !math.IsNaN(from) && !math.IsInf(from, 0) {
		snap.Schedule.From = math.Max(0, math.Min(24, from))
	}
	if to, err := gsettingsGetFloat(ctx, gsettingsColorSchema, "night-light-schedule-to"); err == nil && !math.IsNaN(to) && !math.IsInf(to, 0) {
		snap.Schedule.To = math.Max(0, math.Min(24, to))
	}

	if !snap.Supported {
		return snap, fmt.Errorf("gnome night light unavailable")
	}
	return snap, nil
}

func (b *DBusDisplayBackend) SetNightLightEnabled(ctx context.Context, enabled bool) error {
	val := "false"
	if enabled {
		val = "true"
	}
	return gsettingsSet(ctx, gsettingsColorSchema, "night-light-enabled", val)
}

func (b *DBusDisplayBackend) SetNightLightTemperature(ctx context.Context, temperature int) error {
	clamped := clampInt(temperature, nightLightMinTemp, nightLightMaxTemp)
	return gsettingsSet(ctx, gsettingsColorSchema, "night-light-temperature", strconv.Itoa(clamped))
}

func (b *DBusDisplayBackend) SetNightLightSchedule(ctx context.Context, schedule NightLightSchedule) error {
	sanitized, ok := sanitizeNightLightSchedule(schedule)
	if !ok {
		return fmt.Errorf("invalid night light schedule bounds")
	}
	autoStr := "false"
	if sanitized.Automatic {
		autoStr = "true"
	}
	if err := gsettingsSet(ctx, gsettingsColorSchema, "night-light-schedule-automatic", autoStr); err != nil {
		return err
	}
	// Values are strictly bounded in [0, 24] so formatted strings can never begin with '-'.
	fromStr := strconv.FormatFloat(sanitized.From, 'f', 2, 64)
	toStr := strconv.FormatFloat(sanitized.To, 'f', 2, 64)
	if err := gsettingsSet(ctx, gsettingsColorSchema, "night-light-schedule-from", fromStr); err != nil {
		return err
	}
	return gsettingsSet(ctx, gsettingsColorSchema, "night-light-schedule-to", toStr)
}

func (b *DBusDisplayBackend) ClearNightLightDisabledUntilTomorrow(ctx context.Context) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}
	obj := conn.Object(gsdColorBus, gsdColorPath)
	call := obj.CallWithContext(
		ctx,
		dbusPropsIface+".Set",
		0,
		gsdColorIface,
		"DisabledUntilTomorrow",
		dbus.MakeVariant(false),
	)
	if call.Err != nil && !conn.Connected() {
		b.resetConn(conn)
	}
	return call.Err
}

// Subscribe listens for Mutter DisplayConfig and GNOME SettingsDaemon.Color D-Bus signals
// over a dedicated private session bus connection (zero polling).
func (b *DBusDisplayBackend) Subscribe(ctx context.Context, onEvent func(DisplayEventKind)) error {
	conn, err := dbus.SessionBusPrivate()
	if err != nil {
		return fmt.Errorf("private session bus: %w", err)
	}
	defer conn.Close()

	if err := conn.Auth(nil); err != nil {
		return fmt.Errorf("dbus auth: %w", err)
	}
	if err := conn.Hello(); err != nil {
		return fmt.Errorf("dbus hello: %w", err)
	}

	rules := [][]dbus.MatchOption{
		{
			dbus.WithMatchObjectPath(mutterDisplayPath),
			dbus.WithMatchInterface(mutterDisplayIface),
			dbus.WithMatchMember("MonitorsChanged"),
		},
		{
			dbus.WithMatchObjectPath(mutterDisplayPath),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
		},
		{
			dbus.WithMatchObjectPath(gsdColorPath),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
		},
		{
			dbus.WithMatchObjectPath(gsdPowerPath),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
		},
	}

	for _, rule := range rules {
		if err := conn.AddMatchSignalContext(ctx, rule...); err != nil {
			return fmt.Errorf("add dbus display match signal: %w", err)
		}
	}

	sigCh := make(chan *dbus.Signal, 32)
	conn.Signal(sigCh)
	defer conn.RemoveSignal(sigCh)

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case sig, ok := <-sigCh:
			if !ok {
				return fmt.Errorf("dbus display signal channel closed")
			}
			if sig == nil {
				continue
			}
			switch sig.Name {
			case mutterDisplayIface + ".MonitorsChanged":
				onEvent(DisplayEventMonitorsChanged)
			case dbusPropsIface + ".PropertiesChanged":
				if len(sig.Body) >= 1 {
					iface, _ := sig.Body[0].(string)
					switch iface {
					case mutterDisplayIface, gsdPowerScreenIface:
						onEvent(DisplayEventBacklightChanged)
					case gsdColorIface:
						onEvent(DisplayEventNightLightChanged)
					}
				}
			}
		}
	}
}

func gsettingsGetRaw(ctx context.Context, schema, key string) (string, error) {
	cmd := exec.CommandContext(ctx, "gsettings", "get", schema, key)
	out, err := cmd.Output()
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(string(out)), nil
}

func gsettingsGetBool(ctx context.Context, schema, key string) (bool, error) {
	raw, err := gsettingsGetRaw(ctx, schema, key)
	if err != nil {
		return false, err
	}
	switch strings.ToLower(raw) {
	case "true":
		return true, nil
	case "false":
		return false, nil
	default:
		return false, fmt.Errorf("unexpected bool value %q for %s.%s", raw, schema, key)
	}
}

func gsettingsGetUint(ctx context.Context, schema, key string) (int, error) {
	raw, err := gsettingsGetRaw(ctx, schema, key)
	if err != nil {
		return 0, err
	}
	// gsettings prints e.g. "uint32 2700"
	fields := strings.Fields(raw)
	if len(fields) == 0 {
		return 0, fmt.Errorf("empty uint value for %s.%s", schema, key)
	}
	val, err := strconv.ParseUint(fields[len(fields)-1], 10, 32)
	if err != nil {
		return 0, err
	}
	return int(val), nil
}

func gsettingsGetFloat(ctx context.Context, schema, key string) (float64, error) {
	raw, err := gsettingsGetRaw(ctx, schema, key)
	if err != nil {
		return 0, err
	}
	fields := strings.Fields(raw)
	if len(fields) == 0 {
		return 0, fmt.Errorf("empty float value for %s.%s", schema, key)
	}
	return strconv.ParseFloat(fields[len(fields)-1], 64)
}

func gsettingsSet(ctx context.Context, schema, key, value string) error {
	cmd := exec.CommandContext(ctx, "gsettings", "set", schema, key, value)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("gsettings set %s %s %s: %w: %s", schema, key, value, err, strings.TrimSpace(string(out)))
	}
	return nil
}
