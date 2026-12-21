package singleinstance

import (
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestSingleInstanceAcquireAndTryOpen(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck"

	// Initial TryOpen should fail (no instance running)
	if TryOpen(tmpDir, runtimeName) {
		t.Fatalf("expected TryOpen to fail when no instance is listening")
	}

	// Acquire single instance lock
	inst, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire failed: %v", err)
	}
	defer inst.Close()

	var wg sync.WaitGroup
	wg.Add(1)
	opened := false

	inst.ReceiveOpen(func() {
		opened = true
		wg.Done()
	})

	// Now TryOpen should succeed
	if !TryOpen(tmpDir, runtimeName) {
		t.Errorf("expected TryOpen to succeed when instance is listening")
	}

	done := make(chan struct{})
	go func() {
		wg.Wait()
		close(done)
	}()

	select {
	case <-done:
		if !opened {
			t.Errorf("expected ReceiveOpen callback to be called")
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for ReceiveOpen callback")
	}

	// Secondary Acquire should fail
	inst2, err2 := Acquire(tmpDir, runtimeName)
	if err2 == nil {
		inst2.Close()
		t.Errorf("expected secondary Acquire to fail, but it succeeded")
	}
}

func TestSingleInstanceDoubleCloseAndStalledClient(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck-double-close"

	inst1, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire inst1 failed: %v", err)
	}
	if err := inst1.Close(); err != nil {
		t.Fatalf("first Close failed: %v", err)
	}

	// Acquire a new instance on the same socket path.
	inst2, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire inst2 failed: %v", err)
	}
	defer inst2.Close()

	// Calling Close() again on inst1 must NOT unlink inst2's socket!
	if err := inst1.Close(); err != nil {
		t.Fatalf("second Close on inst1 failed: %v", err)
	}

	openedCh := make(chan struct{}, 2)
	inst2.ReceiveOpen(func() {
		openedCh <- struct{}{}
	})

	// Connect a stalled client that writes nothing.
	stalledConn, err := net.Dial("unix", socketPath(tmpDir, runtimeName))
	if err != nil {
		t.Fatalf("stalled client dial failed (inst2 socket was unlinked?): %v", err)
	}
	defer stalledConn.Close()

	// A real repeat-launch TryOpen must still succeed promptly while stalledConn is open.
	if !TryOpen(tmpDir, runtimeName) {
		t.Fatalf("expected TryOpen to succeed despite stalled client")
	}
	select {
	case <-openedCh:
	case <-time.After(1 * time.Second):
		t.Fatalf("ReceiveOpen blocked by stalled client")
	}
}

func TestSingleInstanceStaleSocketTakeoverAndOversizedPayload(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck-stale"

	// Create a stale socket file with nobody listening and no flock held.
	sock := socketPath(tmpDir, runtimeName)
	ln, err := net.Listen("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	// Close listener without unlinking? On Go, net.UnixListener.Close() unlinks unless SetUnlinkOnClose(false).
	ln.(*net.UnixListener).SetUnlinkOnClose(false)
	_ = ln.Close()

	inst, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("expected Acquire to clean up stale socket under flock: %v", err)
	}
	defer inst.Close()

	var opened atomic.Int32
	inst.ReceiveOpen(func() {
		opened.Add(1)
	})

	// Oversized JSON payload > maxOpenMessageBytes must NOT trigger onOpen.
	conn, err := net.Dial("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = conn.Write([]byte(`"` + strings.Repeat("A", 128) + `"` + "\n"))
	_ = conn.Close()

	time.Sleep(100 * time.Millisecond)
	if opened.Load() != 0 {
		t.Fatalf("oversized OPEN payload should not trigger callback")
	}
}

func TestSingleInstanceIsRunningDoesNotOpen(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck-running"

	if IsRunning(tmpDir, runtimeName) {
		t.Fatalf("expected IsRunning to be false before Acquire")
	}

	inst, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire failed: %v", err)
	}
	defer inst.Close()

	var opened atomic.Int32
	inst.ReceiveOpen(func() {
		opened.Add(1)
	})

	if !IsRunning(tmpDir, runtimeName) {
		t.Fatalf("expected IsRunning to be true after Acquire")
	}

	time.Sleep(100 * time.Millisecond)
	if opened.Load() != 0 {
		t.Fatalf("IsRunning must not trigger ReceiveOpen callback")
	}
}

func TestSingleInstanceLockSymlinkRejected(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck-symlink"

	target := filepath.Join(tmpDir, "outside.lock")
	if err := os.WriteFile(target, nil, 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(target, lockPath(tmpDir, runtimeName)); err != nil {
		t.Fatal(err)
	}

	inst, err := Acquire(tmpDir, runtimeName)
	if err == nil {
		_ = inst.Close()
		t.Fatalf("expected Acquire to reject symlink lock path via O_NOFOLLOW")
	}
}

func TestSingleInstanceReloadExtensionsCommand(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-aexdeck-reload"

	inst, err := Acquire(tmpDir, runtimeName)
	if err != nil {
		t.Fatalf("Acquire failed: %v", err)
	}
	defer inst.Close()

	var opened atomic.Int32
	reloadedCh := make(chan struct{}, 1)
	inst.ReceiveCommands(
		func() { opened.Add(1) },
		func() { reloadedCh <- struct{}{} },
	)

	if !TryReloadExtensions(tmpDir, runtimeName) {
		t.Fatalf("expected TryReloadExtensions to succeed")
	}
	select {
	case <-reloadedCh:
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for reload callback")
	}
	if opened.Load() != 0 {
		t.Fatalf("TryReloadExtensions must not trigger onOpen")
	}
}

func TestPeerMatchesUIDSecurity(t *testing.T) {
	sock := filepath.Join(t.TempDir(), "uid-check.sock")
	ln, err := net.Listen("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = ln.Close() }()

	done := make(chan error, 1)
	go func() {
		c, err := net.Dial("unix", sock)
		if err == nil {
			_ = c.Close()
		}
		done <- err
	}()

	srv, err := ln.Accept()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = srv.Close() }()
	<-done

	myUID := uint32(os.Getuid())
	if !peerMatchesUID(srv, myUID) {
		t.Fatalf("expected peerMatchesUID to accept matching current UID %d", myUID)
	}
	if peerMatchesUID(srv, myUID+1) {
		t.Fatalf("expected peerMatchesUID to reject mismatched UID %d", myUID+1)
	}
}
