package connmanager

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"time"

	"ubuntu-control-panel/internal/transport"
)

func (m *Manager) registerSession(sess *Session) bool {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		_ = sess.Conn.Close()
		return false
	}
	if existing, ok := m.activeSessions[sess.DeviceID]; ok {
		_ = existing.Conn.Close()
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
	return true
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
		case transport.TypePing:
			pongMsg, _ := json.Marshal(transport.Message{Type: transport.TypePong})
			_ = sess.Conn.WriteMessage(pongMsg)

		case transport.TypeMacroCmd:
			var req transport.MacroCommandRequest
			var resp *transport.MacroCommandResponse
			if err := json.Unmarshal(msg.Payload, &req); err != nil {
				resp = &transport.MacroCommandResponse{Success: false, Error: "invalid macro command payload"}
			} else if m.callbacks.OnMacroCommand != nil {
				out, err := m.callbacks.OnMacroCommand(sess.DeviceID, req)
				if err != nil {
					resp = &transport.MacroCommandResponse{Success: false, Error: err.Error()}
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
			_ = sess.Conn.WriteMessage(respMsg)
		}
	}
}

// RemoveDevice revokes trust and closes active connection for a device.
func (m *Manager) RemoveDevice(deviceID string) error {
	m.mu.Lock()
	if sess, ok := m.activeSessions[deviceID]; ok {
		delete(m.activeSessions, deviceID)
		sess.Reconnectable = false
		_ = sess.Conn.Close()
	}
	if pending, ok := m.pendingPairings[deviceID]; ok {
		if pending.timer != nil {
			pending.timer.Stop()
		}
		delete(m.pendingPairings, deviceID)
		_ = pending.Conn.Close()
	}
	m.mu.Unlock()

	return m.store.Remove(deviceID)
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
		_ = sess.Conn.Close()
		_ = m.store.UpdateTransport(deviceID, "none")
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
	return writeEnvelope(sess.Conn, msgType, payload)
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
	for _, s := range sessions {
		_ = s.Conn.WriteMessage(data)
	}
}

func writeEnvelope(conn transport.Conn, msgType string, payload any) error {
	data, err := marshalEnvelope(msgType, payload)
	if err != nil {
		return err
	}
	return conn.WriteMessage(data)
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

// Reconnect is attempted only for outbound sessions.
func (m *Manager) reconnectSession(deviceID string) {
	for attempt := 1; attempt <= 3; attempt++ {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_, err := m.ConnectDevice(ctx, deviceID, 2*time.Second)
		cancel()
		if err == nil {
			return
		}
		select {
		case <-m.stopCh:
			return
		case <-time.After(time.Duration(attempt) * time.Second):
		}
	}
}
