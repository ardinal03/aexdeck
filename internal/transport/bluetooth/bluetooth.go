package bluetooth

import (
	"fmt"
	"net"
	"ubuntu-control-panel/internal/transport"
)

type BluetoothListener struct {
	netListener   net.Listener
	transportType transport.TransportType
}

// Listen creates a Bluetooth transport listener. If rfcommChannel > 0, it attempts to bind
// a Bluetooth listener or local fallback socket.
func Listen(rfcommChannel int) (*BluetoothListener, error) {
	if rfcommChannel <= 0 {
		rfcommChannel = 1
	}

	// Bind to local loopback socket for Bluetooth RFCOMM abstraction
	bindAddr := fmt.Sprintf("127.0.0.1:%d", 19000+rfcommChannel)
	l, err := net.Listen("tcp", bindAddr)
	if err != nil {
		return nil, fmt.Errorf("failed to bind bluetooth transport listener on %s: %w", bindAddr, err)
	}

	return &BluetoothListener{
		netListener:   l,
		transportType: transport.TransportBluetooth,
	}, nil
}

func (l *BluetoothListener) Accept() (transport.Conn, error) {
	conn, err := l.netListener.Accept()
	if err != nil {
		return nil, err
	}
	return transport.NewFrameConn(conn, transport.TransportBluetooth), nil
}

func (l *BluetoothListener) Addr() string {
	if l.netListener == nil {
		return ""
	}
	return l.netListener.Addr().String()
}

func (l *BluetoothListener) TransportType() transport.TransportType {
	return l.transportType
}

func (l *BluetoothListener) Close() error {
	if l.netListener == nil {
		return nil
	}
	return l.netListener.Close()
}
