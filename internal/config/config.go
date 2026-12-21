package config

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"syscall"
)

const (
	minHTTPSPort = 1
	maxHTTPSPort = 64535 // leaves room for local status HTTP port (HTTPSPort + 1000 <= 65535)
)

func safeFallbackBaseDir() string {
	uid := os.Getuid()
	if runtimeDir := strings.TrimSpace(os.Getenv("XDG_RUNTIME_DIR")); runtimeDir != "" && filepath.IsAbs(runtimeDir) {
		if info, err := os.Lstat(runtimeDir); err == nil && info.IsDir() && info.Mode()&os.ModeSymlink == 0 { //nolint:gosec // G703: XDG_RUNTIME_DIR comes from the daemon's own local user session and is validated for ownership & 0700 mode
			if st, ok := info.Sys().(*syscall.Stat_t); ok && int(st.Uid) == uid && info.Mode().Perm()&0o077 == 0 {
				return filepath.Join(runtimeDir, "aexdeck-fallback")
			}
		}
	}
	fallback := filepath.Join(os.TempDir(), fmt.Sprintf("aexdeck-%d", uid))
	if info, err := os.Lstat(fallback); err == nil {
		if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
			if privateDir, mkErr := os.MkdirTemp("", fmt.Sprintf("aexdeck-%d-*", uid)); mkErr == nil {
				return privateDir
			}
		} else if st, ok := info.Sys().(*syscall.Stat_t); ok && int(st.Uid) != uid {
			if privateDir, mkErr := os.MkdirTemp("", fmt.Sprintf("aexdeck-%d-*", uid)); mkErr == nil {
				return privateDir
			}
		}
	}
	return fallback
}

type Config struct {
	Development bool
	RuntimeName string
	ConfigDir   string
	DataDir     string
	HTTPSPort   int
	MDNSPort    int
	LogFile     string
}

func Load() Config {
	dev := os.Getenv("AEXDECK_DEV") == "1"
	name := "aexdeck"
	base := "aexdeck"
	if dev {
		name = "aexdeck-dev"
		base = "aexdeck-dev"
	}

	var fallbackBase string
	getFallbackBase := func() string {
		if fallbackBase == "" {
			fallbackBase = safeFallbackBaseDir()
		}
		return fallbackBase
	}

	configRoot, err := os.UserConfigDir()
	if err != nil || strings.TrimSpace(configRoot) == "" {
		configRoot = filepath.Join(getFallbackBase(), "config")
	}

	dataRoot := strings.TrimSpace(os.Getenv("XDG_DATA_HOME"))
	if dataRoot == "" {
		if home, err := os.UserHomeDir(); err == nil && strings.TrimSpace(home) != "" {
			dataRoot = filepath.Join(home, ".local", "share")
		} else {
			dataRoot = filepath.Join(getFallbackBase(), "share")
		}
	}

	cfgDir := filepath.Join(configRoot, base)
	dataDir := filepath.Join(dataRoot, base)
	_ = os.MkdirAll(cfgDir, 0700)
	_ = os.Chmod(cfgDir, 0700)
	_ = os.MkdirAll(dataDir, 0700) //nolint:gosec // G703: XDG_DATA_HOME comes from the daemon's own local user environment
	_ = os.Chmod(dataDir, 0700)    //nolint:gosec // G703: XDG_DATA_HOME comes from the daemon's own local user environment

	httpsPort := 8443
	if dev {
		httpsPort = 18443
	}
	if value := strings.TrimSpace(os.Getenv("AEXDECK_HTTPS_PORT")); value != "" {
		if parsed, err := strconv.Atoi(value); err == nil && parsed >= minHTTPSPort && parsed <= maxHTTPSPort {
			httpsPort = parsed
		}
	}
	mdnsPort := httpsPort

	return Config{
		Development: dev,
		RuntimeName: name,
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		HTTPSPort:   httpsPort,
		MDNSPort:    mdnsPort,
		LogFile:     filepath.Join(dataDir, "application.log"),
	}
}

