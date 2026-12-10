# Audio Studio & MPRIS Media Context (`v1.0.0`)

Covers Master Volume, Audio Studio (Output/Input switcher, Mic Mute/Gain, Per-App Mixer), and native MPRIS2 Media Player control across the Ubuntu host and Android client.

---

## 1. Master Volume & Audio Studio (PipeWire / PulseAudio)

### Module Map
- **Host (Go):**
  - `internal/service/volume.go` — `VolumeController` (master sink volume & mute, `pactl subscribe` `sink`/`server`, `80 ms` debounce, `2 s` fast-path cache, `50%` unmute fallback).
  - `internal/service/audio.go`, `internal/service/audio_pactl.go` — `AudioController` & `PactlAudioBackend` (`pactl --format=json` snapshots + `pactl subscribe` watcher for `sink`/`source`/`sink-input`/`source-output`/`server`/`card`, `120 ms` debounce, `3 s` reconnect backoff).
- **Android (Kotlin / Compose):**
  - `data/repository/MacroAndMediaRepositories.kt` (`MacroRepositoryImpl`), `data/repository/DeviceControlRepositories.kt` (`AudioRepositoryImpl`).
  - `presentation/dashboard/VolumeControlCard.kt`, `presentation/dashboard/DashboardViewModel.kt`, `presentation/audio/AudioScreen.kt`, `presentation/audio/AudioViewModel.kt`.

### PipeWire / `pactl` Filtering & Safety Invariants
- **Output sinks (`list sinks`):** Exclude non-default sinks whose active port reports `availability == "not available"` (filters unplugged HDMI/DP ports) and null sinks (`auto_null`/`null-sink` unless sole sink). Always retain the active default sink. Classify `device_type` by priority: `bluetooth` (`bluez_output.`) → `hdmi` → `usb` → `headphones` → `speaker`.
- **Input sources (`list sources`):** Exclude `.monitor` / `device.class == "monitor"` loopbacks and non-default unavailable ports. Classify `device_type`: `bluetooth` → `usb` → `mic`.
- **Per-app playback streams (`list sink-inputs`):** Exclude `media.role == "event"` notification chimes; clamp multi-channel average volume to `0..100`.
- **Active mic consumers (`list source-outputs`):** Populate `mic_in_use` & deduplicated `mic_active_apps` while excluding monitor sources and level-meter/peak-detect streams (`org.PulseAudio.pavucontrol`, `org.gnome.Settings`, `org.gnome.controlcenter`, `"peak detect"`, `stream.is-live == "false"`).
- **Allowlist & mute coupling:** Every `sink_name`/`source_name`/`stream_id` must match currently discovered PipeWire state; executed via `exec.CommandContext` with discrete argv (never shell). Treat volume and mute as distinct properties, but couple ergonomically: setting `0%` auto-mutes, raising `> 0%` auto-unmutes, and unmuting from `0%` restores the last non-zero volume (or `50%` fallback).
- **Stream migration:** `audio_set_default_sink` and `audio_set_default_source` default `move_streams = true`, moving active `sink-inputs` / `source-outputs` automatically.

### Android UX & Anti-Jitter Invariants
- **Dashboard (`VolumeControlCard` + `QuickActionsBentoRow`):**
  - Uses `AexDeckTactilePillSlider` (`48.dp`, `0..100%` / `MUTED`) + leading `48.dp` mute squircle (dynamic icons `VolumeOff` / `VolumeMute` `1–33` / `VolumeDown` `34–66` / `VolumeUp` `67–100`) + clickable output sink header + trailing `Tune` button opening `AudioRoute`.
  - Drag pacing on Dashboard: `25 ms` dispatch interval, `220 ms` settle grace.
  - 1-tap Mic Mute lives in `QuickActionsBentoRow` (muted = `RoseError` + `MicOff`; unmuted + `micInUse` = `EmeraldConnected` + live dot; falls back to `Audio` shortcut tile when `!audioState.synced || !audioState.micAvailable`).
- **Dedicated `AudioScreen` (`AudioRoute`):**
  - Symmetrical **Output** and **Microphone** glass cards (`aexDeckGlassSurface`, `20.dp` radius): header with active device friendly name (or `"Mic in use · <apps>"`), `46.dp` Mute squircle + `46.dp` `AexDeckTactilePillSlider`, and compact 1-line switcher rows shown only when `devices.size > 1`.
  - **Output slider reuses `MacroRepository.volumeState`** (zero duplicate protocol path); switching output calls `cancelOutputVolumeInteraction(clearLastSent = true)` so the newly selected sink's volume syncs immediately.
  - **App Volume Mixer (`AppStreamCard`):** Compact 2-row card (Row 1: app/stream title + inline `max 136.dp` output routing pill opening a `SlateSurfaceHigh` `DropdownMenu` when `sinks.size > 1`; Row 2: `40.dp` mute + `40.dp` slider).
  - **Anti-jitter in `AudioViewModel`:** Local drag lock, `SLIDER_THROTTLE_MS = 60 ms`, `SETTLE_WINDOW_MS = 260 ms`, guaranteed final value on release.
  - **Responsive layout:** Portrait = single column; Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`) = 2-column split (Left: Output + Mic; Right: App Mixer), each with `AexDeckScrollbarOverlay`.

### Non-Goals (Intentional Exclusions)
Over-amplification (`> 100%`), multi-mic simultaneous mute, Bluetooth A2DP/HFP profile switching, DSP/EQ, and persistent WirePlumber routing rules.

---

## 2. Native MPRIS2 Media Control

Operates completely independently of Volume Control with zero periodic polling.

### Module Map
- **Host (Go):** `internal/service/media.go` (`MediaController`), `internal/service/media_dbus.go` (`DBusMPRISBackend` via `godbus/dbus/v5` Session D-Bus).
- **Android (Kotlin / Compose):** `data/repository/MacroAndMediaRepositories.kt` (`MediaRepositoryImpl` with 24-entry LRU artwork cache), `presentation/dashboard/MediaControlCard.kt`, `presentation/dashboard/DashboardViewModel.kt`.

### Host MPRIS2 Invariants
- **Discovery & signals:** Watches `NameOwnerChanged` for `org.mpris.MediaPlayer2.*` and `PropertiesChanged` (`PlaybackStatus`, `Metadata`, `CanPlay`, `CanPause`, `CanGoNext`, `CanGoPrevious`, `CanSeek`).
- **Multi-player selection:** Prioritizes a currently `Playing` session; otherwise keeps the most recently active session. Manual `media_select_player` pins the chosen player (even while paused) until another player newly transitions to `Playing` or the pinned player exits. Never broadcasts playback commands to multiple players.
- **Seek targeting (`media_seek_relative`):** Prefers MPRIS `SetPosition(trackID, clampedTargetPos)` whenever valid `Position` and `/`-prefixed `mpris:trackid` exist (avoids browser seek clamping), clamped to `[0, duration_us]`; falls back to `Seek(offset_us)`.
- **Transition grace holding (`1,400 ms`):** During track crossfades / `Next` / `Previous` (notably Chromium/YouTube), holds the last stable snapshot up to `1,400 ms` when a player transiently reports `Stopped`, empty `Title`, or drops `CanSeek`, scheduling a single `remaining + 25 ms` re-sync timer instead of flickering to idle.
- **Hybrid + Cache Hash artwork delivery:**
  - Local `file://` and `data:` art → resized to ~160 px JPEG (or small WebP pass-through), cached by 16-hex `artwork_id`, served via `media_get_artwork` (`artwork_inline = true`).
  - Remote `http://`/`https://` art → passed to Android Coil directly (`artwork_inline = false`), with host HTTP fetch fallback (`4 s` timeout, `5 MiB` cap) via `media_get_artwork` if Coil fails.

### Android UX & Seek Tap Pooling Invariants
- **Placement:** Full-width `MediaControlCard` below `SystemBentoBlock` on Dashboard so idle ↔ active height changes never shift Volume or Bento tiles above. Collapses to a single-line non-glass `SlateSurface` bar (`"No media playing"` / `"Idle"`) when no player is active, expanding via `animateContentSize()` into `aexDeckGlassSurface` (`22.dp`) when active.
- **Controls:** `Previous`, `-10s`, primary circular `Play/Pause`, `+10s`, `Next`. Capability-driven: `-10s`/`+10s` hidden when `!canSeek`; `Previous`/`Next` disabled when unsupported. Interactive seek bar / elapsed timestamps are intentionally deferred.
- **Player badge:** Right-aligned `PlayerSourceBadge` (`max 112.dp`) in Row 1; shows dropdown picker (`Player · N ▾`) when `players.size > 1`.
- **Tap pooling (`380 ms` trailing debounce):** Rapid ±10s taps accumulate algebraically (`+30s` + `-10s` → single `+20s` command; netting to `0s` cancels with zero RPCs). Pending seeks cancel on `Next`/`Previous`/player switch/track change/disconnect. Shows zero-layout-shift scrim overlay (`+30s` / `-20s`) over artwork, held `280 ms` after dispatch.
