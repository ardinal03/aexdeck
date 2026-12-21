package extsdk

import (
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"
)

const (
	EnvSocketPath  = "AEXDECK_EXT_SOCKET"
	EnvAuthToken   = "AEXDECK_EXT_TOKEN" //nolint:gosec // G101: environment variable name, not a credential
	EnvDevelopment = "AEXDECK_DEV"

	PreAuthMaxFrameBytes = 64 * 1024
	MaxFrameBytes        = 10 * 1024 * 1024
	DefaultWriteTimeout  = 5 * time.Second
)

const (
	MsgHello     = "hello"
	MsgHelloAck  = "hello_ack"
	MsgCmdReq    = "cmd_req"
	MsgCmdResp   = "cmd_resp"
	MsgStatePush = "state_push"
	MsgVarUpdate = "var_update"
	MsgSyncState = "sync_state"
	MsgHostCall  = "host_call"
	MsgHostResp  = "host_resp"
	MsgShutdown  = "shutdown"
)

// Envelope is the framed JSON-RPC message exchanged between Core and an extension.
type Envelope struct {
	Type    string          `json:"type"`
	Payload json.RawMessage `json:"payload,omitempty"`
}

type HelloPayload struct {
	APIVersion int    `json:"api_version"`
	ID         string `json:"id"`
	Version    string `json:"version"`
	Token      string `json:"token"`
}

type HelloAckPayload struct {
	OK          bool   `json:"ok"`
	Development bool   `json:"development"`
	DataDir     string `json:"data_dir"`
	Error       string `json:"error,omitempty"`
}

type CmdReqPayload struct {
	ReqID     string          `json:"req_id"`
	Action    string          `json:"action"`
	MacroID   string          `json:"macro_id"`
	Params    json.RawMessage `json:"params,omitempty"`
	TimeoutMs int64           `json:"timeout_ms,omitempty"`
}

type CmdRespPayload struct {
	ReqID   string `json:"req_id"`
	Success bool   `json:"success"`
	Output  string `json:"output,omitempty"`
	Error   string `json:"error,omitempty"`
}

type StatePushPayload struct {
	StateType string          `json:"state_type"`
	DeviceID  string          `json:"device_id,omitempty"`
	Payload   json.RawMessage `json:"payload"`
}

// VarUpdatePayload pushes declared live variables from an extension to Core for Android Dynamic Tiles.
type VarUpdatePayload struct {
	DeviceID  string         `json:"device_id,omitempty"`
	Variables map[string]any `json:"variables,omitempty"`
	Clear     []string       `json:"clear,omitempty"`
}

type SyncStatePayload struct {
	DeviceID string `json:"device_id,omitempty"`
}

type HostCallPayload struct {
	ReqID  string          `json:"req_id"`
	Method string          `json:"method"`
	Params json.RawMessage `json:"params,omitempty"`
}

type HostRespPayload struct {
	ReqID   string          `json:"req_id"`
	Success bool            `json:"success"`
	Result  json.RawMessage `json:"result,omitempty"`
	Error   string          `json:"error,omitempty"`
}

// FrameConn wraps a Unix socket net.Conn with 4-byte length-prefixed JSON framing.
type FrameConn struct {
	conn     net.Conn
	writeMu  sync.Mutex
	maxBytes atomic.Uint32
}

func NewFrameConn(conn net.Conn, maxBytes uint32) *FrameConn {
	if maxBytes == 0 || maxBytes > MaxFrameBytes {
		maxBytes = MaxFrameBytes
	}
	fc := &FrameConn{conn: conn}
	fc.maxBytes.Store(maxBytes)
	return fc
}

func (f *FrameConn) SetMaxBytes(maxBytes uint32) {
	if maxBytes == 0 || maxBytes > MaxFrameBytes {
		maxBytes = MaxFrameBytes
	}
	f.maxBytes.Store(maxBytes)
}

func (f *FrameConn) SetReadDeadline(t time.Time) error {
	return f.conn.SetReadDeadline(t)
}

func (f *FrameConn) Close() error {
	return f.conn.Close()
}

func (f *FrameConn) ReadEnvelope() (Envelope, error) {
	var header [4]byte
	if _, err := io.ReadFull(f.conn, header[:]); err != nil {
		return Envelope{}, err
	}
	length := binary.BigEndian.Uint32(header[:])
	maxLen := f.maxBytes.Load()
	if length == 0 || length > maxLen {
		return Envelope{}, fmt.Errorf("invalid ipc frame length %d (max %d)", length, maxLen)
	}
	buf := make([]byte, length)
	if _, err := io.ReadFull(f.conn, buf); err != nil {
		return Envelope{}, err
	}
	var env Envelope
	if err := json.Unmarshal(buf, &env); err != nil {
		return Envelope{}, fmt.Errorf("decode ipc envelope: %w", err)
	}
	return env, nil
}

func (f *FrameConn) WriteEnvelope(msgType string, payload any) error {
	var raw json.RawMessage
	if payload != nil {
		data, err := json.Marshal(payload)
		if err != nil {
			return fmt.Errorf("marshal ipc payload: %w", err)
		}
		raw = data
	}
	encoded, err := json.Marshal(Envelope{Type: msgType, Payload: raw})
	if err != nil {
		return fmt.Errorf("marshal ipc envelope: %w", err)
	}
	if len(encoded) == 0 || len(encoded) > MaxFrameBytes {
		return fmt.Errorf("ipc frame too large: %d", len(encoded))
	}
	frame := make([]byte, 4+len(encoded))
	binary.BigEndian.PutUint32(frame[:4], uint32(len(encoded)))
	copy(frame[4:], encoded)

	f.writeMu.Lock()
	defer f.writeMu.Unlock()
	_ = f.conn.SetWriteDeadline(time.Now().Add(DefaultWriteTimeout))
	if _, err := f.conn.Write(frame); err != nil {
		// Any partial write or deadline timeout leaves the stream framing ambiguous;
		// fail fast by closing the connection so both peers reconnect cleanly.
		_ = f.conn.Close()
		return err
	}
	return nil
}
