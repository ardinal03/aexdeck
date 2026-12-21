package extmanager

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sync"
	"syscall"
	"time"
)

const (
	prefsFileName     = "extensions.json"
	maxPrefsFileBytes = 256 * 1024
)

// ExtensionPref stores persisted per-extension enablement and user-dir binary approval hash.
type ExtensionPref struct {
	Enabled        *bool  `json:"enabled,omitempty"`
	ApprovedSHA256 string `json:"approved_sha256,omitempty"`
	ApprovedAt     int64  `json:"approved_at,omitempty"`
}

type prefsFile struct {
	Version    int                      `json:"version"`
	Extensions map[string]ExtensionPref `json:"extensions"`
}

// PrefStore persists extension enable/disable and user-extension approval hashes atomically (0600).
type PrefStore struct {
	mu   sync.RWMutex
	path string
	data prefsFile
}

func NewPrefStore(configDir string) (*PrefStore, error) {
	if err := os.MkdirAll(configDir, 0700); err != nil {
		return nil, fmt.Errorf("create config dir: %w", err)
	}
	_ = os.Chmod(configDir, 0700)

	s := &PrefStore{
		path: filepath.Join(configDir, prefsFileName),
		data: prefsFile{
			Version:    1,
			Extensions: make(map[string]ExtensionPref),
		},
	}
	if err := s.load(); err != nil {
		return nil, err
	}
	return s, nil
}

func (s *PrefStore) load() error {
	f, err := os.OpenFile(s.path, os.O_RDONLY|syscall.O_NOFOLLOW, 0)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			s.data = prefsFile{Version: 1, Extensions: make(map[string]ExtensionPref)}
			return nil
		}
		return fmt.Errorf("open %s: %w", s.path, err)
	}
	defer func() { _ = f.Close() }()

	info, err := f.Stat()
	if err != nil {
		return fmt.Errorf("stat %s: %w", s.path, err)
	}
	if !info.Mode().IsRegular() {
		return fmt.Errorf("extensions config %s is not a regular file", s.path)
	}
	if info.Mode().Perm()&0o077 != 0 {
		return fmt.Errorf("extensions config %s has overly permissive mode %04o", s.path, info.Mode().Perm())
	}
	if info.Size() > maxPrefsFileBytes {
		return fmt.Errorf("extensions config %s exceeds max size", s.path)
	}
	raw, err := io.ReadAll(io.LimitReader(f, maxPrefsFileBytes+1))
	if err != nil {
		return fmt.Errorf("read %s: %w", s.path, err)
	}
	if len(raw) > maxPrefsFileBytes {
		return fmt.Errorf("extensions config %s exceeds max size", s.path)
	}
	if len(raw) == 0 {
		s.data = prefsFile{Version: 1, Extensions: make(map[string]ExtensionPref)}
		return nil
	}
	var parsed prefsFile
	if err := json.Unmarshal(raw, &parsed); err != nil {
		return fmt.Errorf("parse %s: %w", s.path, err)
	}
	if parsed.Extensions == nil {
		parsed.Extensions = make(map[string]ExtensionPref)
	}
	if parsed.Version == 0 {
		parsed.Version = 1
	}
	s.data = parsed
	return nil
}

func (s *PrefStore) Reload() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	// Fail closed: keep existing in-memory preferences if reading/parsing fails.
	return s.load()
}

func (s *PrefStore) Get(id string) (ExtensionPref, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	p, ok := s.data.Extensions[id]
	return p, ok
}

func (s *PrefStore) lockFilePath() string {
	return s.path + ".lock"
}

func (s *PrefStore) acquireFileLock() (func(), error) {
	lf, err := os.OpenFile(s.lockFilePath(), os.O_CREATE|os.O_RDWR|syscall.O_NOFOLLOW, 0600)
	if err != nil {
		return nil, fmt.Errorf("open extensions lock file: %w", err)
	}
	info, err := lf.Stat()
	if err != nil || !info.Mode().IsRegular() {
		_ = lf.Close()
		return nil, errors.New("extensions lock path is not a regular file")
	}
	_ = lf.Chmod(0600)
	if err := syscall.Flock(int(lf.Fd()), syscall.LOCK_EX); err != nil {
		_ = lf.Close()
		return nil, fmt.Errorf("lock extensions config: %w", err)
	}
	return func() {
		_ = syscall.Flock(int(lf.Fd()), syscall.LOCK_UN)
		_ = lf.Close()
	}, nil
}

func (s *PrefStore) Set(id string, enabled bool, approvedSHA256 string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	unlock, err := s.acquireFileLock()
	if err != nil {
		return err
	}
	defer unlock()

	// Reload under cross-process flock so concurrent CLI and daemon updates merge cleanly.
	if err := s.load(); err != nil {
		return err
	}

	prev, hadPrev := s.data.Extensions[id]
	en := enabled
	next := ExtensionPref{
		Enabled:        &en,
		ApprovedSHA256: prev.ApprovedSHA256,
		ApprovedAt:     prev.ApprovedAt,
	}
	if approvedSHA256 != "" {
		next.ApprovedSHA256 = approvedSHA256
		next.ApprovedAt = time.Now().Unix()
	}
	s.data.Extensions[id] = next

	if err := s.saveLocked(); err != nil {
		if hadPrev {
			s.data.Extensions[id] = prev
		} else {
			delete(s.data.Extensions, id)
		}
		return err
	}
	return nil
}

// ResetApproval clears any persisted user approval/enablement for id so an upgraded or
// reinstalled user extension always re-enters pending_approval until explicitly approved.
func (s *PrefStore) ResetApproval(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	unlock, err := s.acquireFileLock()
	if err != nil {
		return err
	}
	defer unlock()

	if err := s.load(); err != nil {
		return err
	}
	prev, hadPrev := s.data.Extensions[id]
	if !hadPrev {
		return nil
	}
	delete(s.data.Extensions, id)
	if err := s.saveLocked(); err != nil {
		s.data.Extensions[id] = prev
		return err
	}
	return nil
}

func (s *PrefStore) saveLocked() error {
	payload, err := json.MarshalIndent(s.data, "", "  ")
	if err != nil {
		return err
	}
	payload = append(payload, '\n')
	return writeFileAtomic0600(s.path, payload)
}

func writeFileAtomic0600(path string, data []byte) error {
	dir := filepath.Dir(path)
	f, err := os.CreateTemp(dir, ".aexdeck-ext-tmp-*")
	if err != nil {
		return err
	}
	tmpPath := f.Name()
	cleanup := func() {
		_ = os.Remove(tmpPath)
	}
	if err := f.Chmod(0600); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if err := f.Close(); err != nil {
		cleanup()
		return err
	}
	if err := os.Rename(tmpPath, path); err != nil {
		cleanup()
		return err
	}
	if dirFile, err := os.Open(dir); err == nil { //nolint:gosec // G304: dir is validated config directory
		_ = dirFile.Sync()
		_ = dirFile.Close()
	}
	return nil
}
