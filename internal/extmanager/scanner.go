package extmanager

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log"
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

	maxBinaryHashBytes  = 128 * 1024 * 1024 // 128 MiB
	maxExtIconBytes     = 256 * 1024        // 256 KiB
	maxExtTreeFiles     = 256
	maxExtTreeTotalSize = 160 * 1024 * 1024 // 160 MiB (accommodates Go/CGO binaries + assets)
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
	for _, prefix := range []string{"volume_", "audio_", "media_", "apps_", "app_", "ext_"} {
		if strings.HasPrefix(action, prefix) {
			return true
		}
	}
	return false
}

// IsCoreReservedStateType reports whether stateType is owned by AEXDeck Core.
func IsCoreReservedStateType(stateType string) bool {
	switch stateType {
	case "volume_state", "audio_state", "media_state", "extensions_state", "extension_vars_state",
		"handshake_req", "handshake_resp", "challenge_req", "challenge_resp",
		"ping", "pong", "macro_cmd", "macro_resp", "disconnect":
		return true
	default:
		return false
	}
}

// DiscoveredExtension represents one validated (or failed-validation) extension directory on disk.
type DiscoveredExtension struct {
	Manifest       extsdk.Manifest
	Source         string
	Dir            string
	BinaryPath     string
	BinarySHA256   string
	ManifestSHA256 string
	DirSHA256      string
	ApprovalDigest string
	IconPath       string
	IconID         string
	ValidationErr  string
}

// ComputeApprovalDigest binds both the entrypoint digest and full directory tree digest so modifying
// manifest.json, helper scripts/modules, custom icons, or the binary always requires re-approval.
func ComputeApprovalDigest(binarySHA256, dirOrManifestSHA256 string) string {
	if binarySHA256 == "" || dirOrManifestSHA256 == "" {
		return ""
	}
	sum := sha256.Sum256([]byte("v2:" + binarySHA256 + ":" + dirOrManifestSHA256))
	return hex.EncodeToString(sum[:])
}

// ScanDirs discovers and validates extensions in systemDir (takes precedence) then userDir.
func ScanDirs(systemDir, userDir string, development bool) []DiscoveredExtension {
	results, _ := ScanDirsWithWarnings(systemDir, userDir, development)
	return results
}

// ScanDirsWithWarnings discovers extensions and also returns human-readable warnings for skipped roots.
func ScanDirsWithWarnings(systemDir, userDir string, development bool) ([]DiscoveredExtension, []string) {
	var results []DiscoveredExtension
	var warnings []string
	seenIDs := make(map[string]bool)
	usedActions := make(map[string]string)
	usedStates := make(map[string]string)

	scanOneRoot := func(root, source string) {
		if strings.TrimSpace(root) == "" {
			return
		}
		rootInfo, err := os.Lstat(root)
		if err != nil {
			return
		}
		if !rootInfo.IsDir() {
			msg := fmt.Sprintf("skipped extensions root %s: not a directory", root)
			log.Printf("Warning: %s", msg)
			warnings = append(warnings, msg)
			return
		}
		if err := validateOwnershipAndMode(rootInfo, source, development, "extensions root directory"); err != nil {
			hint := ""
			if rootInfo.Mode().Perm()&0o022 != 0 {
				if source == SourceUser {
					hint = fmt.Sprintf(" (fix: chmod 0700 %s)", root)
				} else {
					hint = fmt.Sprintf(" (fix: chmod 0755 %s)", root)
				}
			}
			msg := fmt.Sprintf("skipped extensions root %s: %v%s", root, err, hint)
			log.Printf("Warning: %s", msg)
			warnings = append(warnings, msg)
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
	return results, warnings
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
	fallbackID := extsdk.SanitizeText(filepath.Base(extDir), 32)
	if err := json.Unmarshal(rawManifest, &m); err != nil {
		disc.Manifest.ID = fallbackID
		disc.Manifest.Name = fallbackID
		disc.ValidationErr = extsdk.SanitizeText(fmt.Sprintf("invalid manifest.json: %v", err), 200)
		return disc
	}
	var rawObj map[string]json.RawMessage
	if err := json.Unmarshal(rawManifest, &rawObj); err == nil {
		if _, forbidden := rawObj["runtime_args"]; forbidden {
			disc.Manifest.ID = fallbackID
			disc.Manifest.Name = fallbackID
			disc.ValidationErr = "manifest.json must not declare custom runtime_args"
			return disc
		}
	}
	if err := m.Validate(); err != nil {
		disc.Manifest = extsdk.Manifest{
			ID:      fallbackID,
			Name:    extsdk.SanitizeText(m.Name, 80),
			Version: extsdk.SanitizeText(m.Version, 32),
		}
		if disc.Manifest.Name == "" {
			disc.Manifest.Name = fallbackID
		}
		disc.ValidationErr = extsdk.SanitizeText(err.Error(), 200)
		return disc
	}
	disc.Manifest = m
	if m.ID != filepath.Base(extDir) {
		disc.Manifest.ID = fallbackID
		disc.ValidationErr = extsdk.SanitizeText(fmt.Sprintf("manifest id %q must match directory name %q", m.ID, fallbackID), 200)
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

	binPath, err := validateEntrypointPath(extDir, m.Entrypoint, source, development)
	if err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}

	binInfo, binHash, err := statAndHashExecutable(binPath)
	if err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}
	if err := validateOwnershipAndMode(binInfo, source, development, "extension entrypoint"); err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}
	if m.EffectiveRuntime() == extsdk.RuntimeBinary && binInfo.Mode().Perm()&0o111 == 0 {
		disc.ValidationErr = "extension binary is not executable"
		return disc
	}

	if m.Icon != "" {
		iconPath, err := validateRelativeAssetOnDisk(extDir, m.Icon, source, development, "extension icon")
		if err != nil {
			disc.ValidationErr = err.Error()
			return disc
		}
		iconData, _, err := readRegularFileStrict(iconPath, maxExtIconBytes)
		if err != nil {
			disc.ValidationErr = fmt.Sprintf("invalid extension icon: %v", err)
			return disc
		}
		iconSum := sha256.Sum256(append([]byte(m.ID+":"), iconData...))
		disc.IconPath = iconPath
		disc.IconID = "ext-" + hex.EncodeToString(iconSum[:8])
	}

	dirHash, err := ComputeDirectoryDigest(extDir, source, development)
	if err != nil {
		disc.ValidationErr = err.Error()
		return disc
	}

	manifestSum := sha256.Sum256(rawManifest)
	disc.ManifestSHA256 = hex.EncodeToString(manifestSum[:])
	disc.BinaryPath = binPath
	disc.BinarySHA256 = binHash
	disc.DirSHA256 = dirHash
	disc.ApprovalDigest = ComputeApprovalDigest(binHash, dirHash)
	return disc
}

func validateEntrypointPath(extDir, entrypoint, source string, development bool) (string, error) {
	return validateRelativeAssetOnDisk(extDir, entrypoint, source, development, "extension entrypoint")
}

func validateRelativeAssetOnDisk(extDir, relPath, source string, development bool, label string) (string, error) {
	cleaned := filepath.Clean(relPath)
	if cleaned == "." || cleaned == ".." || filepath.IsAbs(cleaned) || strings.HasPrefix(cleaned, ".."+string(filepath.Separator)) {
		return "", fmt.Errorf("%s %q escapes extension directory", label, relPath)
	}
	parts := strings.Split(cleaned, string(filepath.Separator))
	cur := extDir
	for i, part := range parts {
		if part == "" || part == "." || part == ".." {
			return "", fmt.Errorf("invalid %s path segment %q", label, part)
		}
		cur = filepath.Join(cur, part)
		info, err := os.Lstat(cur)
		if err != nil {
			return "", fmt.Errorf("stat %s path %q: %w", label, part, err)
		}
		if info.Mode()&os.ModeSymlink != 0 {
			return "", fmt.Errorf("%s path %q must not be a symlink", label, part)
		}
		isFinal := i == len(parts)-1
		if !isFinal {
			if !info.IsDir() {
				return "", fmt.Errorf("%s parent %q is not a directory", label, part)
			}
			if err := validateOwnershipAndMode(info, source, development, label+" directory"); err != nil {
				return "", err
			}
		} else {
			if !info.Mode().IsRegular() {
				return "", fmt.Errorf("%s is not a regular file", label)
			}
			if err := validateOwnershipAndMode(info, source, development, label); err != nil {
				return "", err
			}
		}
	}
	return cur, nil
}

// ComputeDirectoryDigest hashes every regular file inside extDir in canonical sorted path order,
// rejecting symlinks, special files, unsafe ownership/modes, and excessive file counts/sizes.
func ComputeDirectoryDigest(extDir, source string, development bool) (string, error) {
	type fileEntry struct {
		rel  string
		full string
	}
	var files []fileEntry
	var walk func(curDir, relPrefix string) error
	walk = func(curDir, relPrefix string) error {
		entries, err := os.ReadDir(curDir)
		if err != nil {
			return fmt.Errorf("read extension dir: %w", err)
		}
		sort.Slice(entries, func(i, j int) bool { return entries[i].Name() < entries[j].Name() })
		for _, ent := range entries {
			name := ent.Name()
			if name == "__pycache__" {
				continue
			}
			full := filepath.Join(curDir, name)
			rel := name
			if relPrefix != "" {
				rel = relPrefix + "/" + name
			}
			info, err := os.Lstat(full)
			if err != nil {
				return fmt.Errorf("stat %s: %w", rel, err)
			}
			if info.Mode()&os.ModeSymlink != 0 {
				return fmt.Errorf("extension file %q must not be a symlink", rel)
			}
			if info.IsDir() {
				if err := validateOwnershipAndMode(info, source, development, "extension subdirectory "+rel); err != nil {
					return err
				}
				if err := walk(full, rel); err != nil {
					return err
				}
				continue
			}
			if !info.Mode().IsRegular() {
				return fmt.Errorf("extension file %q is not a regular file", rel)
			}
			if err := validateOwnershipAndMode(info, source, development, "extension file "+rel); err != nil {
				return err
			}
			if len(files) >= maxExtTreeFiles {
				return fmt.Errorf("extension directory exceeds max file count (%d)", maxExtTreeFiles)
			}
			files = append(files, fileEntry{rel: rel, full: full})
		}
		return nil
	}
	if err := walk(extDir, ""); err != nil {
		return "", err
	}
	sort.Slice(files, func(i, j int) bool { return files[i].rel < files[j].rel })

	treeHash := sha256.New()
	var totalBytes int64
	for _, fe := range files {
		f, err := os.OpenFile(fe.full, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: verified regular file inside extension dir
		if err != nil {
			return "", fmt.Errorf("open %s: %w", fe.rel, err)
		}
		info, err := f.Stat()
		if err != nil {
			_ = f.Close()
			return "", fmt.Errorf("stat %s: %w", fe.rel, err)
		}
		if !info.Mode().IsRegular() {
			_ = f.Close()
			return "", fmt.Errorf("extension file %q is not a regular file", fe.rel)
		}
		if err := validateOwnershipAndMode(info, source, development, "extension file "+fe.rel); err != nil {
			_ = f.Close()
			return "", err
		}
		rem := maxExtTreeTotalSize - totalBytes
		if info.Size() > rem {
			_ = f.Close()
			return "", fmt.Errorf("extension directory exceeds max total size")
		}
		fh := sha256.New()
		n, err := io.Copy(fh, io.LimitReader(f, rem+1))
		_ = f.Close()
		if err != nil {
			return "", fmt.Errorf("hash %s: %w", fe.rel, err)
		}
		totalBytes += n
		if totalBytes > maxExtTreeTotalSize {
			return "", fmt.Errorf("extension directory exceeds max total size")
		}
		fmt.Fprintf(treeHash, "%s\x00%d\x00%s\n", fe.rel, n, hex.EncodeToString(fh.Sum(nil)))
	}
	return hex.EncodeToString(treeHash.Sum(nil)), nil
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
