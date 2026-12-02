//go:build linux

package bluetooth

import (
	"fmt"
	"net"
	"os"
	"sync/atomic"
	"syscall"

	"ubuntu-control-panel/internal/transport"

	"golang.org/x/sys/unix"
)

type RFCOMMListener struct {
	fd      int
	channel uint8
	closed  atomic.Bool
}

func listenRFCOMM(channel int) (*RFCOMMListener, error) {
	if channel < 1 || channel > 30 {
		return nil, fmt.Errorf("RFCOMM channel must be 1-30")
	}
	fd, err := unix.Socket(unix.AF_BLUETOOTH, unix.SOCK_STREAM, unix.BTPROTO_RFCOMM)
	if err != nil {
		return nil, fmt.Errorf("BlueZ RFCOMM socket unavailable: %w", err)
	}
	addr := &unix.SockaddrRFCOMM{Channel: uint8(channel)}
	if err := unix.Bind(fd, addr); err != nil {
		_ = unix.Close(fd)
		return nil, fmt.Errorf("RFCOMM bind failed: %w", err)
	}
	if err := unix.Listen(fd, 16); err != nil {
		_ = unix.Close(fd)
		return nil, fmt.Errorf("RFCOMM listen failed: %w", err)
	}
	return &RFCOMMListener{fd: fd, channel: uint8(channel)}, nil
}

func (l *RFCOMMListener) Accept() (transport.Conn, error) {
	for {
		if l.closed.Load() {
			return nil, fmt.Errorf("RFCOMM listener closed")
		}
		pollfds := []unix.PollFd{{Fd: int32(l.fd), Events: unix.POLLIN}}
		_, err := unix.Poll(pollfds, 500)
		if err != nil {
			return nil, err
		}
		if pollfds[0].Revents == 0 {
			continue
		}
		fd, _, err := unix.Accept(l.fd)
		if err == syscall.EAGAIN || err == syscall.EWOULDBLOCK {
			continue
		}
		if err != nil {
			return nil, err
		}
		file := os.NewFile(uintptr(fd), "rfcomm")
		conn, err := net.FileConn(file)
		_ = file.Close()
		if err != nil {
			_ = unix.Close(fd)
			return nil, err
		}
		return transport.NewFrameConn(conn, transport.TransportBluetooth), nil
	}
}

func (l *RFCOMMListener) Close() error {
	if l.closed.Load() {
		return nil
	}
	l.closed.Store(true)
	return unix.Close(l.fd)
}
func (l *RFCOMMListener) Addr() string                           { return fmt.Sprintf("rfcomm://localhost:%d", l.channel) }
func (l *RFCOMMListener) TransportType() transport.TransportType { return transport.TransportBluetooth }

var _ transport.Listener = (*RFCOMMListener)(nil)
