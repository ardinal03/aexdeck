package service

import (
	"context"
	"encoding/json"
	"fmt"
	"os/exec"
	"strings"
	"time"
)

func executeMacro(action, macroID string) (string, error) {
	return executeMacroWithVolume(action, macroID, nil, nil)
}

type volumeSetParams struct {
	Volume int `json:"volume"`
}

type volumeSetMuteParams struct {
	Muted bool `json:"muted"`
}

func executeMacroWithVolume(action, macroID string, params json.RawMessage, volumeCtrl *VolumeController) (string, error) {
	if strings.TrimSpace(macroID) == "" {
		return "", fmt.Errorf("macro_id is required")
	}

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	switch strings.TrimSpace(action) {
	case "lock_screen":
		cmd := exec.CommandContext(ctx, "loginctl", "lock-sessions")
		output, err := cmd.CombinedOutput()
		if ctx.Err() != nil {
			return "", fmt.Errorf("macro action timed out")
		}
		if err != nil {
			return "", fmt.Errorf("macro action failed: %w: %s", err, strings.TrimSpace(string(output)))
		}
		return fmt.Sprintf("Executed allowlisted action %s", action), nil

	case "volume_get":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		state := volumeCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_set":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		var req volumeSetParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid volume_set params: %w", err)
		}
		state, err := volumeCtrl.SetVolume(ctx, req.Volume)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_toggle_mute":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		state, err := volumeCtrl.ToggleMute(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_set_mute":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		var req volumeSetMuteParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid volume_set_mute params: %w", err)
		}
		state, err := volumeCtrl.SetMute(ctx, req.Muted)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	default:
		return "", fmt.Errorf("macro action %q is not allowlisted", action)
	}
}
