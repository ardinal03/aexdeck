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

	// 2. Valid control action reports unavailable session explicitly
	_, err = ctrl.ControlMedia("play-pause")
	if err == nil {
		t.Log("Desktop MPRIS session is available in this test environment")
	} else if !errors.Is(err, ErrMediaService) {
		t.Errorf("Expected ErrMediaService outside a desktop session, got %v", err)
	}
}