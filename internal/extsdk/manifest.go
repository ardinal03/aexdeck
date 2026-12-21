package extsdk

import (
	"fmt"
	"path/filepath"
	"regexp"
	"strings"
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

// Validate checks manifest schema, identifiers, bounds, and relative entrypoint safety.
func (m Manifest) Validate() error {
	if m.APIVersion != APIVersion {
		return fmt.Errorf("unsupported api_version %d (want %d)", m.APIVersion, APIVersion)
	}
	if !idPattern.MatchString(m.ID) {
		return fmt.Errorf("invalid extension id %q", m.ID)
	}
	name := strings.TrimSpace(m.Name)
	if name == "" || len(name) > 80 {
		return fmt.Errorf("invalid extension name %q", m.Name)
	}
	ver := strings.TrimSpace(m.Version)
	if ver == "" || len(ver) > 32 {
		return fmt.Errorf("invalid extension version %q", m.Version)
	}
	if len(m.Description) > 256 {
		return fmt.Errorf("extension description too long")
	}
	if len(m.DoctorHint) > 256 {
		return fmt.Errorf("extension doctor_hint too long")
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
