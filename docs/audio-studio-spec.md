# AUDIO_STUDIO_SPEC.md

## 1. Overview

Implement an **Audio Studio & Mic Control** feature in Ubuntu Control Panel to turn the Android client into a real-time PipeWire/PulseAudio mixer and quick audio controller for Ubuntu desktops.

Architecture:
- **Ubuntu Host (Go):** Event-driven `AudioController` backed by `pactl --format=json` and `pactl subscribe` (zero background polling), exposing available audio outputs (sinks), microphones (sources), active microphone consumers (`source-outputs`), and per-application playback streams (`sink-inputs`), pushing real-time `audio_state` updates over `ucp-1` alongside backward-compatible `volume_state`.
- **Android Client (Jetpack Compose):** Uses a **Hybrid** UX model (updated by `docs/dashboard-redesign-spec.md`):
  1. Integrates clickable output sink selection & a trailing **Audio Studio (`Tune`)** button inside the redesigned `VolumeControlCard` (subtle glass + thick tactile pill-slider), and elevates **1-tap Mic Mute** into a dedicated Bento Quick Action tile (`QuickActionsBentoRow`, beside `Lock`, syncing with GNOME Quick Settings and highlighting active recording state).
  2. Adds a dedicated full-screen **`AudioScreen`** (`AudioRoute`) styled with `ucpAmbientBackdrop`, selective `ucpGlassSurface` section cards, `UcpTactilePillSlider`, `UcpScrollbarOverlay`, Output Device switching, Microphone Input switching + Gain slider (`0–100%`) + live "Mic in use" indicator, and a Per-App Volume Mixer with independent stream volume, mute, and per-stream output routing.

---

## 2. Empirical Research Findings (Ubuntu Host Audit)

Audited directly on the target Ubuntu host (`PipeWire` via `pactl --format=json`):

1. **Output Sinks (`pactl --format=json list sinks`):**
   - Exposes `index`, `name`, `description`, `state`, `mute`, `volume` (channel percentage map), `active_port`, `ports` (`name`, `description`, `availability`), and `properties`.
   - Unplugged hardware ports (e.g., unused NVIDIA `HDMI2`/`HDMI3`/`HDMI4`) report `availability: "not available"` on their active port. Filtering out sinks whose active port has `availability == "not available"` leaves **4 clean, genuinely usable outputs**:
     - `USB PnP Audio Device Analog Stereo` (active / `RUNNING`)
     - `Galaxy Buds3 FE` (`bluez_output.*`, `available`)
     - `Ryzen HD Audio Controller Speaker` (`availability unknown`)
     - `TU106 ... HDMI / DisplayPort 1 Output` (`available`)
2. **Input Sources (`pactl --format=json list sources`):**
   - Includes `.monitor` loopback sources (`monitor_source` / `.monitor` suffix) which must be filtered out, leaving **3 genuine microphones**:
     - `Galaxy Buds3 FE` (`bluez_input.*`, default active)
     - `Ryzen HD Audio Controller Digital Microphone`
     - `Ryzen HD Audio Controller Stereo Microphone`
3. **Per-App Playback Streams (`pactl --format=json list sink-inputs`):**
   - Exposes `index`, `sink` (current sink index), `mute`, `volume`, and `properties` (`application.name`, `application.process.binary`, `media.name`, `media.role`, `application.icon_name`).
   - Transient notification/event sounds (`media.role == "event"`) and corked/internal system noise can be cleanly filtered so only real media/app streams appear (e.g., `Google Chrome · Playback`, `Telegram`, `Spotify`).
4. **Active Mic Consumers (`pactl --format=json list source-outputs`):**
   - Lists apps currently recording from a microphone (`application.name`, `media.name`, `source`), allowing a live **"Mic in use · `<App>`"** indicator.
   - Internal level-meter / peak-detect streams (e.g., `application.id == "org.PulseAudio.pavucontrol"` or `media.name` containing `"Peak detect"`) must be ignored to avoid false-positive mic-in-use badges.
5. **Event-Driven Updates (`pactl subscribe`):**
   - Emits real-time events for `sink`, `source`, `sink-input`, `source-output`, and `server` with zero periodic polling.

---

## 3. Scope

### Included in v1
- **Dashboard Integration (`VolumeControlCard` + `QuickActionsBentoRow`):**
  - `VolumeControlCard` retains master volume (`0–100%`) and master mute toggle with zero regressions, makes the active output sink row clickable, and adds a trailing **Audio Studio** squircle button (`Icons.Rounded.Tune`) to open `AudioScreen`.
  - **1-tap Mic Mute** lives in `QuickActionsBentoRow` (beside `Lock`) synced directly with Ubuntu's default microphone (`@DEFAULT_SOURCE@`):
    - Shows muted state (`RoseError` tint + `MicOff`) vs active state (`Mic`), plus a live recording indicator dot (`EmeraldConnected` when unmuted + `mic_in_use`, `AmberPending` when muted + `mic_in_use`), or gracefully falls back to an `"Audio"` shortcut tile (`Icons.Rounded.Tune`) when mic is unavailable/unsynced.
- **Dedicated `AudioScreen` (`AudioRoute`):**
  - **Output Devices Section:** Radio-selectable cards/rows for each available output sink (with device type icon: Headphones/Buds, USB, Speaker, HDMI/Monitor, live volume %, and active badge). Tapping an output switches `@DEFAULT_SINK@` **and moves all active playback streams** (`sink-inputs`) to the selected sink.
  - **Microphone (Input) Section:**
    - Active mic status header with live **"Mic in use · `<App>`"** badge when recording.
    - **1-tap Mic Mute** toggle + **Mic Gain slider (`0–100%`)** (`UcpTactilePillSlider`) with local drag smoothing and throttling.
    - Selectable list of available microphones (rendered when `sources.size > 1`); tapping switches `@DEFAULT_SOURCE@` and moves active recording streams (`source-outputs`) when present.
  - **App Volume Mixer Section:**
    - Shows each active playback stream (`sink-input`) individually (e.g., `Google Chrome · YouTube`, `Telegram`), clamped safely to `0–100%`.
    - Per-stream **Mute toggle**, **Volume slider (`0–100%`)** (`UcpTactilePillSlider`), and compact **Output routing chip/picker** (rendered when `sinks.size > 1`) allowing any individual stream to be routed to a different output sink (e.g., YouTube on Speaker while a call stays on Galaxy Buds).
    - Clean empty state when no apps are currently playing audio (`"No apps playing audio right now"`).

### Explicitly Out of Scope (Deferred to v2+)
- Over-amplification (`> 100%` / `150%` boost).
- Global multi-mic simultaneous mute across non-default sources.
- Bluetooth profile switching (A2DP ↔ HFP/HSP codec toggles).
- Equalizer / PipeWire filter-chain DSP controls.
- Persistent per-app default sink rules across reboots (handled by WirePlumber).

---

## 4. UI & Navigation Design (Android Client)

### 4.1 Dashboard Integration (`VolumeControlCard` & `QuickActionsBentoRow`)
- **`VolumeControlCard` Header Row:**
  - Left: Clickable active output sink row (`SpeakerGroup` icon + active sink friendly name + `ChevronRight`) → opens `AudioScreen`.
  - Right: Compact `32.dp` **Audio Studio** squircle button (`Icons.Rounded.Tune`) → opens `AudioScreen` (or `Retry` pill when unavailable).
  - Below: Dedicated `48.dp` Mute squircle + thick tactile horizontal pill-slider (`UcpTactilePillSlider`) with embedded percentage / `MUTED` readout.
- **Dedicated Mic Mute Bento Tile (`QuickActionsBentoRow`):**
  - Placed side-by-side with `Lock` in the right lane of the 2-Column Staggered Bento block (clean simple tonal surface, height `78.dp`):
    - Muted: `RoseError` tint + `Icons.Rounded.MicOff` (`"Muted"`, plus `AmberPending` badge dot when `micInUse`).
    - Unmuted + `micInUse`: `EmeraldConnected` tint/border + live emerald badge dot + `Icons.Rounded.Mic` (`"Mic"`).
    - Unmuted idle: neutral `SlateSurface` + `Icons.Rounded.Mic` (`"Mic"`).
    - Fallback when `!audioState.synced || !audioState.micAvailable`: renders an **`Audio`** shortcut tile (`Icons.Rounded.Tune` → `AudioScreen`) to keep the 2-tile row balanced.

### 4.2 Navigation (`UcpNavHost`)
- `@Serializable data object AudioRoute` alongside `PairingRoute`, `DashboardRoute`, `DisplayRoute`, `AppsRoute`, and `WebLinksRoute`.
- Included in the disconnect auto-return check (`ConnectionState.Disconnected || ConnectionState.Error` → `PairingRoute(manageMode = false)`).

### 4.3 Dedicated `AudioScreen` *(updated per `docs/audio-redesign-spec.md`)*
- **Top Bar:** Back button (`ArrowBack`), `"Audio Studio"` title + concise subtitle (`"${sinks.size} outputs · ${appStreams.size} active apps"`, or `"PipeWire mixer & mic control"` when unsynced), and trailing **Refresh** icon button (`audio_refresh` + `volume_get`).
- **Visual Language & Responsive Layout:**
  - Uses `Modifier.ucpAmbientBackdrop()`, selective `ucpGlassSurface` on the 3 primary section cards (`Output`, `Microphone`, `App Volume Mixer`), `UcpTactilePillSlider` (`46.dp` Master Output & Mic Gain, `40.dp` App Mixer), simple tonal inner rows, and `UcpScrollbarOverlay(scrollState)` on every scroll container.
  - **Symmetrical Output & Microphone Cards:**
    - `OutputSection`: Header (`"OUTPUT"` + active output name + `"Moves active apps"` hint), `46.dp` Mute squircle (`volumeIconFor`) + `46.dp` Master Output `UcpTactilePillSlider` synced via `MacroRepository.volumeState`, and compact 1-line device switcher rows (when `sinks.size > 1`).
    - `MicrophoneSection`: Header (`"MICROPHONE"` + live `"Mic in use · <apps>"` badge or active microphone name), `46.dp` Mute squircle + `46.dp` Mic Gain `UcpTactilePillSlider`, and compact 1-line mic switcher rows (when `sources.size > 1`).
  - Portrait (`maxHeight >= maxWidth`, phones & portrait tablets): Single vertical scrollable column (`Output` → `Microphone` → `App Volume Mixer`).
  - Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`): 2-column split (Left: `Output` + `Microphone`; Right: `App Volume Mixer`) with independent scrollbars.
- **Per-App Output Picker (Compact 2-Row `AppStreamCard`):**
  - When `sinks.size > 1`, each app stream card places a compact routing pill inline on the top-right beside the app name (`widthIn(max = 136.dp)`). Tapping opens a dark `SlateSurfaceHigh` `DropdownMenu` listing all available output sinks; selecting a sink dispatches `audio_move_app_sink`.
- **Slider Ergonomics (Anti-Jitter):**
  - Master Output, Mic Gain, and each App Stream slider maintain local drag state (`isDragging`) to avoid remote echo jitter, throttle drag updates (`SLIDER_THROTTLE_MS = 60 ms`), apply a post-release `SETTLE_WINDOW_MS = 260 ms` merge lock in `AudioViewModel`, cancel active output lock on sink switches, and guarantee final value dispatch on release (`onValueChangeFinished`).

---

## 5. Ubuntu Host Technical Architecture (Go)

### 5.1 New Files & Integration Points
- **`internal/service/audio.go`**:
  - `AudioController` owning cached `transport.AudioStatePayload`, debounce event watcher, strict allowlist validation of sink/source/stream IDs, and change-detection broadcast (`onChange`).
  - `AudioBackend` interface for clean unit testing (mocking PipeWire snapshot queries, commands, and `pactl subscribe`).
- **`internal/service/audio_pactl.go`**:
  - Production `PactlAudioBackend` using `pactl --format=json` for `info`, `list sinks`, `list sources`, `list sink-inputs`, `list source-outputs`, plus write commands:
    - `pactl set-default-sink <name>` + `pactl move-sink-input <id> <name>` for active streams
    - `pactl set-default-source <name>` + `pactl move-source-output <id> <name>` for active recording streams
    - `pactl set-source-volume <source> <N>%` / `pactl set-source-mute <source> 1|0`
    - `pactl set-sink-input-volume <id> <N>%` / `pactl set-sink-input-mute <id> 1|0`
    - `pactl move-sink-input <id> <sink_name>`
  - Event watcher via `pactl subscribe` filtering `sink`, `source`, `sink-input`, `source-output`, `server`, and `card` events (debounced `120ms`, reconnect retry `3s`).
- **`internal/service/audio_test.go`**:
  - Comprehensive unit tests covering `pactl --format=json` parsing (real Ubuntu PipeWire fixtures), unplugged HDMI filtering, `.monitor` filtering, peak-detect/event-role filtering, sink switching with move-all, per-app volume/mute/routing, mic mute/gain, validation of invalid targets, and macro dispatch.
- **Wiring:**
  - `internal/transport/protocol.go`: Add `TypeAudioState = "audio_state"` and `AudioSinkPayload`, `AudioSourcePayload`, `AudioAppStreamPayload`, `AudioStatePayload`.
  - `internal/service/macro.go`: Add `audio *AudioController` to `macroControllers` and register all `audio_*` actions.
  - `internal/service/background.go`: Initialize `b.audioCtrl`, start its watcher, push initial `audio_state` on `OnSessionStart`, and broadcast `TypeAudioState` on changes.

### 5.2 Device Filtering & Friendly Naming Rules
- **Output Sinks:**
  - Skip non-default sinks whose active port reports `availability == "not available"` (or whose `active_port` is empty and all ports report `"not available"`), while always keeping the currently active default sink.
  - Skip null/dummy sinks (`auto_null` in name or `null-sink` in driver) unless it is the only sink.
  - Classify `device_type` heuristically from sink name/icon/port (priority order): `"bluetooth"` (`bluez_output.`), `"hdmi"` (`hdmi`/`displayport`), `"usb"` (`usb-`), `"headphones"` (`headphone`/`headset`/`earbud`), `"speaker"` (fallback).
  - Clean friendly display name (preserving meaningful labels like `Galaxy Buds3 FE`, `USB PnP Audio Device`, `Speaker`, `HDMI / DisplayPort 1`).
- **Input Sources:**
  - Skip monitor sources (`monitor_source != ""`, name ends with `.monitor`, or `properties["device.class"] == "monitor"`).
  - Skip non-default sources whose active port reports `availability == "not available"` (keeping the current default source).
  - Classify `device_type`: `"bluetooth"`, `"usb"`, `"mic"` (fallback).
- **App Playback Streams (`sink-inputs`):**
  - Skip entries with `media.role == "event"` (system notification chimes).
  - Derive `app_name` from `application.name` (fallback `application.process.binary`, then `"Application"`).
  - Derive `stream_name` from `media.name` when distinct from `app_name` and non-generic (or keep clean label like `"Playback"`).
  - Clamp volume percentage to `0..100` (averaging channels when stereo/multi-channel).
- **Active Mic Consumers (`source-outputs`):**
  - Exclude streams attached to a monitor source and internal peak-detection/monitor streams (`application.id` in `{"org.PulseAudio.pavucontrol", "org.gnome.Settings", "org.gnome.controlcenter"}`, `application.name` in `{"pavucontrol", "pulseaudio volume control"}`, `media.name` containing `"peak detect"` or `"peak-detect"` case-insensitively, or `properties["stream.is-live"] == "false"`).
  - Deduplicate active recording app names into `mic_in_use: bool` and `mic_active_apps: []string`.

### 5.3 Input Validation & Safety
- All `sink_name` and `source_name` parameters must match an entry currently discovered in the host's PipeWire state (never passed blindly to shell; always executed via `exec.CommandContext` with discrete argv).
- All `stream_id` parameters must be non-negative integers (`>= 0`) matching an active `sink-input` index.
- All `volume` values are strictly clamped to `0..100`.
- Setting volume to `0%` auto-mutes and raising volume `> 0%` while muted auto-unmutes for both Mic Gain (`SetMicVolume`) and Per-App streams (`SetAppVolume`), and unmuting an app stream at `0%` (`SetAppMute(false)`) restores `50%` fallback volume (consistent with master `VolumeController` ergonomics).

---

## 6. Protocol Contract (`ucp-1`)

### 6.1 Envelope Addition
Add `audio_state` to session push message types alongside `volume_state`, `media_state`, `display_state`, and `battery_state`.

### 6.2 `audio_state` Payload (Host → Client Push & `audio_get` / `audio_refresh` Output)
```json
{
  "available": true,
  "default_sink_name": "alsa_output.usb-0c76_USB_PnP_Audio_Device-00.analog-stereo",
  "default_source_name": "bluez_input.78:C1:1D:C0:83:4C",
  "mic_volume": 80,
  "mic_muted": false,
  "mic_available": true,
  "mic_in_use": true,
  "mic_active_apps": ["Google Chrome"],
  "sinks": [
    {
      "index": 965,
      "name": "alsa_output.usb-0c76_USB_PnP_Audio_Device-00.analog-stereo",
      "description": "USB PnP Audio Device Analog Stereo",
      "device_type": "usb",
      "volume": 65,
      "muted": false,
      "is_default": true,
      "state": "RUNNING"
    },
    {
      "index": 1142,
      "name": "bluez_output.78:C1:1D:C0:83:4C",
      "description": "Galaxy Buds3 FE",
      "device_type": "bluetooth",
      "volume": 80,
      "muted": false,
      "is_default": false,
      "state": "SUSPENDED"
    }
  ],
  "sources": [
    {
      "index": 1139,
      "name": "bluez_input.78:C1:1D:C0:83:4C",
      "description": "Galaxy Buds3 FE",
      "device_type": "bluetooth",
      "volume": 80,
      "muted": false,
      "is_default": true
    }
  ],
  "app_streams": [
    {
      "id": 1382,
      "app_name": "Google Chrome",
      "stream_name": "Playback",
      "binary": "chrome",
      "sink_index": 965,
      "sink_name": "alsa_output.usb-0c76_USB_PnP_Audio_Device-00.analog-stereo",
      "volume": 75,
      "muted": false
    }
  ]
}
```

### 6.3 Allowlisted `macro_cmd` Actions (Client → Host)
- `audio_get` — Returns cached/current `audio_state` JSON in `macro_resp.output`.
- `audio_refresh` — Forces fresh `pactl --format=json` query, broadcasts and returns fresh `audio_state`.
- `audio_set_default_sink` — Params: `{"sink_name": "<name>", "move_streams": true}` (defaults `move_streams` to `true`). Switches default sink and moves active `sink-inputs` to it; returns updated `audio_state`.
- `audio_set_default_source` — Params: `{"source_name": "<name>", "move_streams": true}` (defaults `move_streams` to `true`). Switches default microphone and moves active `source-outputs`; returns updated `audio_state`.
- `audio_set_mic_volume` — Params: `{"volume": 0..100}` — Sets default source volume (auto-mute at `0`, auto-unmute `> 0`), returns updated `audio_state`.
- `audio_toggle_mic_mute` — Toggles default source mute state (restoring last non-zero mic volume if muted at `0%`), returns updated `audio_state`.
- `audio_set_mic_mute` — Params: `{"muted": true|false}` — Explicitly sets default source mute state, returns updated `audio_state`.
- `audio_set_app_volume` — Params: `{"stream_id": 1382, "volume": 0..100}` — Sets volume for one `sink-input`, returns updated `audio_state`.
- `audio_set_app_mute` — Params: `{"stream_id": 1382, "muted": true|false}` — Sets mute for one `sink-input`, returns updated `audio_state`.
- `audio_move_app_sink` — Params: `{"stream_id": 1382, "sink_name": "<name>"}` — Moves one `sink-input` to a target sink, returns updated `audio_state`.

---

## 7. Edge Cases & Error Handling

- **Bluetooth Headset Disconnected Mid-Session:** `pactl subscribe` emits `sink`/`source` removal → `AudioController` pushes updated `audio_state` immediately; Android drops the removed device cleanly.
- **App Stream Closes While User Drags Slider:** `pactl set-sink-input-volume` fails cleanly; host refreshes `audio_state`, removes the closed stream, and returns a non-fatal error without disconnecting Android.
- **No Microphones Present:** `mic_available = false`; `QuickActionsBentoRow` falls back to the `"Audio"` shortcut tile, and `AudioScreen` displays `"No microphone detected"`.
- **Legacy Host Compatibility:** If connected to an older host without `audio_state`, `VolumeControlCard` continues working normally and `QuickActionsBentoRow` shows the `"Audio"` shortcut tile until `audioState.synced && audioState.micAvailable`.
- **Volume Sync Consistency:** Switching default output sink also triggers `VolumeController`'s existing `pactl subscribe` watcher so `VolumeControlCard`'s master volume & sink name immediately reflect the new output device.

---

## 8. Acceptance Criteria

- [x] Ubuntu host discovers available PipeWire sinks (excluding `not available` unplugged ports), non-monitor sources, active playback streams (`sink-inputs`), and live mic consumers (`source-outputs`) via `pactl --format=json` with zero background polling (`pactl subscribe`).
- [x] Switching default output moves all active playback streams to the selected sink; per-app output routing moves individual streams cleanly.
- [x] Mic Mute toggle and Mic Gain (`0–100%`) sync bidirectionally with Ubuntu GNOME Quick Settings, and `mic_in_use` reflects active recording apps while ignoring peak-detect meters.
- [x] `docs/android-server-protocol.md` documents `audio_state` and all `audio_*` actions.
- [x] Android Dashboard opens `AudioScreen` (`AudioRoute`) from `VolumeControlCard` and provides 1-tap Mic Mute (with live recording indicator) in `QuickActionsBentoRow`.
- [x] `AudioScreen` supports Output switcher, Microphone switcher + Mute + Gain slider + "Mic in use" badge, and Per-App Mixer (volume, mute, per-stream output picker) in both Portrait and Landscape/Wide layouts.
- [x] Go unit tests (`go test ./...`), host build (`./scripts/build.sh`), and Android unit tests + debug APK (`./gradlew testDebugUnitTest assembleDebug`) all pass.
