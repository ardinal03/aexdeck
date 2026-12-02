package ip

import (
	"crypto/tls"
	"fmt"
	"net"
	"os"
	"path/filepath"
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
	ttype := detectTransportForLocalAddr(conn.LocalAddr(), l.transportType)
	return transport.NewFrameConn(conn, ttype), nil
}

func detectTransportForLocalAddr(addr net.Addr, fallback transport.TransportType) transport.TransportType {
	if addr == nil {
		return fallback
	}
	var localIP net.IP
	if tcpAddr, ok := addr.(*net.TCPAddr); ok {
		localIP = tcpAddr.IP
	} else if host, _, err := net.SplitHostPort(addr.String()); err == nil {
		localIP = net.ParseIP(host)
	}
	if localIP == nil || localIP.IsLoopback() || localIP.IsUnspecified() {
		return fallback
	}
	ifaceName := findInterfaceByIP(localIP)
	if ifaceName == "" {
		return fallback
	}
	return classifyInterface(ifaceName, "/sys/class/net", fallback)
}

func findInterfaceByIP(target net.IP) string {
	ifaces, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, iface := range ifaces {
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			if ipNet.IP.Equal(target) {
				return iface.Name
			}
		}
	}
	return ""
}

func classifyInterface(ifaceName, sysClassNetDir string, fallback transport.TransportType) transport.TransportType {
	ifaceDir := filepath.Join(sysClassNetDir, ifaceName)
	if _, err := os.Stat(ifaceDir); err != nil {
		return fallback
	}
	if _, err := os.Stat(filepath.Join(ifaceDir, "wireless")); err == nil {
		return transport.TransportWiFi
	}
	if _, err := os.Stat(filepath.Join(ifaceDir, "phy80211")); err == nil {
		return transport.TransportWiFi
	}
	return transport.TransportLAN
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
