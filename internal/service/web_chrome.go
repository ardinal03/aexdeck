package service

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"syscall"
	"time"

	"aexdeck/internal/transport"
)

const (
	webLaunchWaitTimeout     = 800 * time.Millisecond
	chromeLocalStateMaxBytes = 10 << 20 // 10 MiB cap for Chrome Local State
)

// ChromeWebBackend discovers Google Chrome profiles from Local State and
// launches URLs via google-chrome or xdg-open/gio open without invoking a shell.
type ChromeWebBackend struct {
	homeDir        string
	localStatePath string
	lookPathFn     func(string) (string, error)
	readFileFn     func(string) ([]byte, error)
	launchCmdFn    func(binary string, args ...string) error
}

func NewChromeWebBackend() *ChromeWebBackend {
	home, _ := os.UserHomeDir()
	return &ChromeWebBackend{
		homeDir:    home,
		lookPathFn: exec.LookPath,
		readFileFn: readChromeLocalStateBounded,
		launchCmdFn: func(binary string, args ...string) error {
			return startDetachedCommandWithWait(binary, webLaunchWaitTimeout, args...)
		},
	}
}

func readChromeLocalStateBounded(path string) ([]byte, error) {
	f, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0) //nolint:gosec // G304: local Chrome Local State path
	if err != nil {
		return nil, err
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return nil, err
	}
	if !st.Mode().IsRegular() {
		return nil, fmt.Errorf("chrome local state is not a regular file")
	}
	if st.Size() > chromeLocalStateMaxBytes {
		return nil, fmt.Errorf("chrome local state exceeds size cap (%d bytes)", st.Size())
	}
	raw, err := io.ReadAll(io.LimitReader(f, chromeLocalStateMaxBytes+1))
	if err != nil {
		return nil, err
	}
	if len(raw) > chromeLocalStateMaxBytes {
		return nil, fmt.Errorf("chrome local state exceeds size cap")
	}
	return raw, nil
}

func (b *ChromeWebBackend) effectiveLocalStatePath() string {
	if strings.TrimSpace(b.localStatePath) != "" {
		return b.localStatePath
	}
	if strings.TrimSpace(b.homeDir) == "" {
		return ""
	}
	return filepath.Join(b.homeDir, ".config", "google-chrome", "Local State")
}

func (b *ChromeWebBackend) findChromeBinary() string {
	for _, candidate := range []string{"google-chrome", "google-chrome-stable"} {
		if path, err := b.lookPathFn(candidate); err == nil && strings.TrimSpace(path) != "" {
			return path
		}
	}
	return ""
}

func (b *ChromeWebBackend) hasDefaultBrowserOpener() bool {
	for _, candidate := range []string{"xdg-open", "gio"} {
		if path, err := b.lookPathFn(candidate); err == nil && strings.TrimSpace(path) != "" {
			return true
		}
	}
	return false
}

type chromeLocalStateDoc struct {
	Profile struct {
		LastUsed  string `json:"last_used"`
		InfoCache map[string]struct {
			Name     string `json:"name"`
			GaiaName string `json:"gaia_name"`
			UserName string `json:"user_name"`
		} `json:"info_cache"`
	} `json:"profile"`
}

func (b *ChromeWebBackend) DiscoverProfiles(_ context.Context) (transport.WebProfilesPayload, error) {
	chromeBin := b.findChromeBinary()
	payload := transport.WebProfilesPayload{
		ChromeAvailable:        chromeBin != "",
		DefaultBrowserFallback: b.hasDefaultBrowserOpener(),
		Profiles:               []transport.ChromeProfilePayload{},
	}

	statePath := b.effectiveLocalStatePath()
	if statePath == "" {
		return payload, nil
	}

	readFn := b.readFileFn
	if readFn == nil {
		readFn = readChromeLocalStateBounded
	}
	raw, err := readFn(statePath)
	if err != nil {
		// Missing or unreadable Local State is non-fatal; Chrome/xdg-open fallback still works.
		return payload, nil
	}

	profiles, parseErr := parseChromeLocalState(raw)
	if parseErr != nil {
		return payload, nil
	}
	payload.Profiles = profiles
	return payload, nil
}

func parseChromeLocalState(raw []byte) ([]transport.ChromeProfilePayload, error) {
	var doc chromeLocalStateDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, err
	}

	lastUsed := strings.TrimSpace(doc.Profile.LastUsed)
	profiles := make([]transport.ChromeProfilePayload, 0, len(doc.Profile.InfoCache))
	for dirKey, info := range doc.Profile.InfoCache {
		dir := strings.TrimSpace(dirKey)
		if !isSafeProfileDirToken(dir) {
			continue
		}
		name := strings.TrimSpace(info.Name)
		if name == "" {
			name = dir
		}
		profiles = append(profiles, transport.ChromeProfilePayload{
			ProfileDir: dir,
			Name:       name,
			GaiaName:   strings.TrimSpace(info.GaiaName),
			UserName:   strings.TrimSpace(info.UserName),
			IsLastUsed: dir == lastUsed,
		})
	}

	sortChromeProfiles(profiles)
	return profiles, nil
}

func sortChromeProfiles(profiles []transport.ChromeProfilePayload) {
	sort.Slice(profiles, func(i, j int) bool {
		a := profiles[i].ProfileDir
		b := profiles[j].ProfileDir
		if a == b {
			return false
		}
		if a == "Default" {
			return true
		}
		if b == "Default" {
			return false
		}
		numA, okA := parseProfileNumber(a)
		numB, okB := parseProfileNumber(b)
		if okA && okB && numA != numB {
			return numA < numB
		}
		if okA != okB {
			return okA
		}
		return strings.ToLower(a) < strings.ToLower(b)
	})
}

func parseProfileNumber(dir string) (int, bool) {
	if !strings.HasPrefix(dir, "Profile ") {
		return 0, false
	}
	numStr := strings.TrimPrefix(dir, "Profile ")
	n, err := strconv.Atoi(numStr)
	if err != nil || n < 0 {
		return 0, false
	}
	return n, true
}

func (b *ChromeWebBackend) OpenURL(_ context.Context, validURL, profileDir, openMode string) (transport.WebOpenURLResultPayload, error) {
	chromeBin := b.findChromeBinary()
	useChrome := chromeBin != "" && (profileDir != "" || openMode != WebOpenModeNewTab)

	if useChrome {
		args := buildChromeLaunchArgs(validURL, profileDir, openMode)
		if err := b.launchCmdFn(chromeBin, args...); err != nil {
			return transport.WebOpenURLResultPayload{}, fmt.Errorf("failed to launch google-chrome: %w", err)
		}
		return transport.WebOpenURLResultPayload{
			Opened:     true,
			Browser:    "google-chrome",
			ProfileDir: profileDir,
			OpenMode:   openMode,
		}, nil
	}

	if openMode == WebOpenModeIncognito && chromeBin == "" {
		return transport.WebOpenURLResultPayload{}, fmt.Errorf("incognito mode requires Google Chrome on Ubuntu")
	}

	if xdgOpen, err := b.lookPathFn("xdg-open"); err == nil && strings.TrimSpace(xdgOpen) != "" {
		if err := b.launchCmdFn(xdgOpen, validURL); err == nil {
			return transport.WebOpenURLResultPayload{
				Opened:     true,
				Browser:    "xdg-open",
				ProfileDir: "",
				OpenMode:   WebOpenModeNewTab,
			}, nil
		}
	}

	if gioPath, err := b.lookPathFn("gio"); err == nil && strings.TrimSpace(gioPath) != "" {
		if err := b.launchCmdFn(gioPath, "open", "--", validURL); err == nil {
			return transport.WebOpenURLResultPayload{
				Opened:     true,
				Browser:    "gio",
				ProfileDir: "",
				OpenMode:   WebOpenModeNewTab,
			}, nil
		}
	}

	if chromeBin != "" {
		args := buildChromeLaunchArgs(validURL, "", WebOpenModeNewTab)
		if err := b.launchCmdFn(chromeBin, args...); err != nil {
			return transport.WebOpenURLResultPayload{}, fmt.Errorf("failed to launch google-chrome: %w", err)
		}
		return transport.WebOpenURLResultPayload{
			Opened:     true,
			Browser:    "google-chrome",
			ProfileDir: "",
			OpenMode:   WebOpenModeNewTab,
		}, nil
	}

	return transport.WebOpenURLResultPayload{}, fmt.Errorf("no supported browser opener available on host")
}

func buildChromeLaunchArgs(validURL, profileDir, openMode string) []string {
	args := make([]string, 0, 4)
	if profileDir != "" {
		args = append(args, "--profile-directory="+profileDir)
	}
	switch openMode {
	case WebOpenModeNewWindow:
		args = append(args, "--new-window", "--", validURL)
	case WebOpenModeIncognito:
		args = append(args, "--incognito", "--", validURL)
	case WebOpenModeApp:
		args = append(args, "--app="+validURL)
	default:
		args = append(args, "--", validURL)
	}
	return args
}
