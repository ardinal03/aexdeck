package discovery

import (
	"log"
	"net"
	"sort"
	"strings"
	"time"
)

const defaultNetWatchInterval = 2 * time.Second

// virtualOrTunnelPrefixes lists common container, VM, bridge, and VPN tunnel interface
// name prefixes that should not trigger LAN mDNS refreshes or wake storms.
var virtualOrTunnelPrefixes = []string{
	"docker",
	"br-",
	"veth",
	"virbr",
	"cni",
	"flannel",
	"podman",
	"lxc",
	"lxd",
	"kube-",
	"tun",
	"tap",
	"wg",
	"tailscale",
	"zt",
	"utun",
	"ppp",
	"vboxnet",
	"vmnet",
	"dummy",
}

func isVirtualOrTunnelInterface(name string) bool {
	lower := strings.ToLower(strings.TrimSpace(name))
	if lower == "" {
		return true
	}
	for _, prefix := range virtualOrTunnelPrefixes {
		if strings.HasPrefix(lower, prefix) {
			return true
		}
	}
	return false
}

// localIPv4Fingerprint returns a deterministic snapshot of all up, non-loopback,
// non-point-to-point, non-virtual, non-link-local IPv4 interface addresses on the host.
func localIPv4Fingerprint() string {
	return localIPv4FingerprintFrom(net.Interfaces)
}

func localIPv4FingerprintFrom(interfacesFn func() ([]net.Interface, error)) string {
	ifaces, err := interfacesFn()
	if err != nil {
		return ""
	}
	entries := make([]string, 0, len(ifaces))
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 ||
			iface.Flags&net.FlagLoopback != 0 ||
			iface.Flags&net.FlagPointToPoint != 0 ||
			isVirtualOrTunnelInterface(iface.Name) {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, addr := range addrs {
			ipNet, ok := addr.(*net.IPNet)
			if !ok || ipNet.IP == nil {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || ip4.IsLoopback() || ip4.IsLinkLocalUnicast() {
				continue
			}
			entries = append(entries, iface.Name+"="+ipNet.String())
		}
	}
	sort.Strings(entries)
	return strings.Join(entries, ";")
}

func (m *Manager) watchNetworkChanges() {
	defer m.wg.Done()
	interval := m.watchInterval
	if interval <= 0 {
		interval = defaultNetWatchInterval
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-m.stopCh:
			return
		case <-ticker.C:
			m.checkAndRefreshNetwork(localIPv4Fingerprint())
		}
	}
}

func (m *Manager) checkAndRefreshNetwork(fp string) {
	m.mu.Lock()
	fpChanged := fp != m.lastFingerprint
	needsRetry := m.mdnsNeedsRetry && fp != ""
	if !fpChanged && !needsRetry {
		m.mu.Unlock()
		return
	}
	m.lastFingerprint = fp
	cfg := m.cfg
	startMDNS := m.startMDNSFn
	cb := m.onNetworkChange
	oldMDNS := m.mdns
	if fp != "" {
		m.mdns = nil
	}
	m.mu.Unlock()

	if fp == "" {
		return
	}

	if oldMDNS != nil {
		oldMDNS.Stop()
	}

	select {
	case <-m.stopCh:
		return
	default:
	}

	if startMDNS != nil {
		newMDNS, err := startMDNS(cfg.InstanceName, cfg.HostID, cfg.TCPPort)
		if err != nil {
			log.Printf("Warning: mDNS refresh on network change failed (will retry): %v", err)
			m.mu.Lock()
			m.mdnsNeedsRetry = true
			m.mu.Unlock()
		} else {
			m.mu.Lock()
			select {
			case <-m.stopCh:
				m.mu.Unlock()
				newMDNS.Stop()
				return
			default:
				m.mdns = newMDNS
				m.mdnsNeedsRetry = false
			}
			m.mu.Unlock()
			log.Printf("Refreshed mDNS announcement after local network change")
		}
	}

	if fpChanged && cb != nil {
		go cb()
	}
}
