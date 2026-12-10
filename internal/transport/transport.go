package transport

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"
)

type TransportType string

const (
	TransportWiFi TransportType = "wifi"
	TransportLAN  TransportType = "lan"

	// MaxMessageSize is the maximum authenticated aexdeck-1 frame payload size (10 MiB).
	MaxMessageSize uint32 = 10 * 1024 * 1024
	// PreAuthMaxMessageSize bounds unauthenticated handshake/challenge frames (64 KiB).
	PreAuthMaxMessageSize uint32 = 64 * 1024

	frameReadChunkSize = 64 * 1024
)

// Conn represents an abstract bidirectional connection channel.
type Conn interface {
	ReadMessage() ([]byte, error)
	WriteMessage(data []byte) error
	RemoteAddr() string
	TransportType() TransportType
	Close() error
}

// DeadlineConn is optionally implemented by network-backed Conn implementations
// to enforce handshake and idle read/write deadlines.
type DeadlineConn interface {
	SetDeadline(t time.Time) error
}

// ReadWriteDeadlineConn is optionally implemented by network-backed Conn
// implementations to set independent read and write deadlines.
type ReadWriteDeadlineConn interface {
	SetReadDeadline(t time.Time) error
	SetWriteDeadline(t time.Time) error
}

// WriteDeadlineConn is optionally implemented by Conn implementations that
// enforce per-write deadlines atomically under their write mutex.
type WriteDeadlineConn interface {
	WriteMessageWithDeadline(data []byte, timeout time.Duration) error
}

// MessageSizeLimiter is optionally implemented by Conn implementations to
// tighten or raise the maximum accepted inbound frame size (e.g. pre-auth vs post-auth).
type MessageSizeLimiter interface {
	SetMaxMessageSize(limit uint32)
}

// LocalAddrConn is optionally implemented by network-backed Conn implementations
// to expose the local endpoint address (e.g. for stale interface detection on network switch).
type LocalAddrConn interface {
	LocalAddr() string
}

// Listener represents an abstract network listener for incoming client connections.
type Listener interface {
	Accept() (Conn, error)
	Close() error
	Addr() string
	TransportType() TransportType
}

// Dialer represents an abstract dialer for establishing connections to remote addresses.
type Dialer interface {
	Dial(address string, timeout time.Duration) (Conn, error)
	TransportType() TransportType
}

// ContextDialer is optionally implemented by Dialer implementations that support
// cancellation via context.Context.
type ContextDialer interface {
	DialContext(ctx context.Context, address string) (Conn, error)
	TransportType() TransportType
}

// FrameConn wraps net.Conn with 4-byte big-endian length prefix framing.
type FrameConn struct {
	netConn        net.Conn
	transportType  TransportType
	maxMessageSize atomic.Uint32
	readMu         sync.Mutex
	writeMu        sync.Mutex
}

func NewFrameConn(c net.Conn, ttype TransportType) *FrameConn {
	fc := &FrameConn{
		netConn:       c,
		transportType: ttype,
	}
	fc.maxMessageSize.Store(MaxMessageSize)
	return fc
}

// SetMaxMessageSize configures the maximum inbound frame length accepted by ReadMessage.
// Zero or values above MaxMessageSize reset the limit to MaxMessageSize.
func (f *FrameConn) SetMaxMessageSize(limit uint32) {
	if limit == 0 || limit > MaxMessageSize {
		limit = MaxMessageSize
	}
	f.maxMessageSize.Store(limit)
}

func (f *FrameConn) effectiveMaxMessageSize() uint32 {
	limit := f.maxMessageSize.Load()
	if limit == 0 || limit > MaxMessageSize {
		return MaxMessageSize
	}
	return limit
}

func (f *FrameConn) ReadMessage() ([]byte, error) {
	f.readMu.Lock()
	defer f.readMu.Unlock()

	if f.netConn == nil {
		return nil, errors.New("connection is nil")
	}

	var length uint32
	if err := binary.Read(f.netConn, binary.BigEndian, &length); err != nil {
		return nil, err
	}
	if length == 0 {
		return nil, errors.New("message length must be greater than zero")
	}
	maxLen := f.effectiveMaxMessageSize()
	if length > maxLen {
		return nil, fmt.Errorf("message length %d exceeds maximum limit %d", length, maxLen)
	}
	if length <= frameReadChunkSize {
		buf := make([]byte, length)
		if _, err := io.ReadFull(f.netConn, buf); err != nil {
			return nil, err
		}
		return buf, nil
	}

	// Read frames larger than 64 KiB incrementally so a spoofed header cannot force
	// a single upfront 10 MiB allocation before the peer actually transmits bytes.
	out := make([]byte, 0, frameReadChunkSize)
	chunk := make([]byte, frameReadChunkSize)
	remaining := int(length)
	for remaining > 0 {
		toRead := frameReadChunkSize
		if remaining < toRead {
			toRead = remaining
		}
		n, err := io.ReadFull(f.netConn, chunk[:toRead])
		if err != nil {
			return nil, err
		}
		out = append(out, chunk[:n]...)
		remaining -= n
	}
	return out, nil
}

func (f *FrameConn) WriteMessage(data []byte) error {
	f.writeMu.Lock()
	defer f.writeMu.Unlock()
	return f.writeMessageLocked(data)
}

func (f *FrameConn) WriteMessageWithDeadline(data []byte, timeout time.Duration) error {
	f.writeMu.Lock()
	defer f.writeMu.Unlock()

	if f.netConn != nil && timeout > 0 {
		_ = f.netConn.SetWriteDeadline(time.Now().Add(timeout))
		defer func() {
			_ = f.netConn.SetWriteDeadline(time.Time{})
		}()
	}
	return f.writeMessageLocked(data)
}

func (f *FrameConn) writeMessageLocked(data []byte) error {
	if len(data) == 0 {
		return errors.New("message length must be greater than zero")
	}
	if len(data) > int(MaxMessageSize) {
		return fmt.Errorf("message length %d exceeds maximum limit", len(data))
	}
	if f.netConn == nil {
		return errors.New("connection is nil")
	}

	if len(data) <= 64*1024 {
		frame := make([]byte, 4+len(data))
		binary.BigEndian.PutUint32(frame[:4], uint32(len(data)))
		copy(frame[4:], data)
		return writeFull(f.netConn, frame)
	}

	var lengthBuf [4]byte
	binary.BigEndian.PutUint32(lengthBuf[:], uint32(len(data)))
	if err := writeFull(f.netConn, lengthBuf[:]); err != nil {
		return err
	}
	return writeFull(f.netConn, data)
}

func writeFull(w io.Writer, data []byte) error {
	for len(data) > 0 {
		n, err := w.Write(data)
		if err != nil {
			return err
		}
		if n == 0 {
			return io.ErrShortWrite
		}
		data = data[n:]
	}
	return nil
}

func (f *FrameConn) RemoteAddr() string {
	if f.netConn == nil || f.netConn.RemoteAddr() == nil {
		return ""
	}
	return f.netConn.RemoteAddr().String()
}

func (f *FrameConn) LocalAddr() string {
	if f.netConn == nil || f.netConn.LocalAddr() == nil {
		return ""
	}
	return f.netConn.LocalAddr().String()
}

func (f *FrameConn) TransportType() TransportType {
	return f.transportType
}

func (f *FrameConn) Close() error {
	if f.netConn == nil {
		return nil
	}
	return f.netConn.Close()
}

func (f *FrameConn) SetDeadline(t time.Time) error {
	if f.netConn == nil {
		return nil
	}
	return f.netConn.SetDeadline(t)
}

func (f *FrameConn) SetReadDeadline(t time.Time) error {
	if f.netConn == nil {
		return nil
	}
	return f.netConn.SetReadDeadline(t)
}

func (f *FrameConn) SetWriteDeadline(t time.Time) error {
	if f.netConn == nil {
		return nil
	}
	return f.netConn.SetWriteDeadline(t)
}
