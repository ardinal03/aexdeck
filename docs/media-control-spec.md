# MEDIA_PLAYER_CONTROL_SPEC.md

## 1. Overview

Implement a minimal, modern, and compact Media Player Control component in Ubuntu Control Panel.

The component must operate independently of Volume Control and provide playback management for supported media applications on Ubuntu.

Architecture:
- **Ubuntu Host (Go):** Native MPRIS over D-Bus engine (`github.com/godbus/dbus/v5`) and real-time `media_state` broadcaster over `ucp-1`.
- **Android Client (Jetpack Compose):** Dedicated `MediaControlCard` positioned below the 2-Column Staggered Bento block on the Dashboard (see `docs/dashboard-redesign-spec.md`), styled with subtle frosted glass (`ucpGlassSurface`) when active and collapsing into a slim single-line simple tonal bar when idle (no GTK3 desktop widget).

## 2. UI Design

Create a compact media player interface with the following elements:

### Media Information
- Album artwork or application icon.
- Track or video title.
- Artist or application name.
- Playback status.

### Playback Controls
- Previous track.
- Rewind 10 seconds.
- Play/Pause.
- Forward 10 seconds.
- Next track.

### Seek Bar / Progress Tracking
- Deferred for now (removed until a better tracking mechanism is chosen); keep the card compact with metadata, artwork, and playback controls.

### Design Requirements
- Place `MediaControlCard` below the 2-Column Staggered Bento block with full width (`fillMaxWidth()`), so idle ↔ active height changes never shift Volume or Bento controls above.
- In Portrait (`maxHeight >= maxWidth`, phones & portrait tablets), use unified vertical scrolling (Volume → 2-Col Staggered Bento → Media Control → Pinned Apps); in Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`), place inside the scrollable left pane.
- Row 1 lays out `[Album Artwork (58.dp)]` + `[Title / Artist (weight 1f)]` + `[PlayerSourceBadge pill aligned on the right (widthIn(max = 112.dp))]`.
- Remove the obsolete `"Media Deck (Coming soon)"` placeholder tile from the Macro Deck.
- Keep album artwork compact with animated crossfade and retained painter during transitions.
- Make Play/Pause the primary control (`AccentBlue → AccentSky` circular button).
- Use subtle icons and consistent spacing matching the Soft Blue dark glass `UcpColors` theme.
- Avoid unnecessary decorative elements.
- Truncate long titles gracefully.

## 3. Playback Controls

| Control | Action |
|---|---|
| Previous | Play previous track |
| Rewind | Seek backward 10 seconds |
| Play | Resume playback |
| Pause | Pause playback |
| Forward | Seek forward 10 seconds |
| Next | Play next track |

Requirements:
- Play/Pause icon must reflect the current playback state.
- Previous and Next must respect the player's capabilities (`CanGoPrevious`, `CanGoNext`), remaining disabled when unavailable.
- Rewind and Forward (`-10s` / `+10s`) are hidden when `CanSeek = false` (leaving `Previous / Play-Pause / Next`).
- Disable unavailable controls.
- Execute commands without opening the media player application.

## 4. Seek Bar (Deferred)

Interactive seek bar and live playback position tracking are intentionally deferred until a better approach is chosen. Do not display a progress slider or elapsed/duration timestamps in the card.

## 5. Rewind and Forward

Implement dedicated rewind and forward buttons.

Default interval:
- Rewind: 10 seconds.
- Forward: 10 seconds.

Behavior:
- Rewind must not seek below zero.
- Forward must not exceed the media duration.
- Prefer MPRIS `SetPosition(trackId, targetPos)` when a valid track ID & position are present (preventing browser seek offset clamping), falling back to `Seek(offset)`.
- Hide both controls when `CanSeek = false`.
- **Tap Pooling (Trailing Debounce — 380ms):**
  - Rapid consecutive taps accumulate into a single relative offset (e.g., 3x `+10s` → single `Seek(+30s)` after 380ms of inactivity) to avoid repeated player rebuffering.
  - Opposite-direction taps within the window apply net algebra (e.g., `+30s` then `-10s` → `+20s`; netting to `0s` cancels the seek with zero commands sent).
  - Pending unsent seeks are cancelled automatically on `Next`, `Previous`, player switch, track change, or disconnect.
  - Display immediate zero-layout-shift feedback (`+30s` / `-20s`) as a scrim overlay on the album artwork thumbnail.

## 6. Media Information

Display:
- Media title.
- Artist or application name.
- Album artwork when available.
- Current playback status.

Requirements:
- Update metadata automatically when the active track changes.
- Deliver album artwork using a **Hybrid + Cache Hash** strategy:
  - Ubuntu host resolves local `file://` and `data:` artwork, resizes to a compact thumbnail (~160px JPEG, or small WebP pass-through), caches by `artwork_id` hash, and serves bytes on demand via `media_get_artwork`.
  - Remote `https://` artwork URLs are passed to Android Coil directly, with host fetch fallback via `media_get_artwork` if needed.
- Use application icons or a default media icon when artwork is unavailable.
- Gracefully handle missing metadata.
- Support YouTube media sessions exposed by compatible browsers.

## 7. Media Session Integration

Use Linux MPRIS over D-Bus.

Requirements:
- Automatically detect MPRIS-compatible media players.
- Retrieve metadata and playback status.
- Send playback commands through the selected MPRIS session.
- Listen for D-Bus property changes.
- Detect player registration and unregistration dynamically.
- Avoid unnecessary polling when D-Bus signals are available.

## 8. Multiple Media Players

When multiple media sessions are available:

- Prioritize the currently playing session.
- If no session is playing, select the most recently active available session.
- Keep the selected session consistent until another session becomes the active playback source.
- Always display a compact `PlayerSourceBadge` pill on the right of Row 1 (`widthIn(max = 112.dp)`) showing playback status dot and active player name; when more than one player is active, show count + dropdown chevron (`Player · N ▾`) allowing manual selection via `media_select_player`.
- Never send commands to multiple players simultaneously.
- Handle player termination gracefully.
- Automatically select another available session when the current session disappears.

## 9. State Synchronization

Keep all UI elements synchronized with the selected media session.

Listen for:
- `PlaybackStatus` changes.
- `Metadata` changes.
- `CanPlay`, `CanPause`, `CanGoNext`, and `CanGoPrevious`.
- `CanSeek` changes.
- Player registration and unregistration.

Requirements:
- Reflect external playback changes automatically.
- Avoid redundant D-Bus commands and avoid periodic polling.

## 10. Empty State

When no compatible media player is active:

- Collapse into a compact single-row card that smoothly expands when a media session appears.
- Display a default media icon.
- Show "No media playing".
- Hide playback controls and hide the seek bar.
- Maintain the component's visual consistency with `VolumeControlCard`.

## 11. Error Handling

Handle the following situations gracefully:

- Media player becomes unavailable.
- D-Bus connection is interrupted.
- Metadata is missing or invalid.
- Media duration is unavailable.
- Seeking is unsupported.
- Playback command fails.
- Current media session terminates during interaction.

Never allow media control failures to crash Ubuntu Control Panel.

## 12. Technical Requirements

- Use MPRIS over D-Bus as the primary integration method.
- Do not implement an audio or video playback engine.
- Do not embed a media player.
- Do not launch applications to retrieve media information.
- Keep Media Player Control independent of Volume Control.
- Avoid unnecessary background processes.
- Use asynchronous D-Bus operations where appropriate.
- Ensure compatibility with Ubuntu GNOME and supported MPRIS applications.

## 13. Acceptance Criteria

- [x] Automatically detect compatible media players.
- [x] Display media title and artist/application name.
- [x] Display album artwork when available.
- [x] Previous and Next controls work correctly.
- [x] Play/Pause works correctly.
- [x] Rewind 10 seconds works correctly.
- [x] Forward 10 seconds works correctly.
- [ ] ~~Display current playback position / total duration / interactive seek bar~~ (Deferred).
- [x] Unsupported seeking is handled correctly (`-10s`/`+10s` hidden when `CanSeek = false`).
- [x] YouTube sessions work when exposed through browser MPRIS.
- [x] Playback state and metadata update automatically.
- [x] Multiple media sessions are handled correctly.
- [x] Empty state is displayed when no media session exists.
- [x] UI remains minimal, compact, and responsive.
- [x] No application crash when a media session becomes unavailable.

## 14. Implementation Priority

### Phase 1 — Core Playback
- MPRIS integration.
- Media session detection.
- Metadata display.
- Previous, Play/Pause, and Next.

### Phase 2 — Seek Functionality
- Playback position tracking.
- Duration display.
- Interactive seek bar.
- Rewind and Forward 10 seconds.
- Capability-based control availability.

### Phase 3 — Session Management
- Multiple media player handling.
- Automatic active-session selection.
- Dynamic session switching.
- Error handling and synchronization improvements.

Implement incrementally while preserving the independence of Media Player Control and Volume Control.