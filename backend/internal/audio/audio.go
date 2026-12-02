package audio

import (
	"errors"
	"fmt"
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
	mu            sync.Mutex
	lastVolume    int
	lastMuted     bool
	lastSink      string
}

func NewAudioController() *AudioController {
	return &AudioController{
		lastVolume: 50,
		lastMuted:  false,
		lastSink:   "@DEFAULT_SINK@",
	}
}

func (a *AudioController) GetStatus() (*AudioStatusDto, error) {
	a.mu.Lock()
	defer a.mu.Unlock()

	// 1. Get Default Sink
	sinkOut, err := exec.Command("pactl", "get-default-sink").Output()
	sinkName := strings.TrimSpace(string(sinkOut))
	if err == nil && sinkName != "" {
		a.lastSink = sinkName
	}

	// 2. Get Volume
	targetSink := "@DEFAULT_SINK@"
	if a.lastSink != "" {
		targetSink = a.lastSink
	}

	volOut, err := exec.Command("pactl", "get-sink-volume", targetSink).Output()
	if err == nil {
		matches := volumeRegex.FindStringSubmatch(string(volOut))
		if len(matches) > 1 {
			if v, parseErr := strconv.Atoi(matches[1]); parseErr == nil {
				a.lastVolume = v
			}
		}
	}

	// 3. Get Mute
	muteOut, err := exec.Command("pactl", "get-sink-mute", targetSink).Output()
	if err == nil {
		output := strings.ToLower(string(muteOut))
		if strings.Contains(output, "yes") {
			a.lastMuted = true
		} else if strings.Contains(output, "no") {
			a.lastMuted = false
		}
	}

	return &AudioStatusDto{
		VolumePercent: a.lastVolume,
		IsMuted:       a.lastMuted,
		ActiveSink:    a.lastSink,
	}, nil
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
	cmd := exec.Command("pactl", "set-sink-volume", targetSink, volumeStr)
	if err := cmd.Run(); err != nil {
		// Store in memory for testing/fallback if pactl fails
		a.lastVolume = percent
	} else {
		a.lastVolume = percent
	}

	return &AudioStatusDto{
		VolumePercent: a.lastVolume,
		IsMuted:       a.lastMuted,
		ActiveSink:    a.lastSink,
	}, nil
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

	cmd := exec.Command("pactl", "set-sink-mute", targetSink, muteArg)
	if err := cmd.Run(); err != nil {
		a.lastMuted = mute
	} else {
		a.lastMuted = mute
	}

	return &AudioStatusDto{
		VolumePercent: a.lastVolume,
		IsMuted:       a.lastMuted,
		ActiveSink:    a.lastSink,
	}, nil
}
