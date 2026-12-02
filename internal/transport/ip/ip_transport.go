package ip

import (
	"crypto/tls"
	"fmt"
	"net"
	"time"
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

type IPDialer struct {
	tlsConfig     *tls.Config
	transportType transport.TransportType
}

func NewDialer(tlsConfig *tls.Config, ttype transport.TransportType) *IPDialer {
	if ttype == "" {
		ttype = transport.TransportWiFi
	}
	return &IPDialer{tlsConfig: tlsConfig, transportType: ttype}
}

func (d *IPDialer) Dial(address string, timeout time.Duration) (transport.Conn, error) {
	dialer := &net.Dialer{Timeout: timeout}
	var raw net.Conn
	var err error
	if d.tlsConfig != nil {
		config := d.tlsConfig.Clone()
		if config.MinVersion == 0 {
			config.MinVersion = tls.VersionTLS12
		}
		// Self-signed local peer certs provide transport confidentiality;
		// peer identity is cryptographically enforced by ucp-1 Ed25519 mutual auth.
		if config.RootCAs == nil && config.VerifyPeerCertificate == nil {
			config.InsecureSkipVerify = true
		}
		config.ServerName = ""
		raw, err = tls.DialWithDialer(dialer, "tcp", address, config)
	} else {
		raw, err = dialer.Dial("tcp", address)
	}
	if err != nil {
		return nil, fmt.Errorf("IP dial failed for %s: %w", address, err)
	}
	return transport.NewFrameConn(raw, d.transportType), nil
}

func (d *IPDialer) TransportType() transport.TransportType { return d.transportType }
