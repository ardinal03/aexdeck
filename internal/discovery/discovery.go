package discovery

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"strings"
	"time"

	"github.com/grandcat/zeroconf"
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

type Endpoint struct {
	HostID    string
	Address   string
	Port      int
	Transport string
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

func (m *Manager) Discover(ctx context.Context, udpPort int) ([]Endpoint, error) {
	results := make(map[string]Endpoint)

	resolver, err := zeroconf.NewResolver(nil)
	if err == nil {
		entries := make(chan *zeroconf.ServiceEntry)
		done := make(chan struct{})
		go func() {
			defer close(done)
			_ = resolver.Browse(ctx, "_ubuntu-control._tcp", "local.", entries)
		}()
		for {
			select {
			case entry := <-entries:
				if entry == nil {
					continue
				}
				hostID := ""
				for _, txt := range entry.Text {
					if strings.HasPrefix(txt, "host_id=") {
						hostID = strings.TrimPrefix(txt, "host_id=")
					}
				}
				for _, ip := range entry.AddrIPv4 {
					key := fmt.Sprintf("%s:%d", ip, entry.Port)
					results[key] = Endpoint{HostID: hostID, Address: ip.String(), Port: entry.Port, Transport: "mdns"}
				}
				if len(entry.AddrIPv6) > 0 {
					for _, ip := range entry.AddrIPv6 {
						key := fmt.Sprintf("[%s]:%d", ip, entry.Port)
						results[key] = Endpoint{HostID: hostID, Address: ip.String(), Port: entry.Port, Transport: "mdns"}
					}
				}
			case <-done:
				goto fallback
			case <-ctx.Done():
				goto fallback
			}
		}
	}

fallback:
	if udpPort > 0 {
		udpResults, udpErr := DiscoverUDP(ctx, udpPort)
		if udpErr == nil {
			for _, endpoint := range udpResults {
				key := fmt.Sprintf("%s:%d", endpoint.Address, endpoint.Port)
				results[key] = endpoint
			}
		}
	}

	out := make([]Endpoint, 0, len(results))
	for _, endpoint := range results {
		out = append(out, endpoint)
	}
	if len(out) == 0 {
		return out, nil
	}
	return out, nil
}

func DiscoverUDP(ctx context.Context, port int) ([]Endpoint, error) {
	deadline, _ := ctx.Deadline()
	if deadline.IsZero() {
		deadline = time.Now().Add(750 * time.Millisecond)
	}
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	_ = conn.SetDeadline(deadline)
	payload, _ := json.Marshal(DiscoverRequest{Type: "discover_req"})
	broadcastAddr := &net.UDPAddr{IP: net.IPv4bcast, Port: port}
	if _, err := conn.WriteToUDP(payload, broadcastAddr); err != nil {
		return nil, err
	}

	seen := make(map[string]Endpoint)
	buf := make([]byte, 2048)
	for {
		n, remote, err := conn.ReadFromUDP(buf)
		if err != nil {
			break
		}
		var resp DiscoverResponse
		if json.Unmarshal(buf[:n], &resp) != nil || resp.Type != "discover_resp" {
			continue
		}
		endpoint := Endpoint{HostID: resp.HostID, Address: remote.IP.String(), Port: resp.TCPPort, Transport: "udp"}
		seen[remote.IP.String()+fmt.Sprintf(":%d", resp.TCPPort)] = endpoint
	}
	out := make([]Endpoint, 0, len(seen))
	for _, endpoint := range seen {
		out = append(out, endpoint)
	}
	return out, nil
}
