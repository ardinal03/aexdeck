package bluetooth

import (
	"net"
	"ubuntu-control-panel/internal/transport"
)

type BluetoothListener struct {
	netListener   net.Listener
	transportType transport.TransportType
}

// Listen creates a real Linux BlueZ/RFCOMM listener.
func Listen(rfcommChannel int) (transport.Listener, error) {
	return listenRFCOMM(rfcommChannel)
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
