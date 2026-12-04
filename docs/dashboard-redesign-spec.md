# DASHBOARD_REDESIGN_SPEC.md

## 1. Overview

Redesign the Android client's connected homepage (`DashboardScreen`) into a **Hybrid Modern Tonal Bento Control Center** and roll out a **Unified Auto-Hide Interactive Scrollbar (`UcpScrollbars.kt`)** across all scrollable screens in the Android app (`android/`):

1. **Modern Tonal Bento Dashboard (`DashboardScreen` + redesigned system cards):**
   - **Portrait (`maxHeight >= maxWidth`, phones & portrait tablets):** Replaces the long uniform vertical wall of cards with a **Unified Top Header**, followed by a stable, zero-layout-shift flow: **Volume & Audio Card (thick tactile pill-slider)** → **2-Column Staggered Bento Block** (tall compact **Battery** card on the left with a **Battery Detail Bottom Sheet**; stacked **Display** card + **Lock Screen / Mic Mute** quick actions on the right) → **Adaptive Media Card** (ambient glass when active, slim 1-row bar when idle) → **Compact Pinned Apps Grid** (3 columns on compact phones, 4 columns on portrait tablets; drag-to-reorder + Edit mode + `Web` & `All Apps` shortcuts).
   - **Landscape (`maxWidth > maxHeight` && `windowWidthSizeClass != Compact`):** Two-pane layout keeping the curated Bento System Controls on the left and a spacious **4-Column Pinned Apps Deck** on the right.
   - **Curated System Layout:** System widgets keep a fixed, balanced Bento arrangement; drag-to-reorder and unpin Edit mode focus exclusively on **Pinned Apps**.
2. **Unified Auto-Hide Interactive Scrollbar (`presentation/common/UcpScrollbars.kt`):**
   - Replaces the former `docs/side-panel-and-scrollbar-spec.md` (collapsible side panel is intentionally excluded from scope).
   - Provides a single sleek vertical scrollbar overlay for `ScrollState`, `LazyListState`, and `LazyGridState` with overflow gating, `1,200 ms` auto-hide, interactive fast-scroll thumb dragging/tap-to-jump, and horizontal-slider conflict guards across all **6 active screens** (`DashboardScreen`, `AppsScreen`, `DisplayScreen`, `AudioScreen`, `WebLinksScreen`, `PairingScreen`) plus `BatteryDetailBottomSheet`.

---

## 2. Previous Pain Points (Codebase Audit)

1. **Vertical Wall of Full-Width Cards (`DashboardScreen.kt`):**
   - Portrait stacked 4 full-width system cards (`TelemetryBar`, `PeripheralBatteryCard`, `VolumeControlCard`, `MediaControlCard`) plus multiple section labels before reaching the `Macro Deck`, pushing primary actions below the fold.
2. **Fragmented Controls & Navigation (`DashboardScreen.kt`, `VolumeControlCard.kt`):**
   - Host identity was split across the TopBar pill (`● Ubuntu >`) and `TelemetryBar` (`IP · MDNS`, `Ping`, `Disconnect`), wasting ~100dp of prime top space.
   - Navigation hubs were scattered: `Audio Studio` was a small icon inside `VolumeControlCard`, while `Display` and `Apps` lived as giant square tiles inside `Macro Deck` mixed with `Lock Screen` and user `Pinned Apps`.
3. **Visual Noise ("Box-in-Box") & Flat Hierarchy:**
   - Almost every card and nested chip/button used the same `SlateSurface` fill + `1.dp` border outline, creating dense visual clutter without clear tonal depth.
   - `VolumeControlCard` used a thin default Material `Slider`; `MediaControlCard` lacked ambient visual warmth when artwork/playback was active.
4. **Oversized Pinned App Tiles (`MacroKeyTile`):**
   - Pinned apps rendered as large 2-column square tiles (`aspectRatio(1.08f)`), causing heavy vertical scrolling once 4+ apps were pinned.
5. **Missing Scroll Affordance Across Long Screens:**
   - Long lists/grids (e.g., `AppsScreen` with 50+ Ubuntu desktop entries, Portrait `DashboardScreen` with many pinned apps, `DisplayScreen`, `AudioScreen`, `PairingScreen`) had no scroll position indicator or fast-scroll drag handle.

---

## 3. Visual Design System — Soft Blue Subtle Glass, Ambient Glow & Unified Pill Sliders

Refresh the dark visual language in `Theme.kt`, `presentation/common/UcpGlassVisuals.kt`, and `presentation/common/UcpPillSlider.kt` using cool dark slate surfaces (`SlateBg #0D1017`, `SlateSurface #151A24`, `SlateSurfaceHigh #1D2433`) paired with a **Soft Periwinkle / Sky Blue** primary accent (`AccentBlue #4F8CFF`, `AccentSky #82B6FF`, preserving semantic status accents `EmeraldConnected`, `AmberPending`, `RoseError`) and `Ubuntu` / `UbuntuMono` typography:

- **Soft Ambient Glow Backdrop (`Modifier.ucpAmbientBackdrop` — all screens except `PairingScreen`):**
  - Applied to `DashboardScreen`, `DisplayScreen`, `AudioScreen`, `AppsScreen`, and `WebLinksScreen` (`PairingScreen` retains its existing Horizon Signal Stage backdrop, inheriting only the unified soft-blue accent palette).
  - Static and cached via `drawWithCache` (zero lines, zero per-frame allocations, 0% idle CPU/battery): renders layered periwinkle-blue and deep-indigo radial ambient glows so frosted glass cards above carry quiet luminous depth.
- **Selective Glassmorphism + Simple Tonal Surface Contrast (`Modifier.ucpGlassSurface`):**
  - Restrains glassmorphism intentionally to primary/focal cards (`surfaceAlpha ~0.68–0.72`, subtle top-left specular sheen, delicate diagonal gradient rim border) while keeping compact tiles, idle bars, header pills, and dense lists on clean **simple tonal surfaces** (`SlateSurface` / `SlateBg`) for crisp hierarchy:
    - **Subtle Glass:** `VolumeControlCard`, `PeripheralBatteryCard`, `DisplayBentoCard`, active `MediaControlCard` (Dashboard); brightness & Night Light cards (`DisplayScreen`); Output Devices, Microphone, and App Mixer cards (`AudioScreen`); `AppsSearchBar` (`AppsScreen`); `ChromeProfileSwitcherCard` & `WebLinksSearchBar` (`WebLinksScreen`).
    - **Simple Tonal Surface (no glass):** Quick actions (`Lock`, `Mic/Audio`), `CompactPinnedAppTile`, idle `MediaControlCard`, TopBar pills, `BatteryDetailBottomSheet` rows, category chips, `AppListItemCard` rows, and `WebLinkCard` tiles.
- **Unified Tactile Pill Sliders (`UcpTactilePillSlider`):**
  - Shared thick rounded horizontal pill slider (`40–48.dp`, tap-to-seek + horizontal drag with zero vertical scroll conflict, subtle leading-edge handle pill, and integrated high-contrast monospace readout) used uniformly across `VolumeControlCard` (`0–100%`), `DisplayScreen` (Brightness `0–100%` & Night Light warm amber `1700K–6500K`), and `AudioScreen` (Microphone Gain `0–100%` & App Mixer `0–100%`).

---

## 4. Target Layout & UX Design

### 4.1 Unified Top Header (`DashboardScreen.kt`)
Merges the previous TopBar and `TelemetryBar` into a single compact status bar (~56–60dp height), immediately lifting primary controls above the fold:

- **Left (Tappable Host Identity → `onOpenPairingManage()`):**
  - Live green dot (`8.dp`, `EmeraldConnected`) beside bold host name (`connected?.host?.name ?: "Ubuntu"`, `titleMedium` bold, 1 line ellipsis) and subtle trailing `Icons.Rounded.ChevronRight` cue indicating it opens Manage Connection.
  - Monospace subtitle directly underneath (`UbuntuMonoFontFamily`, `labelSmall`, `TextSecondary`): shows `address · SOURCE` (e.g., `192.168.1.10 · MDNS`), and appends live RTT when pinged (`192.168.1.10 · MDNS · 4 ms`).
- **Right (Compact Utility Actions):**
  - **Ping Pill / Icon Button:** Compact tonal pill (`NetworkPing` icon + `"Ping"` or monospace `"${rtt}ms"` in `EmeraldConnected` after a ping).
  - **Disconnect Button:** Compact `36.dp` tonal squircle (`PowerSettingsNew`, `RoseError` tint on soft `RoseError.copy(alpha = 0.14f)` background) calling `onManualDisconnect()` + `viewModel.disconnect()`.
- **Removed:** Standalone `SYSTEM CONTROL` label and standalone `TelemetryBar` card.

### 4.2 Portrait Vertical Hierarchy & Scroll Architecture (`DashboardScreen.kt`)
To guarantee **zero layout shift** (thumb muscle memory stays constant when media starts/stops) AND native compatibility with both `sh.calvin.reorderable` and `UcpScrollbarOverlay(gridState)`:

- Portrait uses a single unified `LazyVerticalGrid(columns = GridCells.Fixed(3))` with full-line items (`span = { GridItemSpan(maxLineSpan) }`) for the top Bento modules, followed by 3-column `ReorderableItem` tiles for `Pinned Apps`:

```text
┌──────────────────────────────────────────────┐
│ ● Ubuntu Host ›               [Ping] [⏻]     │  ← Unified Top Header (Scaffold topBar)
│   192.168.1.10 · MDNS · 4 ms                 │
└──────────────────────────────────────────────┘
┌──────────────────────────────────────────────┐  ┐
│ System Volume · Headphones         [Tune ↗]  │  │ Full-Span Item 1:
│ [🔊  ██████████████░░░░░░   72%           ]  │  │ Volume & Audio Card
└──────────────────────────────────────────────┘  ┘
┌────────────────────┐  ┌──────────────────────┐  ┐
│ Power              │  │ Display        75%   │  │ Full-Span Item 2:
│ 💻 Laptop     84%  │  │ ━━━━━━━━━━━░░  🌙On  │  │ 2-Col Staggered Bento
│ ━━━                │  └──────────────────────┘  │ (Row with IntrinsicSize.Min
│ 🎧 Buds       90%  │  ┌──────────┐┌──────────┐  │  so Left & Right align cleanly)
│ ━━━                │  │  🔒 Lock ││  🎙️ Mic  │  │
│ [Details ›]        │  └──────────┘└──────────┘  │
└────────────────────┘                            ┘
┌──────────────────────────────────────────────┐  ┐
│ [Art]  Title · Artist              [Player▾] │  │ Full-Span Item 3:
│        ⏮   ↺10   [ ▶/⏸ ]   ↻10   ⏭           │  │ Adaptive Media Card
└──────────────────────────────────────────────┘  ┘ (collapses to 1-line bar if idle)

PINNED APPS              [Edit] [Web] [All Apps]  ← Full-Span Item 4: Deck Header
┌──────────┐  ┌──────────┐  ┌──────────┐          ┐
│  [Icon]  │  │  [Icon]  │  │  [Icon]  │          │ 3-Column Reorderable Grid:
│  VS Code │  │  Chrome  │  │ Terminal │          │ Compact Pinned App Tiles
└──────────┘  └──────────┘  └──────────┘          ┘
```

### 4.3 Volume & Audio Card Redesign (`VolumeControlCard.kt`)
- **Top Metadata Row:**
  - Clickable output sink chip/row (`SpeakerGroup` icon + active sink description / `"Ubuntu Audio Output"` + subtle chevron → opens `AudioScreen`).
  - Trailing **Audio Studio** tonal squircle button (`Icons.Rounded.Tune` → `onOpenAudioStudio()`), or `Retry` button when `!volumeState.available`.
  - *(Note: Quick Mic Mute moves to the dedicated Bento Quick Action tile below so the Volume header stays spacious and uncluttered; if mic is actively in use, Volume header remains clean while the Mic tile highlights in emerald/rose).*
- **Thick Tactile Horizontal Pill-Slider (`UcpTactilePillSlider`):**
  - Replaces the thin default Material `Slider` with the shared `UcpTactilePillSlider` (`48.dp` tall, `RoundedCornerShape(15.dp)`, from `presentation/common/UcpPillSlider.kt`):
    - Filled active track gradient (`AccentBlue` → `AccentSky`, aliased via `UbuntuOrange` → `UbuntuCoral`, or muted `SlateSurfaceHigh` when muted/0%) with smooth width animation when synced remotely and immediate zero-lag tracking during finger drag (`detectHorizontalDragGestures` + tap-to-seek).
    - Dedicated **Mute Toggle Squircle** (`48.dp`, `volumeIconFor(...)`) positioned beside the pill track (tappable to toggle mute/unmute without accidental drag).
    - Embedded monospace **`72%` / `MUTED`** readout pinned on the trailing side with high-contrast legibility against both filled and unfilled track regions.
  - Preserves all existing ViewModel interaction locking, debounce/pacing, mute restore hint (`"Tap icon to restore X%, or drag bar to unmute"`), and unavailable state handling.
  - Horizontal drag gesture never conflicts with vertical screen scrolling.

### 4.4 2-Column Staggered Bento Block (`DashboardScreen.kt`, `PeripheralBatteryCard.kt`)
Rendered as a `Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp))` with two equal-weight lanes (`Modifier.weight(1f)`):

#### Left Lane — Compact Battery Bento Card (`PeripheralBatteryCard.kt`)
- Fills the matched height of the right lane (`Modifier.fillMaxHeight()`) with `ucpGlassSurface(surfaceAlpha = 0.70f)` (`22.dp` radius) and subtle severity tint border when a device is `LOW` (`AmberPending`), `CRITICAL` (`RoseError`), or `!batteryState.available` (`RoseError`).
- **Header:** `"Power"` title + subtle refresh icon button (or spinning `CircularProgressIndicator` while refreshing) + small `7.dp` amber dot if `bluezHint.show`.
- **Body (Scannable Vertical Device List):**
  - Displays up to **3 devices** inline (prioritizing critical/low or connected order), each as a compact row: category icon (`Laptop`, `Headphones`, `Mouse`, etc.) + 1-line truncated name + bold monospace percentage (`84%` + bolt icon if charging) + slim `3.5.dp` rounded colored progress bar beneath.
  - When `devices.isNotEmpty()`, renders a subtle footer row showing `"+N more"` (when > 3 devices) or `"Details"` with a trailing `ChevronRight`.
  - **Empty / Syncing / Unavailable States:** Clean compact status icon + muted copy (`"No battery devices"` + optional `"Tap for Bluetooth hint"` when `bluezHint.show` / `"Syncing battery status..."` / `"Monitor unavailable"` + `"Tap to retry"`) while keeping balanced visual height.
- **Tap Interaction → `BatteryDetailBottomSheet`:**
  - Tapping the card or any device row opens a Material 3 `ModalBottomSheet` (`containerColor = UcpColors.SlateSurface`) with an embedded `UcpScrollbarOverlay(scrollState)` showing:
    - Sheet header (`Power & Peripherals` + Refresh action).
    - Full scrollable list of all devices (pre-highlighting the tapped device if applicable), including **Galaxy Buds / multi-component 3-column breakdown (`Left / Right / Case`)**, full battery bar, connection badge (`Bluetooth` / `Internal`), power state badge (`Charging` / `Discharging`), time remaining (`2h 15m left` / `45m to full`), battery health %, and relative update timestamp.
    - `BlueZExperimentalHintBanner` inside the sheet whenever `batteryState.bluezHint.show` is true (keeping the main dashboard card clutter-free!).

#### Right Lane — Stacked Display Card + Quick Actions Row
`Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp))`:

1. **Display Status Card (Top):**
   - Full-width within right lane (`ucpGlassSurface(surfaceAlpha = 0.70f)`, amber tint/border when Night Light is active/enabled), clickable → `onOpenDisplay()`.
   - Shows `Icons.Rounded.Brightness6` squircle icon + `"Display"` label + trailing chevron.
   - Live readout from `state.displayState`:
     - Prominent monospace brightness percentage (e.g., `75%` from `displayState.masterBrightness` or single controllable display) + slim `4.dp` brightness indicator bar.
     - Compact subtitle/badge: display count/label (e.g., `"2 displays"` or `"Laptop display"`) + warm amber **`Night`** pill when `nightLight.enabled || nightLight.active`.
2. **Quick Actions Row (Bottom, 2 Compact Side-by-Side Tiles):**
   - `Row(horizontalArrangement = Arrangement.spacedBy(10.dp))`:
   - **Tile A — Lock Screen:**
     - Tonal card (`18.dp` radius, height ~76–82dp) with `Icons.Rounded.Lock` icon (or `CircularProgressIndicator` while executing) + `"Lock"` label.
     - Executes `viewModel.lockScreen()` (dispatches `lock_screen` macro action, preserving existing protocol & banner feedback).
   - **Tile B — Mic Mute (with Graceful Fallback):**
     - When `audioState.synced && audioState.micAvailable`: displays `Mic` / `MicOff` icon + `"Mic"` / `"Muted"` label, tinted `RoseError` when muted, `EmeraldConnected` with live emerald badge dot when `audioState.micInUse && !micMuted` (or `AmberPending` badge dot when `audioState.micInUse && micMuted`), neutral tonal surface when idle. Tapping calls `viewModel.toggleMicMute()`.
     - When mic is unavailable or not yet synced: gracefully shows an **`Audio`** shortcut tile (`Icons.Rounded.Tune` → `onOpenAudio()`) so the 2-tile row stays perfectly symmetrical without dead space.

### 4.5 Adaptive Media Card Redesign (`MediaControlCard.kt`)
- **Active State (`mediaState.available && mediaState.hasActivePlayer`):**
  - Full-width `22.dp` subtle frosted glass card (`ucpGlassSurface`) featuring a soft `AccentBlue` tint when playing (neutral glass when paused) for quiet visual richness.
  - **Row 1:** `58.dp` rounded album artwork (`15.dp` radius, preserving existing Coil `SubcomposeAsyncImage` fallback + pooled `±Ns` seek overlay animation) + Title/Artist crossfade (`Modifier.weight(1f)`) + compact `PlayerSourceBadge` dropdown switcher pill **aligned on the right** (`widthIn(max = 112.dp)`).
  - **Row 2:** Balanced playback transport row (`SkipPrevious`, conditional `Replay10`, prominent `46.dp` circular `AccentBlue → AccentSky` Play/Pause button with animated icon morph, conditional `Forward10`, `SkipNext`).
- **Idle State (`!mediaState.hasActivePlayer`):**
  - Smoothly animates (`animateContentSize()`) down into a **slim single-line simple tonal bar** (non-glass `SlateSurface`, ~52dp height): subtle `MusicNote` badge + `"No media playing"` (`TextSecondary`) + subtle `"Idle"` pill — taking minimal vertical space and never shifting the Volume or Bento widgets above.
- **Unavailable State (`!mediaState.available`):**
  - Compact single-line error strip with `Retry` pill button calling `onRetryUnavailable()`.

### 4.6 Pinned Apps Deck (`DashboardScreen.kt`)
- **Section Header (`PinnedAppsHeader`):**
  - Left: `"PINNED APPS"` (`labelSmall`, `TextMuted`) + subtle count when non-empty.
  - Right:
    - `Edit` / `Done` tonal pill button (shown only when `pinnedApps.isNotEmpty()`).
    - **`Web`** tonal pill button (`Icons.Rounded.Language` + `"Web"` → `onOpenWebLinks()`), always visible for 1-tap access to `WebLinksScreen`.
    - **`All Apps`** tonal pill button (`Icons.Rounded.Apps` + `"All Apps"` → `onOpenApps()`), always visible for 1-tap access to the full Ubuntu launcher.
  - When `isEditDeckMode == true`, shows subtle inline hint `"Tap an app to unpin"` in `AccentSky` (`UbuntuCoral` alias).
- **Compact 3-Column App Grid (Portrait) / 4-Column (Landscape):**
  - Renders `state.pinnedApps` (filtered `macroTiles.filter { it.isPinnedApp }`) as compact rounded tiles (`18.dp` radius, centered vertical layout: `44.dp` `NativeAppIconBox` + 1-line `labelMedium` app name below, height ~96–104dp — roughly half the vertical footprint of the old 2-column square tiles).
  - **Interactions:**
    - Normal mode: tap launches app (`viewModel.executeTile(tile)`) with inline spinner on icon; long-press drags to reorder via `sh.calvin.reorderable` (`rememberReorderableLazyGridState`), offsetting indices cleanly by `headerItemCount` in Portrait.
    - Edit mode: each tile shows a crisp top-right `RoseError` `×` badge; tapping immediately unpins the app (`viewModel.unpinTile(tile)`).
- **Empty State (`pinnedApps.isEmpty()`):**
  - Full-span compact tonal prompt card (`height ~76.dp`): `Icons.Rounded.Apps` squircle + `"No pinned apps yet"` / `"Open All Apps to pin your favorite Ubuntu launchers"` + trailing chevron → `onOpenApps()`.

### 4.7 Responsive Landscape vs Portrait Layout
- **Portrait (`maxHeight >= maxWidth`, phones & portrait tablets):** Always uses the unified single-pane vertical flow (`Volume` → `2-Col Staggered Bento` → `Adaptive Media` → `Pinned Apps` with 3 columns on compact phones and 4 columns on portrait tablets) — never splits into a 2-pane left/right layout in portrait. The same `maxWidth > maxHeight && windowWidthSizeClass != Compact` orientation guard is also enforced on `DisplayScreen` and `AudioScreen` (matching `PairingScreen`).
- **Landscape (`maxWidth > maxHeight` && `windowWidthSizeClass != Compact`):**
  - Preserves the 2-pane Stream-Deck split inside `Scaffold` with the same **Unified Top Header**:
    - **Left Pane (`Modifier.weight(1.0f)`):** Scrollable `Column` (`rememberScrollState()`) wrapped with `UcpScrollbarOverlay(scrollState)` containing `VolumeControlCard`, 2-Column Staggered Bento (`Battery` + `Display` / `Lock & Mic`), and `MediaControlCard`.
    - **Right Pane (`Modifier.weight(1.25f)`):** Fixed `PinnedAppsHeader` + scrollable `LazyVerticalGrid(columns = GridCells.Fixed(4))` wrapped with `UcpScrollbarOverlay(gridState)` for reorderable compact `Pinned Apps` (or empty prompt card).

### 4.8 ViewModel & Persistence Compatibility (`DashboardViewModel.kt`, `UcpDatabase.kt`)
- **Zero Macro Tile Migration:** Kept `DEFAULT_TILES` untouched in `UcpDatabase` (subsequently bumped to `version = 3` via `MIGRATION_2_3` for the separate `web_links` table) so existing installations upgrade seamlessly.
- **`DashboardUiState` Additions:**
  - Computed properties `val pinnedApps: List<MacroTile>` (`macroTiles.filter { it.isPinnedApp }`), `val hasPinnedApps: Boolean`, and `val isLockScreenExecuting: Boolean`.
  - Battery bottom sheet visibility is held in screen-local `rememberSaveable` (`showBatterySheet`) paired with `selectedBatteryDeviceId` in `DashboardUiState` so tapping any device opens the sheet focused on that device and dismissing clears selection cleanly.
- **`DashboardViewModel` Additions:**
  - `fun lockScreen()`: executes the `lock_screen` macro action (matching `"macro-lock-screen"` / `"lock_screen"`) using `executingTileId` guard & banner feedback, keeping full parity with the previous Lock Screen tile.
  - `fun reorderPinnedApps(fromPinnedIndex: Int, toPinnedIndex: Int)`: reorders the pinned apps subset cleanly and persists the complete tile order via `macroRepository.reorderMacroTiles(orderedIds)` (debounced `120 ms`) without disrupting hidden default tile positions.

---

## 5. Unified Auto-Hide Interactive Scrollbar Specification

### 5.1 Reusable Component (`presentation/common/UcpScrollbars.kt`)
Provide composable overlay wrappers with shared visual language, animation lifecycle, and math helpers for all three Compose scroll state types:
- `UcpScrollbarOverlay(scrollState: ScrollState, modifier: Modifier = Modifier, ...)`
- `UcpScrollbarOverlay(listState: LazyListState, modifier: Modifier = Modifier, ...)`
- `UcpScrollbarOverlay(gridState: LazyGridState, modifier: Modifier = Modifier, ...)`

Each overlay is placed inside the container's `Box` aligned to `Alignment.CenterEnd` (overlapping the outer trailing gutter so content width is never reduced).

### 5.2 Visual & Auto-Hide Lifecycle
- **Overflow Gate:**
  - Renders **nothing** when content does not overflow:
    - `ScrollState`: `scrollState.maxValue <= 0`
    - `LazyListState` / `LazyGridState`: `totalItemsCount == 0` or all items fit completely inside the viewport (`visibleItemsInfo.size >= totalItemsCount` and first/last items are not clipped past viewport bounds).
- **Auto-Hide Animation:**
  - `150 ms` smooth fade-in to `1f` when `isScrollInProgress == true` or user is actively dragging the scrollbar thumb.
  - Stays visible for **`1,200 ms`** after scrolling/dragging stops.
  - `400 ms` smooth fade-out to `0f`.
- **Thumb Geometry & Styling:**
  - Invisible hit-target gutter: `16.dp` wide anchored at trailing edge (`padding(end = 3.dp, top = 6.dp, bottom = 6.dp)`).
  - Visible thumb pill (`CircleShape`):
    - Width: `4.dp` while scrolling, smoothly animating (`animateDpAsState`) to `6.dp` while actively dragged.
    - Minimum thumb height: `36.dp` (proportionally scaled to `viewportHeight / totalContentHeight`, clamped to `[36.dp, trackHeight * 0.85f]`).
    - Color: `UcpColors.TextMuted.copy(alpha = 0.55f)` during normal scroll → `UcpColors.AccentSky.copy(alpha = 0.90f)` (`UbuntuCoral` alias) while actively dragged.

### 5.3 Interactive Fast-Scroll Dragging & Conflict Guard
- **Direct Thumb/Track Dragging & Tap-to-Jump:**
  - Uses `pointerInput` on the trailing `16.dp` edge strip (enabled only when content overflows), supporting both vertical drag (`detectVerticalDragGestures`) and tap-to-jump (`detectTapGestures`).
  - **`ScrollState`:** Maps normalized vertical drag fraction `0f..1f` (`(y - thumbHalf) / trackTravel`) directly to `scrollState.scrollTo((fraction * maxValue).roundToInt())`.
  - **`LazyListState` / `LazyGridState`:** Computes average item/row extent from `layoutInfo.visibleItemsInfo` + `totalItemsCount` (accounting for multi-column spans in `LazyGridState`) for smooth thumb metric rendering (`computeLazyScrollbarMetrics`), and maps drag/tap fraction via `scrollFractionToLazyTargetIndex(fraction, totalItemsCount)` (`(fraction * (totalItemsCount - 1)).roundToInt()`) into `scrollToItem(targetIndex)` inside `rememberCoroutineScope()`.
  - Subtle haptic tick (`HapticFeedbackType.TextHandleMove`) on drag start.
- **Gesture Conflict Guard:**
  - Because `DashboardScreen`, `DisplayScreen`, and `AudioScreen` contain horizontal sliders and `DashboardScreen` / `WebLinksScreen` contain `ReorderableItem` long-press drag handles, the scrollbar overlay MUST sit strictly in the **outer `14–16.dp` trailing screen margin** (outside the `18.dp` horizontal card padding) and only attach vertical drag listeners when overflowing — guaranteeing horizontal slider drags and card taps/reorders are never intercepted.

### 5.4 Target Screen Rollout (All 6 Active Screens + Battery Sheet)
Audited against existing scroll containers in `android/app/src/main/java/com/ucp/client/presentation/`:

| Screen | Scroll Container(s) | Scrollbar Overload |
|---|---|---|
| `DashboardScreen` | Portrait `LazyVerticalGrid` (3/4-col) + Landscape left `verticalScroll` & right `LazyVerticalGrid` (4-col) | `LazyGridState` + `ScrollState` |
| `BatteryDetailBottomSheet` | Modal bottom sheet content `verticalScroll` (`PeripheralBatteryCard.kt`) | `ScrollState` |
| `AppsScreen` | List mode `LazyColumn` + Grid mode `LazyVerticalGrid` | `LazyListState` + `LazyGridState` |
| `DisplayScreen` | Portrait `verticalScroll` + Landscape left & right `verticalScroll` | `ScrollState` |
| `AudioScreen` | Portrait `verticalScroll` + Landscape left & right `verticalScroll` | `ScrollState` |
| `WebLinksScreen` | Reorderable `LazyVerticalGrid` (2-col portrait / 3-col landscape) | `LazyGridState` |
| `PairingScreen` | `RaisedDevicePanel` internal `LazyColumn` (Nearby + Saved hosts) | `LazyListState` |

---

## 6. File Impact Summary

### New Files
- `android/app/src/main/java/com/ucp/client/presentation/common/UcpGlassVisuals.kt` — Reusable `Modifier.ucpAmbientBackdrop` (cached radial soft-blue ambient glow, zero grid lines) and `Modifier.ucpGlassSurface` (subtle frosted dark glassmorphism).
- `android/app/src/main/java/com/ucp/client/presentation/common/UcpPillSlider.kt` — Unified `UcpTactilePillSlider` shared across Volume, Display Brightness, Night Light, Mic Gain, and App Mixer controls.
- `android/app/src/main/java/com/ucp/client/presentation/common/UcpScrollbars.kt` — Unified auto-hide interactive scrollbar (`ScrollState`, `LazyListState`, `LazyGridState`) + pure math helpers.
- `android/app/src/test/java/com/ucp/client/presentation/common/UcpScrollbarsTest.kt` — Pure JVM unit tests for thumb fraction/height/offset and drag-to-scroll mapping.

### Modified / Adopting Files
- `android/app/src/main/java/com/ucp/client/presentation/theme/Theme.kt` — Cool dark slate surfaces (`#0D1017` / `#151A24` / `#1D2433`) and Soft Periwinkle / Sky Blue primary accents (`AccentBlue #4F8CFF`, `AccentSky #82B6FF`).
- `android/app/src/main/java/com/ucp/client/presentation/dashboard/DashboardScreen.kt` — `ucpAmbientBackdrop`, Unified Top Header, Portrait 3/4-col grid with full-span Bento modules + `PinnedAppsHeader` (`Edit`, `Web`, `All Apps`) + Pinned Apps, Landscape 2-pane layout (`maxWidth > maxHeight`), Display (glass) & Quick Action (simple tonal) Bento tiles, scrollbar integration.
- `android/app/src/main/java/com/ucp/client/presentation/dashboard/VolumeControlCard.kt` — Subtle glass Bento card + `UcpTactilePillSlider`.
- `android/app/src/main/java/com/ucp/client/presentation/dashboard/PeripheralBatteryCard.kt` — Subtle glass compact Bento battery summary card + `BatteryDetailBottomSheet` with `UcpScrollbarOverlay` (preserving existing helper functions & Galaxy Buds component grid).
- `android/app/src/main/java/com/ucp/client/presentation/dashboard/MediaControlCard.kt` — Subtle glass active card (with right-aligned `PlayerSourceBadge` pill) + slim 1-line simple tonal idle bar.
- `android/app/src/main/java/com/ucp/client/presentation/dashboard/DashboardViewModel.kt` — `pinnedApps` selector, `lockScreen()`, `reorderPinnedApps()`, `clearSelectedBatteryDevice()`.
- `android/app/src/main/java/com/ucp/client/presentation/apps/AppsScreen.kt` — Apply `ucpAmbientBackdrop`, subtle glass `AppsSearchBar`, simple tonal app rows, and `UcpScrollbarOverlay` on `LazyColumn` & `LazyVerticalGrid`.
- `android/app/src/main/java/com/ucp/client/presentation/display/DisplayScreen.kt` — Apply `ucpAmbientBackdrop`, selective `ucpGlassSurface` on brightness & Night Light cards, `UcpTactilePillSlider`, `maxWidth > maxHeight` Portrait guard, and `UcpScrollbarOverlay`.
- `android/app/src/main/java/com/ucp/client/presentation/audio/AudioScreen.kt` — Apply `ucpAmbientBackdrop`, selective `ucpGlassSurface` on Output/Mic/Mixer cards, `UcpTactilePillSlider`, `maxWidth > maxHeight` Portrait guard, and `UcpScrollbarOverlay`.
- `android/app/src/main/java/com/ucp/client/presentation/web/WebLinksScreen.kt` — Apply `ucpAmbientBackdrop`, selective `ucpGlassSurface` on `ChromeProfileSwitcherCard` & `WebLinksSearchBar`, simple tonal `WebLinkCard` tiles & chips, `maxWidth > maxHeight` Portrait guard, and `UcpScrollbarOverlay`.
- `android/app/src/main/java/com/ucp/client/presentation/pairing/PairingScreen.kt` — Attach `UcpScrollbarOverlay` to `RaisedDevicePanel` `LazyColumn` (keeping existing Horizon Signal Stage backdrop).

---

## 7. Verification Plan

- **Android JVM Unit Tests:**
  - `UcpScrollbarsTest`: verify pure math helpers for thumb height clamping (`>= 36.dp`), normalized offset (`0f..1f`), overflow detection (`maxValue == 0`, exact fit, single-item, large-list), and drag-fraction → scroll-offset / grid-item-index mapping.
  - `DashboardViewModelTest`: verify `pinnedApps` filtering, `lockScreen()` macro dispatch, `reorderPinnedApps()` order persistence while preserving non-pinned default tile rows, and existing volume/media/battery/display tests remain green.
  - `PeripheralBatteryCardTest`: verify existing battery formatting, severity, component status, and BlueZ hint helpers remain green.
- **Visual & Interaction Checks:**
  - Portrait (`Compact`): verify Unified Top Header, thick pill Volume slider drag (no scroll conflict), balanced 2-col Staggered Bento (0 devices, 1–3 devices, 4+ devices, mic available vs unavailable), Battery Bottom Sheet (including Galaxy Buds L/R/Case + BlueZ hint), Adaptive Media idle ↔ playing animation with zero upward layout shift, and 3-col Pinned Apps drag-to-reorder & Edit unpin.
  - Landscape / Tablet (`Medium`/`Expanded`): verify 2-pane split with independent scrollbars on left & right panes.
  - Scrollbar rollout: verify auto-hide (`1,200 ms`), zero rendering when non-overflowing, interactive fast-scroll thumb drag on `AppsScreen` / `DashboardScreen` / `DisplayScreen` / `AudioScreen` / `WebLinksScreen` / `PairingScreen` / `BatteryDetailBottomSheet`, and zero interference with horizontal sliders or reorder drag handles.
- **Build & QA Gate:**
  - `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`
