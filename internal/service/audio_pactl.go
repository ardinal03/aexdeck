package service

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"math"
	"sort"
	"strconv"
	"strings"

	"ubuntu-control-panel/internal/transport"
)

// PactlAudioBackend queries and controls PipeWire/PulseAudio sinks, sources,
// per-app playback streams, and live mic consumers using pactl --format=json.
type PactlAudioBackend struct {
	runCmdFn func(ctx context.Context, name string, args ...string) ([]byte, error)
}

func NewPactlAudioBackend() *PactlAudioBackend {
	return &PactlAudioBackend{
		runCmdFn: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return newCommandWithCLocale(ctx, name, args...).Output()
		},
	}
}

type pactlInfoJSON struct {
	DefaultSinkName   string `json:"default_sink_name"`
	DefaultSourceName string `json:"default_source_name"`
}

type pactlPortJSON struct {
	Name         string `json:"name"`
	Description  string `json:"description"`
	Availability string `json:"availability"`
}

type pactlChannelVolumeJSON struct {
	ValuePercent string `json:"value_percent"`
}

type pactlSinkJSON struct {
	Index       int                               `json:"index"`
	Name        string                            `json:"name"`
	Driver      string                            `json:"driver"`
	Description string                            `json:"description"`
	State       string                            `json:"state"`
	Mute        bool                              `json:"mute"`
	Volume      map[string]pactlChannelVolumeJSON `json:"volume"`
	ActivePort  string                            `json:"active_port"`
	Ports       []pactlPortJSON                   `json:"ports"`
	Properties  map[string]string                 `json:"properties"`
}

type pactlSourceJSON struct {
	Index         int                               `json:"index"`
	Name          string                            `json:"name"`
	Description   string                            `json:"description"`
	State         string                            `json:"state"`
	Mute          bool                              `json:"mute"`
	Volume        map[string]pactlChannelVolumeJSON `json:"volume"`
	MonitorSource string                            `json:"monitor_source"`
	ActivePort    string                            `json:"active_port"`
	Ports         []pactlPortJSON                   `json:"ports"`
	Properties    map[string]string                 `json:"properties"`
}

type pactlSinkInputJSON struct {
	Index      int                               `json:"index"`
	Sink       int                               `json:"sink"`
	Mute       bool                              `json:"mute"`
	Volume     map[string]pactlChannelVolumeJSON `json:"volume"`
	Properties map[string]string                 `json:"properties"`
}

type pactlSourceOutputJSON struct {
	Index      int               `json:"index"`
	Source     int               `json:"source"`
	Properties map[string]string `json:"properties"`
}

func (b *PactlAudioBackend) GetSnapshot(ctx context.Context) (AudioSnapshot, error) {
	infoRaw, err := b.runCmdFn(ctx, "pactl", "--format=json", "info")
	if err != nil {
		return AudioSnapshot{}, fmt.Errorf("pactl info: %w", err)
	}
	sinksRaw, err := b.runCmdFn(ctx, "pactl", "--format=json", "list", "sinks")
	if err != nil {
		return AudioSnapshot{}, fmt.Errorf("pactl list sinks: %w", err)
	}
	sourcesRaw, err := b.runCmdFn(ctx, "pactl", "--format=json", "list", "sources")
	if err != nil {
		return AudioSnapshot{}, fmt.Errorf("pactl list sources: %w", err)
	}
	sinkInputsRaw, err := b.runCmdFn(ctx, "pactl", "--format=json", "list", "sink-inputs")
	if err != nil {
		return AudioSnapshot{}, fmt.Errorf("pactl list sink-inputs: %w", err)
	}
	sourceOutputsRaw, _ := b.runCmdFn(ctx, "pactl", "--format=json", "list", "source-outputs")

	return parsePactlAudioSnapshot(infoRaw, sinksRaw, sourcesRaw, sinkInputsRaw, sourceOutputsRaw)
}

func parsePactlAudioSnapshot(
	infoRaw, sinksRaw, sourcesRaw, sinkInputsRaw, sourceOutputsRaw []byte,
) (AudioSnapshot, error) {
	var info pactlInfoJSON
	if err := json.Unmarshal(infoRaw, &info); err != nil {
		return AudioSnapshot{}, fmt.Errorf("parse pactl info: %w", err)
	}

	var rawSinks []pactlSinkJSON
	if len(sinksRaw) > 0 {
		if err := json.Unmarshal(sinksRaw, &rawSinks); err != nil {
			return AudioSnapshot{}, fmt.Errorf("parse pactl sinks: %w", err)
		}
	}

	var rawSources []pactlSourceJSON
	if len(sourcesRaw) > 0 {
		if err := json.Unmarshal(sourcesRaw, &rawSources); err != nil {
			return AudioSnapshot{}, fmt.Errorf("parse pactl sources: %w", err)
		}
	}

	var rawSinkInputs []pactlSinkInputJSON
	if len(sinkInputsRaw) > 0 {
		if err := json.Unmarshal(sinkInputsRaw, &rawSinkInputs); err != nil {
			return AudioSnapshot{}, fmt.Errorf("parse pactl sink-inputs: %w", err)
		}
	}

	var rawSourceOutputs []pactlSourceOutputJSON
	if len(sourceOutputsRaw) > 0 {
		_ = json.Unmarshal(sourceOutputsRaw, &rawSourceOutputs)
	}

	defaultSink := strings.TrimSpace(info.DefaultSinkName)
	defaultSource := strings.TrimSpace(info.DefaultSourceName)

	sinkIndexToName := make(map[int]string, len(rawSinks))
	for _, s := range rawSinks {
		sinkIndexToName[s.Index] = s.Name
	}

	var sinks []transport.AudioSinkPayload
	nonNullCount := 0
	for _, s := range rawSinks {
		if !isNullAudioDevice(s.Name, s.Driver) {
			nonNullCount++
		}
	}

	for _, s := range rawSinks {
		if nonNullCount > 0 && isNullAudioDevice(s.Name, s.Driver) {
			continue
		}
		if s.Name != defaultSink && isActivePortUnavailable(s.ActivePort, s.Ports) {
			continue
		}
		desc := strings.TrimSpace(s.Description)
		if desc == "" {
			desc = s.Name
		}
		sinks = append(sinks, transport.AudioSinkPayload{
			Index:       s.Index,
			Name:        s.Name,
			Description: desc,
			DeviceType:  classifyAudioOutputType(s.Name, desc, s.ActivePort, s.Properties),
			Volume:      parsePactlVolumePercent(s.Volume),
			Muted:       s.Mute,
			IsDefault:   s.Name == defaultSink,
			State:       strings.TrimSpace(s.State),
		})
	}
	sort.Slice(sinks, func(i, j int) bool {
		if sinks[i].IsDefault != sinks[j].IsDefault {
			return sinks[i].IsDefault
		}
		di, dj := strings.ToLower(sinks[i].Description), strings.ToLower(sinks[j].Description)
		if di != dj {
			return di < dj
		}
		return sinks[i].Index < sinks[j].Index
	})

	var sources []transport.AudioSourcePayload
	var micVolume int
	var micMuted bool
	micAvailable := false

	monitorSourceIndices := make(map[int]bool)
	for _, src := range rawSources {
		if isMonitorAudioSource(src.Name, src.MonitorSource, src.Properties) {
			monitorSourceIndices[src.Index] = true
			continue
		}
		if src.Name != defaultSource && isActivePortUnavailable(src.ActivePort, src.Ports) {
			continue
		}
		desc := strings.TrimSpace(src.Description)
		if desc == "" {
			desc = src.Name
		}
		vol := parsePactlVolumePercent(src.Volume)
		isDef := src.Name == defaultSource
		sources = append(sources, transport.AudioSourcePayload{
			Index:       src.Index,
			Name:        src.Name,
			Description: desc,
			DeviceType:  classifyAudioInputType(src.Name, desc, src.Properties),
			Volume:      vol,
			Muted:       src.Mute,
			IsDefault:   isDef,
		})
		if isDef {
			micVolume = vol
			micMuted = src.Mute
			micAvailable = true
		}
	}
	if !micAvailable && len(sources) > 0 {
		// Default source might have been a monitor; fall back to first physical mic for display.
		micVolume = sources[0].Volume
		micMuted = sources[0].Muted
		micAvailable = true
		defaultSource = sources[0].Name
		sources[0].IsDefault = true
	}
	sort.Slice(sources, func(i, j int) bool {
		if sources[i].IsDefault != sources[j].IsDefault {
			return sources[i].IsDefault
		}
		di, dj := strings.ToLower(sources[i].Description), strings.ToLower(sources[j].Description)
		if di != dj {
			return di < dj
		}
		return sources[i].Index < sources[j].Index
	})

	var appStreams []transport.AudioAppStreamPayload
	for _, si := range rawSinkInputs {
		if strings.EqualFold(strings.TrimSpace(si.Properties["media.role"]), "event") {
			continue
		}
		appName := strings.TrimSpace(si.Properties["application.name"])
		binary := strings.TrimSpace(si.Properties["application.process.binary"])
		if appName == "" {
			appName = binary
		}
		if appName == "" {
			appName = "Application"
		}
		streamName := strings.TrimSpace(si.Properties["media.name"])
		if strings.EqualFold(streamName, appName) {
			streamName = ""
		}
		appStreams = append(appStreams, transport.AudioAppStreamPayload{
			ID:         si.Index,
			AppName:    appName,
			StreamName: streamName,
			Binary:     binary,
			SinkIndex:  si.Sink,
			SinkName:   sinkIndexToName[si.Sink],
			Volume:     parsePactlVolumePercent(si.Volume),
			Muted:      si.Mute,
		})
	}
	sort.Slice(appStreams, func(i, j int) bool {
		ai, aj := strings.ToLower(appStreams[i].AppName), strings.ToLower(appStreams[j].AppName)
		if ai != aj {
			return ai < aj
		}
		return appStreams[i].ID < appStreams[j].ID
	})

	var recordingIDs []int
	var micActiveApps []string
	seenMicApps := make(map[string]bool)
	for _, so := range rawSourceOutputs {
		if monitorSourceIndices[so.Source] || isIgnoredSourceOutput(so.Properties) {
			continue
		}
		recordingIDs = append(recordingIDs, so.Index)
		name := strings.TrimSpace(so.Properties["application.name"])
		if name == "" {
			name = strings.TrimSpace(so.Properties["application.process.binary"])
		}
		if name == "" {
			name = "App"
		}
		key := strings.ToLower(name)
		if !seenMicApps[key] {
			seenMicApps[key] = true
			micActiveApps = append(micActiveApps, name)
		}
	}
	sort.Strings(micActiveApps)

	return AudioSnapshot{
		DefaultSinkName:   defaultSink,
		DefaultSourceName: defaultSource,
		MicVolume:         micVolume,
		MicMuted:          micMuted,
		MicAvailable:      micAvailable,
		MicActiveApps:     micActiveApps,
		RecordingOutputIDs: recordingIDs,
		Sinks:             sinks,
		Sources:           sources,
		AppStreams:        appStreams,
	}, nil
}

func isActivePortUnavailable(activePort string, ports []pactlPortJSON) bool {
	if len(ports) == 0 {
		return false
	}
	active := strings.TrimSpace(activePort)
	if active != "" {
		for _, p := range ports {
			if p.Name == active {
				return strings.EqualFold(strings.TrimSpace(p.Availability), "not available")
			}
		}
	}
	allUnavailable := true
	for _, p := range ports {
		if !strings.EqualFold(strings.TrimSpace(p.Availability), "not available") {
			allUnavailable = false
			break
		}
	}
	return allUnavailable
}

func isNullAudioDevice(name, driver string) bool {
	nl := strings.ToLower(strings.TrimSpace(name))
	dl := strings.ToLower(strings.TrimSpace(driver))
	return strings.Contains(nl, "auto_null") || strings.Contains(dl, "null-sink")
}

func isMonitorAudioSource(name, monitorSource string, props map[string]string) bool {
	if strings.TrimSpace(monitorSource) != "" {
		return true
	}
	if strings.HasSuffix(strings.ToLower(strings.TrimSpace(name)), ".monitor") {
		return true
	}
	if strings.EqualFold(strings.TrimSpace(props["device.class"]), "monitor") {
		return true
	}
	return false
}

func isIgnoredSourceOutput(props map[string]string) bool {
	appID := strings.ToLower(strings.TrimSpace(props["application.id"]))
	switch appID {
	case "org.pulseaudio.pavucontrol", "org.gnome.settings", "org.gnome.controlcenter":
		return true
	}
	mediaName := strings.ToLower(strings.TrimSpace(props["media.name"]))
	if strings.Contains(mediaName, "peak detect") || strings.Contains(mediaName, "peak-detect") {
		return true
	}
	appName := strings.ToLower(strings.TrimSpace(props["application.name"]))
	if appName == "pavucontrol" || appName == "pulseaudio volume control" {
		return true
	}
	if strings.EqualFold(strings.TrimSpace(props["stream.is-live"]), "false") {
		return true
	}
	return false
}

func classifyAudioOutputType(name, desc, activePort string, props map[string]string) string {
	combined := strings.ToLower(name + " " + desc + " " + activePort + " " + props["device.icon_name"] + " " + props["device.bus"])
	switch {
	case strings.Contains(combined, "bluez") || strings.Contains(combined, "bluetooth"):
		return "bluetooth"
	case strings.Contains(combined, "hdmi") || strings.Contains(combined, "displayport"):
		return "hdmi"
	case strings.Contains(combined, "usb"):
		return "usb"
	case strings.Contains(combined, "headphone") || strings.Contains(combined, "headset") || strings.Contains(combined, "earbud"):
		return "headphones"
	default:
		return "speaker"
	}
}

func classifyAudioInputType(name, desc string, props map[string]string) string {
	combined := strings.ToLower(name + " " + desc + " " + props["device.bus"])
	switch {
	case strings.Contains(combined, "bluez") || strings.Contains(combined, "bluetooth"):
		return "bluetooth"
	case strings.Contains(combined, "usb"):
		return "usb"
	default:
		return "mic"
	}
}

func parsePactlVolumePercent(channels map[string]pactlChannelVolumeJSON) int {
	if len(channels) == 0 {
		return 0
	}
	sum := 0
	count := 0
	for _, ch := range channels {
		raw := strings.TrimSpace(strings.TrimSuffix(strings.TrimSpace(ch.ValuePercent), "%"))
		if val, err := strconv.Atoi(raw); err == nil {
			sum += val
			count++
		}
	}
	if count == 0 {
		return 0
	}
	avg := int(math.Round(float64(sum) / float64(count)))
	return clampVolume(avg)
}

func (b *PactlAudioBackend) SetDefaultSink(ctx context.Context, sinkName string) error {
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-default-sink", sinkName)
	return err
}

func (b *PactlAudioBackend) MoveSinkInput(ctx context.Context, streamID int, sinkName string) error {
	_, err := b.runCmdFn(ctx, "pactl", "--", "move-sink-input", strconv.Itoa(streamID), sinkName)
	return err
}

func (b *PactlAudioBackend) SetDefaultSource(ctx context.Context, sourceName string) error {
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-default-source", sourceName)
	return err
}

func (b *PactlAudioBackend) MoveSourceOutput(ctx context.Context, outputID int, sourceName string) error {
	_, err := b.runCmdFn(ctx, "pactl", "--", "move-source-output", strconv.Itoa(outputID), sourceName)
	return err
}

func (b *PactlAudioBackend) SetSourceVolume(ctx context.Context, sourceName string, percent int) error {
	target := strings.TrimSpace(sourceName)
	if target == "" {
		target = "@DEFAULT_SOURCE@"
	}
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-source-volume", target, fmt.Sprintf("%d%%", clampVolume(percent)))
	return err
}

func (b *PactlAudioBackend) SetSourceMute(ctx context.Context, sourceName string, muted bool) error {
	target := strings.TrimSpace(sourceName)
	if target == "" {
		target = "@DEFAULT_SOURCE@"
	}
	val := "0"
	if muted {
		val = "1"
	}
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-source-mute", target, val)
	return err
}

func (b *PactlAudioBackend) SetSinkInputVolume(ctx context.Context, streamID int, percent int) error {
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-sink-input-volume", strconv.Itoa(streamID), fmt.Sprintf("%d%%", clampVolume(percent)))
	return err
}

func (b *PactlAudioBackend) SetSinkInputMute(ctx context.Context, streamID int, muted bool) error {
	val := "0"
	if muted {
		val = "1"
	}
	_, err := b.runCmdFn(ctx, "pactl", "--", "set-sink-input-mute", strconv.Itoa(streamID), val)
	return err
}

func (b *PactlAudioBackend) Subscribe(ctx context.Context, onEvent func()) error {
	subCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	cmd := newPactlCommand(subCtx, "subscribe")
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}

	scanner := bufio.NewScanner(stdout)
	scanner.Buffer(make([]byte, 0, 16*1024), 256*1024)
	for scanner.Scan() {
		line := strings.ToLower(scanner.Text())
		if strings.Contains(line, " on sink") ||
			strings.Contains(line, " on source") ||
			strings.Contains(line, " on server") ||
			strings.Contains(line, " on card") {
			onEvent()
		}
	}

	cancel()
	waitErr := cmd.Wait()
	if ctx.Err() != nil {
		return ctx.Err()
	}
	if scanErr := scanner.Err(); scanErr != nil {
		return scanErr
	}
	return waitErr
}
