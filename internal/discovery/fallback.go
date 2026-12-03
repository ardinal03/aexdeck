package discovery

import (
	"encoding/json"
	"fmt"
	"log"
	"net"
	"sync"
)

type DiscoverRequest struct {
	Type string `json:"type"`
}

type DiscoverResponse struct {
	Type            string `json:"type"`
	Service         string `json:"service"`
	HostID          string `json:"host_id"`
	HostName        string `json:"host_name,omitempty"`
	TCPPort         int    `json:"tcp_port"`
	Protocol        string `json:"protocol"`
	ProtocolVersion string `json:"protocol_version"`
}

type UDPResponder struct {
	conn     *net.UDPConn
	stopCh   chan struct{}
	wg       sync.WaitGroup
	hostID   string
	hostName string
	tcpPort  int
}

func StartUDPResponder(bindAddr string, udpPort int, hostID string, tcpPort int, hostName ...string) (*UDPResponder, error) {
	addr, err := net.ResolveUDPAddr("udp", fmt.Sprintf("%s:%d", bindAddr, udpPort))
	if err != nil {
		return nil, fmt.Errorf("failed to resolve UDP addr: %w", err)
	}

	conn, err := net.ListenUDP("udp", addr)
	if err != nil {
		return nil, fmt.Errorf("failed to listen UDP on %s:%d: %w", bindAddr, udpPort, err)
	}

	resolvedHostName := ""
	if len(hostName) > 0 {
		resolvedHostName = hostName[0]
	}

	r := &UDPResponder{
		conn:     conn,
		stopCh:   make(chan struct{}),
		hostID:   hostID,
		hostName: resolvedHostName,
		tcpPort:  tcpPort,
	}

	r.wg.Add(1)
	go r.listenLoop()

	return r, nil
}

func (r *UDPResponder) listenLoop() {
	defer r.wg.Done()
	buf := make([]byte, 2048)

	for {
		n, remoteAddr, err := r.conn.ReadFromUDP(buf)
		if err != nil {
			select {
			case <-r.stopCh:
				return
			default:
				log.Printf("UDP discovery read error: %v", err)
				return
			}
		}

		var req DiscoverRequest
		if err := json.Unmarshal(buf[:n], &req); err != nil || req.Type != "discover_req" {
			continue
		}

		resp := DiscoverResponse{
			Type:            "discover_resp",
			Service:         "ubuntu-control-panel",
			HostID:          r.hostID,
			HostName:        r.hostName,
			TCPPort:         r.tcpPort,
			Protocol:        "tcp_tls",
			ProtocolVersion: "ucp-1",
		}

		respData, err := json.Marshal(resp)
		if err != nil {
			continue
		}

		_, _ = r.conn.WriteToUDP(respData, remoteAddr)
	}
}

func (r *UDPResponder) Stop() {
	close(r.stopCh)
	if r.conn != nil {
		_ = r.conn.Close()
	}
	r.wg.Wait()
}
