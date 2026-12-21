package service

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"aexdeck/internal/extmanager"
)

func executeMacroWithVolume(action, macroID string, params json.RawMessage, volumeCtrl *VolumeController) (string, error) {
	return executeMacroWithControllers(action, macroID, params, volumeCtrl, nil)
}

type volumeSetParams struct {
	Volume *int `json:"volume"`
}

type volumeSetMuteParams struct {
	Muted *bool `json:"muted"`
}

type mediaSeekRelativeParams struct {
	OffsetUs *int64 `json:"offset_us"`
}

type mediaSelectPlayerParams struct {
	PlayerID string `json:"player_id"`
}

type mediaGetArtworkParams struct {
	ArtworkID string `json:"artwork_id"`
}

type displaySetBrightnessParams struct {
	DisplayID  string `json:"display_id"`
	Target     string `json:"target"`
	Brightness *int   `json:"brightness"`
}

type displaySetNightLightParams struct {
	Enabled     *bool `json:"enabled,omitempty"`
	Temperature *int  `json:"temperature,omitempty"`
}

type appGetIconParams struct {
	IconID string `json:"icon_id"`
}

type appLaunchParams struct {
	DesktopID string `json:"desktop_id"`
}

type audioSetDefaultSinkParams struct {
	SinkName    string `json:"sink_name"`
	MoveStreams *bool  `json:"move_streams,omitempty"`
}

type audioSetDefaultSourceParams struct {
	SourceName  string `json:"source_name"`
	MoveStreams *bool  `json:"move_streams,omitempty"`
}

type audioSetMicVolumeParams struct {
	Volume *int `json:"volume"`
}

type audioSetMicMuteParams struct {
	Muted *bool `json:"muted"`
}

type audioSetAppVolumeParams struct {
	StreamID *int `json:"stream_id"`
	Volume   *int `json:"volume"`
}

type audioSetAppMuteParams struct {
	StreamID *int  `json:"stream_id"`
	Muted    *bool `json:"muted"`
}

type audioMoveAppSinkParams struct {
	StreamID *int   `json:"stream_id"`
	SinkName string `json:"sink_name"`
}

type webOpenURLParams struct {
	URL        string `json:"url"`
	ProfileDir string `json:"profile_dir"`
	OpenMode   string `json:"open_mode"`
}

type powerSetProfileParams struct {
	Profile string `json:"profile"`
}

type fanSetModeParams struct {
	Mode string `json:"mode"`
}

type windowFocusParams struct {
	WindowID string `json:"window_id"`
}

type macroControllers struct {
	volume         *VolumeController
	media          *MediaController
	display        *DisplayController
	battery        *BatteryController
	apps           *AppsController
	audio          *AudioController
	web            *WebController
	power          *PowerController
	windows        *WindowsController
	extDispatch    func(ctx context.Context, action, macroID string, params json.RawMessage) (string, error)
	extResolveIcon func(iconID string) (string, bool)
}

func executeMacroWithControllers(
	action, macroID string,
	params json.RawMessage,
	volumeCtrl *VolumeController,
	mediaCtrl *MediaController,
) (string, error) {
	return executeMacroWithServices(action, macroID, params, macroControllers{
		volume: volumeCtrl,
		media:  mediaCtrl,
	})
}

func executeMacroWithAllControllers(
	action, macroID string,
	params json.RawMessage,
	volumeCtrl *VolumeController,
	mediaCtrl *MediaController,
	displayCtrl *DisplayController,
) (string, error) {
	return executeMacroWithServices(action, macroID, params, macroControllers{
		volume:  volumeCtrl,
		media:   mediaCtrl,
		display: displayCtrl,
	})
}

func dispatchExtensionFallback(
	ctx context.Context,
	ctrls macroControllers,
	extName, action, macroID string,
	params json.RawMessage,
) (string, error) {
	if ctrls.extDispatch != nil {
		out, err := ctrls.extDispatch(ctx, action, macroID, params)
		if errors.Is(err, extmanager.ErrActionNotFound) {
			return "", fmt.Errorf("%s extension is not installed", extName)
		}
		return out, err
	}
	return "", fmt.Errorf("%s controller unavailable", extName)
}

func executeMacroWithServices(
	action, macroID string,
	params json.RawMessage,
	ctrls macroControllers,
) (string, error) {
	volumeCtrl := ctrls.volume
	mediaCtrl := ctrls.media
	displayCtrl := ctrls.display
	batteryCtrl := ctrls.battery
	appsCtrl := ctrls.apps
	audioCtrl := ctrls.audio
	webCtrl := ctrls.web
	powerCtrl := ctrls.power
	windowsCtrl := ctrls.windows
	if strings.TrimSpace(macroID) == "" {
		return "", fmt.Errorf("macro_id is required")
	}

	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()

	switch strings.TrimSpace(action) {
	case "lock_screen":
		if err := lockScreen(ctx); err != nil {
			if ctx.Err() != nil {
				return "", fmt.Errorf("macro action timed out")
			}
			return "", fmt.Errorf("macro action failed: %w", err)
		}
		return fmt.Sprintf("Executed allowlisted action %s", action), nil

	case "volume_get":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		state := volumeCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_set":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		var req volumeSetParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid volume_set params: %w", err)
		}
		if req.Volume == nil {
			return "", fmt.Errorf("invalid volume_set params: volume is required")
		}
		state, err := volumeCtrl.SetVolume(ctx, *req.Volume)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_toggle_mute":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		state, err := volumeCtrl.ToggleMute(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "volume_set_mute":
		if volumeCtrl == nil {
			return "", fmt.Errorf("volume controller unavailable")
		}
		var req volumeSetMuteParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid volume_set_mute params: %w", err)
		}
		if req.Muted == nil {
			return "", fmt.Errorf("invalid volume_set_mute params: muted is required")
		}
		state, err := volumeCtrl.SetMute(ctx, *req.Muted)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_get":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		state := mediaCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_play_pause":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		state, err := mediaCtrl.PlayPause(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_next":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		state, err := mediaCtrl.Next(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_previous":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		state, err := mediaCtrl.Previous(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_seek_relative":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		var req mediaSeekRelativeParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid media_seek_relative params: %w", err)
		}
		if req.OffsetUs == nil {
			return "", fmt.Errorf("invalid media_seek_relative params: offset_us is required")
		}
		if *req.OffsetUs < -mediaMaxSeekOffsetUs || *req.OffsetUs > mediaMaxSeekOffsetUs {
			return "", fmt.Errorf("invalid media_seek_relative params: offset_us out of bounds")
		}
		state, err := mediaCtrl.SeekRelative(ctx, *req.OffsetUs)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_select_player":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		var req mediaSelectPlayerParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid media_select_player params: %w", err)
		}
		state, err := mediaCtrl.SelectPlayer(ctx, req.PlayerID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "media_get_artwork":
		if mediaCtrl == nil {
			return "", fmt.Errorf("media controller unavailable")
		}
		var req mediaGetArtworkParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid media_get_artwork params: %w", err)
		}
		art, err := mediaCtrl.GetArtwork(ctx, req.ArtworkID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(art)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "display_get":
		if displayCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "display", "display_get", macroID, params)
		}
		state := displayCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "display_refresh":
		if displayCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "display", "display_refresh", macroID, params)
		}
		state := displayCtrl.Refresh(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "display_set_brightness":
		if displayCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "display", "display_set_brightness", macroID, params)
		}
		var req displaySetBrightnessParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid display_set_brightness params: %w", err)
		}
		if req.Brightness == nil {
			return "", fmt.Errorf("invalid display_set_brightness params: brightness is required")
		}
		state, err := displayCtrl.SetBrightness(ctx, req.DisplayID, req.Target, *req.Brightness)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "display_set_night_light":
		if displayCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "display", "display_set_night_light", macroID, params)
		}
		var req displaySetNightLightParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid display_set_night_light params: %w", err)
		}
		state, err := displayCtrl.SetNightLight(ctx, req.Enabled, req.Temperature)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "battery_get":
		if batteryCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "battery", "battery_get", macroID, params)
		}
		state := batteryCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "battery_refresh":
		if batteryCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "battery", "battery_refresh", macroID, params)
		}
		state := batteryCtrl.Refresh(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "apps_list":
		if appsCtrl == nil {
			return "", fmt.Errorf("apps controller unavailable")
		}
		catalog, err := appsCtrl.GetCatalog(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(catalog)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "apps_refresh":
		if appsCtrl == nil {
			return "", fmt.Errorf("apps controller unavailable")
		}
		catalog, err := appsCtrl.Refresh(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(catalog)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "app_get_icon":
		if appsCtrl == nil {
			return "", fmt.Errorf("apps controller unavailable")
		}
		var req appGetIconParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid app_get_icon params: %w", err)
		}
		icon, err := appsCtrl.GetIcon(ctx, req.IconID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(icon)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "ext_get_icon":
		if appsCtrl == nil || ctrls.extResolveIcon == nil {
			return "", fmt.Errorf("extension icon resolver unavailable")
		}
		var req appGetIconParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid ext_get_icon params: %w", err)
		}
		iconPath, ok := ctrls.extResolveIcon(req.IconID)
		if !ok {
			return "", fmt.Errorf("extension icon %q not found", req.IconID)
		}
		icon, err := appsCtrl.GetIconByPath(ctx, req.IconID, iconPath)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(icon)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "app_launch":
		if appsCtrl == nil {
			return "", fmt.Errorf("apps controller unavailable")
		}
		var req appLaunchParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid app_launch params: %w", err)
		}
		res, err := appsCtrl.Launch(ctx, req.DesktopID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(res)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_get":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		state := audioCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_refresh":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		state := audioCtrl.Refresh(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_default_sink":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetDefaultSinkParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_default_sink params: %w", err)
		}
		move := true
		if req.MoveStreams != nil {
			move = *req.MoveStreams
		}
		state, err := audioCtrl.SetDefaultSink(ctx, req.SinkName, move)
		if err != nil {
			return "", err
		}
		if volumeCtrl != nil {
			volumeCtrl.SyncNow(ctx)
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_default_source":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetDefaultSourceParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_default_source params: %w", err)
		}
		move := true
		if req.MoveStreams != nil {
			move = *req.MoveStreams
		}
		state, err := audioCtrl.SetDefaultSource(ctx, req.SourceName, move)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_mic_volume":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetMicVolumeParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_mic_volume params: %w", err)
		}
		if req.Volume == nil {
			return "", fmt.Errorf("invalid audio_set_mic_volume params: volume is required")
		}
		state, err := audioCtrl.SetMicVolume(ctx, *req.Volume)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_toggle_mic_mute":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		state, err := audioCtrl.ToggleMicMute(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_mic_mute":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetMicMuteParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_mic_mute params: %w", err)
		}
		if req.Muted == nil {
			return "", fmt.Errorf("invalid audio_set_mic_mute params: muted is required")
		}
		state, err := audioCtrl.SetMicMute(ctx, *req.Muted)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_app_volume":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetAppVolumeParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_app_volume params: %w", err)
		}
		if req.StreamID == nil || req.Volume == nil {
			return "", fmt.Errorf("invalid audio_set_app_volume params: stream_id and volume are required")
		}
		state, err := audioCtrl.SetAppVolume(ctx, *req.StreamID, *req.Volume)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_set_app_mute":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioSetAppMuteParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_set_app_mute params: %w", err)
		}
		if req.StreamID == nil || req.Muted == nil {
			return "", fmt.Errorf("invalid audio_set_app_mute params: stream_id and muted are required")
		}
		state, err := audioCtrl.SetAppMute(ctx, *req.StreamID, *req.Muted)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "audio_move_app_sink":
		if audioCtrl == nil {
			return "", fmt.Errorf("audio controller unavailable")
		}
		var req audioMoveAppSinkParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid audio_move_app_sink params: %w", err)
		}
		if req.StreamID == nil {
			return "", fmt.Errorf("invalid audio_move_app_sink params: stream_id is required")
		}
		state, err := audioCtrl.MoveAppSink(ctx, *req.StreamID, req.SinkName)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "web_profiles_get":
		if webCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "web", "web_profiles_get", macroID, params)
		}
		res, err := webCtrl.GetProfiles(ctx)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(res)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "web_open_url":
		if webCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "web", "web_open_url", macroID, params)
		}
		var req webOpenURLParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid web_open_url params: %w", err)
		}
		res, err := webCtrl.OpenURL(ctx, req.URL, req.ProfileDir, req.OpenMode)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(res)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "power_get":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_get", macroID, params)
		}
		state := powerCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "power_refresh":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_refresh", macroID, params)
		}
		state := powerCtrl.Refresh(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "power_set_profile":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_set_profile", macroID, params)
		}
		var req powerSetProfileParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid power_set_profile params: %w", err)
		}
		state, err := powerCtrl.SetProfile(ctx, req.Profile)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "fan_set_mode":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "fan_set_mode", macroID, params)
		}
		var req fanSetModeParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid fan_set_mode params: %w", err)
		}
		state, err := powerCtrl.SetFanMode(ctx, req.Mode)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "power_suspend":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_suspend", macroID, params)
		}
		return powerCtrl.ExecutePowerAction(ctx, PowerActionSuspend)

	case "power_restart":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_restart", macroID, params)
		}
		return powerCtrl.ExecutePowerAction(ctx, PowerActionRestart)

	case "power_shutdown":
		if powerCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "power", "power_shutdown", macroID, params)
		}
		return powerCtrl.ExecutePowerAction(ctx, PowerActionShutdown)

	case "windows_get":
		if windowsCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "quickfocus", "windows_get", macroID, params)
		}
		state := windowsCtrl.GetState(ctx)
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	case "window_focus":
		if windowsCtrl == nil {
			return dispatchExtensionFallback(ctx, ctrls, "quickfocus", "window_focus", macroID, params)
		}
		var req windowFocusParams
		if err := json.Unmarshal(params, &req); err != nil {
			return "", fmt.Errorf("invalid window_focus params: %w", err)
		}
		if strings.TrimSpace(req.WindowID) == "" {
			return "", fmt.Errorf("invalid window_focus params: window_id is required")
		}
		state, err := windowsCtrl.FocusWindow(ctx, req.WindowID)
		if err != nil {
			return "", err
		}
		data, err := json.Marshal(state)
		if err != nil {
			return "", err
		}
		return string(data), nil

	default:
		if ctrls.extDispatch != nil {
			out, err := ctrls.extDispatch(ctx, strings.TrimSpace(action), macroID, params)
			if !errors.Is(err, extmanager.ErrActionNotFound) {
				return out, err
			}
		}
		return "", fmt.Errorf("macro action %q is not allowlisted", action)
	}
}
