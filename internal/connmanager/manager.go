package connmanager

import (
	"context"
	"errors"
	"log"
	"net"
	"strings"
	"sync"
	"time"
	"unicode"

	"aexdeck/internal/discovery"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
)

const (
	defaultChallengeTTL           = 30 * time.Second
	defaultPendingPairingTTL      = 2 * time.Minute
	defaultPendingReplaceCooldown = 5 * time.Second
	defaultHandshakeTimeout       = 10 * time.Second
	defaultWriteTimeout        = 5 * time.Second
	expiryWriteTimeout         = 2 * time.Second
	maxConcurrentHandshakes    = 16
	maxPendingPairings         = 16
	maxConcurrentSessionMacros = 4
	maxConcurrentNetworkWakes  = 4
	defaultNetWakeCooldown     = 5 * time.Second
	maxDeviceNameLen           = 128
	maxRemoteErrorLen          = 256
)

type PendingPairing struct {
	DeviceID        string
	DeviceName      string
	PublicKeyBase64 string
	Transport       transport.TransportType
	RemoteAddr      string
	Conn            transport.Conn
	RequestedAt     time.Time
	timer           *time.Timer
}

type Session struct {
	DeviceID        string
	DeviceName      string
	PublicKeyBase64 string
	ActiveTransport transport.TransportType
	RemoteAddr      string
	Conn            transport.Conn
	ConnectedAt     time.Time
	Reconnectable   bool
}

type Callbacks struct {
	OnPendingPairing        func(pending PendingPairing)
	OnPendingPairingExpired func(deviceID string)
	OnSessionStart          func(session *Session)
	OnSessionEnd            func(deviceID string)
	OnMacroCommand          func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error)
}

type Manager struct {
	mu                sync.RWMutex
	hostIdentity      *identity.HostIdentity
	hostVersion       string
	store             *identity.Store
	listeners         []transport.Listener
	dialers           map[transport.TransportType]transport.Dialer
	discovery         *discovery.Manager
	udpDiscoveryPort  int
	tcpPort           int
	activeSessions    map[string]*Session        // key: DeviceID
	sessionWaiters    map[string][]chan *Session // key: DeviceID
	pendingPairings   map[string]*PendingPairing // key: DeviceID
	activeChallenges  map[string]time.Time       // key: challengeHex -> expiresAt
	challengeTTL           time.Duration
	pendingPairingTTL      time.Duration
	pendingReplaceCooldown time.Duration
	handshakeTimeout       time.Duration
	reconnectBackoff  []time.Duration
	netWakeCooldown   time.Duration
	lastNetWakeAt     time.Time
	netChangeCancel   context.CancelFunc
	localIPsFn        func() map[string]bool
	handshakeSlots    chan struct{}
	callbacks         Callbacks
	stopCh            chan struct{}
	closed            bool
	wg                sync.WaitGroup
}

func NewManager(hostIdentity *identity.HostIdentity, store *identity.Store, callbacks Callbacks) *Manager {
	return &Manager{
		hostIdentity:      hostIdentity,
		store:             store,
		dialers:           make(map[transport.TransportType]transport.Dialer),
		activeSessions:    make(map[string]*Session),
		sessionWaiters:    make(map[string][]chan *Session),
		pendingPairings:   make(map[string]*PendingPairing),
		activeChallenges:  make(map[string]time.Time),
		challengeTTL:      defaultChallengeTTL,
		pendingPairingTTL: defaultPendingPairingTTL,
		handshakeTimeout:  defaultHandshakeTimeout,
		handshakeSlots:    make(chan struct{}, maxConcurrentHandshakes),
		callbacks:         callbacks,
		stopCh:            make(chan struct{}),
	}
}

// SetHostVersion sets the host version reported in handshake responses for diagnostics.
func (m *Manager) SetHostVersion(version string) {
	m.mu.Lock()
	m.hostVersion = version
	m.mu.Unlock()
}

func (m *Manager) currentHostVersion() string {
	m.mu.RLock()
	v := m.hostVersion
	m.mu.RUnlock()
	return v
}

// SetChallengeTTL overrides the inbound challenge validity duration.
func (m *Manager) SetChallengeTTL(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.challengeTTL = d
	m.mu.Unlock()
}

// SetPendingPairingTTL overrides the pending pairing expiration duration.
func (m *Manager) SetPendingPairingTTL(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.pendingPairingTTL = d
	m.mu.Unlock()
}

// SetHandshakeTimeout overrides the inbound unauthenticated handshake/challenge deadline.
func (m *Manager) SetHandshakeTimeout(d time.Duration) {
	if d <= 0 {
		return
	}
	m.mu.Lock()
	m.handshakeTimeout = d
	m.mu.Unlock()
}

func (m *Manager) effectiveHandshakeTimeout() time.Duration {
	m.mu.RLock()
	d := m.handshakeTimeout
	m.mu.RUnlock()
	if d <= 0 {
		return defaultHandshakeTimeout
	}
	return d
}

func setConnDeadline(conn transport.Conn, t time.Time) {
	if dc, ok := conn.(transport.DeadlineConn); ok {
		_ = dc.SetDeadline(t)
	}
}

func setConnMaxMessageSize(conn transport.Conn, limit uint32) {
	if lim, ok := conn.(transport.MessageSizeLimiter); ok {
		lim.SetMaxMessageSize(limit)
	}
}

func writeMessageWithDeadline(conn transport.Conn, data []byte, timeout time.Duration) error {
	if conn == nil {
		return errors.New("connection is nil")
	}
	if wd, ok := conn.(transport.WriteDeadlineConn); ok && timeout > 0 {
		return wd.WriteMessageWithDeadline(data, timeout)
	}
	if rw, ok := conn.(transport.ReadWriteDeadlineConn); ok && timeout > 0 {
		_ = rw.SetWriteDeadline(time.Now().Add(timeout))
		defer func() {
			_ = rw.SetWriteDeadline(time.Time{})
		}()
	}
	return conn.WriteMessage(data)
}

func sanitizeText(s string, maxRunes int) string {
	var b strings.Builder
	b.Grow(len(s))
	count := 0
	for _, r := range s {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			continue
		}
		if maxRunes > 0 && count >= maxRunes {
			break
		}
		b.WriteRune(r)
		count++
	}
	return strings.TrimSpace(b.String())
}

func sanitizeDeviceName(name string) string {
	cleaned := sanitizeText(name, maxDeviceNameLen)
	if cleaned == "" && strings.TrimSpace(name) != "" {
		return "Unknown Device"
	}
	return cleaned
}

// AddListener registers and starts accepting connections on a network transport listener.
func (m *Manager) AddListener(l transport.Listener) {
	if l == nil {
		return
	}
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = l.Close()
		return
	}
	m.listeners = append(m.listeners, l)
	m.wg.Add(1)
	m.mu.Unlock()

	go func() {
		defer m.wg.Done()
		m.listenLoop(l)
	}()
}

func (m *Manager) listenLoop(l transport.Listener) {
	var backoff time.Duration
	const (
		minAcceptBackoff = 50 * time.Millisecond
		maxAcceptBackoff = 1 * time.Second
	)
	for {
		conn, err := l.Accept()
		if err != nil {
			select {
			case <-m.stopCh:
				return
			default:
			}
			if errors.Is(err, net.ErrClosed) {
				return
			}
			if backoff == 0 {
				backoff = minAcceptBackoff
			} else {
				backoff *= 2
				if backoff > maxAcceptBackoff {
					backoff = maxAcceptBackoff
				}
			}
			log.Printf("[%s] Transient accept error (retrying in %v): %v", l.TransportType(), backoff, err)
			timer := time.NewTimer(backoff)
			select {
			case <-m.stopCh:
				timer.Stop()
				return
			case <-timer.C:
			}
			continue
		}
		backoff = 0

		m.mu.Lock()
		if m.closed {
			m.mu.Unlock()
			_ = conn.Close()
			return
		}
		m.wg.Add(1)
		m.mu.Unlock()

		go func(c transport.Conn) {
			defer m.wg.Done()
			m.handleIncomingConn(c)
		}(conn)
	}
}

// ListActiveSessions returns all currently connected sessions.
func (m *Manager) ListActiveSessions() []*Session {
	m.mu.RLock()
	defer m.mu.RUnlock()
	list := make([]*Session, 0, len(m.activeSessions))
	for _, s := range m.activeSessions {
		list = append(list, s)
	}
	return list
}

// ListPendingPairings returns all pending pairing requests.
func (m *Manager) ListPendingPairings() []PendingPairing {
	m.mu.RLock()
	defer m.mu.RUnlock()
	list := make([]PendingPairing, 0, len(m.pendingPairings))
	for _, p := range m.pendingPairings {
		list = append(list, *p)
	}
	return list
}

// AddDialer registers a transport dialer for outbound connections.
func (m *Manager) AddDialer(d transport.Dialer) {
	if d == nil {
		return
	}
	m.mu.Lock()
	m.dialers[d.TransportType()] = d
	m.mu.Unlock()
}

// AddDiscovery registers discovery used by outbound ConnectDevice calls.
func (m *Manager) AddDiscovery(mgr *discovery.Manager, udpPort int) {
	m.mu.Lock()
	m.discovery = mgr
	m.udpDiscoveryPort = udpPort
	m.mu.Unlock()
}

// SetTCPPort records the local TLS listening port advertised in UDP wake connect_req packets.
func (m *Manager) SetTCPPort(port int) {
	m.mu.Lock()
	m.tcpPort = port
	m.mu.Unlock()
}

// Close shuts down all listeners, active sessions, and pending pairings cleanly.
func (m *Manager) Close() {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	m.closed = true
	if m.netChangeCancel != nil {
		m.netChangeCancel()
		m.netChangeCancel = nil
	}
	close(m.stopCh)
	for _, l := range m.listeners {
		_ = l.Close()
	}
	activeConns := make([]transport.Conn, 0, len(m.activeSessions))
	for _, s := range m.activeSessions {
		s.Reconnectable = false
		if s.Conn != nil {
			activeConns = append(activeConns, s.Conn)
		}
	}
	for id, p := range m.pendingPairings {
		if p.timer != nil {
			p.timer.Stop()
		}
		_ = p.Conn.Close()
		delete(m.pendingPairings, id)
	}
	m.mu.Unlock()
	for _, conn := range activeConns {
		_ = writeEnvelopeWithDeadline(conn, transport.TypeDisconnect, transport.DisconnectPayload{
			Reason: transport.DisconnectReasonHostShutdown,
		}, 300*time.Millisecond)
		_ = conn.Close()
	}
	m.wg.Wait()
}
