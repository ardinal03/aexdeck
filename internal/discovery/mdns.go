package discovery

import (
	"fmt"
	"github.com/grandcat/zeroconf"
)

type MDNSAnnouncer struct {
	server *zeroconf.Server
}

func StartMDNS(instanceName, hostID string, port int) (*MDNSAnnouncer, error) {
	txt := []string{
		"status=running",
		fmt.Sprintf("host_id=%s", hostID),
		"version=1.0",
	}

	// Register _ubuntu-control-panel._tcp service
	server, err := zeroconf.Register(
		instanceName,
		"_ubuntu-control-panel._tcp",
		"local.",
		port,
		txt,
		nil,
	)
	if err != nil {
		return nil, fmt.Errorf("failed to register mDNS service: %w", err)
	}

	return &MDNSAnnouncer{server: server}, nil
}

func (m *MDNSAnnouncer) Stop() {
	if m.server != nil {
		m.server.Shutdown()
	}
}
