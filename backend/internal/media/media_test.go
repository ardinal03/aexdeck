package media

import (
	"errors"
	"testing"
)

func TestMediaControllerActions(t *testing.T) {
	ctrl := NewMediaController()

	// 1. Invalid action returns ErrMediaService
	_, err := ctrl.ControlMedia("invalid-action")
	if !errors.Is(err, ErrMediaService) {
		t.Errorf("Expected ErrMediaService for invalid action, got %v", err)
	}

	// 2. Play-pause action toggle status
	status, err := ctrl.ControlMedia("play-pause")
	if err != nil {
		t.Errorf("Expected no error for play-pause action, got %v", err)
	}
	if status == nil || status.PlaybackStatus == "" {
		t.Errorf("Expected valid playback status, got nil or empty")
	}
}
