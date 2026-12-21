package extmanager

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"sync"
	"testing"
	"time"

	"aexdeck/internal/extsdk"
	"aexdeck/internal/transport"
)

// TestHelperExtProcess acts as an out-of-process extension binary during unit tests.
func TestHelperExtProcess(t *testing.T) {
	if os.Getenv("AEXDECK_EXT_TEST_HELPER") != "1" {
		return
	}
	id := os.Getenv("AEXDECK_EXT_TEST_ID")
	if id == "" {
		id = "demo-ext"
	}
	h := &testExtHandler{}
	if err := extsdk.Serve(id, "1.0.0", h); err != nil {
		os.Exit(2)
	}
	os.Exit(0)
}

type testExtHandler struct {
	host *extsdk.HostClient
}

func (h *testExtHandler) Start(_ context.Context, host *extsdk.HostClient, _ extsdk.RuntimeInfo) error {
	h.host = host
	return nil
}

func (h *testExtHandler) HandleAction(ctx context.Context, action, _ string, _ json.RawMessage) (string, error) {
	if action == "demo_host_call" {
		res, err := h.host.CallHost(ctx, "apps.resolve_window_app", map[string]string{"app_id": "code.desktop"})
		if err != nil {
			return "", err
		}
		return string(res), nil
	}
	return "handled:" + action, nil
}

func (h *testExtHandler) SyncState(_ context.Context, deviceID string) {
	_ = h.host.PushState("demo_state", deviceID, map[string]any{"ok": true})
}

func (h *testExtHandler) Close() {}

func writeTestExtension(t *testing.T, rootDir string, m extsdk.Manifest, binaryContent string) string {
	t.Helper()
	if err := os.MkdirAll(rootDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(rootDir, 0755); err != nil {
		t.Fatal(err)
	}
	extDir := filepath.Join(rootDir, m.ID)
	if err := os.MkdirAll(extDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(extDir, 0755); err != nil {
		t.Fatal(err)
	}
	raw, err := json.MarshalIndent(m, "", "  ")
	if err != nil {
		t.Fatal(err)
	}
	manifestPath := filepath.Join(extDir, "manifest.json")
	if err := os.WriteFile(manifestPath, raw, 0644); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(manifestPath, 0644); err != nil {
		t.Fatal(err)
	}
	binPath := filepath.Join(extDir, m.Entrypoint)
	if err := os.WriteFile(binPath, []byte(binaryContent), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(binPath, 0755); err != nil {
		t.Fatal(err)
	}
	return binPath
}

func TestScannerSecurityAndCoreCollision(t *testing.T) {
	sysDir := t.TempDir()
	userDir := t.TempDir()

	// Core-reserved action collision must fail validation.
	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "hijack",
		Name:       "Hijack",
		Version:    "1.0.0",
		Entrypoint: "bin",
		Actions:    []string{"volume_set"},
	}, "#!/bin/sh\n")

	// World-writable binary must fail validation.
	badBin := writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "writable",
		Name:       "Writable",
		Version:    "1.0.0",
		Entrypoint: "bin",
		Actions:    []string{"demo_action"},
	}, "#!/bin/sh\n")
	if err := os.Chmod(badBin, 0777); err != nil {
		t.Fatal(err)
	}

	// Valid user extension passes scanner.
	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "valid-ext",
		Name:       "Valid Ext",
		Version:    "1.0.0",
		Entrypoint: "bin",
		Actions:    []string{"demo_ok"},
		StateTypes: []string{"demo_state"},
	}, "binary-v1")

	got := ScanDirs(sysDir, userDir, true)
	byID := make(map[string]DiscoveredExtension, len(got))
	for _, d := range got {
		byID[d.Manifest.ID] = d
	}

	if byID["hijack"].ValidationErr == "" {
		t.Fatalf("expected core action collision error for hijack")
	}
	if byID["writable"].ValidationErr == "" {
		t.Fatalf("expected unsafe mode error for writable")
	}
	if byID["valid-ext"].ValidationErr != "" || byID["valid-ext"].BinarySHA256 == "" {
		t.Fatalf("expected valid-ext to pass scanner, got %+v", byID["valid-ext"])
	}
}

func TestManagerUserApprovalLifecycleAndTamperDetection(t *testing.T) {
	cfgDir := t.TempDir()
	dataDir := t.TempDir()
	sysDir := t.TempDir()
	userDir := filepath.Join(dataDir, "extensions")

	manifest := extsdk.Manifest{
		APIVersion:   extsdk.APIVersion,
		ID:           "demo-ext",
		Name:         "Demo Extension",
		Version:      "1.0.0",
		Entrypoint:   "demo-bin",
		Actions:      []string{"demo_ping", "demo_host_call"},
		StateTypes:   []string{"demo_state"},
		HostServices: []string{"apps.resolve_window_app"},
	}
	binPath := writeTestExtension(t, userDir, manifest, "placeholder-v1")

	var pushMu sync.Mutex
	pushed := make(chan string, 4)

	mgr, err := NewManager(Config{
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		SystemDir:   sysDir,
		UserDir:     userDir,
		Development: true,
		OnStatePush: func(deviceID, stateType string, _ json.RawMessage) {
			pushMu.Lock()
			defer pushMu.Unlock()
			pushed <- stateType + ":" + deviceID
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	defer mgr.Close()

	mgr.spawnArgsFn = func(_ DiscoveredExtension) (string, []string) {
		return os.Args[0], []string{"-test.run=^TestHelperExtProcess$"}
	}
	mgr.spawnExtraEnv = []string{
		"AEXDECK_EXT_TEST_HELPER=1",
		"AEXDECK_EXT_TEST_ID=demo-ext",
	}
	mgr.RegisterHostService("apps.resolve_window_app", func(_ context.Context, _ json.RawMessage) (json.RawMessage, error) {
		return json.RawMessage(`{"name":"VS Code","desktop_id":"code.desktop"}`), nil
	})

	// 1. User-dir extension starts in pending_approval until explicitly approved/enabled.
	mgr.Start()
	recs := mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusPendingApproval {
		t.Fatalf("expected pending_approval for unapproved user extension, got %+v", recs)
	}
	if _, err := mgr.DispatchAction(context.Background(), "demo_ping", "m1", nil); err == nil {
		t.Fatalf("expected DispatchAction on pending_approval extension to fail")
	}
	if _, err := mgr.DispatchAction(context.Background(), "unknown_action", "m2", nil); !errors.Is(err, ErrActionNotFound) {
		t.Fatalf("expected ErrActionNotFound for unknown action, got %v", err)
	}

	// 2. Enable approves SHA-256 and spawns child process.
	if err := mgr.Enable("demo-ext"); err != nil {
		t.Fatalf("Enable failed: %v", err)
	}

	waitRunning := func() {
		t.Helper()
		deadline := time.Now().Add(3 * time.Second)
		for time.Now().Before(deadline) {
			for _, r := range mgr.List() {
				if r.ID == "demo-ext" && r.Status == transport.ExtensionStatusRunning {
					return
				}
			}
			time.Sleep(25 * time.Millisecond)
		}
		t.Fatalf("timed out waiting for demo-ext to reach running, got %+v", mgr.List())
	}
	waitRunning()

	// Initial SyncState push should arrive.
	select {
	case got := <-pushed:
		if got != "demo_state:" {
			t.Fatalf("unexpected initial push %q", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for initial state push")
	}

	// 3. Action dispatch and Core host_call roundtrip.
	out, err := mgr.DispatchAction(context.Background(), "demo_ping", "m3", nil)
	if err != nil || out != "handled:demo_ping" {
		t.Fatalf("demo_ping = (%q, %v), want (handled:demo_ping, nil)", out, err)
	}
	hcOut, err := mgr.DispatchAction(context.Background(), "demo_host_call", "m4", nil)
	if err != nil || hcOut != `{"name":"VS Code","desktop_id":"code.desktop"}` {
		t.Fatalf("demo_host_call = (%q, %v)", hcOut, err)
	}

	// Targeted SyncDevice push.
	mgr.SyncDevice("dev-42")
	select {
	case got := <-pushed:
		if got != "demo_state:dev-42" {
			t.Fatalf("unexpected targeted push %q", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for targeted SyncDevice push")
	}

	// 4. Tampering with user-dir binary invalidates approval hash on Rescan.
	if err := os.WriteFile(binPath, []byte("tampered-v2"), 0755); err != nil {
		t.Fatal(err)
	}
	mgr.Rescan()
	recs = mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusPendingApproval {
		t.Fatalf("expected tampered binary to revert to pending_approval, got %+v", recs)
	}

	// 5. Re-approve then Disable cleanly stops child process.
	if err := mgr.Enable("demo-ext"); err != nil {
		t.Fatalf("re-Enable failed: %v", err)
	}
	waitRunning()
	if err := mgr.Disable("demo-ext"); err != nil {
		t.Fatalf("Disable failed: %v", err)
	}
	recs = mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusDisabled {
		t.Fatalf("expected disabled status after Disable, got %+v", recs)
	}
}
