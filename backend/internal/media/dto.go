package media

type MediaStatusDto struct {
	PlayerName     string    `json:"player_name"`
	PlaybackStatus string    `json:"playback_status"`
	Track          *TrackDto `json:"track,omitempty"`
}

type TrackDto struct {
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album,omitempty"`
}
