package discovery

import (
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"sync"
	"time"
)

const (
	udpResponderRatePerSec = 20
	udpResponderBurst      = 20
	minUDPRetryBackoff     = 50 * time.Millisecond
	maxUDPRetryBackoff     = 1 * time.Second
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

type tokenBucket struct {
	rate       float64
	burst      float64
	tokens     float64
	lastRefill time.Time
}

func newTokenBucket(ratePerSec, burst int, now time.Time) *tokenBucket {
	return &tokenBucket{
		rate:       float64(ratePerSec),
		burst:      float64(burst),
		tokens:     float64(burst),
		lastRefill: now,
	}
}

func (tb *tokenBucket) Allow(now time.Time) bool {
	if now.After(tb.lastRefill) {
		elapsed := now.Sub(tb.lastRefill).Seconds()
		tb.tokens += elapsed * tb.rate
		if tb.tokens > tb.burst {
			tb.tokens = tb.burst
		}
		tb.lastRefill = now
	}
	if tb.tokens < 1.0 {
		return false
	}
	tb.tokens -= 1.0
	return true
}

type UDPResponder struct {
	conn     *net.UDPConn
	stopCh   chan struct{}
	stopOnce sync.Once
	wg       sync.WaitGroup
	hostID   string
	hostName string
	tcpPort  int
	respData []byte
	limiter  *tokenBucket
}

func StartUDPResponder(bindAddr string, udpPort int, hostID string, tcpPort int, hostName ...string) (*UDPResponder, error) {
	if udpPort <= 0 || udpPort > 65535 {
		return nil, fmt.Errorf("invalid UDP port %d", udpPort)
	}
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

	resp := DiscoverResponse{
		Type:            "discover_resp",
		Service:         "ubuntu-control-panel",
		HostID:          hostID,
		HostName:        resolvedHostName,
		TCPPort:         tcpPort,
		Protocol:        "tcp_tls",
		ProtocolVersion: "ucp-1",
	}
	respData, err := json.Marshal(resp)
	if err != nil {
		_ = conn.Close()
		return nil, fmt.Errorf("failed to marshal discovery response: %w", err)
	}

	r := &UDPResponder{
		conn:     conn,
		stopCh:   make(chan struct{}),
		hostID:   hostID,
		hostName: resolvedHostName,
		tcpPort:  tcpPort,
		respData: respData,
		limiter:  newTokenBucket(udpResponderRatePerSec, udpResponderBurst, time.Now()),
	}

	r.wg.Add(1)
	go r.listenLoop()

	return r, nil
}

func (r *UDPResponder) listenLoop() {
	defer r.wg.Done()
	buf := make([]byte, 2048)
	var backoff time.Duration

	for {
		n, remoteAddr, err := r.conn.ReadFromUDP(buf)
		if err != nil {
			select {
			case <-r.stopCh:
				return
			default:
			}
			if errors.Is(err, net.ErrClosed) {
				return
			}
			if backoff == 0 {
				backoff = minUDPRetryBackoff
			} else {
				backoff *= 2
				if backoff > maxUDPRetryBackoff {
					backoff = maxUDPRetryBackoff
				}
			}
			log.Printf("Transient UDP discovery read error (retrying in %v): %v", backoff, err)
			timer := time.NewTimer(backoff)
			select {
			case <-r.stopCh:
				timer.Stop()
				return
			case <-timer.C:
			}
			continue
		}
		backoff = 0

		var req DiscoverRequest
		if err := json.Unmarshal(buf[:n], &req); err != nil || req.Type != "discover_req" {
			continue
		}

		if r.limiter != nil && !r.limiter.Allow(time.Now()) {
			continue
		}

		_, _ = r.conn.WriteToUDP(r.respData, remoteAddr)
	}
}

func (r *UDPResponder) Stop() {
	r.stopOnce.Do(func() {
		close(r.stopCh)
		if r.conn != nil {
			_ = r.conn.Close()
		}
	})
	r.wg.Wait()
}
