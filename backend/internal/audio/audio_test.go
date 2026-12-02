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

	// 3. Valid volume 50 returns AudioStatusDto
	status, err := ctrl.SetVolume(50)
	if err != nil {
		t.Errorf("Expected no error for volume 50, got %v", err)
	}
	if status.VolumePercent != 50 {
		t.Errorf("Expected volume 50, got %d", status.VolumePercent)
	}
}
