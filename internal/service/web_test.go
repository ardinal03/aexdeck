package service

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"

	"aexdeck/internal/transport"
)

func TestChromeWebBackendDiscoverProfilesSortingAndParsing(t *testing.T) {
	tmpDir := t.TempDir()
	statePath := filepath.Join(tmpDir, "Local State")
	localStateJSON := `{
		"profile": {
			"last_used": "Profile 2",
			"info_cache": {
				"Profile 10": {"name": "Ten", "gaia_name": "Ten User", "user_name": "ten@example.com"},
				"Profile 2": {"name": "Work", "gaia_name": "", "user_name": "work@company.com"},
				"Default": {"name": "Personal", "gaia_name": "Ardinal", "user_name": "ardinal@gmail.com"},
				"Profile 1": {"name": "", "gaia_name": "Side", "user_name": "side@example.com"},
				"../escape": {"name": "Bad"},
				"--flag": {"name": "BadFlag"}
			}
		}
	}`
	if err := os.WriteFile(statePath, []byte(localStateJSON), 0o600); err != nil {
		t.Fatalf("write local state: %v", err)
	}

	backend := &ChromeWebBackend{
		localStatePath: statePath,
		lookPathFn: func(name string) (string, error) {
			if name == "google-chrome" || name == "xdg-open" {
				return "/usr/bin/" + name, nil
			}
			return "", errors.New("not found")
		},
		readFileFn: os.ReadFile,
	}

	got, err := backend.DiscoverProfiles(context.Background())
	if err != nil {
		t.Fatalf("DiscoverProfiles returned error: %v", err)
	}
	if !got.ChromeAvailable || !got.DefaultBrowserFallback {
		t.Fatalf("expected chrome & fallback available, got %+v", got)
	}
	if len(got.Profiles) != 4 {
		t.Fatalf("expected 4 safe profiles, got %d: %+v", len(got.Profiles), got.Profiles)
	}

	wantOrder := []string{"Default", "Profile 1", "Profile 2", "Profile 10"}
	for i, wantDir := range wantOrder {
		if got.Profiles[i].ProfileDir != wantDir {
			t.Fatalf("profile[%d] dir = %q, want %q", i, got.Profiles[i].ProfileDir, wantDir)
		}
	}
	if got.Profiles[1].Name != "Profile 1" {
		t.Fatalf("expected blank profile name to default to dir, got %q", got.Profiles[1].Name)
	}
	if !got.Profiles[2].IsLastUsed || got.Profiles[0].IsLastUsed {
		t.Fatalf("unexpected is_last_used flags: %+v", got.Profiles)
	}
}

func TestChromeWebBackendMissingOrCorruptLocalStateFallback(t *testing.T) {
	cases := []struct {
		name string
		read func(string) ([]byte, error)
	}{
		{
			name: "missing file",
			read: func(string) ([]byte, error) { return nil, os.ErrNotExist },
		},
		{
			name: "corrupt json",
			read: func(string) ([]byte, error) { return []byte("{not-json"), nil },
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			backend := &ChromeWebBackend{
				localStatePath: "/nonexistent/Local State",
				lookPathFn: func(name string) (string, error) {
					if name == "google-chrome" {
						return "/usr/bin/google-chrome", nil
					}
					return "", errors.New("missing")
				},
				readFileFn: tc.read,
			}
			got, err := backend.DiscoverProfiles(context.Background())
			if err != nil {
				t.Fatalf("expected non-fatal fallback, got err: %v", err)
			}
			if !got.ChromeAvailable {
				t.Fatalf("expected ChromeAvailable=true")
			}
			if len(got.Profiles) != 0 {
				t.Fatalf("expected empty profiles, got %+v", got.Profiles)
			}
		})
	}
}

func TestValidateWebURL(t *testing.T) {
	valid := []string{
		"https://www.youtube.com",
		"http://localhost:8080/dashboard?tab=1#top",
		"  https://github.com/org/repo  ",
	}
	for _, raw := range valid {
		if got, err := validateWebURL(raw); err != nil || got != strings.TrimSpace(raw) {
			t.Fatalf("validateWebURL(%q) = (%q, %v), want valid", raw, got, err)
		}
	}

	invalid := []string{
		"",
		"   ",
		"file:///etc/passwd",
		"javascript:alert(1)",
		"chrome://settings",
		"data:text/html,hello",
		"https://",
		"https://example.com/with space",
		"https://example.com/\nnewline",
		"https://example.com/\x00null",
		"https://example.com/" + strings.Repeat("a", 2100),
		"--incognito",
	}
	for _, raw := range invalid {
		if got, err := validateWebURL(raw); err == nil {
			t.Fatalf("validateWebURL(%q) unexpectedly succeeded with %q", raw, got)
		}
	}
}

func TestWebControllerOpenURLModesAndFallbacks(t *testing.T) {
	type call struct {
		binary string
		args   []string
	}

	t.Run("chrome launch args per open mode", func(t *testing.T) {
		cases := []struct {
			mode       string
			profileDir string
			wantArgs   []string
		}{
			{
				mode:       "new_tab",
				profileDir: "Profile 1",
				wantArgs:   []string{"--profile-directory=Profile 1", "--", "https://github.com"},
			},
			{
				mode:       "new_window",
				profileDir: "Default",
				wantArgs:   []string{"--profile-directory=Default", "--new-window", "--", "https://github.com"},
			},
			{
				mode:       "incognito",
				profileDir: "Profile 2",
				wantArgs:   []string{"--profile-directory=Profile 2", "--incognito", "--", "https://github.com"},
			},
			{
				mode:       "app",
				profileDir: "Profile 1",
				wantArgs:   []string{"--profile-directory=Profile 1", "--app=https://github.com"},
			},
			{
				mode:       "incognito",
				profileDir: "",
				wantArgs:   []string{"--incognito", "--", "https://github.com"},
			},
		}

		for _, tc := range cases {
			var captured call
			backend := &ChromeWebBackend{
				lookPathFn: func(name string) (string, error) {
					if name == "google-chrome" || name == "xdg-open" {
						return "/usr/bin/" + name, nil
					}
					return "", errors.New("missing")
				},
				readFileFn: func(string) ([]byte, error) { return nil, os.ErrNotExist },
				launchCmdFn: func(binary string, args ...string) error {
					captured = call{binary: binary, args: args}
					return nil
				},
			}
			ctrl := NewWebController(backend)
			res, err := ctrl.OpenURL(context.Background(), "https://github.com", tc.profileDir, tc.mode)
			if err != nil {
				t.Fatalf("mode=%s profile=%s error: %v", tc.mode, tc.profileDir, err)
			}
			if !res.Opened || res.Browser != "google-chrome" {
				t.Fatalf("unexpected result: %+v", res)
			}
			if captured.binary != "/usr/bin/google-chrome" || !reflect.DeepEqual(captured.args, tc.wantArgs) {
				t.Fatalf("mode=%s launched (%q, %v), want (/usr/bin/google-chrome, %v)", tc.mode, captured.binary, captured.args, tc.wantArgs)
			}
		}
	})

	t.Run("xdg-open fallback when profile empty and new_tab", func(t *testing.T) {
		var captured call
		backend := &ChromeWebBackend{
			lookPathFn: func(name string) (string, error) {
				if name == "xdg-open" || name == "google-chrome" {
					return "/usr/bin/" + name, nil
				}
				return "", errors.New("missing")
			},
			readFileFn: func(string) ([]byte, error) { return nil, os.ErrNotExist },
			launchCmdFn: func(binary string, args ...string) error {
				captured = call{binary: binary, args: args}
				return nil
			},
		}
		ctrl := NewWebController(backend)
		res, err := ctrl.OpenURL(context.Background(), "https://www.youtube.com", "", "")
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if res.Browser != "xdg-open" || captured.binary != "/usr/bin/xdg-open" || !reflect.DeepEqual(captured.args, []string{"https://www.youtube.com"}) {
			t.Fatalf("unexpected fallback launch: res=%+v call=%+v", res, captured)
		}
	})

	t.Run("gio open fallback when xdg-open and chrome unavailable", func(t *testing.T) {
		var captured call
		backend := &ChromeWebBackend{
			lookPathFn: func(name string) (string, error) {
				if name == "gio" {
					return "/usr/bin/gio", nil
				}
				return "", errors.New("missing")
			},
			readFileFn: func(string) ([]byte, error) { return nil, os.ErrNotExist },
			launchCmdFn: func(binary string, args ...string) error {
				captured = call{binary: binary, args: args}
				return nil
			},
		}
		ctrl := NewWebController(backend)
		res, err := ctrl.OpenURL(context.Background(), "https://x.com", "Default", "new_window")
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if res.Browser != "gio" || captured.binary != "/usr/bin/gio" || !reflect.DeepEqual(captured.args, []string{"open", "--", "https://x.com"}) {
			t.Fatalf("unexpected gio fallback: res=%+v call=%+v", res, captured)
		}
	})

	t.Run("rejects unsafe profile_dir and invalid open_mode", func(t *testing.T) {
		backend := &ChromeWebBackend{
			lookPathFn: func(string) (string, error) { return "/usr/bin/google-chrome", nil },
			readFileFn: func(string) ([]byte, error) { return nil, os.ErrNotExist },
			launchCmdFn: func(string, ...string) error {
				t.Fatalf("launchCmdFn should not be called on validation error")
				return nil
			},
		}
		ctrl := NewWebController(backend)
		for _, badProfile := range []string{"--user-data-dir=/tmp", "../Profile 1", "Profile/1", "UnknownCustom"} {
			if _, err := ctrl.OpenURL(context.Background(), "https://github.com", badProfile, "new_tab"); err == nil {
				t.Fatalf("expected error for profile_dir %q", badProfile)
			}
		}
		if _, err := ctrl.OpenURL(context.Background(), "https://github.com", "Default", "kiosk"); err == nil {
			t.Fatalf("expected error for invalid open_mode")
		}
	})

	t.Run("incognito without chrome fails closed instead of falling back to xdg-open", func(t *testing.T) {
		backend := &ChromeWebBackend{
			lookPathFn: func(name string) (string, error) {
				if name == "xdg-open" {
					return "/usr/bin/xdg-open", nil
				}
				return "", errors.New("missing")
			},
			readFileFn: func(string) ([]byte, error) { return nil, os.ErrNotExist },
			launchCmdFn: func(string, ...string) error {
				t.Fatalf("launchCmdFn must not fall back to non-incognito browser")
				return nil
			},
		}
		ctrl := NewWebController(backend)
		if _, err := ctrl.OpenURL(context.Background(), "https://example.com", "Default", WebOpenModeIncognito); err == nil {
			t.Fatalf("expected incognito without Chrome to return error")
		}
	})

	t.Run("canceled context rejected in GetProfiles and OpenURL", func(t *testing.T) {
		backend := &ChromeWebBackend{
			lookPathFn:  func(string) (string, error) { return "/usr/bin/google-chrome", nil },
			readFileFn:  func(string) ([]byte, error) { return nil, os.ErrNotExist },
			launchCmdFn: func(string, ...string) error { t.Fatalf("should not launch on canceled ctx"); return nil },
		}
		ctrl := NewWebController(backend)
		ctx, cancel := context.WithCancel(context.Background())
		cancel()
		if _, err := ctrl.GetProfiles(ctx); !errors.Is(err, context.Canceled) {
			t.Fatalf("expected context.Canceled from GetProfiles, got %v", err)
		}
		if _, err := ctrl.OpenURL(ctx, "https://example.com", "Default", WebOpenModeNewTab); !errors.Is(err, context.Canceled) {
			t.Fatalf("expected context.Canceled from OpenURL, got %v", err)
		}
	})
}

func TestExecuteMacroWebActions(t *testing.T) {
	tmpDir := t.TempDir()
	statePath := filepath.Join(tmpDir, "Local State")
	_ = os.WriteFile(statePath, []byte(`{"profile":{"last_used":"Default","info_cache":{"Default":{"name":"Personal","user_name":"me@example.com"}}}}`), 0o600)

	var launchedArgs []string
	backend := &ChromeWebBackend{
		localStatePath: statePath,
		lookPathFn: func(name string) (string, error) {
			if name == "google-chrome" || name == "xdg-open" {
				return "/usr/bin/" + name, nil
			}
			return "", errors.New("missing")
		},
		readFileFn: os.ReadFile,
		launchCmdFn: func(binary string, args ...string) error {
			launchedArgs = append([]string{binary}, args...)
			return nil
		},
	}
	webCtrl := NewWebController(backend)

	out, err := executeMacroWithServices("web_profiles_get", "m-1", nil, macroControllers{web: webCtrl})
	if err != nil {
		t.Fatalf("web_profiles_get error: %v", err)
	}
	var profiles transport.WebProfilesPayload
	if err := json.Unmarshal([]byte(out), &profiles); err != nil {
		t.Fatalf("unmarshal profiles: %v", err)
	}
	if !profiles.ChromeAvailable || len(profiles.Profiles) != 1 || profiles.Profiles[0].Name != "Personal" {
		t.Fatalf("unexpected profiles payload: %+v", profiles)
	}

	params := json.RawMessage(`{"url":"https://chatgpt.com","profile_dir":"Default","open_mode":"app"}`)
	out, err = executeMacroWithServices("web_open_url", "m-2", params, macroControllers{web: webCtrl})
	if err != nil {
		t.Fatalf("web_open_url error: %v", err)
	}
	var openRes transport.WebOpenURLResultPayload
	if err := json.Unmarshal([]byte(out), &openRes); err != nil {
		t.Fatalf("unmarshal open result: %v", err)
	}
	if !openRes.Opened || openRes.OpenMode != "app" || openRes.ProfileDir != "Default" {
		t.Fatalf("unexpected open result: %+v", openRes)
	}
	want := []string{"/usr/bin/google-chrome", "--profile-directory=Default", "--app=https://chatgpt.com"}
	if !reflect.DeepEqual(launchedArgs, want) {
		t.Fatalf("launched = %v, want %v", launchedArgs, want)
	}
}

func TestWebHardeningURLProfileAndLocalStateBounds(t *testing.T) {
	for _, badURL := range []string{"https://:443/path", "https:///nohost", "https://example.com/\x00foo", "javascript:alert(1)"} {
		if _, err := validateWebURL(badURL); err == nil {
			t.Fatalf("expected validateWebURL(%q) to fail", badURL)
		}
	}
	for _, badToken := range []string{"", ".", "..", "-flag", "Profile/1", "Profile\x001"} {
		if isSafeProfileDirToken(badToken) {
			t.Fatalf("expected isSafeProfileDirToken(%q) = false", badToken)
		}
	}

	tmpDir := t.TempDir()
	dirAsState := filepath.Join(tmpDir, "Local State")
	if err := os.MkdirAll(dirAsState, 0o755); err != nil {
		t.Fatal(err)
	}
	if _, err := readChromeLocalStateBounded(dirAsState); err == nil {
		t.Fatalf("expected readChromeLocalStateBounded to reject directory")
	}

	// Symlink Local State must be rejected via O_NOFOLLOW.
	realFile := filepath.Join(tmpDir, "real-state.json")
	if err := os.WriteFile(realFile, []byte(`{"profile":{}}`), 0o600); err != nil {
		t.Fatal(err)
	}
	symlinkState := filepath.Join(tmpDir, "Local State Symlink")
	if err := os.Symlink(realFile, symlinkState); err != nil {
		t.Fatal(err)
	}
	if _, err := readChromeLocalStateBounded(symlinkState); err == nil {
		t.Fatalf("expected readChromeLocalStateBounded to reject symlink via O_NOFOLLOW")
	}
}
