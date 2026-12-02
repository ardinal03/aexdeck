package service

import (
	"context"
	"fmt"
	"os/exec"
	"strings"
	"time"
)

func executeMacro(action, macroID string) (string, error) {
	if strings.TrimSpace(macroID) == "" {
		return "", fmt.Errorf("macro_id is required")
	}
	var args []string
	switch strings.TrimSpace(action) {
	case "lock_screen":
		args = []string{"loginctl", "lock-sessions"}
	default:
		return "", fmt.Errorf("macro action %q is not allowlisted", action)
	}

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, args[0], args[1:]...)
	output, err := cmd.CombinedOutput()
	if ctx.Err() != nil {
		return "", fmt.Errorf("macro action timed out")
	}
	if err != nil {
		return "", fmt.Errorf("macro action failed: %w: %s", err, strings.TrimSpace(string(output)))
	}
	return fmt.Sprintf("Executed allowlisted action %s", action), nil
}
