package singleinstance

import (
	"encoding/json"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"sync"
	"time"
)

const (
	messageOpen     = "OPEN"
	openReadTimeout = 2 * time.Second
)

type Instance struct {
	listener  net.Listener
	path      string
	closeOnce sync.Once
}

func socketPath(configDir, runtimeName string) string {
	return filepath.Join(configDir, runtimeName+".sock")
}

func Acquire(configDir, runtimeName string) (*Instance, error) {
	path := socketPath(configDir, runtimeName)
	listener, err := net.Listen("unix", path)
	if err == nil {
		_ = os.Chmod(path, 0600)
		return &Instance{listener: listener, path: path}, nil
	}
	if conn, dialErr := net.Dial("unix", path); dialErr == nil {
		_ = conn.Close()
		return nil, fmt.Errorf("instance already running")
	}
	// A stale socket has no listener; remove it and try once more.
	_ = os.Remove(path)
	listener, err = net.Listen("unix", path)
	if err != nil {
		return nil, err
	}
	_ = os.Chmod(path, 0600)
	return &Instance{listener: listener, path: path}, nil
}

func TryOpen(configDir, runtimeName string) bool {
	conn, err := net.Dial("unix", socketPath(configDir, runtimeName))
	if err != nil {
		return false
	}
	_ = json.NewEncoder(conn).Encode(messageOpen)
	_ = conn.Close()
	return true
}

func (i *Instance) ReceiveOpen(onOpen func()) {
	go func() {
		for {
			conn, err := i.listener.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				_ = c.SetReadDeadline(time.Now().Add(openReadTimeout))
				var message string
				if json.NewDecoder(c).Decode(&message) == nil && message == messageOpen {
					onOpen()
				}
			}(conn)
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
	})
	return err
}
