package transport

import "encoding/json"

const (
	TypeHandshakeReq  = "handshake_req"
	TypeHandshakeResp = "handshake_resp"
	TypeChallengeReq  = "challenge_req"
	TypeChallengeResp = "challenge_resp"
	TypePing          = "ping"
	TypePong          = "pong"
	TypeMacroCmd      = "macro_cmd"
	TypeMacroResp     = "macro_resp"
	TypeVolumeState   = "volume_state"
	TypeMediaState    = "media_state"
	TypeDisplayState  = "display_state"
	TypeBatteryState  = "battery_state"
	TypeAudioState        = "audio_state"
	TypePowerState        = "power_state"
	TypeNotificationEvent = "notification_event"
	TypeWindowsState       = "windows_state"
	TypeExtensionsState    = "extensions_state"
	TypeExtensionVarsState = "extension_vars_state"
	TypeDisconnect         = "disconnect"
)

const (
	ExtensionStatusRunning         = "running"
	ExtensionStatusDisabled        = "disabled"
	ExtensionStatusPendingApproval = "pending_approval"
	ExtensionStatusError           = "error"
)

const (
	DisconnectReasonManual       = "manual_disconnect"
	DisconnectReasonHostShutdown = "host_shutdown"
	DisconnectReasonTrustRevoked = "trust_revoked"
)

const (
	StatusApproved        = "approved"
	StatusPendingApproval = "pending_approval"
	StatusRejected        = "rejected"
	StatusError           = "error"
)

const ProtocolVersion = "aexdeck-1"

type Message struct {
	Type    string          `json:"type"`
	Payload json.RawMessage `json:"payload"`
}

type HandshakeRequest struct {
	ProtocolVersion string `json:"protocol_version"`
	DeviceID        string `json:"device_id"`
	DeviceName      string `json:"device_name"`
	PublicKeyBase64 string `json:"public_key"`
	Timestamp       int64  `json:"timestamp"`
	Signature       string `json:"signature"`
}

type HandshakeResponse struct {
	ProtocolVersion string `json:"protocol_version"`
	Status          string `json:"status"`
	HostID          string `json:"host_id"`
	HostPublicKey   string `json:"host_public_key"`
	HostVersion     string `json:"host_version,omitempty"`
	Timestamp       int64  `json:"timestamp,omitempty"`
	Signature       string `json:"signature,omitempty"`
	Error           string `json:"error,omitempty"`
}

type AuthChallengeRequest struct {
	ProtocolVersion string `json:"protocol_version"`
	ChallengeHex    string `json:"challenge_hex"`
	Timestamp       int64  `json:"timestamp,omitempty"`
	HostSignature   string `json:"host_signature,omitempty"`
}

type AuthChallengeResponse struct {
	ProtocolVersion string `json:"protocol_version"`
	SignatureBase64 string `json:"signature_base64"`
}

type MacroCommandRequest struct {
	MacroID string          `json:"macro_id"`
	Action  string          `json:"action"`
	Params  json.RawMessage `json:"params,omitempty"`
}

type MacroCommandResponse struct {
	Success bool   `json:"success"`
	Error   string `json:"error,omitempty"`
	Output  string `json:"output,omitempty"`
}

type DisconnectPayload struct {
	Reason string `json:"reason,omitempty"`
}

type VolumeStatePayload struct {
	Volume            int    `json:"volume"`
	Muted             bool   `json:"muted"`
	Available         bool   `json:"available"`
	SinkName          string `json:"sink_name,omitempty"`
	LastNonZeroVolume int    `json:"last_non_zero_volume,omitempty"`
}

type MediaPlayerSummary struct {
	PlayerID       string `json:"player_id"`
	PlayerName     string `json:"player_name"`
	PlaybackStatus string `json:"playback_status"`
}

type MediaStatePayload struct {
	Available       bool                 `json:"available"`
	HasActivePlayer bool                 `json:"has_active_player"`
	PlayerID        string               `json:"player_id,omitempty"`
	PlayerName      string               `json:"player_name,omitempty"`
	DesktopEntry    string               `json:"desktop_entry,omitempty"`
	Title           string               `json:"title,omitempty"`
	Artist          string               `json:"artist,omitempty"`
	Album           string               `json:"album,omitempty"`
	PlaybackStatus  string               `json:"playback_status,omitempty"`
	CanPlay         bool                 `json:"can_play"`
	CanPause        bool                 `json:"can_pause"`
	CanGoNext       bool                 `json:"can_go_next"`
	CanGoPrevious   bool                 `json:"can_go_previous"`
	CanSeek         bool                 `json:"can_seek"`
	ArtworkID       string               `json:"artwork_id,omitempty"`
	ArtworkURL      string               `json:"artwork_url,omitempty"`
	ArtworkInline   bool                 `json:"artwork_inline"`
	Players         []MediaPlayerSummary `json:"players,omitempty"`
}

type MediaArtworkPayload struct {
	ArtworkID  string `json:"artwork_id"`
	MimeType   string `json:"mime_type"`
	DataBase64 string `json:"data_base64"`
}

type DisplayInfoPayload struct {
	ID                string `json:"id"`
	Name              string `json:"name"`
	Connector         string `json:"connector,omitempty"`
	IsBuiltin         bool   `json:"is_builtin"`
	Brightness        int    `json:"brightness"`
	Available         bool   `json:"available"`
	Backend           string `json:"backend,omitempty"`
	UnavailableReason string `json:"unavailable_reason,omitempty"`
}

type NightLightStatePayload struct {
	Supported      bool `json:"supported"`
	Enabled        bool `json:"enabled"`
	Active         bool `json:"active"`
	Temperature    int  `json:"temperature"`
	MinTemperature int  `json:"min_temperature"`
	MaxTemperature int  `json:"max_temperature"`
}

type DisplayStatePayload struct {
	Available  bool                   `json:"available"`
	Displays   []DisplayInfoPayload   `json:"displays"`
	NightLight NightLightStatePayload `json:"night_light"`
}

type BatteryComponentPayload struct {
	ID         string `json:"id"`
	Label      string `json:"label"`
	Percentage int    `json:"percentage"`
	Available  bool   `json:"available"`
	Charging   bool   `json:"charging,omitempty"`
	Stale      bool   `json:"stale,omitempty"`
	Placement  string `json:"placement,omitempty"`
	UpdatedAt  int64  `json:"updated_at,omitempty"`
}

type BatteryDevicePayload struct {
	ID              string                    `json:"id"`
	Name            string                    `json:"name"`
	Category        string                    `json:"category"`
	ConnectionType  string                    `json:"connection_type"`
	IsHostBattery   bool                      `json:"is_host_battery"`
	Percentage      int                       `json:"percentage"`
	IsCoarse        bool                      `json:"is_coarse"`
	CoarseLevel     string                    `json:"coarse_level,omitempty"`
	State           string                    `json:"state"`
	WarningLevel    string                    `json:"warning_level"`
	TimeToEmptySec  int64                     `json:"time_to_empty_sec"`
	TimeToFullSec   int64                     `json:"time_to_full_sec"`
	CapacityPercent int                       `json:"capacity_percent"`
	UpdatedAt       int64                     `json:"updated_at"`
	Source          string                    `json:"source"`
	Components      []BatteryComponentPayload `json:"components,omitempty"`
}

type BlueZBatteryHintPayload struct {
	Show                bool     `json:"show"`
	ExperimentalEnabled bool     `json:"experimental_enabled"`
	MissingDevices      []string `json:"missing_devices"`
}

type BatteryStatePayload struct {
	Available bool                    `json:"available"`
	Devices   []BatteryDevicePayload  `json:"devices"`
	BlueZHint BlueZBatteryHintPayload `json:"bluez_hint"`
}

type AppEntryPayload struct {
	DesktopID     string `json:"desktop_id"`
	Name          string `json:"name"`
	Comment       string `json:"comment,omitempty"`
	Category      string `json:"category"`
	IsFavorite    bool   `json:"is_favorite"`
	FavoriteOrder int    `json:"favorite_order"`
	IconID        string `json:"icon_id,omitempty"`
	Source        string `json:"source"`
}

type AppsCatalogPayload struct {
	Available bool              `json:"available"`
	UpdatedAt int64             `json:"updated_at"`
	Apps      []AppEntryPayload `json:"apps"`
}

type AppIconPayload struct {
	IconID     string `json:"icon_id"`
	MimeType   string `json:"mime_type"`
	DataBase64 string `json:"data_base64"`
}

type AppLaunchResultPayload struct {
	DesktopID string `json:"desktop_id"`
	Name      string `json:"name"`
	Launched  bool   `json:"launched"`
}

type AudioSinkPayload struct {
	Index       int    `json:"index"`
	Name        string `json:"name"`
	Description string `json:"description"`
	DeviceType  string `json:"device_type"`
	Volume      int    `json:"volume"`
	Muted       bool   `json:"muted"`
	IsDefault   bool   `json:"is_default"`
	State       string `json:"state,omitempty"`
}

type AudioSourcePayload struct {
	Index       int    `json:"index"`
	Name        string `json:"name"`
	Description string `json:"description"`
	DeviceType  string `json:"device_type"`
	Volume      int    `json:"volume"`
	Muted       bool   `json:"muted"`
	IsDefault   bool   `json:"is_default"`
}

type AudioAppStreamPayload struct {
	ID         int    `json:"id"`
	AppName    string `json:"app_name"`
	StreamName string `json:"stream_name,omitempty"`
	Binary     string `json:"binary,omitempty"`
	SinkIndex  int    `json:"sink_index"`
	SinkName   string `json:"sink_name"`
	Volume     int    `json:"volume"`
	Muted      bool   `json:"muted"`
}

type AudioStatePayload struct {
	Available         bool                    `json:"available"`
	DefaultSinkName   string                  `json:"default_sink_name,omitempty"`
	DefaultSourceName string                  `json:"default_source_name,omitempty"`
	MicVolume         int                     `json:"mic_volume"`
	MicMuted          bool                    `json:"mic_muted"`
	MicAvailable      bool                    `json:"mic_available"`
	MicInUse          bool                    `json:"mic_in_use"`
	MicActiveApps     []string                `json:"mic_active_apps,omitempty"`
	Sinks             []AudioSinkPayload      `json:"sinks"`
	Sources           []AudioSourcePayload    `json:"sources"`
	AppStreams        []AudioAppStreamPayload `json:"app_streams"`
}

type ChromeProfilePayload struct {
	ProfileDir string `json:"profile_dir"`
	Name       string `json:"name"`
	GaiaName   string `json:"gaia_name"`
	UserName   string `json:"user_name"`
	IsLastUsed bool   `json:"is_last_used"`
}

type WebProfilesPayload struct {
	ChromeAvailable        bool                   `json:"chrome_available"`
	DefaultBrowserFallback bool                   `json:"default_browser_fallback"`
	Profiles               []ChromeProfilePayload `json:"profiles"`
}

type WebOpenURLResultPayload struct {
	Opened     bool   `json:"opened"`
	Browser    string `json:"browser"`
	ProfileDir string `json:"profile_dir,omitempty"`
	OpenMode   string `json:"open_mode"`
}

type PowerActionsPayload struct {
	CanSuspend  bool `json:"can_suspend"`
	CanRestart  bool `json:"can_restart"`
	CanShutdown bool `json:"can_shutdown"`
}

type FanReadingPayload struct {
	ID    string `json:"id"`
	Label string `json:"label"`
	RPM   int    `json:"rpm"`
}

type FanStatePayload struct {
	Supported     bool                `json:"supported"`
	Controllable  bool                `json:"controllable"`
	SetupRequired bool                `json:"setup_required"`
	Mode          string              `json:"mode"`
	Driver        string              `json:"driver,omitempty"`
	Fans          []FanReadingPayload `json:"fans"`
}

type ThermalSensorPayload struct {
	ID     string  `json:"id"`
	Label  string  `json:"label"`
	TempC  float64 `json:"temp_c"`
	Source string  `json:"source,omitempty"`
}

type ThermalStatePayload struct {
	Available bool                   `json:"available"`
	Sensors   []ThermalSensorPayload `json:"sensors"`
}

type DiskUsagePayload struct {
	Mount      string  `json:"mount"`
	UsedBytes  uint64  `json:"used_bytes"`
	TotalBytes uint64  `json:"total_bytes"`
	Percent    float64 `json:"percent"`
}

type SystemResourcesPayload struct {
	Available        bool               `json:"available"`
	CPUPercent       *float64           `json:"cpu_percent,omitempty"`
	MemoryUsedBytes  uint64             `json:"memory_used_bytes"`
	MemoryTotalBytes uint64             `json:"memory_total_bytes"`
	MemoryPercent    float64            `json:"memory_percent"`
	SwapUsedBytes    uint64             `json:"swap_used_bytes,omitempty"`
	SwapTotalBytes   uint64             `json:"swap_total_bytes,omitempty"`
	DiskUsedBytes    uint64             `json:"disk_used_bytes"`
	DiskTotalBytes   uint64             `json:"disk_total_bytes"`
	DiskPercent      float64            `json:"disk_percent"`
	Disks            []DiskUsagePayload `json:"disks,omitempty"`
	NetRxBytesPerSec *uint64            `json:"net_rx_bytes_per_sec,omitempty"`
	NetTxBytesPerSec *uint64            `json:"net_tx_bytes_per_sec,omitempty"`
	UptimeSec        uint64             `json:"uptime_sec"`
}

type PowerStatePayload struct {
	Available           bool                    `json:"available"`
	ProfileAvailable    bool                    `json:"profile_available"`
	ActiveProfile       string                  `json:"active_profile,omitempty"`
	AvailableProfiles   []string                `json:"available_profiles"`
	PerformanceDegraded string                  `json:"performance_degraded,omitempty"`
	Actions             PowerActionsPayload     `json:"actions"`
	Fan                 FanStatePayload         `json:"fan"`
	Thermal             ThermalStatePayload     `json:"thermal"`
	Resources           *SystemResourcesPayload `json:"resources,omitempty"`
}

type NotificationEventPayload struct {
	ID         string `json:"id"`
	AppName    string `json:"app_name"`
	Summary    string `json:"summary"`
	Body       string `json:"body,omitempty"`
	ReplacesID uint32 `json:"replaces_id,omitempty"`
	Urgency    string `json:"urgency,omitempty"`
	Timestamp  int64  `json:"timestamp"`
}

type DesktopWindowPayload struct {
	ID               string `json:"id"`
	Title            string `json:"title"`
	AppName          string `json:"app_name"`
	DesktopID        string `json:"desktop_id,omitempty"`
	IconID           string `json:"icon_id,omitempty"`
	WorkspaceIndex   int    `json:"workspace_index"`
	MonitorIndex     int    `json:"monitor_index"`
	MonitorName      string `json:"monitor_name,omitempty"`
	Focused          bool   `json:"focused"`
	Minimized        bool   `json:"minimized"`
	DemandsAttention bool   `json:"demands_attention"`
}

type WindowsStatePayload struct {
	Available       bool                   `json:"available"`
	SetupRequired   bool                   `json:"setup_required"`
	SetupHint       string                 `json:"setup_hint,omitempty"`
	BridgeVersion   string                 `json:"bridge_version,omitempty"`
	ActiveWorkspace int                    `json:"active_workspace"`
	WorkspaceCount  int                    `json:"workspace_count"`
	FocusedWindowID string                 `json:"focused_window_id,omitempty"`
	Windows         []DesktopWindowPayload `json:"windows"`
}

type ExtensionParamFieldPayload struct {
	Key         string   `json:"key"`
	Label       string   `json:"label"`
	Type        string   `json:"type"`
	Required    bool     `json:"required,omitempty"`
	Default     string   `json:"default,omitempty"`
	Placeholder string   `json:"placeholder,omitempty"`
	Min         *int     `json:"min,omitempty"`
	Max         *int     `json:"max,omitempty"`
	MaxLength   int      `json:"max_length,omitempty"`
	Options     []string `json:"options,omitempty"`
}

type ExtensionTileActionPayload struct {
	Action       string                       `json:"action"`
	Label        string                       `json:"label"`
	Description  string                       `json:"description,omitempty"`
	Icon         string                       `json:"icon,omitempty"`
	Kind         string                       `json:"kind,omitempty"`
	StateVar     string                       `json:"state_var,omitempty"`
	BadgeVar     string                       `json:"badge_var,omitempty"`
	Accent       string                       `json:"accent,omitempty"`
	Confirm      bool                         `json:"confirm,omitempty"`
	ConfirmTitle string                       `json:"confirm_title,omitempty"`
	ConfirmBody  string                       `json:"confirm_body,omitempty"`
	ParamsSchema []ExtensionParamFieldPayload `json:"params_schema,omitempty"`
}

type ExtensionVariablePayload struct {
	Key   string `json:"key"`
	Label string `json:"label"`
	Type  string `json:"type"`
	Unit  string `json:"unit,omitempty"`
}

type ExtensionInfoPayload struct {
	ID          string                       `json:"id"`
	Name        string                       `json:"name"`
	Version     string                       `json:"version"`
	Status      string                       `json:"status"`
	IconID      string                       `json:"icon_id,omitempty"`
	Actions     []string                     `json:"actions,omitempty"`
	StateTypes  []string                     `json:"state_types,omitempty"`
	TileActions []ExtensionTileActionPayload `json:"tile_actions,omitempty"`
	Variables   []ExtensionVariablePayload   `json:"variables,omitempty"`
	Error       string                       `json:"error,omitempty"`
}

type ExtensionsStatePayload struct {
	Extensions []ExtensionInfoPayload `json:"extensions"`
}

type ExtensionVarsStatePayload struct {
	ExtensionID string            `json:"extension_id"`
	Variables   map[string]string `json:"variables"`
	UpdatedAt   int64             `json:"updated_at"`
}
