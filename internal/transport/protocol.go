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
)

const (
	StatusApproved        = "approved"
	StatusPendingApproval = "pending_approval"
	StatusRejected        = "rejected"
	StatusError           = "error"
)

const ProtocolVersion = "ucp-1"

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
