package audio

type AudioStatusDto struct {
	VolumePercent int    `json:"volume_percent"`
	IsMuted       bool   `json:"is_muted"`
	ActiveSink    string `json:"active_sink,omitempty"`
}

type SetVolumeRequest struct {
	VolumePercent int `json:"volume_percent"`
}

type SetMuteRequest struct {
	Mute bool `json:"mute"`
}
