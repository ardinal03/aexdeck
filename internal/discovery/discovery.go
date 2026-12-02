package discovery

import (
	"log"
)

type Config struct {
	InstanceName     string
	HostID           string
	TCPPort          int
	UDPDiscoveryPort int
}

type Manager struct {
	mdns     *MDNSAnnouncer
	fallback *UDPResponder
}

func Start(cfg Config) (*Manager, error) {
	mgr := &Manager{}

	mdns, err := StartMDNS(cfg.InstanceName, cfg.HostID, cfg.TCPPort)
	if err != nil {
		log.Printf("Warning: mDNS registration failed: %v", err)
	} else {
		mgr.mdns = mdns
	}

	if cfg.UDPDiscoveryPort > 0 {
		fallback, err := StartUDPResponder("0.0.0.0", cfg.UDPDiscoveryPort, cfg.HostID, cfg.TCPPort)
		if err != nil {
			log.Printf("Warning: UDP fallback discovery failed: %v", err)
		} else {
			mgr.fallback = fallback
		}
	}

	return mgr, nil
}

func (m *Manager) Stop() {
	if m.mdns != nil {
		m.mdns.Stop()
	}
	if m.fallback != nil {
		m.fallback.Stop()
	}
}
