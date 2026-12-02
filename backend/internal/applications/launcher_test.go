package applications

import (
	"errors"
	"testing"
)

func TestLaunchAppAllowlist(t *testing.T) {
	// 1. Forbidden app returns ErrAppNotAllowed
	_, err := LaunchApp("unauthorized_shell_script.sh")
	if !errors.Is(err, ErrAppNotAllowed) {
		t.Errorf("Expected ErrAppNotAllowed for unauthorized app, got %v", err)
	}

	// 2. Arbitrary command execution is rejected
	_, err = LaunchApp("rm -rf /")
	if !errors.Is(err, ErrAppNotAllowed) {
		t.Errorf("Expected ErrAppNotAllowed for arbitrary command, got %v", err)
	}

	// 3. Allowlisted candidates validation
	if _, ok := ApplicationCandidates["terminal"]; !ok {
		t.Errorf("Expected terminal to be in allowlisted ApplicationCandidates")
	}
	if _, ok := ApplicationCandidates["chrome"]; !ok {
		t.Errorf("Expected chrome to be in allowlisted ApplicationCandidates")
	}
}
