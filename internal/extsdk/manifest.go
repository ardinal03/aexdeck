package extsdk

import (
	"fmt"
	"path/filepath"
	"regexp"
	"strings"
	"unicode"
)

const (
	// APIVersion is the current Extension IPC & Manifest contract version.
	APIVersion = 1

	// MaxManifestBytes caps manifest.json size to prevent unbounded reads.
	MaxManifestBytes = 64 * 1024
)

var (
	idPattern     = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,31}$`)
	actionPattern = regexp.MustCompile(`^[a-z0-9][a-z0-9_.-]{1,63}$`)
)

// Manifest describes an out-of-process AEXDeck extension stored in manifest.json.
type Manifest struct {
	APIVersion   int      `json:"api_version"`
	ID           string   `json:"id"`
	Name         string   `json:"name"`
	Description  string   `json:"description,omitempty"`
	Version      string   `json:"version"`
	Entrypoint   string   `json:"entrypoint"`
	Actions      []string `json:"actions,omitempty"`
	StateTypes   []string `json:"state_types,omitempty"`
	HostServices []string `json:"host_services,omitempty"`
	DoctorHint   string   `json:"doctor_hint,omitempty"`
}

// SanitizeText removes ASCII/Unicode control and format/Bidi runes, collapses whitespace,
// and caps output to maxRunes code points.
func SanitizeText(raw string, maxRunes int) string {
	if raw == "" || maxRunes <= 0 {
		return ""
	}
	var b strings.Builder
	b.Grow(min(len(raw), maxRunes*4))
	count := 0
	lastSpace := true
	for _, r := range raw {
		if unicode.Is(unicode.Cf, r) {
			continue
		}
		if r == '\r' || r == '\n' || r == '\t' || unicode.IsSpace(r) {
			if !lastSpace && count < maxRunes {
				b.WriteByte(' ')
				count++
				lastSpace = true
			}
			continue
		}
		if unicode.IsControl(r) {
			continue
		}
		if count >= maxRunes {
			break
		}
		b.WriteRune(r)
		count++
		lastSpace = false
	}
	return strings.TrimSpace(b.String())
}

func containsUnsafeControlOrFormat(s string) bool {
	for _, r := range s {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			return true
		}
	}
	return false
}

// Validate checks manifest schema, identifiers, bounds, and relative entrypoint safety.
func (m Manifest) Validate() error {
	if m.APIVersion != APIVersion {
		return fmt.Errorf("unsupported api_version %d (want %d)", m.APIVersion, APIVersion)
	}
	if !idPattern.MatchString(m.ID) {
		return fmt.Errorf("invalid extension id %q", SanitizeText(m.ID, 32))
	}
	name := strings.TrimSpace(m.Name)
	if name == "" || len(name) > 80 || containsUnsafeControlOrFormat(m.Name) {
		return fmt.Errorf("invalid extension name %q", SanitizeText(m.Name, 40))
	}
	ver := strings.TrimSpace(m.Version)
	if ver == "" || len(ver) > 32 || containsUnsafeControlOrFormat(m.Version) {
		return fmt.Errorf("invalid extension version %q", SanitizeText(m.Version, 32))
	}
	if len(m.Description) > 256 || containsUnsafeControlOrFormat(m.Description) {
		return fmt.Errorf("invalid extension description")
	}
	if len(m.DoctorHint) > 256 || containsUnsafeControlOrFormat(m.DoctorHint) {
		return fmt.Errorf("invalid extension doctor_hint")
	}
	if err := validateRelativeEntrypoint(m.Entrypoint); err != nil {
		return err
	}
	if len(m.Actions) > 64 {
		return fmt.Errorf("too many declared actions (%d)", len(m.Actions))
	}
	seenActions := make(map[string]bool, len(m.Actions))
	for _, act := range m.Actions {
		if !actionPattern.MatchString(act) {
			return fmt.Errorf("invalid action name %q", act)
		}
		if seenActions[act] {
			return fmt.Errorf("duplicate action %q", act)
		}
		seenActions[act] = true
	}
	if len(m.StateTypes) > 32 {
		return fmt.Errorf("too many declared state_types (%d)", len(m.StateTypes))
	}
	seenStates := make(map[string]bool, len(m.StateTypes))
	for _, st := range m.StateTypes {
		if !actionPattern.MatchString(st) {
			return fmt.Errorf("invalid state_type %q", st)
		}
		if seenStates[st] {
			return fmt.Errorf("duplicate state_type %q", st)
		}
		seenStates[st] = true
	}
	if len(m.HostServices) > 32 {
		return fmt.Errorf("too many declared host_services (%d)", len(m.HostServices))
	}
	for _, hs := range m.HostServices {
		if !actionPattern.MatchString(hs) {
			return fmt.Errorf("invalid host_service %q", hs)
		}
	}
	return nil
}

func validateRelativeEntrypoint(ep string) error {
	if ep == "" || len(ep) > 128 {
		return fmt.Errorf("invalid entrypoint %q", ep)
	}
	if strings.HasPrefix(ep, "-") || strings.ContainsAny(ep, "\x00\r\n\\") {
		return fmt.Errorf("invalid entrypoint characters %q", ep)
	}
	if filepath.IsAbs(ep) {
		return fmt.Errorf("entrypoint must be relative: %q", ep)
	}
	cleaned := filepath.Clean(ep)
	if cleaned == "." || cleaned == ".." || strings.HasPrefix(cleaned, ".."+string(filepath.Separator)) {
		return fmt.Errorf("entrypoint escapes extension directory: %q", ep)
	}
	return nil
}
