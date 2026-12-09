package discovery

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"os"
	"strings"
	"sync"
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
	cfg             Config
	mu              sync.Mutex
	mdns            *MDNSAnnouncer
	fallback        *UDPResponder
	stopCh          chan struct{}
	stopOnce        sync.Once
	wg              sync.WaitGroup
	onNetworkChange func()
	lastFingerprint string
	mdnsNeedsRetry  bool
	watchInterval   time.Duration
	startMDNSFn     func(instanceName, hostID string, port int) (*MDNSAnnouncer, error)
}

type Endpoint struct {
	HostID    string
	Address   string
	Port      int
	Transport string
}

func Start(cfg Config) (*Manager, error) {
	mgr := &Manager{
		cfg:             cfg,
		stopCh:          make(chan struct{}),
		lastFingerprint: localIPv4Fingerprint(),
		watchInterval:   defaultNetWatchInterval,
		startMDNSFn:     StartMDNS,
	}

	mdns, err := mgr.startMDNSFn(cfg.InstanceName, cfg.HostID, cfg.TCPPort)
	if err != nil {
		log.Printf("Warning: mDNS registration failed (will retry on network watch): %v", err)
		mgr.mdnsNeedsRetry = true
	} else {
		mgr.mdns = mdns
	}

	if cfg.UDPDiscoveryPort > 0 {
		fallback, err := StartUDPResponder("0.0.0.0", cfg.UDPDiscoveryPort, cfg.HostID, cfg.TCPPort, cfg.InstanceName)
		if err != nil {
			log.Printf("Warning: UDP fallback discovery failed: %v", err)
		} else {
			mgr.fallback = fallback
		}
	}

	mgr.wg.Add(1)
	go mgr.watchNetworkChanges()

	return mgr, nil
}

// SetOnNetworkChange registers a callback invoked asynchronously when the host's
// active non-loopback IPv4 interface set changes (e.g., DHCP completion or Wi-Fi switch).
func (m *Manager) SetOnNetworkChange(fn func()) {
	if m == nil {
		return
	}
	m.mu.Lock()
	m.onNetworkChange = fn
	m.mu.Unlock()
}

func (m *Manager) Stop() {
	if m == nil {
		return
	}
	m.stopOnce.Do(func() {
		if m.stopCh != nil {
			close(m.stopCh)
		}
	})
	m.wg.Wait()

	m.mu.Lock()
	mdns := m.mdns
	m.mdns = nil
	fallback := m.fallback
	m.fallback = nil
	m.mu.Unlock()

	if mdns != nil {
		mdns.Stop()
	}
	if fallback != nil {
		fallback.Stop()
	}
}

const (
	defaultMDNSDiscoverWindow = 2 * time.Second
	defaultUDPDiscoverWindow  = 1 * time.Second
	maxUDPDiscoveredEndpoints = 64
)

// ConnectRequest is a signed UDP wake packet sent by the Ubuntu host to ask a trusted
// client (e.g. Android) to initiate a standard TLS ucp-1 connection back to the host.
type ConnectRequest struct {
	Type            string `json:"type"`
	ProtocolVersion string `json:"protocol_version"`
	HostID          string `json:"host_id"`
	HostName        string `json:"host_name"`
	HostIP          string `json:"host_ip,omitempty"`
	TargetDeviceID  string `json:"target_device_id"`
	TCPPort         int    `json:"tcp_port"`
	Timestamp       int64  `json:"timestamp"`
	Signature       string `json:"signature"`
}

// ConnectRequestSigningPayload returns the canonical UTF-8 payload signed by the host's Ed25519 key.
// When hostIP is provided and non-empty, it is bound into the signed payload so receivers can reject
// spoofed UDP packets whose source IP does not match host_ip.
func ConnectRequestSigningPayload(protocolVersion, hostID, targetDeviceID string, tcpPort int, timestamp int64, hostIP ...string) []byte {
	if len(hostIP) > 0 {
		if ip := strings.TrimSpace(hostIP[0]); ip != "" {
			return []byte(fmt.Sprintf("%s\nconnect_req\n%s\n%s\n%d\n%d\n%s", protocolVersion, hostID, targetDeviceID, tcpPort, timestamp, ip))
		}
	}
	return []byte(fmt.Sprintf("%s\nconnect_req\n%s\n%s\n%d\n%d", protocolVersion, hostID, targetDeviceID, tcpPort, timestamp))
}

func (m *Manager) Discover(ctx context.Context, udpPort int) ([]Endpoint, error) {
	results := make(map[string]Endpoint)

	mdnsCtx, mdnsCancel := boundedSubContext(ctx, defaultMDNSDiscoverWindow)
	defer mdnsCancel()

	resolver, err := zeroconf.NewResolver(nil)
	if err == nil {
		entries := make(chan *zeroconf.ServiceEntry, 16)
		done := make(chan struct{})
		go func() {
			defer close(done)
			_ = resolver.Browse(mdnsCtx, "_ubuntu-control._tcp", "local.", entries)
		}()
	mdnsLoop:
		for {
			select {
			case entry, ok := <-entries:
				if !ok {
					break mdnsLoop
				}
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
				break mdnsLoop
			case <-mdnsCtx.Done():
				break mdnsLoop
			}
		}
		mdnsCancel()
		// Drain remaining entries until Browse closes the channel/exits so zeroconf goroutines never block.
		for {
			select {
			case _, ok := <-entries:
				if !ok {
					goto fallback
				}
			case <-done:
				goto fallback
			}
		}
	}

fallback:
	if isValidDiscoveryTCPPort(udpPort) && ctx.Err() == nil {
		udpCtx, udpCancel := boundedSubContext(ctx, defaultUDPDiscoverWindow)
		udpResults, udpErr := DiscoverUDP(udpCtx, udpPort)
		udpCancel()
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
	return out, nil
}

func boundedSubContext(parent context.Context, maxDuration time.Duration) (context.Context, context.CancelFunc) {
	if deadline, ok := parent.Deadline(); ok {
		remaining := time.Until(deadline)
		if remaining < maxDuration {
			return context.WithCancel(parent)
		}
	}
	return context.WithTimeout(parent, maxDuration)
}

// SendConnectRequest transmits a UDP connect_req to optional unicast target IPs,
// known Linux ARP neighbor IPs (so routers that drop Wi-Fi broadcast still deliver the wake),
// and local IPv4 broadcast targets. When sweepLocalSubnet is true, it also unicasts across
// local /24 IPv4 subnets as a fallback for dynamic IP changes on broadcast-filtering Wi-Fi.
func SendConnectRequest(unicastIPs []string, udpPort int, req ConnectRequest, sweepLocalSubnet ...bool) error {
	return SendSignedConnectRequest(unicastIPs, udpPort, req, nil, sweepLocalSubnet...)
}

// SendSignedConnectRequest resolves the outgoing local IPv4 source address per destination,
// sets req.HostIP to that source IP, signs the destination-bound payload using signFn (when non-nil),
// and transmits each packet from a UDP socket bound to that source IP so req.HostIP matches the
// packet's actual UDP source IP.
func SendSignedConnectRequest(
	unicastIPs []string,
	udpPort int,
	req ConnectRequest,
	signFn func(payload []byte) string,
	sweepLocalSubnet ...bool,
) error {
	if udpPort <= 0 || udpPort > 65535 {
		return fmt.Errorf("invalid UDP port %d", udpPort)
	}

	localIPs := localInterfaceIPv4Set()
	localNets := localNonLoopbackIPv4Nets()
	targets := make([]net.IP, 0, len(unicastIPs)+16)
	seen := make(map[string]bool)
	addIP := func(ip net.IP, skipLocal bool) {
		if ip == nil {
			return
		}
		if ip4 := ip.To4(); ip4 != nil {
			key := ip4.String()
			if skipLocal && localIPs[key] {
				return
			}
			if !seen[key] {
				seen[key] = true
				targets = append(targets, ip4)
			}
		}
	}

	for _, raw := range unicastIPs {
		if raw == "" {
			continue
		}
		addIP(net.ParseIP(raw), false)
	}
	for _, neighbor := range arpNeighborIPv4s() {
		addIP(neighbor, true)
	}
	for _, bcast := range localBroadcastIPv4s() {
		addIP(bcast, false)
	}
	if len(sweepLocalSubnet) > 0 && sweepLocalSubnet[0] {
		for _, hostIP := range localSubnet24HostIPv4s() {
			addIP(hostIP, true)
		}
	}

	type senderEntry struct {
		conn    *net.UDPConn
		payload []byte
	}
	senders := make(map[string]*senderEntry)
	defer func() {
		for _, entry := range senders {
			if entry != nil && entry.conn != nil {
				_ = entry.conn.Close()
			}
		}
	}()

	getSender := func(srcIP net.IP) (*senderEntry, error) {
		srcKey := ""
		bindIP := net.IPv4zero
		if srcIP != nil {
			if ip4 := srcIP.To4(); ip4 != nil && !ip4.IsUnspecified() {
				srcKey = ip4.String()
				bindIP = ip4
			}
		}
		if entry, ok := senders[srcKey]; ok {
			return entry, nil
		}

		perTargetReq := req
		if srcKey != "" && (signFn != nil || strings.TrimSpace(perTargetReq.HostIP) == "") {
			perTargetReq.HostIP = srcKey
		}
		if signFn != nil {
			perTargetReq.Signature = signFn(ConnectRequestSigningPayload(
				perTargetReq.ProtocolVersion,
				perTargetReq.HostID,
				perTargetReq.TargetDeviceID,
				perTargetReq.TCPPort,
				perTargetReq.Timestamp,
				perTargetReq.HostIP,
			))
		}
		payload, err := json.Marshal(perTargetReq)
		if err != nil {
			return nil, err
		}

		conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: bindIP, Port: 0})
		if err != nil && !bindIP.Equal(net.IPv4zero) {
			conn, err = net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
		}
		if err != nil {
			return nil, err
		}

		entry := &senderEntry{conn: conn, payload: payload}
		senders[srcKey] = entry
		return entry, nil
	}

	var lastErr error
	sent := 0
	for _, target := range targets {
		srcIP := localSourceIPv4ForTarget(target, udpPort, localNets)
		entry, err := getSender(srcIP)
		if err != nil {
			lastErr = err
			continue
		}
		if _, writeErr := entry.conn.WriteToUDP(entry.payload, &net.UDPAddr{IP: target, Port: udpPort}); writeErr != nil {
			lastErr = writeErr
			continue
		}
		sent++
	}
	if sent == 0 && lastErr != nil {
		return lastErr
	}
	return nil
}

type localIPv4Net struct {
	ip    net.IP
	ipNet *net.IPNet
	bcast net.IP
}

func localNonLoopbackIPv4Nets() []localIPv4Net {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}
	var out []localIPv4Net
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 || iface.Flags&net.FlagPointToPoint != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || len(ipNet.Mask) != net.IPv4len {
				continue
			}
			bcast := make(net.IP, net.IPv4len)
			for i := 0; i < net.IPv4len; i++ {
				bcast[i] = ip4[i] | ^ipNet.Mask[i]
			}
			out = append(out, localIPv4Net{
				ip:    append(net.IP(nil), ip4...),
				ipNet: &net.IPNet{IP: ip4.Mask(ipNet.Mask), Mask: ipNet.Mask},
				bcast: bcast,
			})
		}
	}
	return out
}

func localSourceIPv4ForTarget(target net.IP, udpPort int, localNets []localIPv4Net) net.IP {
	if target == nil {
		return nil
	}
	ip4 := target.To4()
	if ip4 == nil {
		return nil
	}
	if ip4.IsLoopback() {
		return ip4
	}
	for _, n := range localNets {
		if n.ipNet.Contains(ip4) || ip4.Equal(n.bcast) {
			return n.ip
		}
	}
	if probe, err := net.DialUDP("udp4", nil, &net.UDPAddr{IP: ip4, Port: udpPort}); err == nil {
		localAddr, _ := probe.LocalAddr().(*net.UDPAddr)
		_ = probe.Close()
		if localAddr != nil {
			if lip := localAddr.IP.To4(); lip != nil && !lip.IsUnspecified() && !lip.IsLoopback() {
				return lip
			}
		}
	}
	for _, n := range localNets {
		if !n.ip.IsLinkLocalUnicast() {
			return n.ip
		}
	}
	if len(localNets) > 0 {
		return localNets[0].ip
	}
	return nil
}

func localInterfaceIPv4Set() map[string]bool {
	set := make(map[string]bool)
	ifaces, err := net.Interfaces()
	if err != nil {
		return set
	}
	for _, iface := range ifaces {
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			if ipNet, ok := a.(*net.IPNet); ok && ipNet.IP != nil {
				if ip4 := ipNet.IP.To4(); ip4 != nil {
					set[ip4.String()] = true
				}
			}
		}
	}
	return set
}

func arpNeighborIPv4s() []net.IP {
	f, err := os.Open("/proc/net/arp")
	if err != nil {
		return nil
	}
	defer f.Close()

	var out []net.IP
	scanner := bufio.NewScanner(f)
	first := true
	for scanner.Scan() {
		if first {
			first = false
			continue
		}
		fields := strings.Fields(scanner.Text())
		if len(fields) < 4 {
			continue
		}
		// Skip incomplete ARP entries (00:00:00:00:00:00)
		if fields[3] == "00:00:00:00:00:00" {
			continue
		}
		if ip := net.ParseIP(fields[0]); ip != nil {
			if ip4 := ip.To4(); ip4 != nil && !ip4.IsLoopback() {
				out = append(out, ip4)
			}
		}
	}
	return out
}

func localSubnet24HostIPv4s() []net.IP {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}
	var out []net.IP
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 || iface.Flags&net.FlagPointToPoint != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || ip4.IsLinkLocalUnicast() {
				continue
			}
			ones, bits := ipNet.Mask.Size()
			if bits != 32 || ones < 24 {
				continue
			}
			base := ip4.Mask(ipNet.Mask)
			hostBits := uint32(1) << uint(32-ones)
			baseInt := uint32(base[0])<<24 | uint32(base[1])<<16 | uint32(base[2])<<8 | uint32(base[3])
			for offset := uint32(1); offset+1 < hostBits; offset++ {
				addr := baseInt + offset
				out = append(out, net.IPv4(byte(addr>>24), byte(addr>>16), byte(addr>>8), byte(addr)))
			}
		}
	}
	return out
}

func localBroadcastIPv4s() []net.IP {
	out := []net.IP{net.IPv4bcast}
	ifaces, err := net.Interfaces()
	if err != nil {
		return out
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 || iface.Flags&net.FlagPointToPoint != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || len(ipNet.Mask) != net.IPv4len {
				continue
			}
			bcast := make(net.IP, net.IPv4len)
			for i := 0; i < net.IPv4len; i++ {
				bcast[i] = ip4[i] | ^ipNet.Mask[i]
			}
			out = append(out, bcast)
		}
	}
	return out
}

func DiscoverUDP(ctx context.Context, port int) ([]Endpoint, error) {
	if !isValidDiscoveryTCPPort(port) {
		return nil, fmt.Errorf("invalid UDP port %d", port)
	}
	if ctx.Err() != nil {
		return nil, ctx.Err()
	}
	deadline, _ := ctx.Deadline()
	if deadline.IsZero() {
		deadline = time.Now().Add(750 * time.Millisecond)
	}
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		return nil, err
	}

	readDone := make(chan struct{})
	cancelWatchDone := make(chan struct{})
	go func() {
		defer close(cancelWatchDone)
		select {
		case <-ctx.Done():
			_ = conn.Close()
		case <-readDone:
		}
	}()
	defer func() {
		close(readDone)
		<-cancelWatchDone
		_ = conn.Close()
	}()

	_ = conn.SetDeadline(deadline)
	payload, _ := json.Marshal(DiscoverRequest{Type: "discover_req"})
	broadcastAddr := &net.UDPAddr{IP: net.IPv4bcast, Port: port}
	if _, err := conn.WriteToUDP(payload, broadcastAddr); err != nil {
		return nil, err
	}

	seen := make(map[string]Endpoint)
	buf := make([]byte, 2048)
	for ctx.Err() == nil {
		n, remote, err := conn.ReadFromUDP(buf)
		if err != nil {
			break
		}
		var resp DiscoverResponse
		if json.Unmarshal(buf[:n], &resp) != nil || resp.Type != "discover_resp" {
			continue
		}
		if !isValidDiscoveryTCPPort(resp.TCPPort) {
			continue
		}
		key := remote.IP.String() + fmt.Sprintf(":%d", resp.TCPPort)
		if _, exists := seen[key]; !exists && len(seen) >= maxUDPDiscoveredEndpoints {
			break
		}
		endpoint := Endpoint{HostID: resp.HostID, Address: remote.IP.String(), Port: resp.TCPPort, Transport: "udp"}
		seen[key] = endpoint
	}
	out := make([]Endpoint, 0, len(seen))
	for _, endpoint := range seen {
		out = append(out, endpoint)
	}
	return out, nil
}

func isValidDiscoveryTCPPort(port int) bool {
	return port > 0 && port <= 65535
}
