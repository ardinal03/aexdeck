package extsdk

import (
	"context"
	"encoding/json"
	"net"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestManifestValidate(t *testing.T) {
	valid := Manifest{
		APIVersion:   APIVersion,
		ID:           "quickfocus",
		Name:         "Quick Focus",
		Version:      "2.2.0",
		Entrypoint:   "aexdeck-ext-quickfocus",
		Actions:      []string{"windows_get", "window_focus"},
		StateTypes:   []string{"windows_state"},
		HostServices: []string{"apps.resolve_window_app"},
	}
	if err := valid.Validate(); err != nil {
		t.Fatalf("expected valid manifest, got error: %v", err)
	}

	cases := []struct {
		name   string
		mutate func(m *Manifest)
	}{
		{"wrong api_version", func(m *Manifest) { m.APIVersion = 99 }},
		{"bad id uppercase", func(m *Manifest) { m.ID = "QuickFocus" }},
		{"bad id traversal", func(m *Manifest) { m.ID = "../evil" }},
		{"absolute entrypoint", func(m *Manifest) { m.Entrypoint = "/usr/bin/sh" }},
		{"traversal entrypoint", func(m *Manifest) { m.Entrypoint = "../evil" }},
		{"dash entrypoint", func(m *Manifest) { m.Entrypoint = "-rf" }},
		{"duplicate action", func(m *Manifest) { m.Actions = []string{"a_one", "a_one"} }},
		{"invalid action chars", func(m *Manifest) { m.Actions = []string{"bad action"} }},
		{"invalid state_type", func(m *Manifest) { m.StateTypes = []string{"../state"} }},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			m := valid
			tc.mutate(&m)
			if err := m.Validate(); err == nil {
				t.Fatalf("expected validation error for %s", tc.name)
			}
		})
	}
}

type fakeExtHandler struct {
	host       *HostClient
	gotSync    chan string
	gotClosed  chan struct{}
	hostResult string
}

func (h *fakeExtHandler) Start(_ context.Context, host *HostClient, _ RuntimeInfo) error {
	h.host = host
	return nil
}

func (h *fakeExtHandler) HandleAction(ctx context.Context, action, _ string, _ json.RawMessage) (string, error) {
	if action == "call_host" {
		raw, err := h.host.CallHost(ctx, "apps.resolve_window_app", map[string]string{"app_id": "code.desktop"})
		if err != nil {
			return "", err
		}
		h.hostResult = string(raw)
		return string(raw), nil
	}
	return "ok:" + action, nil
}

func (h *fakeExtHandler) SyncState(_ context.Context, deviceID string) {
	_ = h.host.PushState("windows_state", deviceID, map[string]any{"available": true})
	h.gotSync <- deviceID
}

func (h *fakeExtHandler) Close() {
	close(h.gotClosed)
}

func TestServeRoundTrip(t *testing.T) {
	sock := filepath.Join(t.TempDir(), "ext.sock")
	ln, err := net.Listen("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = ln.Close() }()

	handler := &fakeExtHandler{
		gotSync:   make(chan string, 1),
		gotClosed: make(chan struct{}),
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	serveDone := make(chan error, 1)
	go func() {
		serveDone <- ServeWithConfig(ctx, sock, "secret-token", "quickfocus", "2.2.0", handler)
	}()

	srvConn, err := ln.Accept()
	if err != nil {
		t.Fatal(err)
	}
	fc := NewFrameConn(srvConn, PreAuthMaxFrameBytes)
	defer func() { _ = fc.Close() }()

	helloEnv, err := fc.ReadEnvelope()
	if err != nil || helloEnv.Type != MsgHello {
		t.Fatalf("expected hello, got type=%q err=%v", helloEnv.Type, err)
	}
	var hello HelloPayload
	if err := json.Unmarshal(helloEnv.Payload, &hello); err != nil {
		t.Fatal(err)
	}
	if hello.Token != "secret-token" || hello.ID != "quickfocus" {
		t.Fatalf("unexpected hello: %+v", hello)
	}
	fc.SetMaxBytes(MaxFrameBytes)
	if err := fc.WriteEnvelope(MsgHelloAck, HelloAckPayload{OK: true, Development: true, DataDir: "/tmp"}); err != nil {
		t.Fatal(err)
	}

	// Trigger SyncState and expect StatePush back.
	if err := fc.WriteEnvelope(MsgSyncState, SyncStatePayload{DeviceID: "dev-1"}); err != nil {
		t.Fatal(err)
	}
	pushEnv, err := fc.ReadEnvelope()
	if err != nil || pushEnv.Type != MsgStatePush {
		t.Fatalf("expected state_push, got type=%q err=%v", pushEnv.Type, err)
	}
	var push StatePushPayload
	if err := json.Unmarshal(pushEnv.Payload, &push); err != nil {
		t.Fatal(err)
	}
	if push.StateType != "windows_state" || push.DeviceID != "dev-1" {
		t.Fatalf("unexpected state_push: %+v", push)
	}

	// Dispatch action that calls back into Core host service.
	if err := fc.WriteEnvelope(MsgCmdReq, CmdReqPayload{ReqID: "r1", Action: "call_host", MacroID: "m1"}); err != nil {
		t.Fatal(err)
	}
	hcEnv, err := fc.ReadEnvelope()
	if err != nil || hcEnv.Type != MsgHostCall {
		t.Fatalf("expected host_call, got type=%q err=%v", hcEnv.Type, err)
	}
	var hc HostCallPayload
	if err := json.Unmarshal(hcEnv.Payload, &hc); err != nil {
		t.Fatal(err)
	}
	if err := fc.WriteEnvelope(MsgHostResp, HostRespPayload{
		ReqID:   hc.ReqID,
		Success: true,
		Result:  json.RawMessage(`{"name":"VS Code"}`),
	}); err != nil {
		t.Fatal(err)
	}

	cmdRespEnv, err := fc.ReadEnvelope()
	if err != nil || cmdRespEnv.Type != MsgCmdResp {
		t.Fatalf("expected cmd_resp, got type=%q err=%v", cmdRespEnv.Type, err)
	}
	var cmdResp CmdRespPayload
	if err := json.Unmarshal(cmdRespEnv.Payload, &cmdResp); err != nil {
		t.Fatal(err)
	}
	if !cmdResp.Success || cmdResp.ReqID != "r1" || cmdResp.Output != `{"name":"VS Code"}` {
		t.Fatalf("unexpected cmd_resp: %+v", cmdResp)
	}

	// Graceful shutdown.
	if err := fc.WriteEnvelope(MsgShutdown, nil); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-serveDone:
		if err != nil {
			t.Fatalf("ServeWithConfig error: %v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for ServeWithConfig shutdown")
	}
	select {
	case <-handler.gotClosed:
	case <-time.After(1 * time.Second):
		t.Fatalf("expected handler.Close to be called")
	}
}

func TestManifestRejectsControlAndBidiChars(t *testing.T) {
	m := Manifest{
		APIVersion: APIVersion,
		ID:         "demo-ext",
		Name:       "Demo\u202eSpoof",
		Version:    "1.0.0",
		Entrypoint: "bin",
	}
	if err := m.Validate(); err == nil {
		t.Fatalf("expected Validate to reject Bidi override rune in Name")
	}
	m.Name = "Demo"
	m.Version = "1.0.0\x1b[31m"
	if err := m.Validate(); err == nil {
		t.Fatalf("expected Validate to reject ANSI control char in Version")
	}
	if got := SanitizeText("  Hello\n\t\u202eWorld\x1b!  ", 32); got != "Hello World!" {
		t.Fatalf("SanitizeText = %q, want %q", got, "Hello World!")
	}
}

func TestServeWithConfigEOFUnblocksInFlightCallHost(t *testing.T) {
	sock := filepath.Join(t.TempDir(), "ext-eof.sock")
	ln, err := net.Listen("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = ln.Close() }()

	handler := &fakeExtHandler{
		gotSync:   make(chan string, 1),
		gotClosed: make(chan struct{}),
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	serveDone := make(chan error, 1)
	go func() {
		serveDone <- ServeWithConfig(ctx, sock, "tok", "quickfocus", "2.2.0", handler)
	}()

	srvConn, err := ln.Accept()
	if err != nil {
		t.Fatal(err)
	}
	fc := NewFrameConn(srvConn, PreAuthMaxFrameBytes)
	if _, err := fc.ReadEnvelope(); err != nil {
		t.Fatal(err)
	}
	if err := fc.WriteEnvelope(MsgHelloAck, HelloAckPayload{OK: true}); err != nil {
		t.Fatal(err)
	}

	// Trigger call_host which blocks inside HostClient.CallHost waiting for host_resp.
	if err := fc.WriteEnvelope(MsgCmdReq, CmdReqPayload{ReqID: "r-eof", Action: "call_host", MacroID: "m1"}); err != nil {
		t.Fatal(err)
	}
	if _, err := fc.ReadEnvelope(); err != nil {
		t.Fatal(err)
	}

	// Drop host IPC without replying — ServeWithConfig must cancel & unblock CallHost promptly
	// and return a non-nil error (not silent exit 0) on unexpected EOF.
	_ = fc.Close()

	select {
	case err := <-serveDone:
		if err == nil {
			t.Fatalf("expected non-nil error on unexpected host IPC EOF")
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("ServeWithConfig hung waiting for blocked CallHost on IPC EOF")
	}
	select {
	case <-handler.gotClosed:
	case <-time.After(1 * time.Second):
		t.Fatalf("expected handler.Close to run after unblocking CallHost")
	}
}

type startCallHostHandler struct {
	gotResult chan string
	gotClosed chan struct{}
}

func (h *startCallHostHandler) Start(ctx context.Context, host *HostClient, _ RuntimeInfo) error {
	raw, err := host.CallHost(ctx, "apps.resolve_window_app", map[string]string{"app_id": "firefox"})
	if err != nil {
		return err
	}
	h.gotResult <- string(raw)
	return nil
}

func (h *startCallHostHandler) HandleAction(_ context.Context, action, _ string, _ json.RawMessage) (string, error) {
	if action == "panic_action" {
		panic("boom")
	}
	return "ok", nil
}

func (h *startCallHostHandler) SyncState(_ context.Context, _ string) {}
func (h *startCallHostHandler) Close()                                { close(h.gotClosed) }

func TestServeWithConfigHostCallDuringStartAndPanicRecovery(t *testing.T) {
	sock := filepath.Join(t.TempDir(), "ext-start-hc.sock")
	ln, err := net.Listen("unix", sock)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = ln.Close() }()

	handler := &startCallHostHandler{
		gotResult: make(chan string, 1),
		gotClosed: make(chan struct{}),
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	serveDone := make(chan error, 1)
	go func() {
		serveDone <- ServeWithConfig(ctx, sock, "tok", "quickfocus", "2.2.0", handler)
	}()

	srvConn, err := ln.Accept()
	if err != nil {
		t.Fatal(err)
	}
	fc := NewFrameConn(srvConn, PreAuthMaxFrameBytes)
	defer func() { _ = fc.Close() }()

	if _, err := fc.ReadEnvelope(); err != nil {
		t.Fatal(err)
	}
	if err := fc.WriteEnvelope(MsgHelloAck, HelloAckPayload{OK: true}); err != nil {
		t.Fatal(err)
	}

	// Handler calls HostClient.CallHost synchronously inside Start() — must not deadlock.
	hcEnv, err := fc.ReadEnvelope()
	if err != nil || hcEnv.Type != MsgHostCall {
		t.Fatalf("expected MsgHostCall during Start(), got type=%q err=%v", hcEnv.Type, err)
	}
	var hc HostCallPayload
	if err := json.Unmarshal(hcEnv.Payload, &hc); err != nil {
		t.Fatal(err)
	}
	if err := fc.WriteEnvelope(MsgHostResp, HostRespPayload{
		ReqID:   hc.ReqID,
		Success: true,
		Result:  json.RawMessage(`{"app_name":"Firefox"}`),
	}); err != nil {
		t.Fatal(err)
	}

	select {
	case res := <-handler.gotResult:
		if res != `{"app_name":"Firefox"}` {
			t.Fatalf("unexpected CallHost result: %s", res)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("Start() deadlocked waiting for MsgHostResp")
	}

	// Panicking action must be recovered and return error CmdRespPayload without killing extension.
	if err := fc.WriteEnvelope(MsgCmdReq, CmdReqPayload{ReqID: "r-panic", Action: "panic_action"}); err != nil {
		t.Fatal(err)
	}
	respEnv, err := fc.ReadEnvelope()
	if err != nil || respEnv.Type != MsgCmdResp {
		t.Fatalf("expected MsgCmdResp after panic, got type=%q err=%v", respEnv.Type, err)
	}
	var resp CmdRespPayload
	if err := json.Unmarshal(respEnv.Payload, &resp); err != nil {
		t.Fatal(err)
	}
	if resp.Success || resp.Error == "" {
		t.Fatalf("expected failed CmdRespPayload after panic, got %+v", resp)
	}

	// Clean MsgShutdown must exit with nil error.
	if err := fc.WriteEnvelope(MsgShutdown, nil); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-serveDone:
		if err != nil {
			t.Fatalf("expected nil error on clean MsgShutdown, got %v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("ServeWithConfig hung on clean shutdown")
	}
	<-handler.gotClosed
}

func TestServeUnsetsIPCSecretEnv(t *testing.T) {
	t.Setenv(EnvSocketPath, filepath.Join(t.TempDir(), "nonexistent.sock"))
	t.Setenv(EnvAuthToken, "super-secret-ipc-token")

	// Dial will fail because no listener exists, but Serve must have already stripped both env vars.
	_ = Serve("demo", "1.0.0", &startCallHostHandler{gotClosed: make(chan struct{})})

	if got := os.Getenv(EnvSocketPath); got != "" {
		t.Fatalf("expected %s to be unset after Serve, got %q", EnvSocketPath, got)
	}
	if got := os.Getenv(EnvAuthToken); got != "" {
		t.Fatalf("expected %s to be unset after Serve, got %q", EnvAuthToken, got)
	}
}
