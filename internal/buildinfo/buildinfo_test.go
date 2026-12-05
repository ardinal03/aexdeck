package buildinfo

import (
	"strings"
	"testing"
)

func TestSummaryContainsMetadata(t *testing.T) {
	s := Summary()
	if !strings.Contains(s, "ubuntu-control-panel") || !strings.Contains(s, Version) {
		t.Fatalf("unexpected Summary(): %q", s)
	}
}
