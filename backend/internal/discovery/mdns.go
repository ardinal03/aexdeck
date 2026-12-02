package discovery

import (
	"fmt"
	"log/slog"
	"os"

	"github.com/grandcat/zeroconf"
)

// MDNSService manages the mDNS/DNS-SD advertisement for the agent.
type MDNSService struct {
	server *zeroconf.Server
}

// StartMDNS registers the ubuntu-control-panel service on local mDNS.
func StartMDNS(port int, tlsFingerprint ...string) (*MDNSService, error) {
	hostname, err := os.Hostname()
	if err != nil {
		hostname = "ubuntu"
	}

	instanceName := fmt.Sprintf("Ubuntu Control Panel (%s)", hostname)
	serviceType := "_ubuntu-control-panel._tcp"
	domain := "local."

	txtRecords := []string{
		"version=1.0",
		"scheme=https",
		"name=Ubuntu Control Panel",
		fmt.Sprintf("hostname=%s", hostname),
	}
	if len(tlsFingerprint) > 0 && tlsFingerprint[0] != "" {
		txtRecords = append(txtRecords, fmt.Sprintf("tls_fingerprint=%s", tlsFingerprint[0]))
	}

	server, err := zeroconf.Register(instanceName, serviceType, domain, port, txtRecords, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to register zeroconf service: %w", err)
	}

	slog.Info("mDNS service discovery registered",
		"instance", instanceName,
		"service", serviceType,
		"port", port,
	)

	return &MDNSService{server: server}, nil
}

// Stop unregisters and closes the mDNS service advertisement.
func (s *MDNSService) Stop() {
	if s != nil && s.server != nil {
		s.server.Shutdown()
		slog.Info("mDNS service discovery unregistered")
	}
}
