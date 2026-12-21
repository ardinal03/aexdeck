package extmanager

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"math"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unicode"

	"aexdeck/internal/extsdk"
	"aexdeck/internal/transport"
)

type fatalExtensionError struct {
	status string
	reason string
}

func (e *fatalExtensionError) Error() string {
	return e.reason
}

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
	crashWindowDuration    = 2 * time.Minute
	maxCrashesInWindow     = 5
	extHelloTimeout        = 5 * time.Second
	extShutdownGrace       = 3 * time.Second
	extKillGrace           = 2 * time.Second
	defaultActionTimeout   = 15 * time.Second
	maxConcurrentHostCalls = 8
	statePushQueueSize     = 32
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
	ID             string
	Name           string
	Description    string
	Version        string
	Runtime        string
	Source         string
	Status         string
	Enabled        bool
	Actions        []string
	StateTypes     []string
	HostServices   []string
	TileActions    []extsdk.TileActionDef
	Variables      []extsdk.VariableDef
	DoctorHint     string
	Error          string
	BinaryPath     string
	Dir            string
	IconPath       string
	IconID         string
	BinarySHA256   string
	DirSHA256      string
	ApprovalDigest string
}

type pendingCmdEntry struct {
	fc *extsdk.FrameConn
	ch chan extsdk.CmdRespPayload
}

type managedExtension struct {
	disc          DiscoveredExtension
	status        string
	enabled       bool
	lastError     string
	generation    uint64
	cancel        context.CancelFunc
	doneCh        chan struct{}
	fc            *extsdk.FrameConn
	vars          map[string]string
	varsUpdatedAt int64
	pendingMu     sync.Mutex
	pendingCmd    map[string]pendingCmdEntry
}

// Manager discovers, validates, supervises, and routes IPC for out-of-process extensions.
type Manager struct {
	reconcileMu  sync.Mutex
	mu           sync.RWMutex
	cfg          Config
	prefs        *PrefStore
	sockDir      string
	exts         map[string]*managedExtension
	actionOwner  map[string]string
	hostServices map[string]HostServiceFunc
	scanWarnings []string
	ctx          context.Context
	cancel       context.CancelFunc
	closed       bool
	reqSeq       atomic.Uint64
	sockSeq      atomic.Uint64
	wg           sync.WaitGroup
	cbMu         sync.Mutex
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

// ScanWarnings returns any non-fatal warnings from the most recent scan (e.g. skipped insecure root dirs).
func (m *Manager) ScanWarnings() []string {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return append([]string(nil), m.scanWarnings...)
}

type stopHandle struct {
	cancel context.CancelFunc
	doneCh chan struct{}
}

// Rescan reloads preferences & disk directories, starting/stopping extensions as needed.
func (m *Manager) Rescan() {
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()
	m.rescanLocked()
}

func (m *Manager) rescanLocked() {
	if err := m.prefs.Reload(); err != nil {
		log.Printf("Warning: failed to reload extensions preferences (keeping existing prefs): %v", err)
	}
	discovered, warnings := ScanDirsWithWarnings(m.cfg.SystemDir, m.cfg.UserDir, m.cfg.Development)

	var toStop []stopHandle
	var toStart []*managedExtension
	var clearedVarExts []string

	detachRunningLocked := func(me *managedExtension) {
		// Advance generation immediately under lock so a dying supervisor from the
		// previous generation can never overwrite the new state.
		me.generation++
		if me.cancel != nil || me.doneCh != nil {
			toStop = append(toStop, stopHandle{cancel: me.cancel, doneCh: me.doneCh})
		}
		if len(me.vars) > 0 {
			clearedVarExts = append(clearedVarExts, me.disc.Manifest.ID)
			me.vars = nil
			me.varsUpdatedAt = 0
		}
		me.cancel = nil
		me.doneCh = nil
		me.fc = nil
	}

	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	m.scanWarnings = warnings

	discMap := make(map[string]DiscoveredExtension, len(discovered))
	for _, d := range discovered {
		discMap[d.Manifest.ID] = d
	}

	// Stop removed extensions.
	for id, me := range m.exts {
		if _, ok := discMap[id]; !ok {
			me.enabled = false
			detachRunningLocked(me)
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
				pendingCmd: make(map[string]pendingCmdEntry),
			}
			m.exts[id] = me
			if wantRun {
				toStart = append(toStart, me)
			}
			continue
		}

		changed := existing.disc.BinaryPath != d.BinaryPath ||
			existing.disc.BinarySHA256 != d.BinarySHA256 ||
			existing.disc.ManifestSHA256 != d.ManifestSHA256 ||
			existing.disc.DirSHA256 != d.DirSHA256 ||
			existing.disc.Source != d.Source ||
			existing.disc.Manifest.Version != d.Manifest.Version
		existing.disc = d
		existing.enabled = wantRun

		if !wantRun {
			detachRunningLocked(existing)
			existing.status = status
			existing.lastError = errMsg
			continue
		}

		if changed || existing.cancel == nil || existing.status == transport.ExtensionStatusError {
			if existing.cancel != nil {
				detachRunningLocked(existing)
			}
			existing.status = transport.ExtensionStatusDisabled
			existing.lastError = ""
			toStart = append(toStart, existing)
		}
	}

	m.rebuildActionIndexLocked()
	m.mu.Unlock()

	// Signal all stopped extensions concurrently first (each stopWatch sends MsgShutdown + closes IPC).
	for _, sh := range toStop {
		if sh.cancel != nil {
			sh.cancel()
		}
	}
	waitDeadline := time.Now().Add(extShutdownGrace + extKillGrace + time.Second)
	for _, sh := range toStop {
		if sh.doneCh == nil {
			continue
		}
		remaining := time.Until(waitDeadline)
		if remaining <= 0 {
			break
		}
		select {
		case <-sh.doneCh:
		case <-time.After(remaining):
		}
	}
	if m.cfg.OnStatePush != nil {
		now := time.Now().Unix()
		for _, extID := range clearedVarExts {
			if raw, err := json.Marshal(transport.ExtensionVarsStatePayload{
				ExtensionID: extID,
				Variables:   map[string]string{},
				UpdatedAt:   now,
			}); err == nil {
				m.cfg.OnStatePush("", transport.TypeExtensionVarsState, raw)
			}
		}
	}
	for _, me := range toStart {
		m.startExtension(me)
	}
	m.notifyExtensionsChanged()
}

func (m *Manager) stopUserExtensionLocked(id string) {
	var sh stopHandle
	m.mu.Lock()
	if me, ok := m.exts[id]; ok && me.disc.Source == SourceUser {
		me.generation++
		me.enabled = false
		if me.cancel != nil || me.doneCh != nil {
			sh = stopHandle{cancel: me.cancel, doneCh: me.doneCh}
		}
		me.cancel = nil
		me.doneCh = nil
		me.fc = nil
	}
	m.mu.Unlock()
	if sh.cancel != nil {
		sh.cancel()
	}
	if sh.doneCh != nil {
		select {
		case <-sh.doneCh:
		case <-time.After(extShutdownGrace + extKillGrace + time.Second):
		}
	}
}

// Enable enables (and approves binary + manifest digest for user-dir) an extension and starts it immediately.
func (m *Manager) Enable(id string) error {
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()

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
	approvedDigest := ""
	if me.disc.Source == SourceUser {
		approvedDigest = me.disc.ApprovalDigest
	}
	m.mu.Unlock()

	if err := m.prefs.Set(id, true, approvedDigest); err != nil {
		return err
	}
	m.rescanLocked()

	// Verify the extension was not removed, invalidated, or modified on disk during rescan.
	m.mu.RLock()
	after, exists := m.exts[id]
	var status, valErr string
	if exists {
		status = after.status
		valErr = after.disc.ValidationErr
	}
	m.mu.RUnlock()
	if !exists {
		return fmt.Errorf("extension %q is no longer present on disk", id)
	}
	if valErr != "" {
		return fmt.Errorf("extension %q failed validation: %s", id, valErr)
	}
	if status == transport.ExtensionStatusPendingApproval {
		return fmt.Errorf("extension %q changed on disk; rescan and approve the updated version", id)
	}
	return nil
}

// Disable disables an extension, stops its child process, and broadcasts updated extensions_state.
func (m *Manager) Disable(id string) error {
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()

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
	m.rescanLocked()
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
		if !hasPref || pref.Enabled == nil || !*pref.Enabled || pref.ApprovedSHA256 != d.ApprovalDigest {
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
	if m.closed || !me.enabled || m.exts[me.disc.Manifest.ID] != me {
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
		defer cancel()
		m.superviseExtension(runCtx, me, disc, gen)
	}()
}

func (m *Manager) superviseExtension(ctx context.Context, me *managedExtension, disc DiscoveredExtension, gen uint64) {
	var crashTimes []time.Time

	clearSupervisorState := func(status, errMsg string) {
		changed := false
		m.mu.Lock()
		if me.generation == gen && me.enabled {
			me.status = status
			me.lastError = extsdk.SanitizeText(errMsg, 200)
			me.fc = nil
			me.cancel = nil
			changed = true
		}
		m.mu.Unlock()
		if changed {
			m.notifyExtensionsChanged()
		}
	}

	for {
		if ctx.Err() != nil {
			return
		}
		err := m.runExtensionOnce(ctx, me, disc, gen)
		if ctx.Err() != nil {
			return
		}

		var fatalErr *fatalExtensionError
		if errors.As(err, &fatalErr) {
			log.Printf("Extension %s halted (%s): %s", disc.Manifest.ID, fatalErr.status, fatalErr.reason)
			clearSupervisorState(fatalErr.status, fatalErr.reason)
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
			clearSupervisorState(transport.ExtensionStatusError, fmt.Sprintf("crashed %d times: %s", len(crashTimes), errText))
			return
		}

		changed := false
		m.mu.Lock()
		if me.generation == gen && me.enabled {
			me.status = transport.ExtensionStatusError
			me.lastError = extsdk.SanitizeText(errText, 200)
			me.fc = nil
			changed = true
		}
		m.mu.Unlock()
		if changed {
			m.notifyExtensionsChanged()
		}

		backoffIdx := max(0, min(len(crashTimes)-1, len(crashBackoffSchedule)-1))
		delay := crashBackoffSchedule[backoffIdx]
		timer := time.NewTimer(delay)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
	}
}

func openVerifiedExecutable(disc DiscoveredExtension, development bool) (*os.File, error) {
	f, err := os.OpenFile(disc.BinaryPath, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: validated extension binary path
	if err != nil {
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("open verified binary: %v", err)}
	}
	info, err := f.Stat()
	if err != nil {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("stat verified binary: %v", err)}
	}
	if !info.Mode().IsRegular() {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: "extension binary is not a regular file"}
	}
	if err := validateOwnershipAndMode(info, disc.Source, development, "extension binary"); err != nil {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: err.Error()}
	}
	if info.Mode().Perm()&0o111 == 0 {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: "extension binary is not executable"}
	}
	if info.Size() > maxBinaryHashBytes {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: "extension binary exceeds max size"}
	}
	h := sha256.New()
	n, err := io.Copy(h, io.LimitReader(f, maxBinaryHashBytes+1))
	if err != nil || n > maxBinaryHashBytes {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: "failed to verify binary digest"}
	}
	gotHash := hex.EncodeToString(h.Sum(nil))
	if subtle.ConstantTimeCompare([]byte(gotHash), []byte(disc.BinarySHA256)) != 1 {
		_ = f.Close()
		if disc.Source == SourceUser {
			return nil, &fatalExtensionError{
				status: transport.ExtensionStatusPendingApproval,
				reason: "extension binary changed after approval; re-approval required",
			}
		}
		return nil, &fatalExtensionError{
			status: transport.ExtensionStatusError,
			reason: "extension binary digest changed since scan",
		}
	}
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		_ = f.Close()
		return nil, &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("rewind verified binary: %v", err)}
	}
	return f, nil
}

func peerMatchesPID(conn net.Conn, expectedPID int) bool {
	if expectedPID <= 0 {
		return true
	}
	uc, ok := conn.(*net.UnixConn)
	if !ok {
		return true
	}
	rc, err := uc.SyscallConn()
	if err != nil {
		return false
	}
	var peerPID int
	var sockErr error
	ctrlErr := rc.Control(func(fd uintptr) {
		ucred, err := syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
		if err != nil {
			sockErr = err
			return
		}
		peerPID = int(ucred.Pid)
	})
	if ctrlErr != nil || sockErr != nil {
		return false
	}
	return peerPID == expectedPID
}

func verifyDirectoryBeforeSpawn(disc DiscoveredExtension, development bool) error {
	if disc.DirSHA256 == "" {
		return nil
	}
	gotDirHash, err := ComputeDirectoryDigest(disc.Dir, disc.Source, development)
	if err != nil {
		return &fatalExtensionError{status: transport.ExtensionStatusError, reason: err.Error()}
	}
	if subtle.ConstantTimeCompare([]byte(gotDirHash), []byte(disc.DirSHA256)) != 1 {
		if disc.Source == SourceUser {
			return &fatalExtensionError{
				status: transport.ExtensionStatusPendingApproval,
				reason: "extension files changed after approval; re-approval required",
			}
		}
		return &fatalExtensionError{
			status: transport.ExtensionStatusError,
			reason: "extension directory digest changed since scan",
		}
	}
	return nil
}

func resolveFixedSystemInterpreter(path string) (string, error) {
	resolved, err := filepath.EvalSymlinks(path)
	if err != nil {
		return "", &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("runtime %s not installed: %v", path, err)}
	}
	info, err := os.Stat(resolved)
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0o111 == 0 {
		return "", &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("runtime %s is not executable", path)}
	}
	if info.Mode().Perm()&0o022 != 0 {
		return "", &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("runtime %s has unsafe writable permissions", path)}
	}
	if st, ok := info.Sys().(*syscall.Stat_t); !ok || st.Uid != 0 {
		return "", &fatalExtensionError{status: transport.ExtensionStatusError, reason: fmt.Sprintf("runtime %s must be owned by root", path)}
	}
	return resolved, nil
}

func buildVerifiedExtensionCommand(disc DiscoveredExtension, development bool) (*exec.Cmd, *os.File, error) {
	if err := verifyDirectoryBeforeSpawn(disc, development); err != nil {
		return nil, nil, err
	}
	switch disc.Manifest.EffectiveRuntime() {
	case extsdk.RuntimeBinary:
		f, vErr := openVerifiedExecutable(disc, development)
		if vErr != nil {
			return nil, nil, vErr
		}
		// Execute the exact verified inode via ExtraFiles fd 3 so no path swap can occur after hashing.
		cmd := exec.Command("/proc/self/fd/3") //nolint:gosec // G204: executes verified inode fd 3, discrete argv, no shell
		cmd.Args = []string{disc.BinaryPath}
		cmd.Dir = disc.Dir
		cmd.ExtraFiles = []*os.File{f}
		return cmd, f, nil

	case extsdk.RuntimePython3:
		pyBin, err := resolveFixedSystemInterpreter("/usr/bin/python3")
		if err != nil {
			return nil, nil, err
		}
		// Fixed sandboxed argv: -I isolates from user site-packages & PYTHONPATH, -B disables .pyc writes.
		cmd := exec.Command(pyBin, "-I", "-B", disc.BinaryPath) //nolint:gosec // G204: fixed root-owned python3 binary with verified entrypoint
		cmd.Dir = disc.Dir
		return cmd, nil, nil

	case extsdk.RuntimeNode:
		nodeBin, err := resolveFixedSystemInterpreter("/usr/bin/node")
		if err != nil {
			return nil, nil, err
		}
		cmd := exec.Command(nodeBin, disc.BinaryPath) //nolint:gosec // G204: fixed root-owned node binary with verified entrypoint
		cmd.Dir = disc.Dir
		return cmd, nil, nil

	default:
		return nil, nil, &fatalExtensionError{
			status: transport.ExtensionStatusError,
			reason: fmt.Sprintf("unsupported extension runtime %q", disc.Manifest.EffectiveRuntime()),
		}
	}
}

func (m *Manager) runExtensionOnce(ctx context.Context, me *managedExtension, disc DiscoveredExtension, gen uint64) error {
	// Pre-spawn verification eliminates binary/script TOCTOU between ScanDirs/approval and exec.
	var verifiedFile *os.File
	var cmd *exec.Cmd
	sockPath := filepath.Join(m.sockDir, fmt.Sprintf("%s-%d.sock", disc.Manifest.ID, m.sockSeq.Add(1)))
	tokenBytes := make([]byte, 32)
	if _, err := rand.Read(tokenBytes); err != nil {
		return fmt.Errorf("generate ipc token: %w", err)
	}
	token := hex.EncodeToString(tokenBytes)

	if m.spawnArgsFn != nil {
		binPath, args := m.spawnArgsFn(disc)
		cmd = exec.Command(binPath, args...) //nolint:gosec // G204: test hook command
	} else {
		var vErr error
		cmd, verifiedFile, vErr = buildVerifiedExtensionCommand(disc, m.cfg.Development)
		if vErr != nil {
			return vErr
		}
	}

	_ = os.Remove(sockPath)
	ln, err := net.Listen("unix", sockPath)
	if err != nil {
		if verifiedFile != nil {
			_ = verifiedFile.Close()
		}
		return fmt.Errorf("listen ipc socket: %w", err)
	}
	_ = os.Chmod(sockPath, 0600)
	var closeListenerOnce sync.Once
	closeListener := func() {
		closeListenerOnce.Do(func() {
			_ = ln.Close()
			_ = os.Remove(sockPath)
		})
	}
	defer closeListener()

	cmd.Env = append(buildSanitizedExtensionEnv(sockPath, token, m.cfg.Development), m.spawnExtraEnv...)
	cmd.Stdout = os.Stderr
	cmd.Stderr = os.Stderr

	if err := cmd.Start(); err != nil {
		if verifiedFile != nil {
			_ = verifiedFile.Close()
		}
		return fmt.Errorf("start binary: %w", err)
	}
	if verifiedFile != nil {
		_ = verifiedFile.Close()
	}

	expectedPID := 0
	if cmd.Process != nil {
		expectedPID = cmd.Process.Pid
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

	// Accept IPC connection from the exact spawned child PID (SO_PEERCRED), ignoring unauthorized peers.
	acceptCh := make(chan net.Conn, 1)
	acceptErrCh := make(chan error, 1)
	acceptDone := make(chan struct{})
	go func() {
		defer close(acceptDone)
		for {
			c, aErr := ln.Accept()
			if aErr != nil {
				acceptErrCh <- aErr
				return
			}
			if !peerMatchesPID(c, expectedPID) {
				_ = c.Close()
				continue
			}
			select {
			case acceptCh <- c:
				return
			default:
				_ = c.Close()
				return
			}
		}
	}()

	drainLateAccept := func() {
		// Wait for accept goroutine to finish after closeListener so no accepted socket fd leaks.
		<-acceptDone
		select {
		case late := <-acceptCh:
			if late != nil {
				_ = late.Close()
			}
		default:
		}
	}

	var rawConn net.Conn
	helloTimer := time.NewTimer(extHelloTimeout)
	select {
	case rawConn = <-acceptCh:
		helloTimer.Stop()
	case aErr := <-acceptErrCh:
		helloTimer.Stop()
		closeListener()
		drainLateAccept()
		stopChild()
		return fmt.Errorf("accept ipc: %w", aErr)
	case <-waitDone:
		helloTimer.Stop()
		closeListener()
		drainLateAccept()
		return fmt.Errorf("exited before ipc connect: %v", waitErr)
	case <-helloTimer.C:
		closeListener()
		drainLateAccept()
		stopChild()
		return errors.New("timed out waiting for extension ipc connect")
	case <-ctx.Done():
		helloTimer.Stop()
		closeListener()
		drainLateAccept()
		stopChild()
		return ctx.Err()
	}

	// Child has connected; close & unlink listening socket immediately.
	closeListener()

	fc := extsdk.NewFrameConn(rawConn, extsdk.PreAuthMaxFrameBytes)
	defer func() {
		_ = fc.Close()
		m.failPendingCommands(me, fc, "extension ipc closed")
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

	connCtx, cancelConn := context.WithCancel(ctx)
	defer cancelConn()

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
	allowedVars := make(map[string]extsdk.VariableDef, len(disc.Manifest.Variables))
	for _, v := range disc.Manifest.Variables {
		allowedVars[v.Key] = v
	}

	// Bounded async state-push worker prevents slow Android TCP clients from stalling IPC reads.
	pushCh := make(chan extsdk.StatePushPayload, statePushQueueSize)
	pushDone := make(chan struct{})
	go func() {
		defer close(pushDone)
		for {
			select {
			case <-connCtx.Done():
				return
			case push := <-pushCh:
				if m.cfg.OnStatePush != nil {
					func() {
						defer func() {
							if r := recover(); r != nil {
								log.Printf("Warning: recovered panic in OnStatePush for %s (%s): %v", disc.Manifest.ID, push.StateType, r)
							}
						}()
						m.cfg.OnStatePush(push.DeviceID, push.StateType, push.Payload)
					}()
				}
			}
		}
	}()

	hostCallSem := make(chan struct{}, maxConcurrentHostCalls)
	var hostCallWg sync.WaitGroup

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
			if json.Unmarshal(env.Payload, &push) == nil &&
				len(push.Payload) > 0 &&
				allowedStates[push.StateType] &&
				m.cfg.OnStatePush != nil {
				enqueuePush(pushCh, push)
			}

		case extsdk.MsgVarUpdate:
			var upd extsdk.VarUpdatePayload
			if json.Unmarshal(env.Payload, &upd) == nil && len(allowedVars) > 0 {
				if payload, ok := m.applyVarUpdate(me, disc.Manifest.ID, allowedVars, upd); ok && m.cfg.OnStatePush != nil {
					if raw, mErr := json.Marshal(payload); mErr == nil {
						enqueuePush(pushCh, extsdk.StatePushPayload{
							StateType: transport.TypeExtensionVarsState,
							DeviceID:  upd.DeviceID,
							Payload:   raw,
						})
					}
				}
			}

		case extsdk.MsgHostCall:
			var hc extsdk.HostCallPayload
			if json.Unmarshal(env.Payload, &hc) != nil || hc.ReqID == "" {
				continue
			}
			select {
			case hostCallSem <- struct{}{}:
				hostCallWg.Add(1)
				go func(call extsdk.HostCallPayload) {
					defer func() {
						<-hostCallSem
						hostCallWg.Done()
					}()
					m.handleHostCall(connCtx, fc, allowedHostServices, call)
				}(hc)
			default:
				_ = fc.WriteEnvelope(extsdk.MsgHostResp, extsdk.HostRespPayload{
					ReqID:   hc.ReqID,
					Success: false,
					Error:   "host call concurrency limit reached",
				})
			}
		}
	}

	cancelConn()
	<-pushDone
	hostCallWg.Wait()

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
	defer func() {
		if r := recover(); r != nil {
			log.Printf("Warning: recovered panic in host service %q: %v", hc.Method, r)
			_ = fc.WriteEnvelope(extsdk.MsgHostResp, extsdk.HostRespPayload{
				ReqID:   hc.ReqID,
				Success: false,
				Error:   "internal host service error",
			})
		}
	}()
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
	entry, ok := me.pendingCmd[resp.ReqID]
	me.pendingMu.Unlock()
	if ok {
		select {
		case entry.ch <- resp:
		default:
		}
	}
}

func (m *Manager) failPendingCommands(me *managedExtension, fc *extsdk.FrameConn, reason string) {
	me.pendingMu.Lock()
	for reqID, entry := range me.pendingCmd {
		if fc != nil && entry.fc != fc {
			continue
		}
		select {
		case entry.ch <- extsdk.CmdRespPayload{ReqID: reqID, Success: false, Error: reason}:
		default:
		}
		delete(me.pendingCmd, reqID)
	}
	me.pendingMu.Unlock()
}

func enqueuePush(pushCh chan extsdk.StatePushPayload, push extsdk.StatePushPayload) {
	select {
	case pushCh <- push:
	default:
		// Drop oldest queued push when consumer is backed up so latest state wins.
		select {
		case <-pushCh:
		default:
		}
		select {
		case pushCh <- push:
		default:
		}
	}
}

func normalizeVarValue(def extsdk.VariableDef, raw any) (string, bool) {
	if raw == nil {
		return "", false
	}
	switch def.Type {
	case extsdk.VarTypeBool:
		b, ok := raw.(bool)
		if !ok {
			return "", false
		}
		if b {
			return "true", true
		}
		return "false", true
	case extsdk.VarTypeNumber:
		var num float64
		switch v := raw.(type) {
		case float64:
			num = v
		case int:
			num = float64(v)
		case int64:
			num = float64(v)
		default:
			return "", false
		}
		if math.IsNaN(num) || math.IsInf(num, 0) {
			return "", false
		}
		if num == math.Trunc(num) && math.Abs(num) < 1e15 {
			return strconv.FormatInt(int64(num), 10), true
		}
		return strconv.FormatFloat(num, 'f', -1, 64), true
	case extsdk.VarTypeString:
		s, ok := raw.(string)
		if !ok {
			return "", false
		}
		return extsdk.SanitizeText(s, extsdk.MaxVarValueRunes), true
	default:
		return "", false
	}
}

func (m *Manager) applyVarUpdate(
	me *managedExtension,
	extID string,
	allowed map[string]extsdk.VariableDef,
	upd extsdk.VarUpdatePayload,
) (transport.ExtensionVarsStatePayload, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if me.vars == nil {
		me.vars = make(map[string]string)
	}
	changed := false
	for _, k := range upd.Clear {
		if _, ok := allowed[k]; !ok {
			continue
		}
		if _, exists := me.vars[k]; exists {
			delete(me.vars, k)
			changed = true
		}
	}
	for k, rawVal := range upd.Variables {
		def, ok := allowed[k]
		if !ok {
			continue
		}
		valStr, valid := normalizeVarValue(def, rawVal)
		if !valid {
			continue
		}
		if prev, exists := me.vars[k]; !exists || prev != valStr {
			if len(me.vars) >= extsdk.MaxVariables && !exists {
				continue
			}
			me.vars[k] = valStr
			changed = true
		}
	}
	if !changed && upd.DeviceID == "" {
		return transport.ExtensionVarsStatePayload{}, false
	}
	now := time.Now().Unix()
	me.varsUpdatedAt = now
	snapshot := make(map[string]string, len(me.vars))
	for k, v := range me.vars {
		snapshot[k] = v
	}
	return transport.ExtensionVarsStatePayload{
		ExtensionID: extID,
		Variables:   snapshot,
		UpdatedAt:   now,
	}, true
}

func validateTileActionParams(schema []extsdk.ParamFieldDef, raw json.RawMessage) error {
	if len(schema) == 0 {
		return nil
	}
	parsed := make(map[string]any)
	trimmed := strings.TrimSpace(string(raw))
	if trimmed != "" && trimmed != "null" {
		if err := json.Unmarshal(raw, &parsed); err != nil {
			return fmt.Errorf("params must be a JSON object: %w", err)
		}
	}
	for _, field := range schema {
		val, exists := parsed[field.Key]
		if !exists || val == nil {
			if field.Required {
				return fmt.Errorf("missing required parameter %q", field.Key)
			}
			continue
		}
		switch field.Type {
		case extsdk.ParamTypeString:
			s, ok := val.(string)
			if !ok {
				return fmt.Errorf("parameter %q must be a string", field.Key)
			}
			for _, r := range s {
				if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
					return fmt.Errorf("parameter %q contains invalid control character", field.Key)
				}
			}
			maxLen := field.MaxLength
			if maxLen <= 0 {
				maxLen = 256
			}
			if len([]rune(s)) > maxLen {
				return fmt.Errorf("parameter %q exceeds max length %d", field.Key, maxLen)
			}
		case extsdk.ParamTypeInt:
			f, ok := val.(float64)
			if !ok || math.IsNaN(f) || math.IsInf(f, 0) || f != math.Trunc(f) {
				return fmt.Errorf("parameter %q must be an integer", field.Key)
			}
			iv := int(f)
			if field.Min != nil && iv < *field.Min {
				return fmt.Errorf("parameter %q must be >= %d", field.Key, *field.Min)
			}
			if field.Max != nil && iv > *field.Max {
				return fmt.Errorf("parameter %q must be <= %d", field.Key, *field.Max)
			}
		case extsdk.ParamTypeBool:
			if _, ok := val.(bool); !ok {
				return fmt.Errorf("parameter %q must be a boolean", field.Key)
			}
		case extsdk.ParamTypeEnum:
			s, ok := val.(string)
			if !ok {
				return fmt.Errorf("parameter %q must be a string option", field.Key)
			}
			matched := false
			for _, opt := range field.Options {
				if s == opt {
					matched = true
					break
				}
			}
			if !matched {
				return fmt.Errorf("parameter %q value %q is not allowed", field.Key, extsdk.SanitizeText(s, 32))
			}
		}
	}
	return nil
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
	var tileSchema []extsdk.ParamFieldDef
	for _, ta := range me.disc.Manifest.TileActions {
		if ta.Action == action {
			tileSchema = ta.ParamsSchema
			break
		}
	}
	m.mu.RUnlock()

	if err := validateTileActionParams(tileSchema, params); err != nil {
		return "", fmt.Errorf("invalid params for %q: %w", action, err)
	}

	reqID := fmt.Sprintf("cmd-%d", m.reqSeq.Add(1))
	respCh := make(chan extsdk.CmdRespPayload, 1)

	me.pendingMu.Lock()
	me.pendingCmd[reqID] = pendingCmdEntry{fc: fc, ch: respCh}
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
	var cachedVars []transport.ExtensionVarsStatePayload
	for _, me := range m.exts {
		if me.status == transport.ExtensionStatusRunning && me.fc != nil {
			conns = append(conns, me.fc)
			if len(me.vars) > 0 {
				snap := make(map[string]string, len(me.vars))
				for k, v := range me.vars {
					snap[k] = v
				}
				cachedVars = append(cachedVars, transport.ExtensionVarsStatePayload{
					ExtensionID: me.disc.Manifest.ID,
					Variables:   snap,
					UpdatedAt:   me.varsUpdatedAt,
				})
			}
		}
	}
	m.mu.RUnlock()

	if m.cfg.OnStatePush != nil {
		for _, vp := range cachedVars {
			if raw, err := json.Marshal(vp); err == nil {
				m.cfg.OnStatePush(deviceID, transport.TypeExtensionVarsState, raw)
			}
		}
	}
	for _, fc := range conns {
		_ = fc.WriteEnvelope(extsdk.MsgSyncState, extsdk.SyncStatePayload{DeviceID: deviceID})
	}
}

// ResolveIconPath looks up the verified local icon path for a discovered extension icon_id.
func (m *Manager) ResolveIconPath(iconID string) (string, bool) {
	id := strings.TrimSpace(iconID)
	if id == "" {
		return "", false
	}
	m.mu.RLock()
	defer m.mu.RUnlock()
	for _, me := range m.exts {
		if me.disc.ValidationErr == "" && me.disc.IconID == id && me.disc.IconPath != "" {
			return me.disc.IconPath, true
		}
	}
	return "", false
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
			ID:             me.disc.Manifest.ID,
			Name:           me.disc.Manifest.Name,
			Description:    me.disc.Manifest.Description,
			Version:        me.disc.Manifest.Version,
			Runtime:        me.disc.Manifest.EffectiveRuntime(),
			Source:         me.disc.Source,
			Status:         me.status,
			Enabled:        me.enabled,
			Actions:        append([]string(nil), me.disc.Manifest.Actions...),
			StateTypes:     append([]string(nil), me.disc.Manifest.StateTypes...),
			HostServices:   append([]string(nil), me.disc.Manifest.HostServices...),
			TileActions:    append([]extsdk.TileActionDef(nil), me.disc.Manifest.TileActions...),
			Variables:      append([]extsdk.VariableDef(nil), me.disc.Manifest.Variables...),
			DoctorHint:     me.disc.Manifest.DoctorHint,
			Error:          me.lastError,
			BinaryPath:     me.disc.BinaryPath,
			Dir:            me.disc.Dir,
			IconPath:       me.disc.IconPath,
			IconID:         me.disc.IconID,
			BinarySHA256:   me.disc.BinarySHA256,
			DirSHA256:      me.disc.DirSHA256,
			ApprovalDigest: me.disc.ApprovalDigest,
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
		var tileActions []transport.ExtensionTileActionPayload
		for _, ta := range r.TileActions {
			var schema []transport.ExtensionParamFieldPayload
			for _, pf := range ta.ParamsSchema {
				schema = append(schema, transport.ExtensionParamFieldPayload{
					Key:         pf.Key,
					Label:       extsdk.SanitizeText(pf.Label, 48),
					Type:        pf.Type,
					Required:    pf.Required,
					Default:     extsdk.FormatParamDefault(pf),
					Placeholder: extsdk.SanitizeText(pf.Placeholder, 80),
					Min:         pf.Min,
					Max:         pf.Max,
					MaxLength:   pf.MaxLength,
					Options:     append([]string(nil), pf.Options...),
				})
			}
			kind := ta.Kind
			if kind == "" {
				kind = extsdk.TileKindTrigger
			}
			tileActions = append(tileActions, transport.ExtensionTileActionPayload{
				Action:       ta.Action,
				Label:        extsdk.SanitizeText(ta.Label, 48),
				Description:  extsdk.SanitizeText(ta.Description, 160),
				Icon:         ta.Icon,
				Kind:         kind,
				StateVar:     ta.StateVar,
				BadgeVar:     ta.BadgeVar,
				Accent:       ta.Accent,
				Confirm:      ta.Confirm,
				ConfirmTitle: extsdk.SanitizeText(ta.ConfirmTitle, 80),
				ConfirmBody:  extsdk.SanitizeText(ta.ConfirmBody, 200),
				ParamsSchema: schema,
			})
		}
		var vars []transport.ExtensionVariablePayload
		for _, v := range r.Variables {
			vars = append(vars, transport.ExtensionVariablePayload{
				Key:   v.Key,
				Label: extsdk.SanitizeText(v.Label, 64),
				Type:  v.Type,
				Unit:  extsdk.SanitizeText(v.Unit, 16),
			})
		}
		items = append(items, transport.ExtensionInfoPayload{
			ID:          extsdk.SanitizeText(r.ID, 64),
			Name:        extsdk.SanitizeText(r.Name, 80),
			Version:     extsdk.SanitizeText(r.Version, 32),
			Status:      r.Status,
			IconID:      extsdk.SanitizeText(r.IconID, 64),
			Actions:     r.Actions,
			StateTypes:  r.StateTypes,
			TileActions: tileActions,
			Variables:   vars,
			Error:       extsdk.SanitizeText(r.Error, 200),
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
	for _, me := range m.exts {
		me.generation++
		me.enabled = false
		if me.cancel != nil {
			me.cancel()
		}
	}
	m.mu.Unlock()

	// Canceling m.ctx + per-extension contexts wakes every stopWatch goroutine concurrently
	// to send MsgShutdown and close IPC sockets in parallel without sequential blocking.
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
