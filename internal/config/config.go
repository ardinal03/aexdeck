package config

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

const (
	minHTTPSPort = 1
	maxHTTPSPort = 64535 // leaves room for local status HTTP port (HTTPSPort + 1000 <= 65535)
)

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
	dev := os.Getenv("UCP_DEV") == "1"
	name := "ubuntu-control-panel"
	base := "ubuntu-control-panel"
	if dev {
		name = "ubuntu-control-panel-dev"
		base = "ubuntu-control-panel-dev"
	}

	configRoot, err := os.UserConfigDir()
	if err != nil || strings.TrimSpace(configRoot) == "" {
		configRoot = filepath.Join(os.TempDir(), fmt.Sprintf("ucp-%d", os.Getuid()), "config")
	}

	dataRoot := strings.TrimSpace(os.Getenv("XDG_DATA_HOME"))
	if dataRoot == "" {
		if home, err := os.UserHomeDir(); err == nil && strings.TrimSpace(home) != "" {
			dataRoot = filepath.Join(home, ".local", "share")
		} else {
			dataRoot = filepath.Join(os.TempDir(), fmt.Sprintf("ucp-%d", os.Getuid()), "share")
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
	if value := strings.TrimSpace(os.Getenv("UCP_HTTPS_PORT")); value != "" {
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

