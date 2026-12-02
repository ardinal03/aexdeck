package singleinstance

import (
	"sync"
	"testing"
	"time"
)

func TestSingleInstanceAcquireAndTryOpen(t *testing.T) {
	tmpDir := t.TempDir()
	runtimeName := "test-ucp"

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
