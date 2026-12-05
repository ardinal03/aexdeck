package connmanager

import (
	"log"
	"sync"
	"time"

	"ubuntu-control-panel/internal/discovery"
	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
)

const (
	defaultChallengeTTL      = 30 * time.Second
	defaultPendingPairingTTL = 2 * time.Minute
	defaultHandshakeTimeout  = 10 * time.Second
	maxConcurrentHandshakes  = 16
	maxPendingPairings       = 16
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
	OnPendingPairing func(pending PendingPairing)
	OnSessionStart   func(session *Session)
	OnSessionEnd     func(deviceID string)
	OnMacroCommand   func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error)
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
	challengeTTL      time.Duration
	pendingPairingTTL time.Duration
	handshakeTimeout  time.Duration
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

// AddListener registers and starts accepting connections on a network transport listener.
func (m *Manager) AddListener(l transport.Listener) {
	m.mu.Lock()
	m.listeners = append(m.listeners, l)
	m.mu.Unlock()

	m.wg.Add(1)
	go func() {
		defer m.wg.Done()
		m.listenLoop(l)
	}()
}

func (m *Manager) listenLoop(l transport.Listener) {
	for {
		conn, err := l.Accept()
		if err != nil {
			select {
			case <-m.stopCh:
				return
			default:
				log.Printf("[%s] Accept error: %v", l.TransportType(), err)
				return
			}
		}

		m.mu.RLock()
		closed := m.closed
		m.mu.RUnlock()
		if closed {
			_ = conn.Close()
			return
		}

		m.wg.Add(1)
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
	close(m.stopCh)
	for _, l := range m.listeners {
		_ = l.Close()
	}
	for _, s := range m.activeSessions {
		s.Reconnectable = false
		_ = s.Conn.Close()
	}
	for id, p := range m.pendingPairings {
		if p.timer != nil {
			p.timer.Stop()
		}
		_ = p.Conn.Close()
		delete(m.pendingPairings, id)
	}
	m.mu.Unlock()
	m.wg.Wait()
}
