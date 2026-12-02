package discovery

import (
	"testing"
	"time"
)

func TestStartAndStopMDNS(t *testing.T) {
	service, err := StartMDNS(18080)
	if err != nil {
		t.Fatalf("StartMDNS failed: %v", err)
	}
	if service == nil {
		t.Fatal("Expected non-nil MDNSService")
	}

	time.Sleep(50 * time.Millisecond)

	service.Stop()
}
