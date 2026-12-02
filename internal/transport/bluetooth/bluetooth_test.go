package bluetooth

import (
	"testing"
	"ubuntu-control-panel/internal/transport"
)

func TestBluetoothTransport(t *testing.T) {
	listener, err := Listen(5)
	if err != nil {
		t.Skipf("RFCOMM/BlueZ unavailable in test environment: %v", err)
	}
	defer listener.Close()

	if listener.TransportType() != transport.TransportBluetooth {
		t.Fatalf("expected transport type bluetooth, got %s", listener.TransportType())
	}
	if listener.Addr() == "" {
		t.Fatal("expected RFCOMM listener address")
	}
}
