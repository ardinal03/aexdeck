package main

import (
	"bytes"
	"context"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"aexdeck/internal/config"
	"aexdeck/internal/singleinstance"
)

func TestParseCLIArgs(t *testing.T) {
	if got := parseCLIArgs(nil); got.action != actionRun || got.debug || got.background {
		t.Fatalf("unexpected default opts: %+v", got)
	}
	if got := parseCLIArgs([]string{"--version"}); got.action != actionVersion {
		t.Fatalf("expected actionVersion, got %+v", got)
	}
	if got := parseCLIArgs([]string{"doctor"}); got.action != actionDoctor {
		t.Fatalf("expected actionDoctor, got %+v", got)
	}
	if got := parseCLIArgs([]string{"--help"}); got.action != actionHelp {
		t.Fatalf("expected actionHelp, got %+v", got)
	}
	if got := parseCLIArgs([]string{"--debug"}); got.action != actionRun || !got.debug || got.background {
		t.Fatalf("expected debug run opts, got %+v", got)
	}
	if got := parseCLIArgs([]string{"--background"}); got.action != actionRun || !got.background || got.debug {
		t.Fatalf("expected background run opts, got %+v", got)
	}
	if got := parseCLIArgs([]string{"-background", "--debug"}); got.action != actionRun || !got.background || !got.debug {
		t.Fatalf("expected background+debug run opts, got %+v", got)
	}
	if got := parseCLIArgs([]string{"ext", "enable", "quickfocus"}); got.action != actionExt || len(got.extArgs) != 2 || got.extArgs[0] != "enable" || got.extArgs[1] != "quickfocus" {
		t.Fatalf("expected actionExt with args, got %+v", got)
	}

	var usage bytes.Buffer
	printUsage(&usage)
	if !strings.Contains(usage.String(), "--background") || !strings.Contains(usage.String(), "aexdeck ext") {
		t.Fatalf("expected usage to document --background and ext:\n%s", usage.String())
	}
}

func TestRunDoctorSkipsQuickFocusWhenExtensionNotInstalled(t *testing.T) {
	deps := doctorDeps{
		getenv: func(k string) string {
			if k == "DBUS_SESSION_BUS_ADDRESS" {
				return "unix:path=/run/user/1000/bus"
			}
			if k == "WAYLAND_DISPLAY" {
				return "wayland-0"
			}
			return ""
		},
		lookPath: func(name string) (string, error) {
			if name == "gdbus" {
				t.Fatalf("expected doctor not to probe gdbus when quickfocus extension is not installed")
			}
			return "/usr/bin/" + name, nil
		},
		runCmd: func(_ context.Context, name string, _ ...string) (string, error) {
			switch name {
			case "pactl":
				return "Server Name: PipeWire\n", nil
			case "systemctl":
				return "active\n", nil
			case "ufw":
				return "Status: inactive\n", nil
			default:
				return "", nil
			}
		},
		readFile:     func(string) ([]byte, error) { return []byte("Experimental=true\n"), nil },
		glob:         func(string) ([]string, error) { return []string{"/dev/mock"}, nil },
		openRW:       func(string) error { return nil },
		hasExtension: func(string) bool { return false },
	}
	var buf bytes.Buffer
	code := runDoctor(&buf, config.Config{HTTPSPort: 8443, DataDir: "/tmp/aexdeck", LogFile: "/tmp/aexdeck/a.log"}, deps)
	if code != 0 {
		t.Fatalf("expected exit 0, got %d:\n%s", code, buf.String())
	}
	for _, unexpected := range []string{"Quick Focus Bridge", "External Display DDC", "Fan Boost (hwmon)", "Bluetooth Battery"} {
		if strings.Contains(buf.String(), unexpected) {
			t.Fatalf("did not expect %q check when extensions are absent:\n%s", unexpected, buf.String())
		}
	}
}

func TestHandleExistingInstanceBackgroundVsManual(t *testing.T) {
	dir := t.TempDir()
	runtimeName := "test-aexdeck-main"

	if handleExistingInstance(dir, runtimeName, true) {
		t.Fatalf("expected background check to return false when no instance is running")
	}
	if handleExistingInstance(dir, runtimeName, false) {
		t.Fatalf("expected manual check to return false when no instance is running")
	}

	inst, err := singleinstance.Acquire(dir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire failed: %v", err)
	}
	defer func() { _ = inst.Close() }()

	var opened atomic.Int32
	openCh := make(chan struct{}, 2)
	inst.ReceiveOpen(func() {
		opened.Add(1)
		openCh <- struct{}{}
	})

	if !handleExistingInstance(dir, runtimeName, true) {
		t.Fatalf("expected background check to detect running instance")
	}
	time.Sleep(100 * time.Millisecond)
	if opened.Load() != 0 {
		t.Fatalf("background launch must not trigger ReceiveOpen")
	}

	if !handleExistingInstance(dir, runtimeName, false) {
		t.Fatalf("expected manual launch to notify running instance")
	}
	select {
	case <-openCh:
	case <-time.After(1 * time.Second):
		t.Fatalf("expected manual launch to trigger ReceiveOpen")
	}
}

func TestRotateLogIfOversized(t *testing.T) {
	dir := t.TempDir()
	logPath := filepath.Join(dir, "application.log")

	// Small file should not rotate.
	if err := os.WriteFile(logPath, []byte("small"), 0600); err != nil {
		t.Fatal(err)
	}
	rotateLogIfOversized(logPath, 1024)
	if _, err := os.Stat(logPath + ".1"); !os.IsNotExist(err) {
		t.Fatalf("small log file should not have rotated")
	}

	// Oversized file should rotate to .1 with 0600 mode.
	big := bytes.Repeat([]byte("x"), 2048)
	if err := os.WriteFile(logPath, big, 0600); err != nil {
		t.Fatal(err)
	}
	rotateLogIfOversized(logPath, 1024)
	if _, err := os.Stat(logPath); !os.IsNotExist(err) {
		t.Fatalf("original oversized log should have been renamed")
	}
	info, err := os.Stat(logPath + ".1")
	if err != nil {
		t.Fatalf("expected rotated backup log: %v", err)
	}
	if info.Mode().Perm() != 0600 {
		t.Fatalf("rotated backup mode = %o, want 0600", info.Mode().Perm())
	}
}

func TestRunDoctorAllHealthy(t *testing.T) {
	deps := doctorDeps{
		getenv: func(k string) string {
			switch k {
			case "DBUS_SESSION_BUS_ADDRESS":
				return "unix:path=/run/user/1000/bus"
			case "WAYLAND_DISPLAY":
				return "wayland-0"
			default:
				return ""
			}
		},
		lookPath: func(name string) (string, error) {
			return "/usr/bin/" + name, nil
		},
		runCmd: func(_ context.Context, name string, args ...string) (string, error) {
			switch name {
			case "pactl":
				return "Server Name: PulseAudio (on PipeWire 1.0.5)\n", nil
			case "systemctl":
				return "active\n", nil
			case "ufw":
				return "Status: active\n8443/tcp ALLOW IN\n8444/udp ALLOW IN\n", nil
			case "gdbus":
				return "('1',)\n", nil
			default:
				return "", nil
			}
		},
		readFile: func(path string) ([]byte, error) {
			return []byte("[General]\nExperimental = true\n"), nil
		},
		glob: func(pattern string) ([]string, error) {
			if strings.Contains(pattern, "i2c") {
				return []string{"/dev/i2c-1"}, nil
			}
			return []string{"/sys/class/hwmon/hwmon3/pwm1_enable"}, nil
		},
		openRW: func(string) error { return nil },
	}

	var buf bytes.Buffer
	code := runDoctor(&buf, config.Config{
		HTTPSPort: 8443,
		DataDir:   "/tmp/aexdeck",
		LogFile:   "/tmp/aexdeck/application.log",
	}, deps)

	if code != 0 {
		t.Fatalf("expected exit 0, got %d:\n%s", code, buf.String())
	}
	if !strings.Contains(buf.String(), "Summary: 0 failed, 0 warnings") {
		t.Fatalf("expected 0 failed 0 warnings:\n%s", buf.String())
	}
}

func TestRunDoctorMissingCriticalDeps(t *testing.T) {
	deps := doctorDeps{
		getenv:   func(string) string { return "" },
		lookPath: func(string) (string, error) { return "", errors.New("not found") },
		runCmd:   func(context.Context, string, ...string) (string, error) { return "", errors.New("fail") },
		readFile: func(string) ([]byte, error) { return nil, os.ErrNotExist },
		glob:     func(string) ([]string, error) { return nil, nil },
		openRW:   func(string) error { return os.ErrPermission },
	}

	var buf bytes.Buffer
	code := runDoctor(&buf, config.Config{
		Development: true,
		HTTPSPort:   18443,
		DataDir:     "/tmp/aexdeck-dev",
		LogFile:     "/tmp/aexdeck-dev/application.log",
	}, deps)

	if code != 1 {
		t.Fatalf("expected exit 1 when D-Bus and pactl are missing, got %d", code)
	}
	if !strings.Contains(buf.String(), "[FAIL]") {
		t.Fatalf("expected [FAIL] markers in output:\n%s", buf.String())
	}
}

func TestUfwAllowsPortsExactMatching(t *testing.T) {
	cases := []struct {
		name    string
		out     string
		wantTCP bool
		wantUDP bool
	}{
		{
			name:    "does not confuse 18443 with 8443 or DENY with ALLOW",
			out:     "Status: active\n18443/tcp ALLOW IN Anywhere\n8443/tcp DENY IN Anywhere\n8444/udp ALLOW OUT Anywhere\n",
			wantTCP: false,
			wantUDP: false,
		},
		{
			name:    "matches bare port and v6 ALLOW rules",
			out:     "Status: active\n8443 ALLOW IN Anywhere\n8444/udp (v6) ALLOW Anywhere (v6)\n",
			wantTCP: true,
			wantUDP: true,
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			tcpOK, udpOK := ufwAllowsPorts(tc.out, 8443, 8444)
			if tcpOK != tc.wantTCP || udpOK != tc.wantUDP {
				t.Fatalf("ufwAllowsPorts() = (%v, %v), want (%v, %v)", tcpOK, udpOK, tc.wantTCP, tc.wantUDP)
			}
		})
	}
}

func TestRotatingLogWriterRuntimeRotationAndSymlinkRejection(t *testing.T) {
	dir := t.TempDir()
	logPath := filepath.Join(dir, "application.log")

	rw, err := newRotatingLogWriter(logPath, 64)
	if err != nil {
		t.Fatalf("newRotatingLogWriter: %v", err)
	}
	if _, err := rw.Write(bytes.Repeat([]byte("a"), 50)); err != nil {
		t.Fatalf("write 1: %v", err)
	}
	if _, err := rw.Write(bytes.Repeat([]byte("b"), 30)); err != nil {
		t.Fatalf("write 2 (should rotate): %v", err)
	}
	if err := rw.Close(); err != nil {
		t.Fatalf("close: %v", err)
	}
	if _, err := os.Stat(logPath + ".1"); err != nil {
		t.Fatalf("expected runtime rotated backup .1: %v", err)
	}

	// Symlink target must be rejected via O_NOFOLLOW.
	target := filepath.Join(dir, "outside.log")
	if err := os.WriteFile(target, nil, 0600); err != nil {
		t.Fatal(err)
	}
	symLog := filepath.Join(dir, "sym.log")
	if err := os.Symlink(target, symLog); err != nil {
		t.Fatal(err)
	}
	if _, err := newRotatingLogWriter(symLog, 1024); err == nil {
		t.Fatalf("expected newRotatingLogWriter to reject symlink log path")
	}
}
