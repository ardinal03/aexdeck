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

	RuntimeBinary  = "binary"
	RuntimePython3 = "python3"
	RuntimeNode    = "node"

	TileKindTrigger = "trigger"
	TileKindToggle  = "toggle"

	ParamTypeString = "string"
	ParamTypeInt    = "int"
	ParamTypeBool   = "bool"
	ParamTypeEnum   = "enum"

	VarTypeString = "string"
	VarTypeNumber = "number"
	VarTypeBool   = "bool"

	MaxTileActions   = 16
	MaxVariables     = 32
	MaxParamsPerTile = 12
	MaxEnumOptions   = 32
	MaxVarValueRunes = 120
)

var (
	idPattern     = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,31}$`)
	actionPattern = regexp.MustCompile(`^[a-z0-9][a-z0-9_.-]{1,63}$`)
	varKeyPattern = regexp.MustCompile(`^[a-z0-9][a-z0-9._-]{0,47}$`)

	allowedTileIcons = map[string]bool{
		"bolt":       true,
		"timer":      true,
		"play":       true,
		"pause":      true,
		"stop":       true,
		"video":      true,
		"mic":        true,
		"volume":     true,
		"display":    true,
		"nightlight": true,
		"power":      true,
		"fan":        true,
		"battery":    true,
		"globe":      true,
		"terminal":   true,
		"code":       true,
		"docker":     true,
		"home":       true,
		"bell":       true,
		"window":     true,
		"lock":       true,
		"star":       true,
		"refresh":    true,
		"sync":       true,
		"extension":  true,
	}

	allowedTileAccents = map[string]bool{
		"":        true,
		"sky":     true,
		"blue":    true,
		"emerald": true,
		"amber":   true,
		"rose":    true,
		"violet":  true,
	}
)

// ParamFieldDef describes one typed parameter shown in Android's Dynamic Parameter Form Sheet
// and enforced by Core before dispatching an extension tile action.
type ParamFieldDef struct {
	Key         string   `json:"key"`
	Label       string   `json:"label"`
	Type        string   `json:"type"`
	Required    bool     `json:"required,omitempty"`
	Default     any      `json:"default,omitempty"`
	Placeholder string   `json:"placeholder,omitempty"`
	Min         *int     `json:"min,omitempty"`
	Max         *int     `json:"max,omitempty"`
	MaxLength   int      `json:"max_length,omitempty"`
	Options     []string `json:"options,omitempty"`
}

// TileActionDef describes a pin-able Dynamic Macro Tile action exposed by an extension.
type TileActionDef struct {
	Action       string          `json:"action"`
	Label        string          `json:"label"`
	Description  string          `json:"description,omitempty"`
	Icon         string          `json:"icon,omitempty"`
	Kind         string          `json:"kind,omitempty"`
	StateVar     string          `json:"state_var,omitempty"`
	BadgeVar     string          `json:"badge_var,omitempty"`
	Accent       string          `json:"accent,omitempty"`
	Confirm      bool            `json:"confirm,omitempty"`
	ConfirmTitle string          `json:"confirm_title,omitempty"`
	ConfirmBody  string          `json:"confirm_body,omitempty"`
	ParamsSchema []ParamFieldDef `json:"params_schema,omitempty"`
}

// VariableDef declares a live state variable pushed by an extension via MsgVarUpdate.
type VariableDef struct {
	Key   string `json:"key"`
	Label string `json:"label"`
	Type  string `json:"type"`
	Unit  string `json:"unit,omitempty"`
}

// Manifest describes an out-of-process AEXDeck extension stored in manifest.json.
type Manifest struct {
	APIVersion   int             `json:"api_version"`
	ID           string          `json:"id"`
	Name         string          `json:"name"`
	Description  string          `json:"description,omitempty"`
	Version      string          `json:"version"`
	Runtime      string          `json:"runtime,omitempty"`
	Entrypoint   string          `json:"entrypoint"`
	Icon         string          `json:"icon,omitempty"`
	Actions      []string        `json:"actions,omitempty"`
	StateTypes   []string        `json:"state_types,omitempty"`
	HostServices []string        `json:"host_services,omitempty"`
	TileActions  []TileActionDef `json:"tile_actions,omitempty"`
	Variables    []VariableDef   `json:"variables,omitempty"`
	DoctorHint   string          `json:"doctor_hint,omitempty"`
}

// EffectiveRuntime returns the normalized runtime ("binary", "python3", or "node").
func (m Manifest) EffectiveRuntime() string {
	r := strings.TrimSpace(m.Runtime)
	if r == "" {
		return RuntimeBinary
	}
	return r
}

// FormatParamDefault converts a manifest ParamFieldDef.Default into its canonical wire string.
func FormatParamDefault(field ParamFieldDef) string {
	if field.Default == nil {
		return ""
	}
	switch v := field.Default.(type) {
	case string:
		return SanitizeText(v, 256)
	case bool:
		if v {
			return "true"
		}
		return "false"
	case float64:
		if field.Type == ParamTypeInt {
			return fmt.Sprintf("%d", int(v))
		}
		return fmt.Sprintf("%g", v)
	case int:
		return fmt.Sprintf("%d", v)
	default:
		return ""
	}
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
	rt := m.EffectiveRuntime()
	switch rt {
	case RuntimeBinary:
		// Native executable verified via O_NOFOLLOW + /proc/self/fd/3.
	case RuntimePython3:
		if !strings.HasSuffix(strings.ToLower(m.Entrypoint), ".py") {
			return fmt.Errorf("python3 runtime entrypoint must end with .py: %q", m.Entrypoint)
		}
	case RuntimeNode:
		lower := strings.ToLower(m.Entrypoint)
		if !strings.HasSuffix(lower, ".mjs") && !strings.HasSuffix(lower, ".js") {
			return fmt.Errorf("node runtime entrypoint must end with .mjs or .js: %q", m.Entrypoint)
		}
	default:
		return fmt.Errorf("unsupported extension runtime %q (allowed: binary, python3, node)", SanitizeText(rt, 32))
	}
	if m.Icon != "" {
		if err := validateRelativeAssetPath(m.Icon, "icon"); err != nil {
			return err
		}
		lowerIcon := strings.ToLower(m.Icon)
		if !strings.HasSuffix(lowerIcon, ".png") && !strings.HasSuffix(lowerIcon, ".svg") {
			return fmt.Errorf("extension icon must be .png or .svg: %q", SanitizeText(m.Icon, 64))
		}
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

	if len(m.Variables) > MaxVariables {
		return fmt.Errorf("too many declared variables (%d)", len(m.Variables))
	}
	declaredVars := make(map[string]VariableDef, len(m.Variables))
	for _, v := range m.Variables {
		if !varKeyPattern.MatchString(v.Key) {
			return fmt.Errorf("invalid variable key %q", SanitizeText(v.Key, 48))
		}
		if _, dup := declaredVars[v.Key]; dup {
			return fmt.Errorf("duplicate variable key %q", v.Key)
		}
		label := strings.TrimSpace(v.Label)
		if label == "" || len(label) > 64 || containsUnsafeControlOrFormat(v.Label) {
			return fmt.Errorf("invalid variable label for %q", v.Key)
		}
		if len(v.Unit) > 16 || containsUnsafeControlOrFormat(v.Unit) {
			return fmt.Errorf("invalid variable unit for %q", v.Key)
		}
		switch v.Type {
		case VarTypeString, VarTypeNumber, VarTypeBool:
		default:
			return fmt.Errorf("unsupported variable type %q for %q", SanitizeText(v.Type, 24), v.Key)
		}
		declaredVars[v.Key] = v
	}

	if len(m.TileActions) > MaxTileActions {
		return fmt.Errorf("too many declared tile_actions (%d)", len(m.TileActions))
	}
	seenTileActions := make(map[string]bool, len(m.TileActions))
	for _, ta := range m.TileActions {
		if !seenActions[ta.Action] {
			return fmt.Errorf("tile_action %q must also be declared in actions", SanitizeText(ta.Action, 64))
		}
		if seenTileActions[ta.Action] {
			return fmt.Errorf("duplicate tile_action %q", ta.Action)
		}
		seenTileActions[ta.Action] = true

		label := strings.TrimSpace(ta.Label)
		if label == "" || len(label) > 48 || containsUnsafeControlOrFormat(ta.Label) {
			return fmt.Errorf("invalid tile_action label for %q", ta.Action)
		}
		if len(ta.Description) > 160 || containsUnsafeControlOrFormat(ta.Description) {
			return fmt.Errorf("invalid tile_action description for %q", ta.Action)
		}
		if ta.Icon != "" && !allowedTileIcons[ta.Icon] {
			return fmt.Errorf("unsupported tile_action icon %q for %q", SanitizeText(ta.Icon, 32), ta.Action)
		}
		kind := ta.Kind
		if kind == "" {
			kind = TileKindTrigger
		}
		if kind != TileKindTrigger && kind != TileKindToggle {
			return fmt.Errorf("unsupported tile_action kind %q for %q", SanitizeText(kind, 24), ta.Action)
		}
		if !allowedTileAccents[ta.Accent] {
			return fmt.Errorf("unsupported tile_action accent %q for %q", SanitizeText(ta.Accent, 24), ta.Action)
		}
		if ta.StateVar != "" {
			if _, ok := declaredVars[ta.StateVar]; !ok {
				return fmt.Errorf("tile_action %q references undeclared state_var %q", ta.Action, ta.StateVar)
			}
		}
		if ta.BadgeVar != "" {
			if _, ok := declaredVars[ta.BadgeVar]; !ok {
				return fmt.Errorf("tile_action %q references undeclared badge_var %q", ta.Action, ta.BadgeVar)
			}
		}
		if len(ta.ConfirmTitle) > 80 || containsUnsafeControlOrFormat(ta.ConfirmTitle) {
			return fmt.Errorf("invalid confirm_title for %q", ta.Action)
		}
		if len(ta.ConfirmBody) > 200 || containsUnsafeControlOrFormat(ta.ConfirmBody) {
			return fmt.Errorf("invalid confirm_body for %q", ta.Action)
		}
		if err := validateParamsSchema(ta.Action, ta.ParamsSchema); err != nil {
			return err
		}
	}
	return nil
}

func validateParamsSchema(action string, fields []ParamFieldDef) error {
	if len(fields) > MaxParamsPerTile {
		return fmt.Errorf("tile_action %q has too many params_schema fields (%d)", action, len(fields))
	}
	seenKeys := make(map[string]bool, len(fields))
	for _, f := range fields {
		if !varKeyPattern.MatchString(f.Key) {
			return fmt.Errorf("tile_action %q has invalid param key %q", action, SanitizeText(f.Key, 48))
		}
		if seenKeys[f.Key] {
			return fmt.Errorf("tile_action %q has duplicate param key %q", action, f.Key)
		}
		seenKeys[f.Key] = true

		label := strings.TrimSpace(f.Label)
		if label == "" || len(label) > 48 || containsUnsafeControlOrFormat(f.Label) {
			return fmt.Errorf("tile_action %q has invalid param label for %q", action, f.Key)
		}
		if len(f.Placeholder) > 80 || containsUnsafeControlOrFormat(f.Placeholder) {
			return fmt.Errorf("tile_action %q has invalid placeholder for %q", action, f.Key)
		}
		switch f.Type {
		case ParamTypeString:
			if f.MaxLength < 0 || f.MaxLength > 1024 {
				return fmt.Errorf("tile_action %q param %q max_length out of range", action, f.Key)
			}
		case ParamTypeInt:
			if f.Min != nil && f.Max != nil && *f.Min > *f.Max {
				return fmt.Errorf("tile_action %q param %q min > max", action, f.Key)
			}
		case ParamTypeBool:
		case ParamTypeEnum:
			if len(f.Options) == 0 || len(f.Options) > MaxEnumOptions {
				return fmt.Errorf("tile_action %q enum param %q must declare 1..%d options", action, f.Key, MaxEnumOptions)
			}
			for _, opt := range f.Options {
				if strings.TrimSpace(opt) == "" || len(opt) > 64 || containsUnsafeControlOrFormat(opt) {
					return fmt.Errorf("tile_action %q enum param %q has invalid option", action, f.Key)
				}
			}
		default:
			return fmt.Errorf("tile_action %q has unsupported param type %q", action, SanitizeText(f.Type, 24))
		}
	}
	return nil
}

func validateRelativeEntrypoint(ep string) error {
	return validateRelativeAssetPath(ep, "entrypoint")
}

func validateRelativeAssetPath(rel, label string) error {
	if rel == "" || len(rel) > 128 {
		return fmt.Errorf("invalid %s %q", label, SanitizeText(rel, 64))
	}
	if strings.HasPrefix(rel, "-") || strings.ContainsAny(rel, "\x00\r\n\\") || containsUnsafeControlOrFormat(rel) {
		return fmt.Errorf("invalid %s characters %q", label, SanitizeText(rel, 64))
	}
	if filepath.IsAbs(rel) {
		return fmt.Errorf("%s must be relative: %q", label, SanitizeText(rel, 64))
	}
	cleaned := filepath.Clean(rel)
	if cleaned == "." || cleaned == ".." || strings.HasPrefix(cleaned, ".."+string(filepath.Separator)) {
		return fmt.Errorf("%s escapes extension directory: %q", label, SanitizeText(rel, 64))
	}
	return nil
}
