package extmanager

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"syscall"

	"aexdeck/internal/extsdk"
)

const (
	SourceSystem = "system"
	SourceUser   = "user"

	maxBinaryHashBytes = 128 * 1024 * 1024 // 128 MiB
)

// DefaultSystemDir returns the default system extensions directory for prod or dev mode.
func DefaultSystemDir(development bool) string {
	if development {
		if envDir := strings.TrimSpace(os.Getenv("AEXDECK_EXT_DIR")); envDir != "" && filepath.IsAbs(envDir) {
			return envDir
		}
		if exe, err := os.Executable(); err == nil {
			exeDir := filepath.Dir(exe)
			cand := filepath.Join(exeDir, "extensions")
			if info, statErr := os.Stat(cand); statErr == nil && info.IsDir() {
				return cand
			}
		}
		if cwd, err := os.Getwd(); err == nil {
			return filepath.Join(cwd, "build", "extensions")
		}
		return filepath.Join("build", "extensions")
	}
	return "/usr/lib/aexdeck/extensions"
}

// DefaultUserDir returns the per-user extensions directory inside DataDir.
func DefaultUserDir(dataDir string) string {
	return filepath.Join(dataDir, "extensions")
}

// IsCoreReservedAction reports whether action is owned by AEXDeck Core and may not be shadowed.
func IsCoreReservedAction(action string) bool {
	if action == "lock_screen" {
		return true
	}
	for _, prefix := range []string{"volume_", "audio_", "media_", "apps_", "app_"} {
		if strings.HasPrefix(action, prefix) {
			return true
		}
	}
	return false
}

// IsCoreReservedStateType reports whether stateType is owned by AEXDeck Core.
func IsCoreReservedStateType(stateType string) bool {
	switch stateType {
	case "volume_state", "audio_state", "media_state", "extensions_state",
		"handshake_req", "handshake_resp", "challenge_req", "challenge_resp",
		"ping", "pong", "macro_cmd", "macro_resp", "disconnect":
		return true
	default:
		return false
	}
}

// DiscoveredExtension represents one validated (or failed-validation) extension directory on disk.
type DiscoveredExtension struct {
	Manifest      extsdk.Manifest
	Source        string
	Dir           string
	BinaryPath    string
	BinarySHA256  string
	ValidationErr string
}

// ScanDirs discovers and validates extensions in systemDir (takes precedence) then userDir.
func ScanDirs(systemDir, userDir string, development bool) []DiscoveredExtension {
	var results []DiscoveredExtension
	seenIDs := make(map[string]bool)
	usedActions := make(map[string]string)
	usedStates := make(map[string]string)

	scanOneRoot := func(root, source string) {
		if strings.TrimSpace(root) == "" {
			return
		}
		entries, err := os.ReadDir(root)
		if err != nil {
			return
		}
		sort.Slice(entries, func(i, j int) bool { return entries[i].Name() < entries[j].Name() })
		for _, ent := range entries {
			extDir := filepath.Join(root, ent.Name())
			info, err := os.Lstat(extDir)
			if err != nil || !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
				continue
			}
			disc := inspectExtensionDir(extDir, source, development)
			if disc.Manifest.ID == "" {
				continue
			}
			if seenIDs[disc.Manifest.ID] {
				continue
			}
			seenIDs[disc.Manifest.ID] = true

			if disc.ValidationErr == "" {
				if err := checkCollisions(disc.Manifest, usedActions, usedStates); err != nil {
					disc.ValidationErr = err.Error()
				} else {
					for _, a := range disc.Manifest.Actions {
						usedActions[a] = disc.Manifest.ID
					}
					for _, st := range disc.Manifest.StateTypes {
						usedStates[st] = disc.Manifest.ID
					}
				}
			}
			results = append(results, disc)
		}
	}

	scanOneRoot(systemDir, SourceSystem)
	scanOneRoot(userDir, SourceUser)
	sort.Slice(results, func(i, j int) bool { return results[i].Manifest.ID < results[j].Manifest.ID })
	return results
}

func checkCollisions(m extsdk.Manifest, usedActions, usedStates map[string]string) error {
	for _, a := range m.Actions {
		if IsCoreReservedAction(a) {
			return fmt.Errorf("action %q is reserved by core", a)
		}
		if owner, exists := usedActions[a]; exists {
			return fmt.Errorf("action %q collides with extension %q", a, owner)
		}
	}
	for _, st := range m.StateTypes {
		if IsCoreReservedStateType(st) {
			return fmt.Errorf("state_type %q is reserved by core", st)
		}
		if owner, exists := usedStates[st]; exists {
			return fmt.Errorf("state_type %q collides with extension %q", st, owner)
		}
	}
	return nil
}

func inspectExtensionDir(extDir, source string, development bool) DiscoveredExtension {
	disc := DiscoveredExtension{
		Source: source,
		Dir:    extDir,
	}

	manifestPath := filepath.Join(extDir, "manifest.json")
	rawManifest, manifestInfo, err := readRegularFileStrict(manifestPath, extsdk.MaxManifestBytes)
	if err != nil {
		return disc
	}
	var m extsdk.Manifest
	if err := json.Unmarshal(rawManifest, &m); err != nil {
		disc.Manifest.ID = filepath.Base(extDir)
		disc.Manifest.Name = disc.Manifest.ID
		disc.ValidationErr = fmt.Sprintf("invalid manifest.json: %v", err)
		return disc
	}
	disc.Manifest = m
	if err := m.Validate(); err != nil {
		if disc.Manifest.ID == "" {
			disc.Manifest.ID = filepath.Base(extDir)
		}
		if disc.Manifest.Name == "" {
			disc.Manifest.Name = disc.Manifest.ID
		}
		disc.ValidationErr = err.Error()
		return disc
	}
	if m.ID != filepath.Base(extDir) {
		disc.ValidationErr = fmt.Sprintf("manifest id %q must match directory name %q", m.ID, filepath.Base(extDir))
		return disc
	}

	dirInfo, err := os.Lstat(extDir)
	if err != nil {
		disc.ValidationErr = fmt.Sprintf("stat extension dir: %v", err)
		return disc
	}
	if err := validateOwnershipAndMode(dirInfo, source, development, "extension directory"); err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}
	if err := validateOwnershipAndMode(manifestInfo, source, development, "manifest.json"); err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}

	resolvedDir, err := filepath.EvalSymlinks(extDir)
	if err != nil {
		disc.ValidationErr = fmt.Sprintf("resolve extension dir: %v", err)
		return disc
	}
	candidateBin := filepath.Join(resolvedDir, m.Entrypoint)
	resolvedBin, err := filepath.EvalSymlinks(candidateBin)
	if err != nil {
		disc.ValidationErr = fmt.Sprintf("resolve entrypoint %q: %v", m.Entrypoint, err)
		return disc
	}
	rel, err := filepath.Rel(resolvedDir, resolvedBin)
	if err != nil || rel == ".." || strings.HasPrefix(rel, ".."+string(filepath.Separator)) || filepath.IsAbs(rel) {
		disc.ValidationErr = fmt.Sprintf("entrypoint %q escapes extension directory", m.Entrypoint)
		return disc
	}

	binInfo, binHash, err := statAndHashExecutable(resolvedBin)
	if err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}
	if err := validateOwnershipAndMode(binInfo, source, development, "extension binary"); err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}
	if binInfo.Mode().Perm()&0o111 == 0 {
		disc.ValidationErr = "extension binary is not executable"
		return disc
	}

	disc.BinaryPath = resolvedBin
	disc.BinarySHA256 = binHash
	return disc
}

func validateOwnershipAndMode(info os.FileInfo, source string, development bool, label string) error {
	if info.Mode()&os.ModeSymlink != 0 {
		return fmt.Errorf("%s must not be a symlink", label)
	}
	if info.Mode().Perm()&0o022 != 0 {
		return fmt.Errorf("%s has unsafe writable permissions %04o", label, info.Mode().Perm())
	}
	st, ok := info.Sys().(*syscall.Stat_t)
	if !ok {
		return fmt.Errorf("unable to verify ownership of %s", label)
	}
	uid := int(st.Uid)
	myUID := os.Getuid()
	switch source {
	case SourceSystem:
		if development {
			if uid != 0 && uid != myUID {
				return fmt.Errorf("%s must be owned by root or current user", label)
			}
		} else {
			if uid != 0 {
				return fmt.Errorf("system %s must be owned by root", label)
			}
		}
	case SourceUser:
		if uid != myUID {
			return fmt.Errorf("user %s must be owned by current user", label)
		}
	default:
		return fmt.Errorf("unknown extension source %q", source)
	}
	return nil
}

func readRegularFileStrict(path string, maxBytes int64) ([]byte, os.FileInfo, error) {
	f, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: path is under scanned extensions directory
	if err != nil {
		return nil, nil, err
	}
	defer func() { _ = f.Close() }()

	info, err := f.Stat()
	if err != nil {
		return nil, nil, err
	}
	if !info.Mode().IsRegular() {
		return nil, nil, fmt.Errorf("%s is not a regular file", path)
	}
	if info.Size() > maxBytes {
		return nil, nil, fmt.Errorf("%s exceeds max size (%d bytes)", path, maxBytes)
	}
	data, err := io.ReadAll(io.LimitReader(f, maxBytes+1))
	if err != nil {
		return nil, nil, err
	}
	if int64(len(data)) > maxBytes {
		return nil, nil, fmt.Errorf("%s exceeds max size", path)
	}
	return data, info, nil
}

func statAndHashExecutable(path string) (os.FileInfo, string, error) {
	f, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: path is verified inside extension dir
	if err != nil {
		return nil, "", fmt.Errorf("open entrypoint: %w", err)
	}
	defer func() { _ = f.Close() }()

	info, err := f.Stat()
	if err != nil {
		return nil, "", fmt.Errorf("stat entrypoint: %w", err)
	}
	if !info.Mode().IsRegular() {
		return nil, "", fmt.Errorf("entrypoint is not a regular file")
	}
	if info.Size() > maxBinaryHashBytes {
		return nil, "", fmt.Errorf("entrypoint exceeds max size")
	}
	h := sha256.New()
	n, err := io.Copy(h, io.LimitReader(f, maxBinaryHashBytes+1))
	if err != nil {
		return nil, "", fmt.Errorf("hash entrypoint: %w", err)
	}
	if n > maxBinaryHashBytes {
		return nil, "", fmt.Errorf("entrypoint exceeds max size")
	}
	return info, hex.EncodeToString(h.Sum(nil)), nil
}
