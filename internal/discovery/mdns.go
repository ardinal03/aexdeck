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
		"protocol=aexdeck-1",
		"version=2.0",
	}

	// Register _aexdeck._tcp service
	server, err := zeroconf.Register(
		instanceName,
		"_aexdeck._tcp",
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
