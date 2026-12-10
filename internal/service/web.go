package service

import (
	"context"
	"fmt"
	"net/url"
	"regexp"
	"strings"
	"unicode"

	"ubuntu-control-panel/internal/transport"
)

const (
	WebOpenModeNewTab    = "new_tab"
	WebOpenModeNewWindow = "new_window"
	WebOpenModeIncognito = "incognito"
	WebOpenModeApp       = "app"

	maxWebURLLength = 2048
)

var safeChromeProfileDirRegex = regexp.MustCompile(`^(Default|Profile [0-9]{1,4})$`)

// WebBackend abstracts Chrome profile discovery and browser URL launching.
type WebBackend interface {
	DiscoverProfiles(ctx context.Context) (transport.WebProfilesPayload, error)
	OpenURL(ctx context.Context, validURL, profileDir, openMode string) (transport.WebOpenURLResultPayload, error)
}

// WebController enforces strict URL, profile, and open-mode allowlists before
// delegating browser launch actions to WebBackend.
type WebController struct {
	backend WebBackend
}

func NewWebController(backend WebBackend) *WebController {
	return &WebController{backend: backend}
}

func (c *WebController) GetProfiles(ctx context.Context) (transport.WebProfilesPayload, error) {
	if c.backend == nil {
		return transport.WebProfilesPayload{Profiles: []transport.ChromeProfilePayload{}}, fmt.Errorf("web backend unavailable")
	}
	if err := ctx.Err(); err != nil {
		return transport.WebProfilesPayload{Profiles: []transport.ChromeProfilePayload{}}, err
	}
	payload, err := c.backend.DiscoverProfiles(ctx)
	if err != nil {
		return transport.WebProfilesPayload{Profiles: []transport.ChromeProfilePayload{}}, err
	}
	if payload.Profiles == nil {
		payload.Profiles = []transport.ChromeProfilePayload{}
	}
	return payload, nil
}

func (c *WebController) OpenURL(ctx context.Context, rawURL, rawProfileDir, rawOpenMode string) (transport.WebOpenURLResultPayload, error) {
	if c.backend == nil {
		return transport.WebOpenURLResultPayload{}, fmt.Errorf("web backend unavailable")
	}

	validURL, err := validateWebURL(rawURL)
	if err != nil {
		return transport.WebOpenURLResultPayload{}, err
	}

	openMode, err := validateWebOpenMode(rawOpenMode)
	if err != nil {
		return transport.WebOpenURLResultPayload{}, err
	}

	profileDir, err := c.validateWebProfileDir(ctx, rawProfileDir)
	if err != nil {
		return transport.WebOpenURLResultPayload{}, err
	}
	if err := ctx.Err(); err != nil {
		return transport.WebOpenURLResultPayload{}, err
	}

	return c.backend.OpenURL(ctx, validURL, profileDir, openMode)
}

func validateWebURL(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", fmt.Errorf("url is required")
	}
	if len(trimmed) > maxWebURLLength {
		return "", fmt.Errorf("url exceeds maximum length of %d characters", maxWebURLLength)
	}
	for _, r := range trimmed {
		if unicode.IsControl(r) || unicode.IsSpace(r) {
			return "", fmt.Errorf("url contains invalid control or whitespace characters")
		}
	}
	parsed, err := url.Parse(trimmed)
	if err != nil {
		return "", fmt.Errorf("invalid url: %w", err)
	}
	scheme := strings.ToLower(parsed.Scheme)
	if scheme != "http" && scheme != "https" {
		return "", fmt.Errorf("unsupported url scheme %q: only http and https are allowed", parsed.Scheme)
	}
	if strings.TrimSpace(parsed.Hostname()) == "" {
		return "", fmt.Errorf("url must include a valid host")
	}
	return trimmed, nil
}

func validateWebOpenMode(raw string) (string, error) {
	mode := strings.ToLower(strings.TrimSpace(raw))
	if mode == "" {
		return WebOpenModeNewTab, nil
	}
	switch mode {
	case WebOpenModeNewTab, WebOpenModeNewWindow, WebOpenModeIncognito, WebOpenModeApp:
		return mode, nil
	default:
		return "", fmt.Errorf("invalid open_mode %q", raw)
	}
}

func isSafeProfileDirToken(dir string) bool {
	if dir == "" || dir == "." || dir == ".." || len(dir) > 128 {
		return false
	}
	if strings.HasPrefix(dir, "-") {
		return false
	}
	if strings.Contains(dir, "/") || strings.Contains(dir, `\`) || strings.Contains(dir, "..") {
		return false
	}
	for _, r := range dir {
		if unicode.IsControl(r) {
			return false
		}
	}
	return true
}

func (c *WebController) validateWebProfileDir(ctx context.Context, raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", nil
	}
	if !isSafeProfileDirToken(trimmed) {
		return "", fmt.Errorf("invalid profile_dir %q", raw)
	}
	if safeChromeProfileDirRegex.MatchString(trimmed) {
		return trimmed, nil
	}

	// Allow non-standard profile directories only if explicitly present in Chrome's Local State.
	if catalog, err := c.backend.DiscoverProfiles(ctx); err == nil {
		for _, p := range catalog.Profiles {
			if p.ProfileDir == trimmed {
				return trimmed, nil
			}
		}
	}

	return "", fmt.Errorf("profile_dir %q is not recognized or allowed", raw)
}
