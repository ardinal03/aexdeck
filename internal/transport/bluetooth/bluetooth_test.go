package bluetooth

import (
	"net"
	"testing"
	"ubuntu-control-panel/internal/transport"
)

func TestBluetoothTransport(t *testing.T) {
	listener, err := Listen(5)
	if err != nil {
		t.Fatalf("Listen failed: %v", err)
	}
	defer listener.Close()

	if listener.TransportType() != transport.TransportBluetooth {
		t.Fatalf("expected transport type bluetooth, got %s", listener.TransportType())
	}

	netConn, err := net.Dial("tcp", listener.Addr())
	if err != nil {
		t.Fatalf("failed to dial bluetooth transport: %v", err)
	}
	clientConn := transport.NewFrameConn(netConn, transport.TransportBluetooth)
	defer clientConn.Close()

	serverConn, err := listener.Accept()
	if err != nil {
		t.Fatalf("failed to accept bluetooth connection: %v", err)
	}
	defer serverConn.Close()

	msg := []byte("hello bluetooth transport")
	if err := clientConn.WriteMessage(msg); err != nil {
		t.Fatalf("failed to write message: %v", err)
	}

	readData, err := serverConn.ReadMessage()
	if err != nil {
		t.Fatalf("failed to read message: %v", err)
	}

	if string(readData) != string(msg) {
		t.Fatalf("message mismatch: %s vs %s", string(readData), string(msg))
	}
}
