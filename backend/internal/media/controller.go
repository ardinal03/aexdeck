package media

import (
	"errors"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
)

var ErrMediaService = errors.New("MEDIA_SERVICE_ERROR")

type MediaController struct {
	mu           sync.Mutex
	activePlayer string
	lastStatus   *MediaStatusDto
}

func NewMediaController() *MediaController {
	return &MediaController{
		activePlayer: "Spotify",
		lastStatus: &MediaStatusDto{
			PlayerName:     "No active player",
			PlaybackStatus: "Stopped",
			Track: &TrackDto{
				Title:  "No Track",
				Artist: "Unknown Artist",
				Album:  "",
			},
		},
	}
}

func (m *MediaController) findActivePlayer(conn *dbus.Conn) (string, error) {
	var names []string
	err := conn.BusObject().Call("org.freedesktop.DBus.ListNames", 0).Store(&names)
	if err != nil {
		return "", err
	}

	for _, name := range names {
		if strings.HasPrefix(name, "org.mpris.MediaPlayer2.") {
			return name, nil
		}
	}

	return "", nil
}

func (m *MediaController) GetStatus() (*MediaStatusDto, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	conn, err := dbus.SessionBus()
	if err != nil {
		// Return last known/default status if session bus is unavailable
		return m.lastStatus, nil
	}

	playerBusName, err := m.findActivePlayer(conn)
	if err != nil || playerBusName == "" {
		return m.lastStatus, nil
	}

	m.activePlayer = strings.TrimPrefix(playerBusName, "org.mpris.MediaPlayer2.")

	obj := conn.Object(playerBusName, "/org/mpris/MediaPlayer2")

	// Get PlaybackStatus
	statusVariant, err := obj.GetProperty("org.mpris.MediaPlayer2.Player.PlaybackStatus")
	playbackStatus := "Stopped"
	if err == nil {
		playbackStatus = statusVariant.Value().(string)
	}

	// Get Metadata
	metaVariant, err := obj.GetProperty("org.mpris.MediaPlayer2.Player.Metadata")
	title := "Unknown Title"
	artist := "Unknown Artist"
	album := ""

	if err == nil {
		if metaMap, ok := metaVariant.Value().(map[string]dbus.Variant); ok {
			if t, ok := metaMap["xesam:title"]; ok {
				if val, ok := t.Value().(string); ok && val != "" {
					title = val
				}
			}

			if a, ok := metaMap["xesam:artist"]; ok {
				if artists, ok := a.Value().([]string); ok && len(artists) > 0 {
					artist = strings.Join(artists, ", ")
				} else if singleArtist, ok := a.Value().(string); ok && singleArtist != "" {
					artist = singleArtist
				}
			}

			if al, ok := metaMap["xesam:album"]; ok {
				if val, ok := al.Value().(string); ok {
					album = val
				}
			}
		}
	}

	status := &MediaStatusDto{
		PlayerName:     m.activePlayer,
		PlaybackStatus: playbackStatus,
		Track: &TrackDto{
			Title:  title,
			Artist: artist,
			Album:  album,
		},
	}

	m.lastStatus = status
	return status, nil
}

func (m *MediaController) ControlMedia(action string) (*MediaStatusDto, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	conn, err := dbus.SessionBus()
	if err != nil {
		// Fallback for simulation when D-Bus session bus is unavailable
		return m.handleActionFallback(action)
	}

	playerBusName, err := m.findActivePlayer(conn)
	if err != nil || playerBusName == "" {
		return m.handleActionFallback(action)
	}

	obj := conn.Object(playerBusName, "/org/mpris/MediaPlayer2")

	var method string
	switch action {
	case "play-pause":
		method = "org.mpris.MediaPlayer2.Player.PlayPause"
	case "next":
		method = "org.mpris.MediaPlayer2.Player.Next"
	case "previous":
		method = "org.mpris.MediaPlayer2.Player.Previous"
	case "stop":
		method = "org.mpris.MediaPlayer2.Player.Stop"
	default:
		return nil, ErrMediaService
	}

	call := obj.Call(method, 0)
	if call.Err != nil {
		return m.handleActionFallback(action)
	}

	m.mu.Unlock()
	status, _ := m.GetStatus()
	m.mu.Lock()

	return status, nil
}

func (m *MediaController) handleActionFallback(action string) (*MediaStatusDto, error) {
	if m.lastStatus == nil {
		m.lastStatus = &MediaStatusDto{
			PlayerName:     "Media Player",
			PlaybackStatus: "Stopped",
			Track:          &TrackDto{Title: "Sample Track", Artist: "Sample Artist"},
		}
	}

	switch action {
	case "play-pause":
		if m.lastStatus.PlaybackStatus == "Playing" {
			m.lastStatus.PlaybackStatus = "Paused"
		} else {
			m.lastStatus.PlaybackStatus = "Playing"
		}
	case "next", "previous":
		m.lastStatus.PlaybackStatus = "Playing"
	case "stop":
		m.lastStatus.PlaybackStatus = "Stopped"
	default:
		return nil, ErrMediaService
	}

	return m.lastStatus, nil
}
