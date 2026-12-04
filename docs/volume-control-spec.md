# VOLUME_CONTROL_SPEC.md

## 1. Overview
Implement a volume control component using a slider that allows users to adjust system audio volume, monitor the current volume level, and toggle mute/unmute directly.

## 2. Volume Slider
- Use the shared thick tactile horizontal pill-slider (`UcpTactilePillSlider` from `presentation/common/UcpPillSlider.kt`, `48.dp` height, `RoundedCornerShape(15.dp)`, Soft Periwinkle Blue gradient fill `AccentBlue → AccentSky`) with range `0–100`, supporting both horizontal drag and tap-to-set without conflicting with vertical screen scrolling.
- Pair with a dedicated leading mute squircle button (`48.dp`) and embedded high-contrast monospace percentage / `MUTED` readout on the trailing edge of the pill.
- Apply volume changes to the Ubuntu audio system in real time.
- Display the current volume percentage.
- Keep the slider synchronized with external system volume changes.

## 3. Mute Behavior
- Volume `0` → Mute automatically ACTIVE.
- Volume above `0` → Mute automatically INACTIVE.
- Users can toggle mute/unmute by clicking the volume icon.
- When mute is activated, save the last non-zero volume level.
- When mute is deactivated, restore the previously saved volume level.
- If the user moves the slider above `0` while muted, automatically deactivate mute.

## 4. Volume Icons
Use icons based on the current volume level:

| Volume Level | Icon (`Icons.AutoMirrored.Rounded.*`) | Description |
|---|---|---|
| 0 (or muted) | `VolumeOff` | Muted |
| 1–33 | `VolumeMute` | Low |
| 34–66 | `VolumeDown` | Medium |
| 67–100 | `VolumeUp` | High |

The icon must update automatically whenever the volume level changes.

The volume icon must also function as a mute toggle:
- Click → Activate mute.
- Click again → Deactivate mute and restore the previous volume.

## 5. State Synchronization
- Slider, percentage, icon, and mute state must always remain synchronized.
- External volume changes (keyboard shortcuts, system tray, or other applications) must be reflected in the UI.
- Prevent conflicts between slider interactions and system audio events.
- Avoid sending redundant audio commands when the value has not changed.

## 6. Edge Cases
- If the previous volume was `0`, unmute should use a reasonable fallback volume, such as `50%`.
- If the audio service is unavailable, display an unavailable state without crashing the application.
- Preserve the previous volume when mute is activated.
- Never exceed the system's supported volume limit unnecessarily.
- Handle audio output device changes (speakers, headphones, HDMI, etc.).

## 7. Acceptance Criteria
- [x] Slider adjusts system volume in real time.
- [x] Volume `0` automatically activates mute.
- [x] Volume above `0` automatically deactivates mute.
- [x] Icon changes according to the current volume level.
- [x] Clicking the icon toggles mute/unmute.
- [x] Unmuting restores the previous volume.
- [x] External volume changes are synchronized with the UI.
- [x] Audio output device changes are handled correctly.
- [x] No application crash when the audio service is unavailable.

## 8. Implementation Notes
Treat `volume level` and `mute state` as separate internal system properties.

Although volume `0` should automatically activate mute, do not assume that setting the volume to `0` and explicitly enabling system mute are always identical operations.

Ensure the implementation remains compatible with Ubuntu's audio stack (PipeWire/PulseAudio).

- **Wire & Sync Details (`internal/service/volume.go`, `DashboardViewModel.kt`):** Uses `volume_get`, `volume_set`, `volume_toggle_mute`, and `volume_set_mute` over `ucp-1`, with host-pushed `volume_state` driven by `pactl subscribe` (`sink`/`server`, `80 ms` debounce, `2 s` fast-path cache), Android drag pacing (`25 ms` dispatch interval, `220 ms` settle grace), and `50%` unmute fallback volume.