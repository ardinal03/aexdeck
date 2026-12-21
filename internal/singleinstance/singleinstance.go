package singleinstance

import (
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"sync"
	"syscall"
	"time"
)

const (
	messageOpen               = "OPEN"
	messageReloadExtensions   = "RELOAD_EXTENSIONS"
	openDialTimeout           = 1 * time.Second
	openWriteTimeout          = 1 * time.Second
	openReadTimeout           = 2 * time.Second
	maxOpenMessageBytes       = 64
	maxConcurrentOpenHandlers = 8
)

type Instance struct {
	listener  net.Listener
	lockFile  *os.File
	path      string
	closeOnce sync.Once
}

func socketPath(configDir, runtimeName string) string {
	return filepath.Join(configDir, runtimeName+".sock")
}

func lockPath(configDir, runtimeName string) string {
	return filepath.Join(configDir, runtimeName+".lock")
}

func Acquire(configDir, runtimeName string) (*Instance, error) {
	if err := os.MkdirAll(configDir, 0700); err != nil {
		return nil, fmt.Errorf("create config dir: %w", err)
	}
	if err := os.Chmod(configDir, 0700); err != nil {
		return nil, fmt.Errorf("chmod config dir: %w", err)
	}

	lf, err := os.OpenFile(lockPath(configDir, runtimeName), os.O_CREATE|os.O_RDWR|syscall.O_NOFOLLOW, 0600)
	if err != nil {
		return nil, fmt.Errorf("open lock file: %w", err)
	}
	info, err := lf.Stat()
	if err != nil {
		_ = lf.Close()
		return nil, fmt.Errorf("stat lock file: %w", err)
	}
	if !info.Mode().IsRegular() {
		_ = lf.Close()
		return nil, fmt.Errorf("lock path is not a regular file")
	}
	if err := lf.Chmod(0600); err != nil {
		_ = lf.Close()
		return nil, fmt.Errorf("chmod lock file: %w", err)
	}

	if err := syscall.Flock(int(lf.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		_ = lf.Close()
		return nil, fmt.Errorf("instance already running")
	}
	releaseLock := func() {
		_ = syscall.Flock(int(lf.Fd()), syscall.LOCK_UN)
		_ = lf.Close()
	}

	path := socketPath(configDir, runtimeName)
	listener, err := net.Listen("unix", path)
	if err != nil {
		// Check whether a legacy process without flock is still listening.
		if conn, dialErr := net.DialTimeout("unix", path, openDialTimeout); dialErr == nil {
			_ = conn.Close()
			releaseLock()
			return nil, fmt.Errorf("instance already running")
		}
		// Under exclusive flock, a stale socket can be safely unlinked and recreated.
		_ = os.Remove(path)
		listener, err = net.Listen("unix", path)
		if err != nil {
			releaseLock()
			return nil, err
		}
	}
	if err := os.Chmod(path, 0600); err != nil {
		_ = listener.Close()
		releaseLock()
		return nil, fmt.Errorf("chmod socket: %w", err)
	}
	return &Instance{listener: listener, lockFile: lf, path: path}, nil
}

func IsRunning(configDir, runtimeName string) bool {
	conn, err := net.DialTimeout("unix", socketPath(configDir, runtimeName), openDialTimeout)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

func sendCommand(configDir, runtimeName, msg string) bool {
	conn, err := net.DialTimeout("unix", socketPath(configDir, runtimeName), openDialTimeout)
	if err != nil {
		return false
	}
	defer conn.Close()
	_ = conn.SetWriteDeadline(time.Now().Add(openWriteTimeout))
	if err := json.NewEncoder(conn).Encode(msg); err != nil {
		return false
	}
	return true
}

func TryOpen(configDir, runtimeName string) bool {
	return sendCommand(configDir, runtimeName, messageOpen)
}

// TryReloadExtensions signals an already-running daemon to rescan and reconcile extensions.
func TryReloadExtensions(configDir, runtimeName string) bool {
	return sendCommand(configDir, runtimeName, messageReloadExtensions)
}

func (i *Instance) ReceiveOpen(onOpen func()) {
	i.ReceiveCommands(onOpen, nil)
}

func peerMatchesUID(conn net.Conn, expectedUID uint32) bool {
	uc, ok := conn.(*net.UnixConn)
	if !ok {
		return false
	}
	rc, err := uc.SyscallConn()
	if err != nil {
		return false
	}
	var peerUID uint32
	var sockErr error
	ctrlErr := rc.Control(func(fd uintptr) {
		ucred, err := syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
		if err != nil {
			sockErr = err
			return
		}
		peerUID = ucred.Uid
	})
	if ctrlErr != nil || sockErr != nil {
		return false
	}
	return peerUID == expectedUID
}

func (i *Instance) ReceiveCommands(onOpen func(), onReloadExtensions func()) {
	expectedUID := uint32(os.Getuid()) //nolint:gosec // G115: POSIX UID is non-negative
	sem := make(chan struct{}, maxConcurrentOpenHandlers)
	go func() {
		for {
			conn, err := i.listener.Accept()
			if err != nil {
				return
			}
			if !peerMatchesUID(conn, expectedUID) {
				_ = conn.Close()
				continue
			}
			select {
			case sem <- struct{}{}:
				go func(c net.Conn) {
					defer func() {
						<-sem
						_ = c.Close()
					}()
					_ = c.SetReadDeadline(time.Now().Add(openReadTimeout))
					var message string
					if json.NewDecoder(io.LimitReader(c, maxOpenMessageBytes)).Decode(&message) != nil {
						return
					}
					switch message {
					case messageOpen:
						if onOpen != nil {
							onOpen()
						}
					case messageReloadExtensions:
						if onReloadExtensions != nil {
							onReloadExtensions()
						}
					}
				}(conn)
			default:
				_ = conn.Close()
			}
		}
	}()
}

func (i *Instance) Close() error {
	var err error
	i.closeOnce.Do(func() {
		if i.listener != nil {
			// Go's UnixListener.Close() automatically unlinks its own socket file once.
			err = i.listener.Close()
		}
		if i.lockFile != nil {
			_ = syscall.Flock(int(i.lockFile.Fd()), syscall.LOCK_UN)
			_ = i.lockFile.Close()
		}
	})
	return err
}
