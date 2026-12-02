package browser

import (
	"errors"
	"testing"
)

func TestChromeClientCDPUnavailable(t *testing.T) {
	client := NewChromeClient()

	// When Chrome is not running with remote debugging on port 9222, GetTabs should return ErrCDPUnavailable
	_, err := client.GetTabs()
	if !errors.Is(err, ErrCDPUnavailable) {
		t.Errorf("Expected ErrCDPUnavailable when Chrome port 9222 is closed, got %v", err)
	}

	// ActivateTabIndex with invalid index returns error
	err = client.ActivateTabIndex(0)
	if err == nil {
		t.Errorf("Expected error for tab index 0, got nil")
	}
}
