package media

import (
	"errors"
	"fmt"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
)

var ErrMediaService = errors.New("MEDIA_SERVICE_ERROR")

type MediaController struct {
	mu           sync.Mutex
	activePlayer string
}

func NewMediaController() *MediaController { return &MediaController{} }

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
		return nil, fmt.Errorf("%w: desktop session bus unavailable: %v", ErrMediaService, err)
	}

	playerBusName, err := m.findActivePlayer(conn)
	if err != nil {
		return nil, fmt.Errorf("%w: cannot list MPRIS players: %v", ErrMediaService, err)
	}
	if playerBusName == "" {
		return nil, fmt.Errorf("%w: no active MPRIS player", ErrMediaService)
	}

	m.activePlayer = strings.TrimPrefix(playerBusName, "org.mpris.MediaPlayer2.")

	obj := conn.Object(playerBusName, "/org/mpris/MediaPlayer2")

	// Get PlaybackStatus
	statusVariant, err := obj.GetProperty("org.mpris.MediaPlayer2.Player.PlaybackStatus")
	if err != nil {
		return nil, fmt.Errorf("%w: unable to read playback status: %v", ErrMediaService, err)
	}
	playbackStatus, ok := statusVariant.Value().(string)
	if !ok || playbackStatus == "" {
		return nil, fmt.Errorf("%w: invalid playback status value", ErrMediaService)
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

	return status, nil
}

func (m *MediaController) ControlMedia(action string) (*MediaStatusDto, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	conn, err := dbus.SessionBus()
	if err != nil {
		return nil, fmt.Errorf("%w: desktop session bus unavailable: %v", ErrMediaService, err)
	}

	playerBusName, err := m.findActivePlayer(conn)
	if err != nil {
		return nil, fmt.Errorf("%w: cannot list MPRIS players: %v", ErrMediaService, err)
	}
	if playerBusName == "" {
		return nil, fmt.Errorf("%w: no active MPRIS player", ErrMediaService)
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
		return nil, fmt.Errorf("%w: MPRIS control failed: %v", ErrMediaService, call.Err)
	}

	m.mu.Unlock()
	status, err := m.GetStatus()
	m.mu.Lock()
	if err != nil {
		return nil, fmt.Errorf("%w: MPRIS control succeeded but status refresh failed: %v", ErrMediaService, err)
	}
	return status, nil
}
