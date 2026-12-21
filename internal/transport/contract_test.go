package transport

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func loadGoldenFixtures(t *testing.T) map[string]json.RawMessage {
	t.Helper()
	path := filepath.Join("..", "..", "testdata", "protocol_golden", "fixtures.json")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("failed to read golden fixtures %s: %v", path, err)
	}
	var fixtures map[string]json.RawMessage
	if err := json.Unmarshal(raw, &fixtures); err != nil {
		t.Fatalf("failed to parse golden fixtures: %v", err)
	}
	return fixtures
}

func decodeEnvelope[T any](t *testing.T, fixtures map[string]json.RawMessage, key, wantType string) T {
	t.Helper()
	raw, ok := fixtures[key]
	if !ok {
		t.Fatalf("missing fixture %q", key)
	}
	var env Message
	if err := json.Unmarshal(raw, &env); err != nil {
		t.Fatalf("unmarshal envelope %q: %v", key, err)
	}
	if env.Type != wantType {
		t.Fatalf("fixture %q type = %q, want %q", key, env.Type, wantType)
	}
	var payload T
	if err := json.Unmarshal(env.Payload, &payload); err != nil {
		t.Fatalf("unmarshal payload %q: %v", key, err)
	}
	return payload
}

func TestProtocolGoldenContract(t *testing.T) {
	fixtures := loadGoldenFixtures(t)

	hsReq := decodeEnvelope[HandshakeRequest](t, fixtures, "handshake_req", TypeHandshakeReq)
	if hsReq.ProtocolVersion != ProtocolVersion || hsReq.DeviceName != "Pixel 9" || hsReq.Timestamp != 1765000000 {
		t.Fatalf("unexpected handshake_req: %+v", hsReq)
	}

	hsResp := decodeEnvelope[HandshakeResponse](t, fixtures, "handshake_resp", TypeHandshakeResp)
	if hsResp.Status != StatusApproved || hsResp.HostVersion != "1.2.0" || hsResp.HostID == "" {
		t.Fatalf("unexpected handshake_resp: %+v", hsResp)
	}

	chReq := decodeEnvelope[AuthChallengeRequest](t, fixtures, "challenge_req", TypeChallengeReq)
	if chReq.ChallengeHex != "deadbeef01020304" || chReq.HostSignature == "" {
		t.Fatalf("unexpected challenge_req: %+v", chReq)
	}

	chResp := decodeEnvelope[AuthChallengeResponse](t, fixtures, "challenge_resp", TypeChallengeResp)
	if chResp.ProtocolVersion != ProtocolVersion || chResp.SignatureBase64 == "" {
		t.Fatalf("unexpected challenge_resp: %+v", chResp)
	}

	macroCmd := decodeEnvelope[MacroCommandRequest](t, fixtures, "macro_cmd", TypeMacroCmd)
	if macroCmd.MacroID != "volume-set" || macroCmd.Action != "volume_set" || len(macroCmd.Params) == 0 {
		t.Fatalf("unexpected macro_cmd: %+v", macroCmd)
	}

	macroResp := decodeEnvelope[MacroCommandResponse](t, fixtures, "macro_resp", TypeMacroResp)
	if !macroResp.Success || macroResp.Output != "ok" {
		t.Fatalf("unexpected macro_resp: %+v", macroResp)
	}

	vol := decodeEnvelope[VolumeStatePayload](t, fixtures, "volume_state", TypeVolumeState)
	if vol.Volume != 72 || vol.Muted || !vol.Available || vol.LastNonZeroVolume != 72 {
		t.Fatalf("unexpected volume_state: %+v", vol)
	}

	media := decodeEnvelope[MediaStatePayload](t, fixtures, "media_state", TypeMediaState)
	if !media.HasActivePlayer || media.Title != "Midnight City" || len(media.Players) != 1 || !media.ArtworkInline {
		t.Fatalf("unexpected media_state: %+v", media)
	}

	disp := decodeEnvelope[DisplayStatePayload](t, fixtures, "display_state", TypeDisplayState)
	if !disp.Available || len(disp.Displays) != 1 || disp.Displays[0].Brightness != 80 || disp.NightLight.Temperature != 3200 {
		t.Fatalf("unexpected display_state: %+v", disp)
	}

	bat := decodeEnvelope[BatteryStatePayload](t, fixtures, "battery_state", TypeBatteryState)
	if !bat.Available || len(bat.Devices) != 1 || bat.Devices[0].Percentage != 84 || len(bat.Devices[0].Components) != 1 {
		t.Fatalf("unexpected battery_state: %+v", bat)
	}

	aud := decodeEnvelope[AudioStatePayload](t, fixtures, "audio_state", TypeAudioState)
	if !aud.Available || !aud.MicInUse || len(aud.Sinks) != 1 || len(aud.Sources) != 1 || len(aud.AppStreams) != 1 {
		t.Fatalf("unexpected audio_state: %+v", aud)
	}

	pwr := decodeEnvelope[PowerStatePayload](t, fixtures, "power_state", TypePowerState)
	if !pwr.Available || pwr.ActiveProfile != "balanced" || len(pwr.Fan.Fans) != 1 || pwr.Fan.Fans[0].RPM != 2400 || len(pwr.Thermal.Sensors) != 1 {
		t.Fatalf("unexpected power_state: %+v", pwr)
	}
	if pwr.Resources == nil || !pwr.Resources.Available || pwr.Resources.CPUPercent == nil || *pwr.Resources.CPUPercent != 24.5 || pwr.Resources.UptimeSec != 14400 || len(pwr.Resources.Disks) != 2 || pwr.Resources.Disks[1].Mount != "/data" {
		t.Fatalf("unexpected power_state.resources: %+v", pwr.Resources)
	}

	notif := decodeEnvelope[NotificationEventPayload](t, fixtures, "notification_event", TypeNotificationEvent)
	if notif.ID == "" || notif.AppName != "Slack" || notif.ReplacesID != 42 || notif.Urgency != "normal" || notif.Timestamp != 1765000030 {
		t.Fatalf("unexpected notification_event: %+v", notif)
	}

	winState := decodeEnvelope[WindowsStatePayload](t, fixtures, "windows_state", TypeWindowsState)
	if !winState.Available || winState.SetupRequired || winState.BridgeVersion != "1" || winState.WorkspaceCount != 2 || winState.FocusedWindowID != "1048576" || len(winState.Windows) != 1 || winState.Windows[0].DesktopID != "code.desktop" || winState.Windows[0].MonitorName != "DP-1" || !winState.Windows[0].Focused {
		t.Fatalf("unexpected windows_state: %+v", winState)
	}

	extState := decodeEnvelope[ExtensionsStatePayload](t, fixtures, "extensions_state", TypeExtensionsState)
	if len(extState.Extensions) != 2 ||
		extState.Extensions[0].ID != "quickfocus" ||
		extState.Extensions[0].Status != ExtensionStatusRunning ||
		extState.Extensions[0].IconID != "ext-0123456789abcdef" ||
		len(extState.Extensions[0].Actions) != 2 ||
		len(extState.Extensions[0].TileActions) != 1 ||
		extState.Extensions[0].TileActions[0].Action != "window_focus" ||
		len(extState.Extensions[0].TileActions[0].ParamsSchema) != 1 ||
		len(extState.Extensions[0].Variables) != 1 ||
		extState.Extensions[1].ID != "notifications" ||
		extState.Extensions[1].Status != ExtensionStatusDisabled {
		t.Fatalf("unexpected extensions_state: %+v", extState)
	}

	extVars := decodeEnvelope[ExtensionVarsStatePayload](t, fixtures, "extension_vars_state", TypeExtensionVarsState)
	if extVars.ExtensionID != "quickfocus" || extVars.Variables["active_window"] != "Visual Studio Code" || extVars.UpdatedAt != 1765000040 {
		t.Fatalf("unexpected extension_vars_state: %+v", extVars)
	}

	var apps AppsCatalogPayload
	if err := json.Unmarshal(fixtures["apps_catalog"], &apps); err != nil {
		t.Fatalf("unmarshal apps_catalog: %v", err)
	}
	if !apps.Available || len(apps.Apps) != 1 || apps.Apps[0].DesktopID != "code.desktop" {
		t.Fatalf("unexpected apps_catalog: %+v", apps)
	}

	var web WebProfilesPayload
	if err := json.Unmarshal(fixtures["web_profiles"], &web); err != nil {
		t.Fatalf("unmarshal web_profiles: %v", err)
	}
	if !web.ChromeAvailable || len(web.Profiles) != 1 || web.Profiles[0].ProfileDir != "Default" {
		t.Fatalf("unexpected web_profiles: %+v", web)
	}

	disc := decodeEnvelope[DisconnectPayload](t, fixtures, "disconnect", TypeDisconnect)
	if disc.Reason != DisconnectReasonManual {
		t.Fatalf("unexpected disconnect: %+v", disc)
	}
}
