package audio

import (
	"errors"
	"testing"
)

func TestAudioControllerVolumeRange(t *testing.T) {
	ctrl := NewAudioController()

	// 1. Negative volume returns ErrInvalidVolumeRange
	_, err := ctrl.SetVolume(-10)
	if !errors.Is(err, ErrInvalidVolumeRange) {
		t.Errorf("Expected ErrInvalidVolumeRange for negative volume, got %v", err)
	}

	// 2. Volume > 100 returns ErrInvalidVolumeRange
	_, err = ctrl.SetVolume(120)
	if !errors.Is(err, ErrInvalidVolumeRange) {
		t.Errorf("Expected ErrInvalidVolumeRange for volume > 100, got %v", err)
	}

	// 3. Valid volume requires a reachable desktop PulseAudio session
	_, err = ctrl.SetVolume(50)
	if err == nil {
		t.Log("Desktop PulseAudio session is available in this test environment")
	} else if !errors.Is(err, ErrAudioService) {
		t.Errorf("Expected ErrAudioService outside a desktop session, got %v", err)
	}
}