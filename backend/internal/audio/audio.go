package audio

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"regexp"
	"strconv"
	"strings"
	"sync"
)

var (
	ErrInvalidVolumeRange = errors.New("INVALID_PARAMETER")
	ErrAudioService       = errors.New("AUDIO_SERVICE_ERROR")
)

var (
	volumeRegex = regexp.MustCompile(`(\d+)%`)
)

type AudioController struct {
	mu         sync.Mutex
	lastVolume int
	lastMuted  bool
	lastSink   string
}

func NewAudioController() *AudioController {
	return &AudioController{
		lastVolume: 50,
		lastMuted:  false,
		lastSink:   "@DEFAULT_SINK@",
	}
}

func (a *AudioController) desktopCommand(name string, args ...string) *exec.Cmd {
	cmd := exec.Command(name, args...)
	cmd.Env = os.Environ()
	if runtimeDir := os.Getenv("XDG_RUNTIME_DIR"); runtimeDir != "" {
		cmd.Env = append(cmd.Env, "XDG_RUNTIME_DIR="+runtimeDir)
	}
	if bus := os.Getenv("DBUS_SESSION_BUS_ADDRESS"); bus != "" {
		cmd.Env = append(cmd.Env, "DBUS_SESSION_BUS_ADDRESS="+bus)
	}
	return cmd
}

func (a *AudioController) readStatusLocked() (*AudioStatusDto, error) {
	sinkOut, err := a.desktopCommand("pactl", "get-default-sink").Output()
	if err != nil {
		return nil, fmt.Errorf("%w: PulseAudio desktop session unavailable: %v", ErrAudioService, err)
	}
	sinkName := strings.TrimSpace(string(sinkOut))
	if sinkName == "" {
		return nil, fmt.Errorf("%w: no default PulseAudio sink", ErrAudioService)
	}
	a.lastSink = sinkName

	volOut, err := a.desktopCommand("pactl", "get-sink-volume", sinkName).Output()
	if err != nil {
		return nil, fmt.Errorf("%w: unable to read sink volume: %v", ErrAudioService, err)
	}
	matches := volumeRegex.FindStringSubmatch(string(volOut))
	if len(matches) < 2 {
		return nil, fmt.Errorf("%w: invalid volume response", ErrAudioService)
	}
	volume, err := strconv.Atoi(matches[1])
	if err != nil {
		return nil, fmt.Errorf("%w: invalid volume response", ErrAudioService)
	}
	a.lastVolume = volume

	muteOut, err := a.desktopCommand("pactl", "get-sink-mute", sinkName).Output()
	if err != nil {
		return nil, fmt.Errorf("%w: unable to read sink mute state: %v", ErrAudioService, err)
	}
	muteText := strings.ToLower(string(muteOut))
	switch {
	case strings.Contains(muteText, "yes"):
		a.lastMuted = true
	case strings.Contains(muteText, "no"):
		a.lastMuted = false
	default:
		return nil, fmt.Errorf("%w: invalid mute response", ErrAudioService)
	}
	return &AudioStatusDto{VolumePercent: a.lastVolume, IsMuted: a.lastMuted, ActiveSink: a.lastSink}, nil
}

func (a *AudioController) GetStatus() (*AudioStatusDto, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.readStatusLocked()
}

func (a *AudioController) SetVolume(percent int) (*AudioStatusDto, error) {
	if percent < 0 || percent > 100 {
		return nil, ErrInvalidVolumeRange
	}

	a.mu.Lock()
	defer a.mu.Unlock()

	targetSink := "@DEFAULT_SINK@"
	if a.lastSink != "" {
		targetSink = a.lastSink
	}

	volumeStr := fmt.Sprintf("%d%%", percent)
	cmd := a.desktopCommand("pactl", "set-sink-volume", targetSink, volumeStr)
	if err := cmd.Run(); err != nil {
		return nil, fmt.Errorf("%w: unable to set volume in desktop session: %v", ErrAudioService, err)
	}
	a.lastVolume = percent

	return a.readStatusLocked()
}

func (a *AudioController) SetMute(mute bool) (*AudioStatusDto, error) {
	a.mu.Lock()
	defer a.mu.Unlock()

	targetSink := "@DEFAULT_SINK@"
	if a.lastSink != "" {
		targetSink = a.lastSink
	}

	muteArg := "0"
	if mute {
		muteArg = "1"
	}

	cmd := a.desktopCommand("pactl", "set-sink-mute", targetSink, muteArg)
	if err := cmd.Run(); err != nil {
		return nil, fmt.Errorf("%w: unable to set mute in desktop session: %v", ErrAudioService, err)
	}
	a.lastMuted = mute

	return a.readStatusLocked()
}
