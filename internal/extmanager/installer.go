package extmanager

import (
	"archive/tar"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"syscall"

	"aexdeck/internal/extsdk"
)

const (
	maxBundleCompressedBytes   = 25 * 1024 * 1024 // 25 MiB
	maxBundleUncompressedBytes = 64 * 1024 * 1024 // 64 MiB
	maxBundleFiles             = 256
)

var safeInstallIDPattern = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,31}$`)

// InstallResult describes an installed or upgraded user extension bundle.
type InstallResult struct {
	ID              string
	Name            string
	Version         string
	Runtime         string
	Dir             string
	BundleSHA256    string
	ApprovalDigest  string
	Upgraded        bool
	PreviousVersion string
}

// InstallBundleFromFile validates and extracts a .aexext (tar.gz) archive into userDir.
// Installed or upgraded bundles always require explicit user approval (pending_approval).
func InstallBundleFromFile(userDir, bundlePath string, prefs *PrefStore, development bool) (InstallResult, error) {
	return installBundleFromFile(userDir, bundlePath, "", prefs, development)
}

func installBundleFromFile(userDir, bundlePath, expectedID string, prefs *PrefStore, development bool) (InstallResult, error) {
	if strings.TrimSpace(userDir) == "" {
		return InstallResult{}, errors.New("user extensions directory is empty")
	}
	if err := os.MkdirAll(userDir, 0700); err != nil {
		return InstallResult{}, fmt.Errorf("create user extensions dir: %w", err)
	}
	if err := os.Chmod(userDir, 0700); err != nil {
		return InstallResult{}, fmt.Errorf("chmod user extensions dir: %w", err)
	}

	bf, err := os.OpenFile(bundlePath, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: user-supplied local .aexext path opened with O_NOFOLLOW
	if err != nil {
		return InstallResult{}, fmt.Errorf("open bundle: %w", err)
	}
	defer func() { _ = bf.Close() }()

	st, err := bf.Stat()
	if err != nil {
		return InstallResult{}, fmt.Errorf("stat bundle: %w", err)
	}
	if !st.Mode().IsRegular() {
		return InstallResult{}, errors.New("bundle path is not a regular file")
	}
	if st.Size() <= 0 || st.Size() > maxBundleCompressedBytes {
		return InstallResult{}, fmt.Errorf("bundle size %d out of bounds (max %d bytes)", st.Size(), maxBundleCompressedBytes)
	}

	hasher := sha256.New()
	limitedReader := &io.LimitedReader{R: bf, N: maxBundleCompressedBytes + 1}
	tee := io.TeeReader(limitedReader, hasher)

	gzr, err := gzip.NewReader(tee)
	if err != nil {
		return InstallResult{}, fmt.Errorf("invalid gzip bundle: %w", err)
	}
	defer func() { _ = gzr.Close() }()

	stageParent, err := os.MkdirTemp(userDir, ".install-stage-*")
	if err != nil {
		return InstallResult{}, fmt.Errorf("create staging dir: %w", err)
	}
	defer func() { _ = os.RemoveAll(stageParent) }()
	if err := os.Chmod(stageParent, 0700); err != nil {
		return InstallResult{}, err
	}

	extractDir := filepath.Join(stageParent, "raw")
	if err := os.MkdirAll(extractDir, 0755); err != nil {
		return InstallResult{}, err
	}
	if err := os.Chmod(extractDir, 0755); err != nil {
		return InstallResult{}, err
	}

	tr := tar.NewReader(gzr)
	var totalBytes int64
	fileCount := 0
	for {
		hdr, err := tr.Next()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return InstallResult{}, fmt.Errorf("read tar entry: %w", err)
		}
		rel, err := cleanBundleTarPath(hdr.Name)
		if err != nil {
			return InstallResult{}, err
		}
		if rel == "" {
			continue
		}
		dest := filepath.Join(extractDir, rel)

		switch hdr.Typeflag {
		case tar.TypeDir:
			if err := os.MkdirAll(dest, 0755); err != nil {
				return InstallResult{}, fmt.Errorf("mkdir %s: %w", rel, err)
			}
			if err := chmodTreeDirs0755(extractDir, dest); err != nil {
				return InstallResult{}, err
			}
		case tar.TypeReg:
			fileCount++
			if fileCount > maxBundleFiles {
				return InstallResult{}, fmt.Errorf("bundle exceeds max file count (%d)", maxBundleFiles)
			}
			if hdr.Size < 0 || hdr.Size > maxBundleUncompressedBytes-totalBytes {
				return InstallResult{}, errors.New("bundle exceeds max uncompressed size")
			}
			parentDir := filepath.Dir(dest)
			if err := os.MkdirAll(parentDir, 0755); err != nil {
				return InstallResult{}, err
			}
			_ = chmodTreeDirs0755(extractDir, parentDir)

			mode := os.FileMode(0644)
			if hdr.Mode&0o111 != 0 {
				mode = 0755
			}
			out, err := os.OpenFile(dest, os.O_CREATE|os.O_WRONLY|os.O_TRUNC|syscall.O_NOFOLLOW, mode) //nolint:gosec // G304: dest validated inside private staging dir
			if err != nil {
				return InstallResult{}, fmt.Errorf("create %s: %w", rel, err)
			}
			n, copyErr := io.Copy(out, io.LimitReader(tr, maxBundleUncompressedBytes-totalBytes+1))
			closeErr := out.Close()
			if copyErr != nil {
				return InstallResult{}, fmt.Errorf("extract %s: %w", rel, copyErr)
			}
			if closeErr != nil {
				return InstallResult{}, closeErr
			}
			if err := os.Chmod(dest, mode); err != nil {
				return InstallResult{}, err
			}
			totalBytes += n
			if totalBytes > maxBundleUncompressedBytes {
				return InstallResult{}, errors.New("bundle exceeds max uncompressed size")
			}
		case tar.TypeXHeader, tar.TypeXGlobalHeader:
			// Ignore benign PAX metadata headers.
		default:
			return InstallResult{}, fmt.Errorf("bundle contains forbidden non-regular entry %q (type %d)", rel, hdr.Typeflag)
		}
	}
	// Drain any remaining gzip trailer bytes to finish hashing the full file and verify size cap.
	if _, err := io.Copy(io.Discard, tee); err != nil {
		return InstallResult{}, fmt.Errorf("finalize bundle hash: %w", err)
	}
	if limitedReader.N <= 0 {
		return InstallResult{}, fmt.Errorf("bundle size exceeds max %d bytes", maxBundleCompressedBytes)
	}
	bundleSHA := hex.EncodeToString(hasher.Sum(nil))

	// Locate manifest root: either at extractDir/manifest.json or inside a single top-level dir.
	extRoot, err := locateBundleManifestRoot(extractDir)
	if err != nil {
		return InstallResult{}, err
	}

	rawManifest, _, err := readRegularFileStrict(filepath.Join(extRoot, "manifest.json"), extsdk.MaxManifestBytes)
	if err != nil {
		return InstallResult{}, fmt.Errorf("read manifest.json: %w", err)
	}
	// Rename staged directory to match manifest.ID before full scanner validation.
	id, err := peekManifestID(rawManifest)
	if err != nil {
		return InstallResult{}, err
	}
	finalStaged := filepath.Join(stageParent, id)
	if err := os.Rename(extRoot, finalStaged); err != nil {
		return InstallResult{}, fmt.Errorf("stage extension dir: %w", err)
	}
	if err := os.Chmod(finalStaged, 0755); err != nil {
		return InstallResult{}, err
	}

	disc := inspectExtensionDir(finalStaged, SourceUser, development)
	if disc.ValidationErr != "" {
		return InstallResult{}, fmt.Errorf("bundle validation failed: %s", disc.ValidationErr)
	}
	if err := checkCollisions(disc.Manifest, map[string]string{}, map[string]string{}); err != nil {
		return InstallResult{}, fmt.Errorf("bundle validation failed: %w", err)
	}
	if expectedID != "" && disc.Manifest.ID != expectedID {
		return InstallResult{}, fmt.Errorf("bundle manifest id %q does not match expected id %q", disc.Manifest.ID, expectedID)
	}

	targetDir := filepath.Join(userDir, disc.Manifest.ID)
	upgraded := false
	prevVersion := ""
	backupDir := ""
	if info, statErr := os.Lstat(targetDir); statErr == nil {
		if info.Mode()&os.ModeSymlink != 0 || !info.IsDir() {
			return InstallResult{}, fmt.Errorf("existing path %s is not a valid extension directory", targetDir)
		}
		if prevDisc := inspectExtensionDir(targetDir, SourceUser, development); prevDisc.Manifest.Version != "" {
			prevVersion = prevDisc.Manifest.Version
		}
		upgraded = true
		backupDir = filepath.Join(stageParent, ".prev-"+disc.Manifest.ID)
		if err := os.Rename(targetDir, backupDir); err != nil {
			return InstallResult{}, fmt.Errorf("backup existing extension: %w", err)
		}
	}

	if err := os.Rename(finalStaged, targetDir); err != nil {
		if backupDir != "" {
			_ = os.Rename(backupDir, targetDir)
		}
		return InstallResult{}, fmt.Errorf("install extension into %s: %w", targetDir, err)
	}

	// Always reset approval on install/upgrade so the user explicitly reviews version, digest, and capabilities.
	if prefs != nil {
		if err := prefs.ResetApproval(disc.Manifest.ID); err != nil {
			_ = os.RemoveAll(targetDir)
			if backupDir != "" {
				_ = os.Rename(backupDir, targetDir)
			}
			return InstallResult{}, fmt.Errorf("reset approval state: %w", err)
		}
	}

	return InstallResult{
		ID:              disc.Manifest.ID,
		Name:            disc.Manifest.Name,
		Version:         disc.Manifest.Version,
		Runtime:         disc.Manifest.EffectiveRuntime(),
		Dir:             targetDir,
		BundleSHA256:    bundleSHA,
		ApprovalDigest:  disc.ApprovalDigest,
		Upgraded:        upgraded,
		PreviousVersion: prevVersion,
	}, nil
}

// UninstallUserExtension removes a user-installed extension directory and clears its stored prefs.
func UninstallUserExtension(userDir, id string, prefs *PrefStore) error {
	id = strings.TrimSpace(id)
	if !safeInstallIDPattern.MatchString(id) {
		return fmt.Errorf("invalid extension id %q", extsdk.SanitizeText(id, 32))
	}
	if strings.TrimSpace(userDir) == "" {
		return errors.New("user extensions directory is empty")
	}
	targetDir := filepath.Join(userDir, id)
	info, err := os.Lstat(targetDir)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return fmt.Errorf("user extension %q is not installed", id)
		}
		return err
	}
	if info.Mode()&os.ModeSymlink != 0 || !info.IsDir() {
		return fmt.Errorf("refusing to remove non-directory path for %q", id)
	}
	if err := os.RemoveAll(targetDir); err != nil {
		return fmt.Errorf("remove extension dir: %w", err)
	}
	if prefs != nil {
		_ = prefs.ResetApproval(id)
	}
	return nil
}

// InstallBundle installs a local .aexext bundle into this Manager's userDir and rescans immediately.
func (m *Manager) InstallBundle(bundlePath string) (InstallResult, error) {
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()

	res, err := InstallBundleFromFile(m.cfg.UserDir, bundlePath, m.prefs, m.cfg.Development)
	if err != nil {
		return InstallResult{}, err
	}
	m.rescanLocked()
	return res, nil
}

// UninstallUser removes a user-dir extension, stops its process if running, and rescans.
func (m *Manager) UninstallUser(id string) error {
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()

	cleanID := strings.TrimSpace(id)
	if !safeInstallIDPattern.MatchString(cleanID) {
		return fmt.Errorf("invalid extension id %q", extsdk.SanitizeText(cleanID, 32))
	}
	// Stop any running process owned by this user extension before deleting its directory.
	m.stopUserExtensionLocked(cleanID)

	if err := UninstallUserExtension(m.cfg.UserDir, cleanID, m.prefs); err != nil {
		m.rescanLocked()
		return err
	}
	m.rescanLocked()
	return nil
}

func cleanBundleTarPath(raw string) (string, error) {
	if raw == "" {
		return "", nil
	}
	if strings.ContainsAny(raw, "\x00\\") {
		return "", fmt.Errorf("bundle entry %q contains forbidden characters", extsdk.SanitizeText(raw, 64))
	}
	if strings.HasPrefix(raw, "/") {
		return "", fmt.Errorf("bundle entry %q must not be absolute", extsdk.SanitizeText(raw, 64))
	}
	cleaned := filepath.Clean(raw)
	if cleaned == "." {
		return "", nil
	}
	if cleaned == ".." || strings.HasPrefix(cleaned, ".."+string(filepath.Separator)) {
		return "", fmt.Errorf("bundle entry %q escapes archive root", extsdk.SanitizeText(raw, 64))
	}
	for _, seg := range strings.Split(cleaned, string(filepath.Separator)) {
		if seg == "" || seg == "." || seg == ".." || strings.HasPrefix(seg, "-") {
			return "", fmt.Errorf("bundle entry %q has unsafe path segment", extsdk.SanitizeText(raw, 64))
		}
	}
	return cleaned, nil
}

func locateBundleManifestRoot(extractDir string) (string, error) {
	if _, err := os.Lstat(filepath.Join(extractDir, "manifest.json")); err == nil {
		return extractDir, nil
	}
	entries, err := os.ReadDir(extractDir)
	if err != nil {
		return "", err
	}
	if len(entries) == 1 && entries[0].IsDir() {
		sub := filepath.Join(extractDir, entries[0].Name())
		if _, err := os.Lstat(filepath.Join(sub, "manifest.json")); err == nil {
			return sub, nil
		}
	}
	return "", errors.New("bundle is missing manifest.json at archive root")
}

func peekManifestID(raw []byte) (string, error) {
	var parsed struct {
		ID string `json:"id"`
	}
	if err := jsonUnmarshalStrict(raw, &parsed); err != nil {
		return "", fmt.Errorf("parse manifest.json: %w", err)
	}
	if !safeInstallIDPattern.MatchString(parsed.ID) {
		return "", fmt.Errorf("invalid manifest id %q", extsdk.SanitizeText(parsed.ID, 32))
	}
	return parsed.ID, nil
}

func chmodTreeDirs0755(root, leaf string) error {
	cur := leaf
	for {
		if err := os.Chmod(cur, 0755); err != nil {
			return err
		}
		if cur == root {
			return nil
		}
		next := filepath.Dir(cur)
		if next == cur {
			return nil
		}
		cur = next
	}
}
