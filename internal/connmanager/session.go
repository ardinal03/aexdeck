package connmanager

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"sync"
	"time"

	"ubuntu-control-panel/internal/transport"
)

func (m *Manager) registerSession(sess *Session) bool {
	var replacedConn transport.Conn

	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return false
	}
	dev, ok := m.store.Get(sess.DeviceID)
	if !ok || !dev.Trusted || dev.PublicKeyBase64 != sess.PublicKeyBase64 {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return false
	}
	if existing, exists := m.activeSessions[sess.DeviceID]; exists {
		existing.Reconnectable = false
		replacedConn = existing.Conn
	}
	m.activeSessions[sess.DeviceID] = sess
	waiters := m.sessionWaiters[sess.DeviceID]
	delete(m.sessionWaiters, sess.DeviceID)
	m.mu.Unlock()

	if replacedConn != nil {
		_ = replacedConn.Close()
	}

	for _, ch := range waiters {
		select {
		case ch <- sess:
		default:
		}
	}

	if m.callbacks.OnSessionStart != nil {
		m.callbacks.OnSessionStart(sess)
	}
	return true
}

// registerSessionIfAbsent registers sess only if no active session already exists for sess.DeviceID.
// Returns (existing, false) if an active session already exists (closing sess.Conn),
// (sess, true) if sess was newly registered, or (nil, false) if the manager is closed or trust was revoked.
func (m *Manager) registerSessionIfAbsent(sess *Session) (*Session, bool) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return nil, false
	}
	if existing, exists := m.activeSessions[sess.DeviceID]; exists {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return existing, false
	}
	dev, ok := m.store.Get(sess.DeviceID)
	if !ok || !dev.Trusted || dev.PublicKeyBase64 != sess.PublicKeyBase64 {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return nil, false
	}
	m.activeSessions[sess.DeviceID] = sess
	waiters := m.sessionWaiters[sess.DeviceID]
	delete(m.sessionWaiters, sess.DeviceID)
	m.mu.Unlock()

	for _, ch := range waiters {
		select {
		case ch <- sess:
		default:
		}
	}

	if m.callbacks.OnSessionStart != nil {
		m.callbacks.OnSessionStart(sess)
	}
	return sess, true
}

func (m *Manager) addSessionWaiter(deviceID string) chan *Session {
	ch := make(chan *Session, 1)
	m.mu.Lock()
	m.sessionWaiters[deviceID] = append(m.sessionWaiters[deviceID], ch)
	m.mu.Unlock()
	return ch
}

func (m *Manager) removeSessionWaiter(deviceID string, target chan *Session) {
	m.mu.Lock()
	defer m.mu.Unlock()
	waiters := m.sessionWaiters[deviceID]
	for i, ch := range waiters {
		if ch == target {
			waiters = append(waiters[:i], waiters[i+1:]...)
			break
		}
	}
	if len(waiters) == 0 {
		delete(m.sessionWaiters, deviceID)
	} else {
		m.sessionWaiters[deviceID] = waiters
	}
}

func extractRemoteIP(remoteAddr string) string {
	if remoteAddr == "" {
		return ""
	}
	host, _, err := net.SplitHostPort(remoteAddr)
	if err == nil {
		return host
	}
	if ip := net.ParseIP(remoteAddr); ip != nil {
		return ip.String()
	}
	return ""
}

func (m *Manager) runSessionLoop(sess *Session, async bool) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return
	}
	m.wg.Add(1)
	m.mu.Unlock()

	if async {
		go func() {
			defer m.wg.Done()
			m.sessionLoop(sess)
		}()
		return
	}
	defer m.wg.Done()
	m.sessionLoop(sess)
}

func (m *Manager) sessionLoop(sess *Session) {
	macroSem := make(chan struct{}, maxConcurrentSessionMacros)
	var macroWg sync.WaitGroup

	defer func() {
		m.mu.Lock()
		current, ok := m.activeSessions[sess.DeviceID]
		wasCurrent := ok && current == sess
		if wasCurrent {
			delete(m.activeSessions, sess.DeviceID)
		}
		reconnectable := wasCurrent && sess.Reconnectable && !m.closed
		if reconnectable {
			m.wg.Add(1)
		}
		m.mu.Unlock()

		_ = sess.Conn.Close()
		macroWg.Wait()

		if !wasCurrent {
			return
		}

		_ = m.store.UpdateTransport(sess.DeviceID, "none")

		if m.callbacks.OnSessionEnd != nil {
			m.callbacks.OnSessionEnd(sess.DeviceID)
		}
		if reconnectable {
			go func() {
				defer m.wg.Done()
				m.reconnectSession(sess.DeviceID)
			}()
		}
	}()

	for {
		data, err := sess.Conn.ReadMessage()
		if err != nil {
			return
		}

		var msg transport.Message
		if err := json.Unmarshal(data, &msg); err != nil {
			continue
		}

		switch msg.Type {
		case transport.TypeDisconnect:
			var payload transport.DisconnectPayload
			if len(msg.Payload) > 0 {
				_ = json.Unmarshal(msg.Payload, &payload)
			}
			if payload.Reason == transport.DisconnectReasonManual || payload.Reason == transport.DisconnectReasonTrustRevoked {
				m.mu.Lock()
				sess.Reconnectable = false
				m.mu.Unlock()
			}
			return

		case transport.TypePing:
			pongMsg, _ := json.Marshal(transport.Message{Type: transport.TypePong})
			if err := writeMessageWithDeadline(sess.Conn, pongMsg, defaultWriteTimeout); err != nil {
				return
			}

		case transport.TypeMacroCmd:
			payloadCopy := append(json.RawMessage(nil), msg.Payload...)
			select {
			case macroSem <- struct{}{}:
				macroWg.Add(1)
				go func(rawPayload json.RawMessage) {
					defer func() {
						<-macroSem
						macroWg.Done()
					}()
					var req transport.MacroCommandRequest
					var resp *transport.MacroCommandResponse
					if err := json.Unmarshal(rawPayload, &req); err != nil {
						resp = &transport.MacroCommandResponse{Success: false, Error: "invalid macro command payload"}
					} else if m.callbacks.OnMacroCommand != nil {
						out, err := m.callbacks.OnMacroCommand(sess.DeviceID, req)
						if err != nil {
							resp = &transport.MacroCommandResponse{Success: false, Error: err.Error()}
						} else if out == nil {
							resp = &transport.MacroCommandResponse{Success: false, Error: "empty macro response"}
						} else {
							resp = out
						}
					} else {
						resp = &transport.MacroCommandResponse{Success: false, Error: "no macro handler configured"}
					}

					payload, _ := json.Marshal(resp)
					respMsg, _ := json.Marshal(transport.Message{
						Type:    transport.TypeMacroResp,
						Payload: payload,
					})
					if err := writeMessageWithDeadline(sess.Conn, respMsg, defaultWriteTimeout); err != nil {
						_ = sess.Conn.Close()
					}
				}(payloadCopy)
			default:
				busyResp := &transport.MacroCommandResponse{Success: false, Error: "too many concurrent macro commands"}
				payload, _ := json.Marshal(busyResp)
				respMsg, _ := json.Marshal(transport.Message{
					Type:    transport.TypeMacroResp,
					Payload: payload,
				})
				if err := writeMessageWithDeadline(sess.Conn, respMsg, defaultWriteTimeout); err != nil {
					return
				}
			}
		}
	}
}

// RemoveDevice revokes trust and closes active connection for a device.
func (m *Manager) RemoveDevice(deviceID string) error {
	if err := m.store.Remove(deviceID); err != nil {
		return err
	}

	var activeSess *Session
	var pendingConn transport.Conn

	m.mu.Lock()
	if sess, ok := m.activeSessions[deviceID]; ok {
		delete(m.activeSessions, deviceID)
		if sess != nil {
			sess.Reconnectable = false
			activeSess = sess
		}
	}
	if pending, ok := m.pendingPairings[deviceID]; ok {
		if pending.timer != nil {
			pending.timer.Stop()
		}
		delete(m.pendingPairings, deviceID)
		pendingConn = pending.Conn
	}
	m.mu.Unlock()

	if pendingConn != nil {
		_ = pendingConn.Close()
	}
	if activeSess != nil {
		if activeSess.Conn != nil {
			_ = writeEnvelopeWithDeadline(activeSess.Conn, transport.TypeDisconnect, transport.DisconnectPayload{
				Reason: transport.DisconnectReasonTrustRevoked,
			}, 500*time.Millisecond)
			_ = activeSess.Conn.Close()
		}
		if m.callbacks.OnSessionEnd != nil {
			m.callbacks.OnSessionEnd(deviceID)
		}
	}

	return nil
}

// DisconnectSession closes the active connection for a device without revoking trust.
func (m *Manager) DisconnectSession(deviceID string) error {
	m.mu.Lock()
	sess, ok := m.activeSessions[deviceID]
	if ok {
		delete(m.activeSessions, deviceID)
		if sess != nil {
			sess.Reconnectable = false
		}
	}
	m.mu.Unlock()

	if ok && sess != nil {
		if sess.Conn != nil {
			_ = writeEnvelopeWithDeadline(sess.Conn, transport.TypeDisconnect, transport.DisconnectPayload{
				Reason: transport.DisconnectReasonManual,
			}, 500*time.Millisecond)
			_ = sess.Conn.Close()
		}
		_ = m.store.UpdateTransport(deviceID, "none")
		if m.callbacks.OnSessionEnd != nil {
			m.callbacks.OnSessionEnd(deviceID)
		}
	}
	return nil
}

// SendMessage sends an unsolicited protocol message to a specific active session.
func (m *Manager) SendMessage(deviceID string, msgType string, payload any) error {
	m.mu.RLock()
	sess, ok := m.activeSessions[deviceID]
	m.mu.RUnlock()
	if !ok || sess == nil || sess.Conn == nil {
		return fmt.Errorf("no active session for device %s", deviceID)
	}
	if err := writeEnvelopeWithDeadline(sess.Conn, msgType, payload, defaultWriteTimeout); err != nil {
		_ = sess.Conn.Close()
		return err
	}
	return nil
}

// BroadcastMessage sends an unsolicited protocol message to all active authenticated sessions.
func (m *Manager) BroadcastMessage(msgType string, payload any) {
	m.mu.RLock()
	sessions := make([]*Session, 0, len(m.activeSessions))
	for _, s := range m.activeSessions {
		if s != nil && s.Conn != nil {
			sessions = append(sessions, s)
		}
	}
	m.mu.RUnlock()

	if len(sessions) == 0 {
		return
	}
	data, err := marshalEnvelope(msgType, payload)
	if err != nil {
		return
	}
	if len(sessions) == 1 {
		if err := writeMessageWithDeadline(sessions[0].Conn, data, defaultWriteTimeout); err != nil {
			_ = sessions[0].Conn.Close()
		}
		return
	}
	var wg sync.WaitGroup
	for _, s := range sessions {
		wg.Add(1)
		go func(conn transport.Conn) {
			defer wg.Done()
			if err := writeMessageWithDeadline(conn, data, defaultWriteTimeout); err != nil {
				_ = conn.Close()
			}
		}(s.Conn)
	}
	wg.Wait()
}

func writeEnvelopeWithDeadline(conn transport.Conn, msgType string, payload any, timeout time.Duration) error {
	data, err := marshalEnvelope(msgType, payload)
	if err != nil {
		return err
	}
	return writeMessageWithDeadline(conn, data, timeout)
}

func marshalEnvelope(msgType string, payload any) ([]byte, error) {
	var raw json.RawMessage
	if payload != nil {
		b, err := json.Marshal(payload)
		if err != nil {
			return nil, err
		}
		raw = b
	}
	return json.Marshal(transport.Message{
		Type:    msgType,
		Payload: raw,
	})
}

var defaultReconnectBackoff = []time.Duration{
	2 * time.Second,
	4 * time.Second,
	8 * time.Second,
	15 * time.Second,
	30 * time.Second,
}

func (m *Manager) effectiveReconnectBackoff() []time.Duration {
	m.mu.RLock()
	custom := m.reconnectBackoff
	m.mu.RUnlock()
	if len(custom) > 0 {
		return custom
	}
	return defaultReconnectBackoff
}

// Reconnect is attempted with bounded backoff for unexpected drops of trusted sessions.
func (m *Manager) reconnectSession(deviceID string) {
	for _, delay := range m.effectiveReconnectBackoff() {
		select {
		case <-m.stopCh:
			return
		case <-time.After(delay):
		}

		m.mu.RLock()
		closed := m.closed
		_, alreadyActive := m.activeSessions[deviceID]
		m.mu.RUnlock()
		if closed || alreadyActive {
			return
		}
		if dev, ok := m.store.Get(deviceID); !ok || !dev.Trusted {
			return
		}

		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_, err := m.ConnectDevice(ctx, deviceID, 2*time.Second)
		cancel()
		if err == nil {
			return
		}
	}
}
