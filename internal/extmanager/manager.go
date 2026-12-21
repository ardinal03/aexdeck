package extmanager

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"aexdeck/internal/extsdk"
	"aexdeck/internal/transport"
)

var (
	// ErrActionNotFound indicates no installed extension declares the requested action.
	ErrActionNotFound = errors.New("extension action not found")

	crashBackoffSchedule = []time.Duration{
		1 * time.Second,
		2 * time.Second,
		5 * time.Second,
		15 * time.Second,
	}
)

const (
	crashWindowDuration  = 2 * time.Minute
	maxCrashesInWindow   = 5
	extHelloTimeout      = 5 * time.Second
	extShutdownGrace     = 3 * time.Second
	extKillGrace         = 2 * time.Second
	defaultActionTimeout = 15 * time.Second
)

// HostServiceFunc executes an allowlisted read-only Core host service on behalf of an extension.
type HostServiceFunc func(ctx context.Context, params json.RawMessage) (json.RawMessage, error)

// Config configures the Extension Manager supervisor.
type Config struct {
	ConfigDir          string
	DataDir            string
	SystemDir          string
	UserDir            string
	Development        bool
	OnStatePush        func(deviceID, stateType string, payload json.RawMessage)
	OnExtensionsChange func(state transport.ExtensionsStatePayload)
}

// ExtensionRecord is the live host-side view of a discovered extension (for GUI & CLI).
type ExtensionRecord struct {
	ID           string
	Name         string
	Description  string
	Version      string
	Source       string
	Status       string
	Enabled      bool
	Actions      []string
	StateTypes   []string
	DoctorHint   string
	Error        string
	BinaryPath   string
	Dir          string
	BinarySHA256 string
}

type managedExtension struct {
	disc       DiscoveredExtension
	status     string
	enabled    bool
	lastError  string
	generation uint64
	cancel     context.CancelFunc
	doneCh     chan struct{}
	fc         *extsdk.FrameConn
	pendingMu  sync.Mutex
	pendingCmd map[string]chan extsdk.CmdRespPayload
}

// Manager discovers, validates, supervises, and routes IPC for out-of-process extensions.
type Manager struct {
	mu           sync.RWMutex
	cfg          Config
	prefs        *PrefStore
	sockDir      string
	exts         map[string]*managedExtension
	actionOwner  map[string]string
	hostServices map[string]HostServiceFunc
	ctx          context.Context
	cancel       context.CancelFunc
	closed       bool
	reqSeq       atomic.Uint64
	sockSeq      atomic.Uint64
	wg           sync.WaitGroup
	cbMu sync.Mutex
	// Optional test-only hooks for spawning in-package test helper binaries.
	spawnArgsFn   func(ext DiscoveredExtension) (string, []string)
	spawnExtraEnv []string
}

func NewManager(cfg Config) (*Manager, error) {
	if cfg.SystemDir == "" {
		cfg.SystemDir = DefaultSystemDir(cfg.Development)
	}
	if cfg.UserDir == "" && cfg.DataDir != "" {
		cfg.UserDir = DefaultUserDir(cfg.DataDir)
	}
	prefs, err := NewPrefStore(cfg.ConfigDir)
	if err != nil {
		return nil, err
	}
	sockDir, err := createPrivateSocketDir(cfg.ConfigDir, cfg.Development)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	return &Manager{
		cfg:          cfg,
		prefs:        prefs,
		sockDir:      sockDir,
		exts:         make(map[string]*managedExtension),
		actionOwner:  make(map[string]string),
		hostServices: make(map[string]HostServiceFunc),
		ctx:          ctx,
		cancel:       cancel,
	}, nil
}

func createPrivateSocketDir(configDir string, development bool) (string, error) {
	// Linux sockaddr_un.sun_path is limited to 108 bytes (107 chars + NUL).
	// Reserve room for "/<subdir>-<10-digits>/<max-32-char-id>-<seq>.sock" (~64 chars),
	// falling back to os.TempDir() (e.g. /tmp) whenever configDir/XDG_RUNTIME_DIR is too long.
	const maxSocketBaseDirLen = 36

	uid := os.Getuid()
	subdir := "aex-ext"
	if development {
		subdir = "aexd-ext"
	}
	base := configDir
	if rt := strings.TrimSpace(os.Getenv("XDG_RUNTIME_DIR")); rt != "" && filepath.IsAbs(rt) && len(rt) <= maxSocketBaseDirLen {
		if info, err := os.Lstat(rt); err == nil && info.IsDir() && info.Mode()&os.ModeSymlink == 0 { //nolint:gosec // G703: local user session runtime dir verified for uid & 0700
			if st, ok := info.Sys().(*syscall.Stat_t); ok && int(st.Uid) == uid && info.Mode().Perm()&0o077 == 0 {
				base = rt
			}
		}
	}
	if len(base) > maxSocketBaseDirLen {
		base = os.TempDir()
	}
	dir, err := os.MkdirTemp(base, subdir+"-*") //nolint:gosec // G703: base is validated private runtime/config/temp dir
	if err != nil {
		return "", fmt.Errorf("create ext socket dir: %w", err)
	}
	_ = os.Chmod(dir, 0700) //nolint:gosec // G703: dir created by os.MkdirTemp with private 0700 permissions
	return dir, nil
}

// RegisterHostService exposes an allowlisted read-only Core RPC to extensions that declare it.
func (m *Manager) RegisterHostService(method string, fn HostServiceFunc) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.hostServices[method] = fn
}

// Start performs the initial extension scan and launches all enabled extensions.
func (m *Manager) Start() {
	m.Rescan()
}

// UserDir returns the configured user extensions directory.
func (m *Manager) UserDir() string {
	return m.cfg.UserDir
}

// Rescan reloads preferences & disk directories, starting/stopping extensions as needed.
func (m *Manager) Rescan() {
	_ = m.prefs.Reload()
	discovered := ScanDirs(m.cfg.SystemDir, m.cfg.UserDir, m.cfg.Development)

	var toStop []*managedExtension
	var toStart []*managedExtension

	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}

	discMap := make(map[string]DiscoveredExtension, len(discovered))
	for _, d := range discovered {
		discMap[d.Manifest.ID] = d
	}

	// Stop removed extensions.
	for id, me := range m.exts {
		if _, ok := discMap[id]; !ok {
			if me.cancel != nil {
				toStop = append(toStop, me)
			}
			delete(m.exts, id)
		}
	}

	// Reconcile discovered extensions.
	for _, d := range discovered {
		id := d.Manifest.ID
		wantRun, status, errMsg := m.evaluatePolicyLocked(d)
		existing, exists := m.exts[id]
		if !exists {
			me := &managedExtension{
				disc:       d,
				status:     status,
				enabled:    wantRun,
				lastError:  errMsg,
				pendingCmd: make(map[string]chan extsdk.CmdRespPayload),
			}
			m.exts[id] = me
			if wantRun {
				toStart = append(toStart, me)
			}
			continue
		}

		binaryChanged := existing.disc.BinaryPath != d.BinaryPath ||
			existing.disc.BinarySHA256 != d.BinarySHA256 ||
			existing.disc.Source != d.Source ||
			existing.disc.Manifest.Version != d.Manifest.Version
		existing.disc = d
		existing.enabled = wantRun

		if !wantRun {
			if existing.cancel != nil {
				toStop = append(toStop, existing)
			}
			existing.status = status
			existing.lastError = errMsg
			continue
		}

		if binaryChanged || existing.cancel == nil || existing.status == transport.ExtensionStatusError {
			if existing.cancel != nil {
				toStop = append(toStop, existing)
			}
			existing.status = transport.ExtensionStatusDisabled
			existing.lastError = ""
			toStart = append(toStart, existing)
		}
	}

	m.rebuildActionIndexLocked()
	m.mu.Unlock()

	for _, me := range toStop {
		m.stopExtension(me)
	}
	for _, me := range toStart {
		m.startExtension(me)
	}
	m.notifyExtensionsChanged()
}

// Enable enables (and approves binary hash for user-dir) an extension and starts it immediately.
func (m *Manager) Enable(id string) error {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return errors.New("extension manager closed")
	}
	me, ok := m.exts[id]
	if !ok {
		m.mu.Unlock()
		return fmt.Errorf("extension %q not found", id)
	}
	if me.disc.ValidationErr != "" {
		msg := me.disc.ValidationErr
		m.mu.Unlock()
		return fmt.Errorf("extension %q failed validation: %s", id, msg)
	}
	approvedHash := ""
	if me.disc.Source == SourceUser {
		approvedHash = me.disc.BinarySHA256
	}
	m.mu.Unlock()

	if err := m.prefs.Set(id, true, approvedHash); err != nil {
		return err
	}
	m.Rescan()
	return nil
}

// Disable disables an extension, stops its child process, and broadcasts updated extensions_state.
func (m *Manager) Disable(id string) error {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return errors.New("extension manager closed")
	}
	if _, ok := m.exts[id]; !ok {
		m.mu.Unlock()
		return fmt.Errorf("extension %q not found", id)
	}
	m.mu.Unlock()

	if err := m.prefs.Set(id, false, ""); err != nil {
		return err
	}
	m.Rescan()
	return nil
}

func (m *Manager) evaluatePolicyLocked(d DiscoveredExtension) (wantRun bool, status string, errMsg string) {
	if d.ValidationErr != "" {
		return false, transport.ExtensionStatusError, d.ValidationErr
	}
	pref, hasPref := m.prefs.Get(d.Manifest.ID)
	if d.Source == SourceUser {
		if hasPref && pref.Enabled != nil && !*pref.Enabled {
			return false, transport.ExtensionStatusDisabled, ""
		}
		if !hasPref || pref.Enabled == nil || !*pref.Enabled || pref.ApprovedSHA256 != d.BinarySHA256 {
			return false, transport.ExtensionStatusPendingApproval, ""
		}
		return true, transport.ExtensionStatusDisabled, ""
	}
	// System extension: auto-enabled unless explicitly disabled in extensions.json.
	if hasPref && pref.Enabled != nil && !*pref.Enabled {
		return false, transport.ExtensionStatusDisabled, ""
	}
	return true, transport.ExtensionStatusDisabled, ""
}

func (m *Manager) rebuildActionIndexLocked() {
	idx := make(map[string]string)
	for id, me := range m.exts {
		if me.disc.ValidationErr != "" {
			continue
		}
		for _, a := range me.disc.Manifest.Actions {
			idx[a] = id
		}
	}
	m.actionOwner = idx
}

func (m *Manager) startExtension(me *managedExtension) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	me.generation++
	gen := me.generation
	disc := me.disc
	runCtx, cancel := context.WithCancel(m.ctx)
	doneCh := make(chan struct{})
	me.cancel = cancel
	me.doneCh = doneCh
	m.wg.Add(1)
	m.mu.Unlock()

	go func() {
		defer m.wg.Done()
		defer close(doneCh)
		m.superviseExtension(runCtx, me, disc, gen)
	}()
}

func (m *Manager) stopExtension(me *managedExtension) {
	m.mu.Lock()
	cancel := me.cancel
	doneCh := me.doneCh
	fc := me.fc
	me.cancel = nil
	me.doneCh = nil
	me.fc = nil
	if me.status == transport.ExtensionStatusRunning {
		me.status = transport.ExtensionStatusDisabled
	}
	m.mu.Unlock()

	if fc != nil {
		_ = fc.WriteEnvelope(extsdk.MsgShutdown, nil)
	}
	if cancel != nil {
		cancel()
	}
	if doneCh != nil {
		select {
		case <-doneCh:
		case <-time.After(extShutdownGrace + extKillGrace + time.Second):
		}
	}
}

func (m *Manager) superviseExtension(ctx context.Context, me *managedExtension, disc DiscoveredExtension, gen uint64) {
	var crashTimes []time.Time
	attempt := 0

	for {
		if ctx.Err() != nil {
			return
		}
		err := m.runExtensionOnce(ctx, me, disc, gen)
		if ctx.Err() != nil {
			return
		}

		now := time.Now()
		cutoff := now.Add(-crashWindowDuration)
		kept := crashTimes[:0]
		for _, ts := range crashTimes {
			if ts.After(cutoff) {
				kept = append(kept, ts)
			}
		}
		crashTimes = append(kept, now)

		errText := "extension exited unexpectedly"
		if err != nil {
			errText = err.Error()
		}
		log.Printf("Extension %s stopped: %s", disc.Manifest.ID, errText)

		if len(crashTimes) >= maxCrashesInWindow {
			m.mu.Lock()
			if me.generation == gen {
				me.status = transport.ExtensionStatusError
				me.lastError = fmt.Sprintf("crashed %d times: %s", len(crashTimes), errText)
				me.fc = nil
			}
			m.mu.Unlock()
			m.notifyExtensionsChanged()
			return
		}

		m.mu.Lock()
		if me.generation == gen {
			me.status = transport.ExtensionStatusError
			me.lastError = errText
			me.fc = nil
		}
		m.mu.Unlock()
		m.notifyExtensionsChanged()

		delay := crashBackoffSchedule[min(attempt, len(crashBackoffSchedule)-1)]
		attempt++
		timer := time.NewTimer(delay)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
	}
}

func (m *Manager) runExtensionOnce(ctx context.Context, me *managedExtension, disc DiscoveredExtension, gen uint64) error {
	sockPath := filepath.Join(m.sockDir, fmt.Sprintf("%s-%d.sock", disc.Manifest.ID, m.sockSeq.Add(1)))
	_ = os.Remove(sockPath)
	ln, err := net.Listen("unix", sockPath)
	if err != nil {
		return fmt.Errorf("listen ipc socket: %w", err)
	}
	_ = os.Chmod(sockPath, 0600)
	defer func() {
		_ = ln.Close()
		_ = os.Remove(sockPath)
	}()

	tokenBytes := make([]byte, 32)
	if _, err := rand.Read(tokenBytes); err != nil {
		return fmt.Errorf("generate ipc token: %w", err)
	}
	token := hex.EncodeToString(tokenBytes)

	binPath := disc.BinaryPath
	var args []string
	if m.spawnArgsFn != nil {
		binPath, args = m.spawnArgsFn(disc)
	}
	cmd := exec.Command(binPath, args...) //nolint:gosec // G204: validated & ownership/hash-checked extension binary, discrete argv, no shell
	cmd.Env = append(buildSanitizedExtensionEnv(sockPath, token, m.cfg.Development), m.spawnExtraEnv...)
	cmd.Stdout = os.Stderr
	cmd.Stderr = os.Stderr

	if err := cmd.Start(); err != nil {
		return fmt.Errorf("start binary: %w", err)
	}

	waitDone := make(chan struct{})
	var waitErr error
	go func() {
		waitErr = cmd.Wait()
		close(waitDone)
	}()

	// Ensure child is cleanly stopped if ctx cancels.
	stopChild := func() {
		select {
		case <-waitDone:
			return
		default:
		}
		if cmd.Process != nil {
			_ = cmd.Process.Signal(syscall.SIGTERM)
		}
		select {
		case <-waitDone:
			return
		case <-time.After(extShutdownGrace):
		}
		if cmd.Process != nil {
			_ = cmd.Process.Kill()
		}
		select {
		case <-waitDone:
		case <-time.After(extKillGrace):
		}
	}

	// Accept single IPC connection with timeout.
	acceptCh := make(chan net.Conn, 1)
	acceptErrCh := make(chan error, 1)
	go func() {
		c, aErr := ln.Accept()
		if aErr != nil {
			acceptErrCh <- aErr
			return
		}
		acceptCh <- c
	}()

	var rawConn net.Conn
	select {
	case rawConn = <-acceptCh:
	case aErr := <-acceptErrCh:
		stopChild()
		return fmt.Errorf("accept ipc: %w", aErr)
	case <-waitDone:
		return fmt.Errorf("exited before ipc connect: %v", waitErr)
	case <-time.After(extHelloTimeout):
		_ = ln.Close()
		stopChild()
		return errors.New("timed out waiting for extension ipc connect")
	case <-ctx.Done():
		_ = ln.Close()
		stopChild()
		return ctx.Err()
	}

	fc := extsdk.NewFrameConn(rawConn, extsdk.PreAuthMaxFrameBytes)
	defer func() {
		_ = fc.Close()
		m.failPendingCommands(me, "extension ipc closed")
	}()

	_ = fc.SetReadDeadline(time.Now().Add(extHelloTimeout))
	helloEnv, err := fc.ReadEnvelope()
	if err != nil {
		stopChild()
		return fmt.Errorf("read hello: %w", err)
	}
	if helloEnv.Type != extsdk.MsgHello {
		stopChild()
		return fmt.Errorf("expected hello, got %q", helloEnv.Type)
	}
	var hello extsdk.HelloPayload
	if err := json.Unmarshal(helloEnv.Payload, &hello); err != nil {
		stopChild()
		return fmt.Errorf("decode hello: %w", err)
	}
	if hello.APIVersion != extsdk.APIVersion || hello.ID != disc.Manifest.ID ||
		subtle.ConstantTimeCompare([]byte(hello.Token), []byte(token)) != 1 {
		_ = fc.WriteEnvelope(extsdk.MsgHelloAck, extsdk.HelloAckPayload{OK: false, Error: "authentication failed"})
		stopChild()
		return errors.New("extension hello authentication failed")
	}

	_ = fc.SetReadDeadline(time.Time{})
	fc.SetMaxBytes(extsdk.MaxFrameBytes)
	if err := fc.WriteEnvelope(extsdk.MsgHelloAck, extsdk.HelloAckPayload{
		OK:          true,
		Development: m.cfg.Development,
		DataDir:     m.cfg.DataDir,
	}); err != nil {
		stopChild()
		return fmt.Errorf("write hello_ack: %w", err)
	}

	m.mu.Lock()
	if me.generation != gen || m.closed {
		m.mu.Unlock()
		_ = fc.WriteEnvelope(extsdk.MsgShutdown, nil)
		stopChild()
		return nil
	}
	me.fc = fc
	me.status = transport.ExtensionStatusRunning
	me.lastError = ""
	m.mu.Unlock()
	m.notifyExtensionsChanged()

	// Ask newly started extension to broadcast its initial state.
	_ = fc.WriteEnvelope(extsdk.MsgSyncState, extsdk.SyncStatePayload{})

	// Watch ctx cancellation to gracefully shutdown child.
	stopWatch := make(chan struct{})
	defer close(stopWatch)
	go func() {
		select {
		case <-ctx.Done():
			_ = fc.WriteEnvelope(extsdk.MsgShutdown, nil)
			_ = fc.Close()
		case <-stopWatch:
		}
	}()

	allowedStates := make(map[string]bool, len(disc.Manifest.StateTypes))
	for _, st := range disc.Manifest.StateTypes {
		allowedStates[st] = true
	}
	allowedHostServices := make(map[string]bool, len(disc.Manifest.HostServices))
	for _, hs := range disc.Manifest.HostServices {
		allowedHostServices[hs] = true
	}

	for {
		env, rErr := fc.ReadEnvelope()
		if rErr != nil {
			break
		}
		switch env.Type {
		case extsdk.MsgCmdResp:
			var resp extsdk.CmdRespPayload
			if json.Unmarshal(env.Payload, &resp) == nil {
				m.deliverCmdResp(me, resp)
			}

		case extsdk.MsgStatePush:
			var push extsdk.StatePushPayload
			if json.Unmarshal(env.Payload, &push) == nil && allowedStates[push.StateType] && m.cfg.OnStatePush != nil {
				m.cfg.OnStatePush(push.DeviceID, push.StateType, push.Payload)
			}

		case extsdk.MsgHostCall:
			var hc extsdk.HostCallPayload
			if json.Unmarshal(env.Payload, &hc) != nil || hc.ReqID == "" {
				continue
			}
			go m.handleHostCall(ctx, fc, allowedHostServices, hc)
		}
	}

	m.mu.Lock()
	if me.fc == fc {
		me.fc = nil
	}
	m.mu.Unlock()

	stopChild()
	select {
	case <-waitDone:
		return waitErr
	default:
		return nil
	}
}

func (m *Manager) handleHostCall(ctx context.Context, fc *extsdk.FrameConn, allowed map[string]bool, hc extsdk.HostCallPayload) {
	if !allowed[hc.Method] {
		_ = fc.WriteEnvelope(extsdk.MsgHostResp, extsdk.HostRespPayload{
			ReqID:   hc.ReqID,
			Success: false,
			Error:   fmt.Sprintf("host service %q not declared in manifest", hc.Method),
		})
		return
	}
	m.mu.RLock()
	fn := m.hostServices[hc.Method]
	m.mu.RUnlock()
	if fn == nil {
		_ = fc.WriteEnvelope(extsdk.MsgHostResp, extsdk.HostRespPayload{
			ReqID:   hc.ReqID,
			Success: false,
			Error:   fmt.Sprintf("host service %q unavailable", hc.Method),
		})
		return
	}
	callCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	res, err := fn(callCtx, hc.Params)
	resp := extsdk.HostRespPayload{ReqID: hc.ReqID, Success: err == nil, Result: res}
	if err != nil {
		resp.Error = err.Error()
	}
	_ = fc.WriteEnvelope(extsdk.MsgHostResp, resp)
}

func (m *Manager) deliverCmdResp(me *managedExtension, resp extsdk.CmdRespPayload) {
	me.pendingMu.Lock()
	ch, ok := me.pendingCmd[resp.ReqID]
	me.pendingMu.Unlock()
	if ok {
		select {
		case ch <- resp:
		default:
		}
	}
}

func (m *Manager) failPendingCommands(me *managedExtension, reason string) {
	me.pendingMu.Lock()
	for reqID, ch := range me.pendingCmd {
		select {
		case ch <- extsdk.CmdRespPayload{ReqID: reqID, Success: false, Error: reason}:
		default:
		}
		delete(me.pendingCmd, reqID)
	}
	me.pendingMu.Unlock()
}

// DispatchAction routes an allowlisted extension action to its running extension child process.
func (m *Manager) DispatchAction(ctx context.Context, action, macroID string, params json.RawMessage) (string, error) {
	m.mu.RLock()
	extID, ok := m.actionOwner[action]
	if !ok {
		m.mu.RUnlock()
		return "", ErrActionNotFound
	}
	me := m.exts[extID]
	if me == nil || me.status != transport.ExtensionStatusRunning || me.fc == nil {
		status := "disabled"
		if me != nil {
			status = me.status
		}
		m.mu.RUnlock()
		return "", fmt.Errorf("extension %q is not running (status: %s)", extID, status)
	}
	fc := me.fc
	m.mu.RUnlock()

	reqID := fmt.Sprintf("cmd-%d", m.reqSeq.Add(1))
	respCh := make(chan extsdk.CmdRespPayload, 1)

	me.pendingMu.Lock()
	me.pendingCmd[reqID] = respCh
	me.pendingMu.Unlock()
	defer func() {
		me.pendingMu.Lock()
		delete(me.pendingCmd, reqID)
		me.pendingMu.Unlock()
	}()

	timeoutMs := defaultActionTimeout.Milliseconds()
	if dl, hasDL := ctx.Deadline(); hasDL {
		if rem := time.Until(dl).Milliseconds(); rem > 0 {
			timeoutMs = rem
		}
	}

	if err := fc.WriteEnvelope(extsdk.MsgCmdReq, extsdk.CmdReqPayload{
		ReqID:     reqID,
		Action:    action,
		MacroID:   macroID,
		Params:    params,
		TimeoutMs: timeoutMs,
	}); err != nil {
		return "", fmt.Errorf("send command to extension %q: %w", extID, err)
	}

	select {
	case resp := <-respCh:
		if !resp.Success {
			if resp.Error == "" {
				return "", fmt.Errorf("extension %q action %q failed", extID, action)
			}
			return "", errors.New(resp.Error)
		}
		return resp.Output, nil
	case <-ctx.Done():
		return "", ctx.Err()
	}
}

// SyncDevice prompts all currently running extensions to push their current state to deviceID.
func (m *Manager) SyncDevice(deviceID string) {
	m.mu.RLock()
	conns := make([]*extsdk.FrameConn, 0, len(m.exts))
	for _, me := range m.exts {
		if me.status == transport.ExtensionStatusRunning && me.fc != nil {
			conns = append(conns, me.fc)
		}
	}
	m.mu.RUnlock()

	for _, fc := range conns {
		_ = fc.WriteEnvelope(extsdk.MsgSyncState, extsdk.SyncStatePayload{DeviceID: deviceID})
	}
}

// HasInstalledExtension reports whether an extension with id is discovered on disk.
func (m *Manager) HasInstalledExtension(id string) bool {
	m.mu.RLock()
	defer m.mu.RUnlock()
	_, ok := m.exts[id]
	return ok
}

// List returns a sorted snapshot of all discovered extensions and their live statuses.
func (m *Manager) List() []ExtensionRecord {
	m.mu.RLock()
	defer m.mu.RUnlock()

	out := make([]ExtensionRecord, 0, len(m.exts))
	for _, me := range m.exts {
		out = append(out, ExtensionRecord{
			ID:           me.disc.Manifest.ID,
			Name:         me.disc.Manifest.Name,
			Description:  me.disc.Manifest.Description,
			Version:      me.disc.Manifest.Version,
			Source:       me.disc.Source,
			Status:       me.status,
			Enabled:      me.enabled,
			Actions:      append([]string(nil), me.disc.Manifest.Actions...),
			StateTypes:   append([]string(nil), me.disc.Manifest.StateTypes...),
			DoctorHint:   me.disc.Manifest.DoctorHint,
			Error:        me.lastError,
			BinaryPath:   me.disc.BinaryPath,
			Dir:          me.disc.Dir,
			BinarySHA256: me.disc.BinarySHA256,
		})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID < out[j].ID })
	return out
}

// StatePayload builds the wire extensions_state payload for Android clients.
func (m *Manager) StatePayload() transport.ExtensionsStatePayload {
	recs := m.List()
	items := make([]transport.ExtensionInfoPayload, 0, len(recs))
	for _, r := range recs {
		items = append(items, transport.ExtensionInfoPayload{
			ID:         r.ID,
			Name:       r.Name,
			Version:    r.Version,
			Status:     r.Status,
			Actions:    r.Actions,
			StateTypes: r.StateTypes,
			Error:      r.Error,
		})
	}
	return transport.ExtensionsStatePayload{Extensions: items}
}

func (m *Manager) notifyExtensionsChanged() {
	if m.cfg.OnExtensionsChange == nil {
		return
	}
	m.cbMu.Lock()
	defer m.cbMu.Unlock()
	m.cfg.OnExtensionsChange(m.StatePayload())
}

// Close shuts down all extension child processes cleanly and removes the socket directory.
func (m *Manager) Close() {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	m.closed = true
	conns := make([]*extsdk.FrameConn, 0, len(m.exts))
	for _, me := range m.exts {
		if me.fc != nil {
			conns = append(conns, me.fc)
		}
		if me.cancel != nil {
			me.cancel()
		}
	}
	m.mu.Unlock()

	for _, fc := range conns {
		_ = fc.WriteEnvelope(extsdk.MsgShutdown, nil)
	}
	m.cancel()
	m.wg.Wait()
	_ = os.RemoveAll(m.sockDir)
}

func buildSanitizedExtensionEnv(sockPath, token string, development bool) []string {
	allowExact := map[string]bool{
		"HOME":                     true,
		"USER":                     true,
		"LOGNAME":                  true,
		"PATH":                     true,
		"LANG":                     true,
		"DBUS_SESSION_BUS_ADDRESS": true,
		"WAYLAND_DISPLAY":          true,
		"DISPLAY":                  true,
		"XAUTHORITY":               true,
		"XDG_RUNTIME_DIR":          true,
		"XDG_CONFIG_HOME":          true,
		"XDG_DATA_HOME":            true,
		"XDG_DATA_DIRS":            true,
		"XDG_CURRENT_DESKTOP":      true,
		"XDG_SESSION_TYPE":         true,
		"PULSE_SERVER":             true,
	}
	env := make([]string, 0, 24)
	for _, kv := range os.Environ() {
		k, _, ok := strings.Cut(kv, "=")
		if !ok {
			continue
		}
		if allowExact[k] || strings.HasPrefix(k, "LC_") {
			env = append(env, kv)
		}
	}
	env = append(env,
		extsdk.EnvSocketPath+"="+sockPath,
		extsdk.EnvAuthToken+"="+token,
	)
	if development {
		env = append(env, extsdk.EnvDevelopment+"=1")
	}
	return env
}
