package transport

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"sync"
	"time"
)

type TransportType string

const (
	TransportWiFi TransportType = "wifi"
	TransportLAN  TransportType = "lan"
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

// FrameConn wraps net.Conn with 4-byte big-endian length prefix framing.
type FrameConn struct {
	netConn       net.Conn
	transportType TransportType
	readMu        sync.Mutex
	writeMu       sync.Mutex
}

func NewFrameConn(c net.Conn, ttype TransportType) *FrameConn {
	return &FrameConn{
		netConn:       c,
		transportType: ttype,
	}
}

func (f *FrameConn) ReadMessage() ([]byte, error) {
	f.readMu.Lock()
	defer f.readMu.Unlock()

	var length uint32
	if err := binary.Read(f.netConn, binary.BigEndian, &length); err != nil {
		return nil, err
	}
	if length > 10*1024*1024 { // 10MB safety limit
		return nil, fmt.Errorf("message length %d exceeds maximum limit", length)
	}
	buf := make([]byte, length)
	if _, err := io.ReadFull(f.netConn, buf); err != nil {
		return nil, err
	}
	return buf, nil
}

func (f *FrameConn) WriteMessage(data []byte) error {
	if len(data) > 10*1024*1024 {
		return fmt.Errorf("message length %d exceeds maximum limit", len(data))
	}

	f.writeMu.Lock()
	defer f.writeMu.Unlock()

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
