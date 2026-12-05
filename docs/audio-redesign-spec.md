# AUDIO_REDESIGN_SPEC.md

> **Status: Implemented (Part 2 — Audio Studio Redesign)** — Adds an Active Output Master Volume Slider + Mute directly inside `AudioScreen` (zero Go backend changes), brings Output and Microphone cards into symmetrical visual alignment, and compacts `AppStreamCard` in the App Volume Mixer.

---

## 1. Overview & Motivation

Polish `AudioScreen` (`android/app/src/main/java/com/ucp/client/presentation/audio/AudioScreen.kt`) and `AudioViewModel` (`AudioViewModel.kt`) so users can control **master output volume**, **output switching**, **microphone gain/mute/switching**, and **per-app mixing** from one cohesive screen without bouncing back to `DashboardScreen`.

### Current Pain Points (Codebase Audit)
1. **Missing Output Volume Control on `AudioScreen`:**
   - `OutputDevicesSection` displays each sink's percentage (`65% · Active`, `80%`) as read-only metadata, while master volume control only lives on `DashboardScreen`'s `VolumeControlCard`.
   - Switching outputs (e.g., Speaker `65%` → Galaxy Buds `80%`) or balancing per-app streams in `AudioScreen` forces users to navigate back to Dashboard just to adjust or mute master volume.
2. **Asymmetry Between Output and Microphone Cards:**
   - `MicrophoneSection` has a `46.dp` Mute squircle + `46.dp` `UcpTactilePillSlider` + compact single-line device list (shown only when `sources.size > 1`), whereas `OutputDevicesSection` has tall 2-line rows for every sink even when only 1 output exists and no volume slider at all.
   - When only 1 microphone exists and is idle, `MicrophoneSection` does not display the active microphone name in its header.
3. **Tall 3-Row `AppStreamCard` & Unstyled Routing Dropdown:**
   - In `AppMixerSection`, each app's output-routing picker sits on a dedicated 3rd row beneath the slider, inflating vertical height when multiple apps play audio.
   - `DropdownMenu` in `AppStreamCard` omits `containerColor = UcpColors.SlateSurfaceHigh`, falling back to default Material 3 surface styling instead of matching the app's dark slate menus.

---

## 2. Design Goals & Architectural Principles

- **Zero Go Host / Protocol Changes:** Reuse the existing `MacroRepository.volumeState`, `setVolume(volume: Int)`, `toggleMute()`, and `refreshVolume()` pipeline (already event-synced with `pactl subscribe` and `DashboardScreen`'s `VolumeControlCard`).
- **Symmetrical Output ↔ Microphone Card Anatomy:** Both primary device cards share the exact same structure:
  1. Header (`LABEL` + active device friendly name + optional right metadata/hint).
  2. Primary control row (`46.dp` Mute squircle + `46.dp` `UcpTactilePillSlider` with `0..100%` / `"MUTED"` readout).
  3. Compact 1-line device switcher list rendered only when `devices.size > 1`.
- **Anti-Jitter Real-Time Sync:** Apply the same local drag lock, `SLIDER_THROTTLE_MS = 60 ms` pacing, `SETTLE_WINDOW_MS = 260 ms` post-release lock, and clean cancellation on output switch (`selectOutputSink`) already proven for Mic Gain and App Mixer sliders.
- **Visual Consistency:** Preserve `ucpAmbientBackdrop()`, selective `ucpGlassSurface(RoundedCornerShape(20.dp), surfaceAlpha = 0.72f)`, `UcpScrollbarOverlay`, `AudioTopBar`, and Portrait / Landscape 2-pane responsive layouts (`maxWidth > maxHeight && windowWidthSizeClass != Compact`).

---

## 3. Detailed Component Specification

### 3.1 Output Section (`OutputSection` — Replaces `OutputDevicesSection`)
- **Outer Card:**
  - `ucpGlassSurface(shape = RoundedCornerShape(20.dp), borderColor = if (isMuted && hasOutput) UcpColors.RoseError else null, surfaceAlpha = 0.72f)`, `padding(16.dp)`, `verticalArrangement = Arrangement.spacedBy(12.dp)`.
- **Header Row:**
  - Left (`Modifier.weight(1f)`):
    - `"OUTPUT"` (`MaterialTheme.typography.labelSmall`, `UcpColors.TextMuted`).
    - Active output friendly name below (e.g., `audioState.activeSinkDescription.ifBlank { volumeState.sinkName }`) in `MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)`, `UcpColors.TextSecondary`, `maxLines = 1`, `TextOverflow.Ellipsis` (shown when non-blank).
  - Right (when `sinks.size > 1`):
    - Subtle hint `"Moves active apps"` in `labelSmall`, `UcpColors.TextMuted`.
- **Empty / Unavailable State (`sinks.isEmpty() && !volumeState.available`):**
  - Clean fallback copy `"No audio output devices found"` (`bodySmall`, `TextSecondary`).
- **Master Output Volume Row (when `sinks.isNotEmpty() || volumeState.available`):**
  - `Row(fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp))`:
  - **Mute Toggle Squircle (`46.dp`, `RoundedCornerShape(14.dp)`):**
    - Fill: `RoseError.copy(alpha = 0.16f)` when muted, else `AccentBlue.copy(alpha = 0.16f)`.
    - Icon (`21.dp`): dynamic volume glyph matching `VolumeControlCard` (`VolumeOff` when muted/0, `VolumeDown` when `<= 45`, `VolumeUp` when `> 45`), tinted `RoseError` when muted else `AccentSky`.
    - Tap: haptic feedback (`HapticFeedbackType.LongPress`), resets local drag flag, calls `viewModel.toggleOutputMute()`.
  - **Master Output Tactile Slider (`UcpTactilePillSlider`, `Modifier.weight(1f)`):**
    - `valueRange = 0f..100f`, `height = 46.dp`, `cornerRadius = 14.dp`.
    - `valueLabel = if (isMuted) "MUTED" else "$level%"`, `isMuted = isMuted`.
    - Smoothly tracks local `sliderPos` while dragging (`onDragStateChanged`), dispatches throttled updates via `onOutputVolumeChange(Int)`, and guarantees final value commit via `onOutputVolumeFinished(Int)`.
- **Compact Output Device Selector (`sinks.size > 1`):**
  - `Column(verticalArrangement = Arrangement.spacedBy(8.dp))` matching `MicrophoneSection`'s switcher geometry:
  - Each sink row (`RoundedCornerShape(12.dp)`, `padding(horizontal = 11.dp, vertical = 9.dp)`):
    - Background: `UbuntuOrange.copy(alpha = 0.12f)` if `sink.isDefault`, else `UcpColors.SlateBg`.
    - Border: `1.dp`, `UbuntuOrange.copy(alpha = 0.55f)` if `sink.isDefault`, else `UcpColors.SlateBorder`.
    - Single horizontal line (`Arrangement.spacedBy(9.dp)`, `Alignment.CenterVertically`):
      1. Device type icon (`audioOutputIconFor(sink.deviceType)`, `17.dp`, `UbuntuCoral` when active else `TextMuted`).
      2. Sink friendly name (`sink.description`, `bodySmall`, `SemiBold` when default else `Normal`, `TextPrimary`, `maxLines = 1`, `Ellipsis`, `Modifier.weight(1f)`).
      3. Compact monospace readout (`if (sink.muted) "Muted" else "${sink.volume}%"`, `labelSmall`, `UbuntuMonoFontFamily`, `UbuntuCoral` when default else `TextMuted`).
      4. Status indicator: `14.dp` `CircularProgressIndicator` while `isSwitching`, or `16.dp` `Icons.Rounded.CheckCircle` (`UbuntuCoral`) when `sink.isDefault`.

---

### 3.2 Microphone Section (`MicrophoneSection` — Symmetrical Header Polish)
- **Header Enhancement:**
  - Keeps `"MICROPHONE"` label at top-left.
  - Directly underneath:
    - When `audioState.micInUse`: keeps the existing live status row (`7.dp` emerald/amber dot + `"Mic in use · <apps>"`).
    - Otherwise, when `audioState.activeSourceDescription.isNotBlank()`: displays the active microphone friendly name (`bodySmall`, `FontWeight.Medium`, `TextSecondary`, `maxLines = 1`, `Ellipsis`) so the card header mirrors `OutputSection` identically even when only 1 microphone is present.
- **Controls & Switcher:**
  - Preserves the `46.dp` Mute squircle, `46.dp` `UcpTactilePillSlider`, `RoseError` / `EmeraldConnected` border accent logic, and compact `sources.size > 1` list unchanged.

---

### 3.3 App Volume Mixer (`AppStreamCard` — Compact 2-Row Layout & Dark Dropdown)
- **Row 1 — App Identity + Inline Output Routing Pill:**
  - `Row(fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp))`:
  - Left (`Modifier.weight(1f)`):
    - `stream.appName` (`titleSmall`, `SemiBold`, `TextPrimary`, 1-line ellipsis).
    - Optional `stream.streamName` (`labelSmall`, `TextMuted`, 1-line ellipsis).
  - Right (shown when `sinks.size > 1`):
    - Compact output routing pill (`widthIn(max = 136.dp)`, `RoundedCornerShape(9.dp)`, `UcpColors.SlateSurface`, `1.dp UcpColors.SlateBorder`, `padding(horizontal = 8.dp, vertical = 5.dp)`), mirroring `PlayerSourceBadge` in `MediaControlCard`:
      - Device icon (`13.dp`) + truncated sink name (`labelSmall`, `TextSecondary`, `maxLines = 1`, `Ellipsis`) + `KeyboardArrowDown` (`14.dp`, `TextMuted`).
    - Opens `DropdownMenu` styled with **`containerColor = UcpColors.SlateSurfaceHigh`** and crisp `TextPrimary` / `AccentSky` (active sink) item styling.
- **Row 2 — Per-App Mute & Volume Slider:**
  - Preserves `40.dp` Mute squircle + `40.dp` `UcpTactilePillSlider` (`trackColor = UcpColors.SlateSurface.copy(alpha = 0.92f)`).
- **Removed:** Dedicated 3rd row for the output routing pill, making multi-app mixer lists significantly cleaner and easier to scan.

---

### 3.4 ViewModel & State Integration (`AudioViewModel.kt`)
- **Dependencies:**
  - Inject `MacroRepository` into `AudioViewModel` alongside `AudioRepository` and existing audio use cases.
- **`AudioUiState` Additions:**
  - Add `val volumeState: VolumeState = VolumeState()` (initialized from `macroRepository.volumeState.value`).
  - Expose computed helpers for resolving active output display volume/mute cleanly (preferring `volumeState` when `volumeState.available`, gracefully falling back to the default `AudioSink`'s `volume`/`muted` if `volumeState` has not synced yet).
- **Reactive Sync & Anti-Jitter Output Slider Pipeline:**
  - Collect `macroRepository.volumeState` in `init` alongside `audioRepository.audioState`, merging remote updates cleanly while respecting `isOutputVolumeLocked`.
  - Add `onOutputVolumeChange(percent: Int)`, `onOutputVolumeChangeFinished(percent: Int)`, and `toggleOutputMute()` using the exact same throttled dispatch loop (`SLIDER_THROTTLE_MS = 60 ms`), post-release settle window (`SETTLE_WINDOW_MS = 260 ms`), optimistic UI state update, and error banner reporting used by `onMicVolumeChange` / `toggleMicMute`.
  - On `refresh()`: also trigger `macroRepository.refreshVolume()` alongside `refreshAudioStateUseCase()`.
  - On `selectOutputSink(sink)`: call `cancelOutputVolumeInteraction(clearLastSent = true)` before switching so the newly selected sink's volume updates immediately without stale optimistic carry-over.
  - On `onCleared()`: cleanly cancel output volume jobs/locks alongside mic and app stream jobs.

---

## 4. File Impact Summary

### Modified Files
- `android/app/src/main/java/com/ucp/client/presentation/audio/AudioViewModel.kt` — Collect `MacroRepository.volumeState`, add anti-jitter `onOutputVolumeChange` / `onOutputVolumeChangeFinished` / `toggleOutputMute`, cancel output lock on sink switch, refresh volume on manual refresh.
- `android/app/src/main/java/com/ucp/client/presentation/audio/AudioScreen.kt` — Redesign `OutputDevicesSection` → `OutputSection` (header with active output name + `46.dp` Mute/Slider row + compact `sinks.size > 1` list), add active mic subtitle to `MicrophoneSection`, move per-app routing pill inline in `AppStreamCard` + style `DropdownMenu` with `SlateSurfaceHigh`.
- `android/app/src/test/java/com/ucp/client/presentation/audio/AudioViewModelTest.kt` — Add unit tests covering master output volume drag/throttle/settle, mute toggle, sink switch cancelling output drag lock, and remote `volumeState` sync.
- `docs/audio-studio-spec.md` — Update `AudioScreen` UI summary once implementation lands.

### Unchanged Layers
- **Go Host (`internal/service/audio.go`, `audio_pactl.go`, `volume.go`):** Zero backend changes required.
- **Protocol (`ucp-1`):** Zero protocol changes required.
- **Dashboard (`DashboardScreen.kt`, `VolumeControlCard.kt`):** Zero changes; stays automatically synchronized via shared `MacroRepository.volumeState`.

---

## 5. Verification Plan

1. **Android JVM Unit Tests (`AudioViewModelTest`):**
   - Verify `onOutputVolumeChange` / `onOutputVolumeChangeFinished` optimistic updates, throttling, final commit, and settle unlock.
   - Verify `toggleOutputMute` cancels pending slider drag and dispatches `macroRepository.toggleMute()`.
   - Verify `selectOutputSink` cancels active output volume lock so the new sink's volume syncs immediately.
   - Verify existing mic gain/mute, app mixer, and routing tests remain green.
2. **Visual & Interaction Checks:**
   - **Portrait & Landscape 2-Pane:** Verify symmetrical visual height and alignment between `Output` and `Microphone` cards.
   - **Single vs. Multiple Outputs/Mics:** Verify device switcher list hides cleanly when only 1 output/mic exists while the active device name remains clearly visible in the card header.
   - **Dashboard ↔ Audio Sync:** Drag master output slider or toggle mute on `AudioScreen` → verify Ubuntu volume updates smoothly and returning to `DashboardScreen` immediately reflects the exact same level/mute state.
   - **App Mixer:** Verify inline output routing pill truncates long sink names gracefully without crowding app titles and opens a dark `SlateSurfaceHigh` dropdown menu.
3. **Build & QA Gate:**
   - `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`
