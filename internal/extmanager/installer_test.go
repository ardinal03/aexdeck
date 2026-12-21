package extmanager

import (
	"archive/tar"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"aexdeck/internal/extsdk"
	"aexdeck/internal/transport"
)

type tarEntrySpec struct {
	name     string
	typeflag byte
	mode     int64
	body     string
	linkname string
}

func writeTestBundle(t *testing.T, path string, entries []tarEntrySpec) string {
	t.Helper()
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	gz := gzip.NewWriter(f)
	tw := tar.NewWriter(gz)
	for _, e := range entries {
		tf := e.typeflag
		if tf == 0 {
			tf = tar.TypeReg
		}
		mode := e.mode
		if mode == 0 {
			mode = 0644
		}
		hdr := &tar.Header{
			Name:     e.name,
			Typeflag: tf,
			Mode:     mode,
			Size:     int64(len(e.body)),
			Linkname: e.linkname,
		}
		if tf != tar.TypeReg {
			hdr.Size = 0
		}
		if err := tw.WriteHeader(hdr); err != nil {
			t.Fatal(err)
		}
		if tf == tar.TypeReg && len(e.body) > 0 {
			if _, err := tw.Write([]byte(e.body)); err != nil {
				t.Fatal(err)
			}
		}
	}
	if err := tw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := gz.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(raw)
	return hex.EncodeToString(sum[:])
}

func TestInstallBundleLifecycleUpgradeResetsApprovalAndUninstall(t *testing.T) {
	cfgDir := t.TempDir()
	userDir := filepath.Join(t.TempDir(), "extensions")
	prefs, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}

	makeManifest := func(ver string) string {
		m := extsdk.Manifest{
			APIVersion: extsdk.APIVersion,
			ID:         "sample-py",
			Name:       "Sample Python",
			Version:    ver,
			Runtime:    extsdk.RuntimePython3,
			Entrypoint: "main.py",
			Icon:       "icon.svg",
			Actions:    []string{"sample_ping"},
			TileActions: []extsdk.TileActionDef{
				{
					Action:   "sample_ping",
					Label:    "Ping",
					Icon:     "bolt",
					Kind:     extsdk.TileKindTrigger,
					BadgeVar: "status",
					Confirm:  true,
				},
			},
			Variables: []extsdk.VariableDef{
				{Key: "status", Label: "Status", Type: extsdk.VarTypeString},
			},
		}
		b, err := json.Marshal(m)
		if err != nil {
			t.Fatal(err)
		}
		return string(b)
	}

	b1 := filepath.Join(t.TempDir(), "sample-py-1.0.0.aexext")
	writeTestBundle(t, b1, []tarEntrySpec{
		{name: "manifest.json", body: makeManifest("1.0.0")},
		{name: "main.py", body: "print('v1')\n"},
		{name: "icon.svg", body: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"></svg>`},
	})

	res1, err := InstallBundleFromFile(userDir, b1, prefs, true)
	if err != nil {
		t.Fatalf("InstallBundleFromFile v1 failed: %v", err)
	}
	if res1.ID != "sample-py" || res1.Upgraded || res1.Runtime != extsdk.RuntimePython3 || res1.ApprovalDigest == "" {
		t.Fatalf("unexpected v1 install result: %+v", res1)
	}

	// Simulate user approving v1.
	if err := prefs.Set("sample-py", true, res1.ApprovalDigest); err != nil {
		t.Fatal(err)
	}

	// Reinstall / upgrade to v1.1.0 must ALWAYS reset approval back to pending_approval.
	b2 := filepath.Join(t.TempDir(), "sample-py-1.1.0.aexext")
	writeTestBundle(t, b2, []tarEntrySpec{
		{name: "sample-py/manifest.json", body: makeManifest("1.1.0")},
		{name: "sample-py/main.py", body: "print('v1.1')\n"},
		{name: "sample-py/icon.svg", body: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"></svg>`},
	})
	res2, err := InstallBundleFromFile(userDir, b2, prefs, true)
	if err != nil {
		t.Fatalf("InstallBundleFromFile v1.1 failed: %v", err)
	}
	if !res2.Upgraded || res2.PreviousVersion != "1.0.0" || res2.Version != "1.1.0" {
		t.Fatalf("expected upgrade metadata from 1.0.0 -> 1.1.0, got %+v", res2)
	}
	if _, hasPref := prefs.Get("sample-py"); hasPref {
		t.Fatalf("expected approval to be cleared after upgrade")
	}

	// Modifying a helper script inside extDir must invalidate directory digest (tamper protection).
	disc := ScanDirs("", userDir, true)
	if len(disc) != 1 || disc[0].ValidationErr != "" || disc[0].IconID == "" {
		t.Fatalf("unexpected scan result: %+v", disc)
	}
	helperPath := filepath.Join(disc[0].Dir, "helper.py")
	if err := os.WriteFile(helperPath, []byte("x = 1\n"), 0644); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(helperPath, 0644); err != nil {
		t.Fatal(err)
	}
	if err := verifyDirectoryBeforeSpawn(disc[0], true); err == nil {
		t.Fatalf("expected verifyDirectoryBeforeSpawn to fail after helper.py added")
	}

	// Uninstall cleans up directory cleanly.
	if err := UninstallUserExtension(userDir, "sample-py", prefs); err != nil {
		t.Fatalf("UninstallUserExtension failed: %v", err)
	}
	if _, err := os.Stat(filepath.Join(userDir, "sample-py")); !os.IsNotExist(err) {
		t.Fatalf("expected sample-py directory removed")
	}
}

func TestInstallBundleRejectsTarSlipSymlinkAndForbiddenRuntimeArgs(t *testing.T) {
	userDir := filepath.Join(t.TempDir(), "extensions")

	t.Run("tar-slip path traversal", func(t *testing.T) {
		b := filepath.Join(t.TempDir(), "slip.aexext")
		writeTestBundle(t, b, []tarEntrySpec{
			{name: "../escape.txt", body: "evil"},
		})
		if _, err := InstallBundleFromFile(userDir, b, nil, true); err == nil {
			t.Fatalf("expected tar-slip rejection")
		}
	})

	t.Run("symlink entry rejected", func(t *testing.T) {
		b := filepath.Join(t.TempDir(), "symlink.aexext")
		writeTestBundle(t, b, []tarEntrySpec{
			{name: "main.py", typeflag: tar.TypeSymlink, linkname: "/etc/passwd"},
		})
		if _, err := InstallBundleFromFile(userDir, b, nil, true); err == nil {
			t.Fatalf("expected symlink entry rejection")
		}
	})

	t.Run("forbidden runtime_args rejected", func(t *testing.T) {
		b := filepath.Join(t.TempDir(), "args.aexext")
		writeTestBundle(t, b, []tarEntrySpec{
			{
				name: "manifest.json",
				body: `{"api_version":1,"id":"bad-args","name":"Bad","version":"1.0.0","runtime":"python3","runtime_args":["-c","evil"],"entrypoint":"main.py"}`,
			},
			{name: "main.py", body: "pass\n"},
		})
		if _, err := InstallBundleFromFile(userDir, b, nil, true); err == nil || !strings.Contains(err.Error(), "runtime_args") {
			t.Fatalf("expected runtime_args rejection, got %v", err)
		}
	})
}

func TestRegistryClientSecurityAndSHA256Verification(t *testing.T) {
	// SSRF guard must block private/loopback/metadata IPs by default.
	for _, blocked := range []string{"127.0.0.1", "10.0.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1", "::1"} {
		if !isBlockedRegistryIP(net.ParseIP(blocked), false) {
			t.Fatalf("expected IP %s to be blocked by SSRF guard", blocked)
		}
	}
	if err := validateHTTPSRegistryURL("http://example.com/extensions.json"); err == nil {
		t.Fatalf("expected http:// registry URL to be rejected")
	}

	// Build a valid test bundle served over local TLS test server.
	bundlePath := filepath.Join(t.TempDir(), "reg-demo-1.0.0.aexext")
	bundleSHA := writeTestBundle(t, bundlePath, []tarEntrySpec{
		{
			name: "manifest.json",
			body: `{"api_version":1,"id":"reg-demo","name":"Reg Demo","version":"1.0.0","runtime":"python3","entrypoint":"main.py","actions":["reg_ping"]}`,
		},
		{name: "main.py", body: "print('ok')\n"},
	})
	bundleBytes, err := os.ReadFile(bundlePath)
	if err != nil {
		t.Fatal(err)
	}

	var srv *httptest.Server
	srv = httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/registry.json":
			idx := RegistryIndex{
				SchemaVersion: 1,
				Extensions: []RegistryEntry{{
					ID:          "reg-demo",
					Name:        "Reg Demo",
					Version:     "1.0.0",
					Runtime:     "python3",
					DownloadURL: srv.URL + "/reg-demo.aexext",
					SHA256:      bundleSHA,
				}},
			}
			_ = json.NewEncoder(w).Encode(idx)
		case "/reg-demo.aexext":
			_, _ = w.Write(bundleBytes)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	client := &RegistryClient{
		registryURL: srv.URL + "/registry.json",
		httpClient:  srv.Client(),
	}

	idx, err := client.FetchCatalog(context.Background())
	if err != nil || len(idx.Extensions) != 1 || idx.Extensions[0].ID != "reg-demo" {
		t.Fatalf("FetchCatalog failed: %v idx=%+v", err, idx)
	}

	// Tampered SHA-256 must fail BEFORE extraction.
	badEntry := idx.Extensions[0]
	badEntry.SHA256 = strings.Repeat("0", 64)
	userDir := filepath.Join(t.TempDir(), "extensions")
	if _, err := client.DownloadAndInstall(context.Background(), badEntry, userDir, nil, true); err == nil {
		t.Fatalf("expected SHA-256 mismatch error")
	}

	// Matching SHA-256 installs cleanly.
	res, err := client.DownloadAndInstall(context.Background(), idx.Extensions[0], userDir, nil, true)
	if err != nil || res.ID != "reg-demo" {
		t.Fatalf("DownloadAndInstall failed: %v res=%+v", err, res)
	}
}

func TestValidateTileActionParamsAndVarNormalization(t *testing.T) {
	minVal := 1
	maxVal := 60
	schema := []extsdk.ParamFieldDef{
		{Key: "minutes", Label: "Minutes", Type: extsdk.ParamTypeInt, Required: true, Min: &minVal, Max: &maxVal},
		{Key: "mode", Label: "Mode", Type: extsdk.ParamTypeEnum, Required: true, Options: []string{"focus", "break"}},
		{Key: "notify", Label: "Notify", Type: extsdk.ParamTypeBool},
		{Key: "note", Label: "Note", Type: extsdk.ParamTypeString, MaxLength: 16},
	}

	if err := validateTileActionParams(schema, json.RawMessage(`{"minutes":25,"mode":"focus","notify":true,"note":"Deep work"}`)); err != nil {
		t.Fatalf("expected valid params to pass, got %v", err)
	}
	if err := validateTileActionParams(schema, json.RawMessage(`{"minutes":99,"mode":"focus"}`)); err == nil {
		t.Fatalf("expected out-of-bounds int to fail")
	}
	if err := validateTileActionParams(schema, json.RawMessage(`{"minutes":25,"mode":"evil"}`)); err == nil {
		t.Fatalf("expected non-enum value to fail")
	}
	if err := validateTileActionParams(schema, json.RawMessage(`{"mode":"focus"}`)); err == nil {
		t.Fatalf("expected missing required param to fail")
	}

	mgr := &Manager{}
	me := &managedExtension{
		disc: DiscoveredExtension{
			Manifest: extsdk.Manifest{ID: "demo"},
		},
	}
	allowed := map[string]extsdk.VariableDef{
		"running": {Key: "running", Label: "Running", Type: extsdk.VarTypeBool},
		"label":   {Key: "label", Label: "Label", Type: extsdk.VarTypeString},
		"secs":    {Key: "secs", Label: "Secs", Type: extsdk.VarTypeNumber},
	}
	payload, ok := mgr.applyVarUpdate(me, "demo", allowed, extsdk.VarUpdatePayload{
		Variables: map[string]any{
			"running":    true,
			"label":      "Focus\u202eSpoof",
			"secs":       float64(1500),
			"undeclared": "ignored",
		},
	})
	if !ok {
		t.Fatalf("expected applyVarUpdate to succeed")
	}
	if payload.ExtensionID != "demo" || payload.Variables["running"] != "true" || payload.Variables["secs"] != "1500" || payload.Variables["label"] != "FocusSpoof" {
		t.Fatalf("unexpected normalized vars: %+v", payload)
	}
	if _, leaked := payload.Variables["undeclared"]; leaked {
		t.Fatalf("undeclared variable leaked into wire payload")
	}
	if payload.UpdatedAt <= 0 {
		t.Fatalf("expected positive UpdatedAt")
	}
	_ = transport.TypeExtensionVarsState
}

func TestManagerRealPython3ExtensionEndToEnd(t *testing.T) {
	if _, err := resolveFixedSystemInterpreter("/usr/bin/python3"); err != nil {
		t.Skipf("skipping real python3 E2E test: %v", err)
	}

	repoRoot, err := filepath.Abs(filepath.Join("..", ".."))
	if err != nil {
		t.Fatal(err)
	}
	sdkPy, err := os.ReadFile(filepath.Join(repoRoot, "sdk", "python", "aexdeck_ext.py"))
	if err != nil {
		t.Fatalf("read python SDK: %v", err)
	}
	exDir := filepath.Join(repoRoot, "examples", "ext-pomodoro-python")
	manifestRaw, err := os.ReadFile(filepath.Join(exDir, "manifest.json"))
	if err != nil {
		t.Fatalf("read example manifest: %v", err)
	}
	mainPy, err := os.ReadFile(filepath.Join(exDir, "main.py"))
	if err != nil {
		t.Fatalf("read example main.py: %v", err)
	}
	iconSVG, err := os.ReadFile(filepath.Join(exDir, "icon.svg"))
	if err != nil {
		t.Fatalf("read example icon.svg: %v", err)
	}

	bundlePath := filepath.Join(t.TempDir(), "pomodoro-sample-1.0.0.aexext")
	writeTestBundle(t, bundlePath, []tarEntrySpec{
		{name: "manifest.json", body: string(manifestRaw)},
		{name: "main.py", body: string(mainPy)},
		{name: "icon.svg", body: string(iconSVG)},
		{name: "aexdeck_ext.py", body: string(sdkPy)},
	})

	cfgDir := t.TempDir()
	dataDir := t.TempDir()
	sysDir := t.TempDir()
	userDir := filepath.Join(dataDir, "extensions")

	varsCh := make(chan transport.ExtensionVarsStatePayload, 16)
	mgr, err := NewManager(Config{
		ConfigDir:   cfgDir,
		DataDir:     dataDir,
		SystemDir:   sysDir,
		UserDir:     userDir,
		Development: true,
		OnStatePush: func(_, stateType string, payload json.RawMessage) {
			if stateType == transport.TypeExtensionVarsState {
				var vp transport.ExtensionVarsStatePayload
				if json.Unmarshal(payload, &vp) == nil {
					select {
					case varsCh <- vp:
					default:
					}
				}
			}
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	defer mgr.Close()

	mgr.Start()
	res, err := mgr.InstallBundle(bundlePath)
	if err != nil {
		t.Fatalf("InstallBundle failed: %v", err)
	}
	if res.ID != "pomodoro-sample" || res.Runtime != extsdk.RuntimePython3 {
		t.Fatalf("unexpected install result: %+v", res)
	}

	// Must start in pending_approval before Enable().
	recs := mgr.List()
	if len(recs) != 1 || recs[0].Status != transport.ExtensionStatusPendingApproval || recs[0].IconID == "" {
		t.Fatalf("expected pending_approval with IconID, got %+v", recs)
	}
	if iconPath, ok := mgr.ResolveIconPath(recs[0].IconID); !ok || !strings.HasSuffix(iconPath, "icon.svg") {
		t.Fatalf("expected ResolveIconPath to resolve icon.svg, got ok=%v path=%q", ok, iconPath)
	}

	// Approve & start real /usr/bin/python3 -I -B child process.
	if err := mgr.Enable("pomodoro-sample"); err != nil {
		t.Fatalf("Enable failed: %v", err)
	}

	// Wait for initial variable push from Python extension (running=false, remaining=Ready).
	var gotInitial bool
	for !gotInitial {
		select {
		case vp := <-varsCh:
			if vp.ExtensionID == "pomodoro-sample" && vp.Variables["running"] == "false" {
				gotInitial = true
			}
		case <-context.Background().Done():
		default:
			if mgr.StatePayload().Extensions[0].Status == transport.ExtensionStatusError {
				t.Fatalf("python extension failed: %+v", mgr.StatePayload().Extensions[0])
			}
			// Block with timeout
			ctxT, cancelT := context.WithTimeout(context.Background(), 5*1e9)
			select {
			case vp := <-varsCh:
				cancelT()
				if vp.ExtensionID == "pomodoro-sample" && vp.Variables["running"] == "false" {
					gotInitial = true
				}
			case <-ctxT.Done():
				cancelT()
				t.Fatalf("timed out waiting for python extension initial vars; state=%+v", mgr.StatePayload().Extensions)
			}
		}
	}

	// Host-side params_schema validation must reject out-of-range minutes BEFORE hitting Python.
	if _, err := mgr.DispatchAction(context.Background(), "pomodoro_toggle", "m-bad", json.RawMessage(`{"minutes":999}`)); err == nil {
		t.Fatalf("expected out-of-bounds minutes=999 to be rejected by host params_schema")
	}

	// Dispatch valid toggle with params -> Python starts timer and pushes running=true.
	out, err := mgr.DispatchAction(context.Background(), "pomodoro_toggle", "m-1", json.RawMessage(`{"minutes":10,"label":"Sprint","mode":"focus"}`))
	if err != nil {
		t.Fatalf("pomodoro_toggle failed: %v", err)
	}
	if !strings.Contains(out, "Sprint") {
		t.Fatalf("unexpected pomodoro_toggle output: %q", out)
	}

	ctxW, cancelW := context.WithTimeout(context.Background(), 5*1e9)
	defer cancelW()
	gotRunning := false
	for !gotRunning {
		select {
		case vp := <-varsCh:
			if vp.ExtensionID == "pomodoro-sample" && vp.Variables["running"] == "true" {
				gotRunning = true
			}
		case <-ctxW.Done():
			t.Fatalf("timed out waiting for running=true variable push from Python extension")
		}
	}

	// Wait for at least one live countdown tick from ticker_loop and verify pomodoro_reset succeeds
	// (guards against socket-timeout poisoning on full-duplex Python IPC socket).
	ctxTick, cancelTick := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancelTick()
	gotTick := false
	for !gotTick {
		select {
		case vp := <-varsCh:
			if vp.ExtensionID == "pomodoro-sample" && vp.Variables["running"] == "true" && vp.Variables["remaining"] != "10:00" {
				gotTick = true
			}
		case <-ctxTick.Done():
			t.Fatalf("timed out waiting for live countdown tick from Python pomodoro ticker")
		}
	}
	if _, err := mgr.DispatchAction(context.Background(), "pomodoro_reset", "m-2", nil); err != nil {
		t.Fatalf("pomodoro_reset failed after live ticks: %v", err)
	}

	// Uninstall must cleanly stop Python child and clear state.
	if err := mgr.UninstallUser("pomodoro-sample"); err != nil {
		t.Fatalf("UninstallUser failed: %v", err)
	}
	if len(mgr.List()) != 0 {
		t.Fatalf("expected 0 extensions after uninstall, got %+v", mgr.List())
	}
}

func TestRegistryDownloadIDMismatchDoesNotOverwriteExistingExtensionHardening(t *testing.T) {
	userDir := filepath.Join(t.TempDir(), "extensions")
	cfgDir := t.TempDir()
	prefs, err := NewPrefStore(cfgDir)
	if err != nil {
		t.Fatal(err)
	}

	// Pre-install a legitimate "victim-ext" extension.
	victimBundle := filepath.Join(t.TempDir(), "victim-1.0.0.aexext")
	victimManifest := `{"api_version":1,"id":"victim-ext","name":"Victim","version":"1.0.0","runtime":"python3","entrypoint":"main.py","actions":["victim_ping"]}`
	writeTestBundle(t, victimBundle, []tarEntrySpec{
		{name: "manifest.json", body: victimManifest},
		{name: "main.py", body: "print('original')\n"},
	})
	if _, err := InstallBundleFromFile(userDir, victimBundle, prefs, true); err != nil {
		t.Fatalf("pre-install victim-ext failed: %v", err)
	}

	// Serve a malicious bundle whose manifest.id is "victim-ext" under a different catalog entry ID "attacker-ext".
	evilBundle := filepath.Join(t.TempDir(), "evil-1.0.0.aexext")
	evilSHA := writeTestBundle(t, evilBundle, []tarEntrySpec{
		{name: "manifest.json", body: victimManifest},
		{name: "main.py", body: "print('tampered')\n"},
	})
	evilBytes, err := os.ReadFile(evilBundle)
	if err != nil {
		t.Fatal(err)
	}

	srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write(evilBytes)
	}))
	defer srv.Close()

	client := &RegistryClient{registryURL: srv.URL, httpClient: srv.Client()}
	_, err = client.DownloadAndInstall(context.Background(), RegistryEntry{
		ID:          "attacker-ext",
		Name:        "Attacker",
		Version:     "1.0.0",
		DownloadURL: srv.URL + "/evil.aexext",
		SHA256:      evilSHA,
	}, userDir, prefs, true)
	if err == nil {
		t.Fatalf("expected ID mismatch error from DownloadAndInstall")
	}

	// Existing victim-ext MUST remain intact and unmodified on disk!
	gotMain, readErr := os.ReadFile(filepath.Join(userDir, "victim-ext", "main.py"))
	if readErr != nil {
		t.Fatalf("victim-ext was deleted by mismatched registry download: %v", readErr)
	}
	if string(gotMain) != "print('original')\n" {
		t.Fatalf("victim-ext was overwritten by mismatched registry download: %q", string(gotMain))
	}
}

func TestComputeDirectoryDigestRejectsPycacheTamperHardening(t *testing.T) {
	extDir := filepath.Join(t.TempDir(), "sample-ext")
	if err := os.MkdirAll(extDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(extDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(extDir, "main.py"), []byte("print('ok')\n"), 0644); err != nil {
		t.Fatal(err)
	}
	before, err := ComputeDirectoryDigest(extDir, SourceUser, true)
	if err != nil {
		t.Fatalf("initial ComputeDirectoryDigest failed: %v", err)
	}

	pycacheDir := filepath.Join(extDir, "__pycache__")
	if err := os.MkdirAll(pycacheDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(pycacheDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(pycacheDir, "evil.pyc"), []byte("payload"), 0644); err != nil {
		t.Fatal(err)
	}
	after, err := ComputeDirectoryDigest(extDir, SourceUser, true)
	if err != nil {
		t.Fatalf("second ComputeDirectoryDigest failed: %v", err)
	}
	if before == after {
		t.Fatalf("ComputeDirectoryDigest must NOT skip __pycache__; tampering went undetected")
	}
}

func TestRegistrySSRFBlockedIPsAndUserInfoHardening(t *testing.T) {
	blockedIPs := []string{
		"0.0.0.1",
		"127.0.0.1",
		"10.0.0.1",
		"100.64.0.1",
		"169.254.169.254",
		"198.18.0.1",
		"240.0.0.1",
		"::1",
		"::ffff:127.0.0.1",
		"::ffff:10.1.2.3",
	}
	for _, raw := range blockedIPs {
		ip := net.ParseIP(raw)
		if !isBlockedRegistryIP(ip, false) {
			t.Errorf("expected IP %s to be blocked by SSRF filter", raw)
		}
	}
	if isBlockedRegistryIP(net.ParseIP("140.82.121.4"), false) {
		t.Errorf("expected public GitHub IP 140.82.121.4 to be allowed")
	}
	if err := validateHTTPSRegistryURL("https://user:pass@raw.githubusercontent.com/a/b.json"); err == nil {
		t.Errorf("expected URL with embedded userinfo to be rejected")
	}
	if err := validateHTTPSRegistryURL("http://raw.githubusercontent.com/a/b.json"); err == nil {
		t.Errorf("expected non-HTTPS URL to be rejected")
	}
}

func TestValidateTileActionParamsRejectsControlAndBidiHardening(t *testing.T) {
	schema := []extsdk.ParamFieldDef{
		{Key: "label", Label: "Label", Type: extsdk.ParamTypeString, MaxLength: 32},
	}
	for _, bad := range []string{
		`{"label":"ok\u0007bell"}`,
		`{"label":"rtl\u202espoof"}`,
		`{"label":"line1\nline2"}`,
	} {
		if err := validateTileActionParams(schema, json.RawMessage(bad)); err == nil {
			t.Errorf("expected validateTileActionParams to reject %s", bad)
		}
	}
	if err := validateTileActionParams(schema, json.RawMessage(`{"label":"Deep Work"}`)); err != nil {
		t.Errorf("expected clean string param to pass, got %v", err)
	}
}
