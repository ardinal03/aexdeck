package config

import (
	"fmt"
	"os"
	"path/filepath"
)

type Config struct {
	Development bool
	RuntimeName  string
	ConfigDir    string
	DataDir      string
	HTTPSPort    int
	MDNSPort     int
	LogFile      string
}

func Load() Config {
	dev := os.Getenv("UCP_DEV") == "1"
	name := "ubuntu-control-panel"
	base := "ubuntu-control-panel"
	if dev {
		name = "ubuntu-control-panel-dev"
		base = "ubuntu-control-panel-dev"
	}
	configRoot, _ := os.UserConfigDir()
	dataRoot := os.Getenv("XDG_DATA_HOME")
	if dataRoot == "" {
		home, _ := os.UserHomeDir()
		dataRoot = filepath.Join(home, ".local", "share")
	}
	cfgDir := filepath.Join(configRoot, base)
	dataDir := filepath.Join(dataRoot, base)
	_ = os.MkdirAll(cfgDir, 0700)
	_ = os.MkdirAll(dataDir, 0700)

	httpsPort := 8443
	mdnsPort := 8443
	if dev {
		httpsPort = 18443
		mdnsPort = 18443
	}
	if value := os.Getenv("UCP_HTTPS_PORT"); value != "" {
		_, _ = fmt.Sscan(value, &httpsPort)
	}
	return Config{
		Development: dev,
		RuntimeName: name,
		ConfigDir: cfgDir,
		DataDir: dataDir,
		HTTPSPort: httpsPort,
		MDNSPort: mdnsPort,
		LogFile: filepath.Join(dataDir, "application.log"),
	}
}

