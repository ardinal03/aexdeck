package applications

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
)

var ErrAppNotAllowed = errors.New("APP_NOT_ALLOWED")

var ApplicationCandidates = map[string][]string{
	"chrome":         {"/usr/bin/google-chrome-stable", "/usr/bin/google-chrome"},
	"terminal":       {"/usr/bin/ptyxis", "/usr/bin/gnome-terminal", "/usr/bin/x-terminal-emulator"},
	"files":          {"/usr/bin/nautilus"},
	"system-monitor": {"/usr/bin/gnome-system-monitor", "/usr/bin/top"},
}

func LaunchApp(appID string) (int, error) {
	candidates, exists := ApplicationCandidates[appID]
	if !exists {
		return 0, ErrAppNotAllowed
	}

	var execPath string
	for _, candidate := range candidates {
		if _, err := os.Stat(candidate); err == nil {
			execPath = candidate
			break
		}
	}

	if execPath == "" {
		return 0, fmt.Errorf("application '%s' executable not found in allowlisted locations", appID)
	}

	var cmd *exec.Cmd
	if appID == "chrome" {
		cmd = exec.Command(execPath, "--remote-debugging-port=9222")
	} else {
		cmd = exec.Command(execPath)
	}

	if err := cmd.Start(); err != nil {
		return 0, fmt.Errorf("failed to launch application '%s': %w", appID, err)
	}

	pid := 0
	if cmd.Process != nil {
		pid = cmd.Process.Pid
	}

	return pid, nil
}
