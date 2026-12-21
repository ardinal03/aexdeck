package main

import (
	"context"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/config"
	"aexdeck/internal/extmanager"
	"aexdeck/internal/extsdk"
)

type checkStatus string

const (
	statusOK   checkStatus = "OK"
	statusWarn checkStatus = "WARN"
	statusFail checkStatus = "FAIL"
)

type doctorCheck struct {
	Name   string
	Status checkStatus
	Detail string
	Hint   string
}

type doctorDeps struct {
	getenv       func(string) string
	lookPath     func(string) (string, error)
	runCmd       func(ctx context.Context, name string, args ...string) (string, error)
	readFile     func(string) ([]byte, error)
	glob         func(string) ([]string, error)
	openRW       func(string) error
	hasExtension func(id string) bool
	extCheck     func() doctorCheck
}

func defaultDoctorDeps(cfg config.Config) doctorDeps {
	discovered, scanWarnings := extmanager.ScanDirsWithWarnings(
		extmanager.DefaultSystemDir(cfg.Development),
		extmanager.DefaultUserDir(cfg.DataDir),
		cfg.Development,
	)
	prefs, _ := extmanager.NewPrefStore(cfg.ConfigDir)
	installed := make(map[string]bool)
	var validIDs []string
	var invalidNotes []string
	for _, d := range discovered {
		if d.ValidationErr != "" {
			invalidNotes = append(invalidNotes, fmt.Sprintf("%s (%s)", extsdk.SanitizeText(d.Manifest.ID, 64), extsdk.SanitizeText(d.ValidationErr, 120)))
			continue
		}
		if prefs != nil {
			if p, ok := prefs.Get(d.Manifest.ID); ok && p.Enabled != nil && !*p.Enabled {
				continue
			}
		}
		installed[d.Manifest.ID] = true
		validIDs = append(validIDs, d.Manifest.ID)
	}
	return doctorDeps{
		getenv:   os.Getenv,
		lookPath: exec.LookPath,
		runCmd: func(ctx context.Context, name string, args ...string) (string, error) {
			out, err := exec.CommandContext(ctx, name, args...).CombinedOutput()
			return string(out), err
		},
		readFile: os.ReadFile,
		glob:     filepath.Glob,
		openRW: func(path string) error {
			f, err := os.OpenFile(path, os.O_RDWR, 0)
			if err != nil {
				return err
			}
			return f.Close()
		},
		hasExtension: func(id string) bool {
			return installed[id]
		},
		extCheck: func() doctorCheck {
			if len(invalidNotes) > 0 || len(scanWarnings) > 0 {
				var parts []string
				if len(invalidNotes) > 0 {
					parts = append(parts, "invalid: "+strings.Join(invalidNotes, "; "))
				}
				if len(scanWarnings) > 0 {
					parts = append(parts, extsdk.SanitizeText(strings.Join(scanWarnings, "; "), 240))
				}
				return doctorCheck{
					Name:   "Extensions",
					Status: statusWarn,
					Detail: fmt.Sprintf("%d active; %s", len(validIDs), strings.Join(parts, " | ")),
					Hint:   "Run 'aexdeck ext list' or fix extension directory permissions.",
				}
			}
			if len(validIDs) == 0 {
				return doctorCheck{
					Name:   "Extensions",
					Status: statusOK,
					Detail: "0 active (Core-only mode)",
				}
			}
			return doctorCheck{
				Name:   "Extensions",
				Status: statusOK,
				Detail: fmt.Sprintf("%d active (%s)", len(validIDs), strings.Join(validIDs, ", ")),
			}
		},
	}
}

func runDoctor(w io.Writer, cfg config.Config, deps doctorDeps) int {
	udpPort := 8444
	mode := "production"
	if cfg.Development {
		udpPort = 18444
		mode = "development"
	}

	fmt.Fprintf(w, "%s\n", buildinfo.Summary())
	fmt.Fprintf(w, "Mode: %s | TCP port: %d | UDP port: %d\n", mode, cfg.HTTPSPort, udpPort)
	fmt.Fprintf(w, "Data dir: %s | Log: %s\n\n", cfg.DataDir, cfg.LogFile)

	checks := []doctorCheck{
		checkDesktopSession(deps),
		checkPipeWireAudio(deps),
		checkAvahi(deps),
		checkFirewall(deps, cfg.HTTPSPort, udpPort),
	}
	if deps.extCheck != nil {
		checks = append(checks, deps.extCheck())
	}
	if deps.hasExtension == nil || deps.hasExtension("quickfocus") {
		checks = append(checks, checkQuickFocusBridge(deps, cfg.Development))
	}
	if deps.hasExtension == nil || deps.hasExtension("display") {
		checks = append(checks, checkDDCUtil(deps))
	}
	if deps.hasExtension == nil || deps.hasExtension("power") {
		checks = append(checks, checkFanControl(deps))
	}
	if deps.hasExtension == nil || deps.hasExtension("battery") {
		checks = append(checks, checkBlueZBattery(deps))
	}

	failures := 0
	warnings := 0
	for _, c := range checks {
		switch c.Status {
		case statusFail:
			failures++
		case statusWarn:
			warnings++
		}
		fmt.Fprintf(w, "[%-4s] %-22s %s\n", c.Status, c.Name, c.Detail)
		if c.Hint != "" {
			fmt.Fprintf(w, "       hint: %s\n", c.Hint)
		}
	}

	fmt.Fprintf(w, "\nSummary: %d failed, %d warnings\n", failures, warnings)
	if failures > 0 {
		return 1
	}
	return 0
}

func checkDesktopSession(deps doctorDeps) doctorCheck {
	dbusAddr := deps.getenv("DBUS_SESSION_BUS_ADDRESS")
	wayland := deps.getenv("WAYLAND_DISPLAY")
	x11 := deps.getenv("DISPLAY")
	if dbusAddr == "" {
		return doctorCheck{
			Name:   "Desktop Session",
			Status: statusFail,
			Detail: "DBUS_SESSION_BUS_ADDRESS is not set",
			Hint:   "Run inside your Ubuntu desktop user session (or via systemctl --user).",
		}
	}
	if wayland == "" && x11 == "" {
		return doctorCheck{
			Name:   "Desktop Session",
			Status: statusWarn,
			Detail: "D-Bus present, but neither WAYLAND_DISPLAY nor DISPLAY is set",
			Hint:   "GTK3 tray icon requires an active graphical session.",
		}
	}
	display := wayland
	if display == "" {
		display = x11
	}
	return doctorCheck{
		Name:   "Desktop Session",
		Status: statusOK,
		Detail: fmt.Sprintf("Session D-Bus active (display=%s)", display),
	}
}

func checkPipeWireAudio(deps doctorDeps) doctorCheck {
	if _, err := deps.lookPath("pactl"); err != nil {
		return doctorCheck{
			Name:   "Audio (PipeWire/PA)",
			Status: statusFail,
			Detail: "pactl not found in PATH",
			Hint:   "Install pulseaudio-utils: sudo apt install pulseaudio-utils",
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	out, err := deps.runCmd(ctx, "pactl", "info")
	if err != nil {
		return doctorCheck{
			Name:   "Audio (PipeWire/PA)",
			Status: statusWarn,
			Detail: "pactl present but audio server did not respond",
			Hint:   "Ensure PipeWire/PulseAudio user service is running.",
		}
	}
	server := "connected"
	for _, line := range strings.Split(out, "\n") {
		if strings.HasPrefix(line, "Server Name:") {
			server = strings.TrimSpace(strings.TrimPrefix(line, "Server Name:"))
			break
		}
	}
	return doctorCheck{
		Name:   "Audio (PipeWire/PA)",
		Status: statusOK,
		Detail: server,
	}
}

func checkAvahi(deps doctorDeps) doctorCheck {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	if _, err := deps.lookPath("systemctl"); err == nil {
		out, err := deps.runCmd(ctx, "systemctl", "is-active", "avahi-daemon")
		if err == nil && strings.TrimSpace(out) == "active" {
			return doctorCheck{
				Name:   "mDNS (Avahi)",
				Status: statusOK,
				Detail: "avahi-daemon is active",
			}
		}
	}
	return doctorCheck{
		Name:   "mDNS (Avahi)",
		Status: statusWarn,
		Detail: "avahi-daemon not active (UDP LAN fallback still works)",
		Hint:   "Enable with: sudo systemctl enable --now avahi-daemon",
	}
}

func checkDDCUtil(deps doctorDeps) doctorCheck {
	if _, err := deps.lookPath("ddcutil"); err != nil {
		return doctorCheck{
			Name:   "External Display DDC",
			Status: statusWarn,
			Detail: "ddcutil not installed (optional; software gamma fallback available)",
			Hint:   "Install with: sudo apt install ddcutil",
		}
	}
	devs, _ := deps.glob("/dev/i2c-*")
	if len(devs) == 0 {
		return doctorCheck{
			Name:   "External Display DDC",
			Status: statusWarn,
			Detail: "ddcutil installed, but no /dev/i2c-* devices found",
			Hint:   "Load i2c-dev module: sudo modprobe i2c-dev",
		}
	}
	writable := 0
	for _, d := range devs {
		if deps.openRW(d) == nil {
			writable++
		}
	}
	if writable == 0 {
		return doctorCheck{
			Name:   "External Display DDC",
			Status: statusWarn,
			Detail: fmt.Sprintf("found %d /dev/i2c-* buses, none writable by current user", len(devs)),
			Hint:   "Run: sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh",
		}
	}
	return doctorCheck{
		Name:   "External Display DDC",
		Status: statusOK,
		Detail: fmt.Sprintf("ddcutil ready (%d/%d i2c buses writable)", writable, len(devs)),
	}
}

func checkFanControl(deps doctorDeps) doctorCheck {
	matches, _ := deps.glob("/sys/class/hwmon/hwmon*/pwm1_enable")
	if len(matches) == 0 {
		return doctorCheck{
			Name:   "Fan Boost (hwmon)",
			Status: statusWarn,
			Detail: "no hwmon pwm1_enable interface exposed by kernel (optional)",
		}
	}
	for _, p := range matches {
		if deps.openRW(p) == nil {
			return doctorCheck{
				Name:   "Fan Boost (hwmon)",
				Status: statusOK,
				Detail: fmt.Sprintf("writable (%s)", p),
			}
		}
	}
	return doctorCheck{
		Name:   "Fan Boost (hwmon)",
		Status: statusWarn,
		Detail: fmt.Sprintf("detected %s but not writable by current user", matches[0]),
		Hint:   "Run: sudo /usr/share/aexdeck/scripts/setup-fan-control.sh",
	}
}

func checkBlueZBattery(deps doctorDeps) doctorCheck {
	data, err := deps.readFile("/etc/bluetooth/main.conf")
	if err != nil {
		return doctorCheck{
			Name:   "Bluetooth Battery",
			Status: statusWarn,
			Detail: "unable to read /etc/bluetooth/main.conf (optional)",
		}
	}
	for _, line := range strings.Split(string(data), "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(trimmed, "#") {
			continue
		}
		if strings.ReplaceAll(trimmed, " ", "") == "Experimental=true" {
			return doctorCheck{
				Name:   "Bluetooth Battery",
				Status: statusOK,
				Detail: "BlueZ Experimental=true enabled",
			}
		}
	}
	return doctorCheck{
		Name:   "Bluetooth Battery",
		Status: statusWarn,
		Detail: "BlueZ Experimental flag not enabled (optional, improves BT headset battery reporting)",
		Hint:   "Run: sudo /usr/share/aexdeck/scripts/setup-bluez-battery.sh",
	}
}

func checkFirewall(deps doctorDeps, tcpPort, udpPort int) doctorCheck {
	if _, err := deps.lookPath("ufw"); err != nil {
		return doctorCheck{
			Name:   "Firewall (UFW)",
			Status: statusOK,
			Detail: "ufw not installed",
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	out, err := deps.runCmd(ctx, "ufw", "status")
	if err != nil {
		return doctorCheck{
			Name:   "Firewall (UFW)",
			Status: statusWarn,
			Detail: "ufw present (run `sudo ufw status` to verify LAN ports are allowed)",
			Hint:   fmt.Sprintf("If UFW is active, allow TCP %d and UDP %d on your LAN.", tcpPort, udpPort),
		}
	}
	lower := strings.ToLower(out)
	if strings.Contains(lower, "status: inactive") {
		return doctorCheck{
			Name:   "Firewall (UFW)",
			Status: statusOK,
			Detail: "ufw inactive",
		}
	}
	tcpOK, udpOK := ufwAllowsPorts(out, tcpPort, udpPort)
	if tcpOK && udpOK {
		return doctorCheck{
			Name:   "Firewall (UFW)",
			Status: statusOK,
			Detail: fmt.Sprintf("ufw active with rules allowing %d/tcp and %d/udp", tcpPort, udpPort),
		}
	}
	return doctorCheck{
		Name:   "Firewall (UFW)",
		Status: statusWarn,
		Detail: "ufw active; verify LAN rules for AEXDeck ports",
		Hint:   fmt.Sprintf("Allow with: sudo ufw allow %d/tcp && sudo ufw allow %d/udp", tcpPort, udpPort),
	}
}

func ufwAllowsPorts(statusOutput string, tcpPort, udpPort int) (tcpOK bool, udpOK bool) {
	tcpWithProto := fmt.Sprintf("%d/tcp", tcpPort)
	tcpBare := fmt.Sprintf("%d", tcpPort)
	udpWithProto := fmt.Sprintf("%d/udp", udpPort)
	udpBare := fmt.Sprintf("%d", udpPort)

	for _, line := range strings.Split(statusOutput, "\n") {
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		portToken := strings.ToLower(fields[0])
		actionIdx := 1
		if strings.EqualFold(fields[1], "(v6)") {
			actionIdx = 2
		}
		if actionIdx >= len(fields) {
			continue
		}
		if !strings.EqualFold(fields[actionIdx], "ALLOW") {
			continue
		}
		if actionIdx+1 < len(fields) && strings.EqualFold(fields[actionIdx+1], "OUT") {
			continue
		}
		if portToken == tcpWithProto || portToken == tcpBare {
			tcpOK = true
		}
		if portToken == udpWithProto || portToken == udpBare {
			udpOK = true
		}
	}
	return tcpOK, udpOK
}

func checkQuickFocusBridge(deps doctorDeps, development bool) doctorCheck {
	hintCmd := "/usr/share/aexdeck/scripts/setup-quick-focus.sh"
	if development {
		hintCmd = "./scripts/setup-quick-focus.sh"
	}
	if _, err := deps.lookPath("gdbus"); err != nil {
		return doctorCheck{
			Name:   "Quick Focus Bridge",
			Status: statusWarn,
			Detail: "gdbus not found; unable to probe com.aexdeck.WindowBridge",
			Hint:   fmt.Sprintf("Run: %s", hintCmd),
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	out, err := deps.runCmd(
		ctx,
		"gdbus", "call", "--session",
		"--dest", "com.aexdeck.WindowBridge",
		"--object-path", "/com/aexdeck/WindowBridge",
		"--method", "com.aexdeck.WindowBridge.GetVersion",
	)
	if err != nil {
		return doctorCheck{
			Name:   "Quick Focus Bridge",
			Status: statusWarn,
			Detail: "com.aexdeck.WindowBridge not active on Session D-Bus",
			Hint:   fmt.Sprintf("Run %s (then log out -> log in once on Wayland).", hintCmd),
		}
	}
	ver := strings.TrimSpace(out)
	ver = strings.TrimPrefix(ver, "(")
	ver = strings.TrimSuffix(ver, ")")
	ver = strings.TrimSuffix(ver, ",")
	ver = strings.Trim(ver, "'\" ")
	if ver == "" {
		ver = "active"
	} else {
		ver = "v" + ver
	}
	return doctorCheck{
		Name:   "Quick Focus Bridge",
		Status: statusOK,
		Detail: fmt.Sprintf("GNOME Shell extension active (%s)", ver),
	}
}
