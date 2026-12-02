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
	"system-monitor": {"/usr/bin/gnome-system-monitor"},
}

func findExecutable(appID string) (string, error) {
	candidates, exists := ApplicationCandidates[appID]
	if !exists {
		return "", ErrAppNotAllowed
	}
	for _, candidate := range candidates {
		info, err := os.Stat(candidate)
		if err == nil && !info.IsDir() && info.Mode().Perm()&0111 != 0 {
			return candidate, nil
		}
	}
	return "", fmt.Errorf("application '%s' executable not found in allowlisted locations", appID)
}

func LaunchApp(appID string) (int, error) {
	execPath, err := findExecutable(appID)
	if err != nil {
		return 0, err
	}

	var cmd *exec.Cmd
	if appID == "chrome" {
		cmd = exec.Command(execPath,
			"--remote-debugging-address=127.0.0.1",
			"--remote-debugging-port=9222",
		)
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
