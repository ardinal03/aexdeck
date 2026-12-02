package ip

import (
	"crypto/tls"
	"fmt"
	"net"
	"ubuntu-control-panel/internal/transport"
)

type IPListener struct {
	listener      net.Listener
	transportType transport.TransportType
}

func Listen(addr string, tlsConfig *tls.Config, ttype transport.TransportType) (*IPListener, error) {
	if ttype == "" {
		ttype = transport.TransportWiFi
	}

	var l net.Listener
	var err error

	if tlsConfig != nil {
		l, err = tls.Listen("tcp", addr, tlsConfig)
	} else {
		l, err = net.Listen("tcp", addr)
	}

	if err != nil {
		return nil, fmt.Errorf("failed to listen on %s: %w", addr, err)
	}

	return &IPListener{
		listener:      l,
		transportType: ttype,
	}, nil
}

func (l *IPListener) Accept() (transport.Conn, error) {
	conn, err := l.listener.Accept()
	if err != nil {
		return nil, err
	}
	return transport.NewFrameConn(conn, l.transportType), nil
}

func (l *IPListener) Addr() string {
	if l.listener == nil {
		return ""
	}
	return l.listener.Addr().String()
}

func (l *IPListener) TransportType() transport.TransportType {
	return l.transportType
}

func (l *IPListener) Close() error {
	if l.listener == nil {
		return nil
	}
	return l.listener.Close()
}
