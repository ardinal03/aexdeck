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
	sysDir := filepath.Join(t.TempDir(), "sys")
	userDir := filepath.Join(t.TempDir(), "user")
	if err := os.MkdirAll(sysDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(userDir, 0700); err != nil {
		t.Fatal(err)
	}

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

func TestPrefStoreReloadFailClosedPreservesExistingPrefs(t *testing.T) {
	cfgDir := t.TempDir()
	store, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}
	if err := store.Set("quickfocus", false, ""); err != nil {
		t.Fatal(err)
	}

	// Corrupt extensions.json on disk; Reload must fail closed and preserve disabled=false in memory.
	prefsPath := filepath.Join(cfgDir, prefsFileName)
	if err := os.WriteFile(prefsPath, []byte("{corrupt json"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := store.Reload(); err == nil {
		t.Fatalf("expected Reload to fail on corrupt JSON")
	}
	pref, ok := store.Get("quickfocus")
	if !ok || pref.Enabled == nil || *pref.Enabled {
		t.Fatalf("expected existing disabled preference to be preserved on Reload failure, got ok=%v pref=%+v", ok, pref)
	}
}

func TestScannerRejectsSymlinkEntrypointAndSanitizesBadManifest(t *testing.T) {
	sysDir := filepath.Join(t.TempDir(), "sys")
	userDir := filepath.Join(t.TempDir(), "user")
	if err := os.MkdirAll(sysDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(userDir, 0700); err != nil {
		t.Fatal(err)
	}

	// 1. Symlink entrypoint inside extension directory must be rejected.
	symExtDir := filepath.Join(userDir, "sym-ext")
	if err := os.MkdirAll(symExtDir, 0755); err != nil {
		t.Fatal(err)
	}
	realBin := filepath.Join(symExtDir, "real-bin")
	if err := os.WriteFile(realBin, []byte("binary"), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(realBin, filepath.Join(symExtDir, "link-bin")); err != nil {
		t.Fatal(err)
	}
	symManifest, _ := json.Marshal(extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "sym-ext",
		Name:       "Sym Ext",
		Version:    "1.0.0",
		Entrypoint: "link-bin",
	})
	if err := os.WriteFile(filepath.Join(symExtDir, "manifest.json"), symManifest, 0644); err != nil {
		t.Fatal(err)
	}

	// 2. Manifest with control/Bidi chars in Name must fail validation and produce sanitized fallback.
	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "bidi-ext",
		Name:       "Evil\u202e\x1b[31mName",
		Version:    "1.0.0",
		Entrypoint: "bin",
	}, "binary")

	got := ScanDirs(sysDir, userDir, true)
	byID := make(map[string]DiscoveredExtension, len(got))
	for _, d := range got {
		byID[d.Manifest.ID] = d
	}
	if byID["sym-ext"].ValidationErr == "" {
		t.Fatalf("expected symlink entrypoint to fail validation")
	}
	bidi := byID["bidi-ext"]
	if bidi.ValidationErr == "" {
		t.Fatalf("expected Bidi/control chars in manifest Name to fail validation")
	}
	if bidi.Manifest.Name != "Evil[31mName" {
		t.Fatalf("expected sanitized Name on failed manifest, got %q", bidi.Manifest.Name)
	}
}

func TestManagerPreSpawnTamperDetectionBlocksExecution(t *testing.T) {
	cfgDir := t.TempDir()
	dataDir := t.TempDir()
	sysDir := t.TempDir()
	userDir := filepath.Join(dataDir, "extensions")

	binPath := writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "tamper-ext",
		Name:       "Tamper Ext",
		Version:    "1.0.0",
		Entrypoint: "bin",
	}, "original-bytes")

	mgr, err := NewManager(Config{
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		SystemDir:   sysDir,
		UserDir:     userDir,
		Development: true,
	})
	if err != nil {
		t.Fatal(err)
	}
	defer mgr.Close()

	mgr.Start()
	recs := mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusPendingApproval {
		t.Fatalf("unexpected initial state: %+v", recs)
	}

	// Capture scanned DiscoveredExtension, then tamper the file on disk before openVerifiedExecutable.
	disc := ScanDirs(sysDir, userDir, true)[0]
	if err := os.WriteFile(binPath, []byte("tampered-after-scan"), 0755); err != nil {
		t.Fatal(err)
	}
	f, err := openVerifiedExecutable(disc, true)
	if err == nil {
		_ = f.Close()
		t.Fatalf("expected openVerifiedExecutable to reject tampered binary")
	}
	var fatalErr *fatalExtensionError
	if !errors.As(err, &fatalErr) || fatalErr.status != transport.ExtensionStatusPendingApproval {
		t.Fatalf("expected fatalExtensionError(pending_approval), got %T: %v", err, err)
	}
}

func TestManagerConcurrentRescanEnableDisableNoRace(t *testing.T) {
	cfgDir := t.TempDir()
	dataDir := t.TempDir()
	sysDir := t.TempDir()
	userDir := filepath.Join(dataDir, "extensions")

	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "demo-ext",
		Name:       "Demo Ext",
		Version:    "1.0.0",
		Entrypoint: "demo-bin",
		Actions:    []string{"demo_ping"},
		StateTypes: []string{"demo_state"},
	}, "bin-v1")

	mgr, err := NewManager(Config{
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		SystemDir:   sysDir,
		UserDir:     userDir,
		Development: true,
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

	mgr.Start()

	var wg sync.WaitGroup
	for i := 0; i < 4; i++ {
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			if idx%2 == 0 {
				_ = mgr.Enable("demo-ext")
			} else {
				mgr.Rescan()
			}
		}(i)
	}
	wg.Wait()

	if err := mgr.Disable("demo-ext"); err != nil {
		t.Fatalf("final Disable failed: %v", err)
	}
	recs := mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusDisabled {
		t.Fatalf("expected clean disabled state after concurrent operations, got %+v", recs)
	}
}

func TestManagerManifestTamperInvalidatesUserApproval(t *testing.T) {
	cfgDir := t.TempDir()
	dataDir := t.TempDir()
	sysDir := t.TempDir()
	userDir := filepath.Join(dataDir, "extensions")

	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion: extsdk.APIVersion,
		ID:         "demo-ext",
		Name:       "Demo Ext",
		Version:    "1.0.0",
		Entrypoint: "demo-bin",
		Actions:    []string{"demo_ping"},
		StateTypes: []string{"demo_state"},
	}, "bin-v1")

	mgr, err := NewManager(Config{
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		SystemDir:   sysDir,
		UserDir:     userDir,
		Development: true,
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

	mgr.Start()
	if err := mgr.Enable("demo-ext"); err != nil {
		t.Fatalf("Enable failed: %v", err)
	}

	// Tamper manifest.json to add a new host service & action WITHOUT modifying the binary.
	writeTestExtension(t, userDir, extsdk.Manifest{
		APIVersion:   extsdk.APIVersion,
		ID:           "demo-ext",
		Name:         "Demo Ext",
		Version:      "1.0.0",
		Entrypoint:   "demo-bin",
		Actions:      []string{"demo_ping", "demo_extra"},
		StateTypes:   []string{"demo_state"},
		HostServices: []string{"apps.resolve_window_app"},
	}, "bin-v1")

	mgr.Rescan()
	recs := mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusPendingApproval {
		t.Fatalf("expected manifest capability tamper to revert extension to pending_approval, got %+v", recs)
	}
}

func TestPrefStoreCrossProcessSetPreservesConcurrentUpdates(t *testing.T) {
	cfgDir := t.TempDir()
	storeA, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}
	storeB, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}

	if err := storeA.Set("ext-a", false, ""); err != nil {
		t.Fatalf("storeA.Set failed: %v", err)
	}
	if err := storeB.Set("ext-b", true, "digest-b"); err != nil {
		t.Fatalf("storeB.Set failed: %v", err)
	}

	reloaded, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}
	pa, okA := reloaded.Get("ext-a")
	pb, okB := reloaded.Get("ext-b")
	if !okA || pa.Enabled == nil || *pa.Enabled {
		t.Fatalf("expected ext-a disabled preference to survive storeB.Set, got ok=%v pref=%+v", okA, pa)
	}
	if !okB || pb.Enabled == nil || !*pb.Enabled || pb.ApprovedSHA256 != "digest-b" {
		t.Fatalf("expected ext-b enabled preference to persist, got ok=%v pref=%+v", okB, pb)
	}
}

func TestScanDirsWithWarningsReportsInsecureRoot(t *testing.T) {
	sysDir := t.TempDir()
	userDir := filepath.Join(t.TempDir(), "extensions")
	if err := os.MkdirAll(userDir, 0775); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(userDir, 0775); err != nil {
		t.Fatal(err)
	}
	_, warnings := ScanDirsWithWarnings(sysDir, userDir, true)
	if len(warnings) == 0 {
		t.Fatalf("expected warning for group-writable user extensions root %s", userDir)
	}
}
