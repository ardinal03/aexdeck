# PAIRING_REDESIGN_SPEC.md

## 1. Overview

Redesign `PairingScreen` (both initial pairing and `Manage Connection` mode) into a **Split Horizon Stage + Adaptive Raised Device Panel** layout: an atmospheric, sleek dark-glow signal stage on top (with zero idle animation overhead) paired with a raised bottom device panel that surfaces discovered Ubuntu PCs and saved hosts directly for 1-tap connection without secondary host-list modal sheets or dead empty space when only 1 PC is present.

---

## 2. Previous Pain Points (Codebase Audit)

1. **Giant Radar Dominance (`RadarPairingCanvas.kt`, `PairingScreen.kt`):**
   - `RadarPairingCanvas` consumed ~60–70% of portrait height (`maxWidth = 340.dp`) while displaying small orbiting circles (`56.dp`) with `9.sp` labels and no IP/port visibility.
2. **Hidden Device List (`PairingSheets.kt`):**
   - `DISCOVERED NEARBY` and `RECENTLY CONNECTED` host cards were tucked inside `HostListSheet` behind a small `"View hosts (N nearby)"` pill instead of appearing directly on the main screen.
3. **Flat List Empty-Space Problem:**
   - Replacing the radar with a thin top bar + flat list left ~65% dead dark space below when only 1 Ubuntu PC was online.
4. **Unused Saved-Host Removal (`Repositories.kt`):**
   - `SavedHostRepository.removeSavedHost(address, tcpPort)` was implemented with no UI affordance to forget stale hosts.
5. **Redundant Button & TopBar Copy:**
   - TopBar subtitle mentioned `"Tap an Ubuntu host on the radar to connect"` even in `manageMode`, and `manageMode` had no direct `Disconnect` action in the main screen dock.

---

## 3. Target Layout & UX Design

### 3.1 Full-Bleed Atmospheric Backdrop & Top Bar (`PairingScreen.kt`)
- Sleek dark `SlateBg` (`#0D1017`) backdrop with subtle radial ambient glow tinted by state (unified Soft Periwinkle / Sky Blue `AccentBlue`/`AccentSky` when scanning/ready, `EmeraldConnected` when connected, `RoseError` when offline). Intentionally keeps its own state-tinted Horizon Signal Stage backdrop rather than the static `ucpAmbientBackdrop` used on connected screens.
- **Normal Mode:** Title `"Ubuntu Control"`, subtitle `"Connect to your Ubuntu PC on local Wi-Fi"`.
- **`manageMode`:** Back arrow (`ArrowBack`), Title `"Manage Connection"`, subtitle `"Switch host or manage saved PCs"`.
- **Trailing:** Optional `DEV` pill (clickable → opens `PairingSettingsSheet`) + `Settings` circle button.

### 3.2 Horizon Signal / Connection Link Stage (Upper Flexible Area)
- Occupies remaining vertical space above the adaptive raised panel (`weight(1f)`), tappable to rescan when idle and online.
- **Background Arcs & Pulse:** 3 concentric horizon arcs (`155°..385°`, middle arc dashed) drawn via `Modifier.drawBehind`; 3 expanding pulse circles (`2,400 ms`, staggered `0/800/1600 ms`) animate **only** while `state.isDiscovering == true` (zero idle recomposition/draw overhead).
- **Visual Focal Element:**
  - **Connected State (when not actively rescanning):** `Phone ↔ TLS Lock ↔ Ubuntu PC` (`ConnectedBridgeVisual`) in emerald accents; during an active rescan while connected, `SignalHubOrb` is shown.
  - **Scanning / Ready / Offline:** Luminous circular `SignalHubOrb` (`Radar` / `WifiOff` icon) with gradient border.
- **Status & Device Identity:** Crisp status headline, concise subtitle/hint, and monospace device/port badge (`"$deviceName · Prod :8443"` or `"$deviceName · Dev :18443"`, fallback `"This Device"`). Automatically compacts at `maxHeight < 180.dp` (hiding subtitle hint and shrinking `SignalHubOrb` from `66.dp` to `52.dp`).

### 3.3 Adaptive Raised Device Panel (Bottom Sheet-Style Panel)
- Elevated `SlateSurface` container with `28.dp` top corners, subtle accent-tinted top hairline border fading cleanly toward the bottom, and handle indicator.
- **Adaptive Height (`heightIn(max = (maxHeight * 0.60f).coerceAtLeast(220.dp))` + `weight(1f, fill = isWideCard)`):** Shrinks tightly around content in portrait (`fill = false`) when 0–1 PC exists so there is no dead void inside the panel while the Horizon Stage breathes above (fills height in landscape `fill = true`); scrolls smoothly internally with `UcpScrollbarOverlay(listState)` (wrapped in `Modifier.matchParentSize()` so shrink-wrapping is preserved) when multiple hosts/saved PCs are present. On wide portrait tablets, inner panel content is centered with `widthIn(max = 640.dp)`.
- **Panel Header:** Clean section count (`DISCOVERED NEARBY (N)` / `SAVED HOSTS (M)` / `NEARBY UBUNTU PCS`); rescan is triggered directly by tapping the Horizon Signal Stage.
- **Host Cards (Uniform 1-Tap Compact Cards):**
  1. **Discovered Nearby Hosts (`DiscoveredHostCard`):** All discovered hosts share one clean, uniform 1-tap card layout (connected host sorted first with emerald border glow) showing computer icon badge, host name, optional `Saved` pill, monospace `IP:port` + `mDNS`/`UDP` source pill, and trailing `Active` / `Connecting` / `Connect ›` indicator — no redundant `"Connect Now"` button. In `manageMode`, tapping the already-connected host navigates back without reconnecting.
  2. **Saved Hosts (`SAVED HOSTS (M)`):** Saved hosts not currently in the nearby list (deduplicated from nearby) with `History` badge, monospace `IP:port · OFFLINE / SAVED` (or `IP:port · SAVED` with `Active`/`Connecting` trailing indicator if currently connected via manual IP), `Connect` tap action, and **`Forget` (`Icons.Rounded.DeleteOutline`)** button with confirmation `AlertDialog` calling `viewModel.forgetSavedHost(address, tcpPort)`.
  3. **Scanning & Empty States:** Compact inline scanning/guidance cards when both lists are empty.

### 3.4 Bottom Action Dock (Panel Footer)
Anchored cleanly inside the bottom of the raised panel (`navigationBarsPadding()`):
- **Normal / Disconnected:** Full-width outlined button **`Connect via IP Address`** (`Icons.Rounded.Terminal` → opens `ManualIpSheet`).
- **`manageMode` + Connected:** Side-by-side row:
  - **`Disconnect`** (`RoseError` tinted outlined button → calls `onManualDisconnect()` + `viewModel.disconnect()`).
  - **`Manual IP`** (`OutlinedButton` → opens `ManualIpSheet`).

### 3.5 Responsive Landscape vs Portrait Layout
- **Portrait (`maxHeight >= maxWidth`, phones & portrait tablets):** Stacked vertically — `HorizonSignalStage` above the full-width bottom-sheet `RaisedDevicePanel` (inner content capped at `640.dp` on wide portrait tablets).
- **Landscape (`maxWidth > maxHeight` && `windowWidthSizeClass != Compact`):**
  - **Left Column (`weight(0.95f)`):** Full-height `HorizonSignalStage` with ambient radial glow.
  - **Right Column (`weight(1.15f)`):** Full-height rounded `RaisedDevicePanel` (`RoundedCornerShape(26.dp)`) with pinned header, scrollable host cards, and pinned bottom action dock.

### 3.6 Preserved Pairing Modals & Cleanup (`PairingSheets.kt`)
- Keep `PairingProgressSheet`, `ManualIpSheet`, and `PairingSettingsSheet` intact.
- Removed obsolete `HostListSheet` and `RadarPairingCanvas.kt`.

---

## 4. ViewModel & State Changes (`PairingViewModel.kt`)

- Added `forgetSavedHost(address: String, tcpPort: Int)` calling `savedHostRepository.removeSavedHost(address, tcpPort)` on `viewModelScope`.
- Preserved auto-scan, DataStore `devMode` ordering, `manageMode` auto-completion & `hasActivePairingFlow` guard, and IPv6-aware `connectManual()` validation (`PairingUiState.lastMessage` remains populated in ViewModel state while `PairingScreen` derives live headlines/hints inside `HorizonSignalStage` and `EmptyHostsCard`).

---

## 5. Verification Plan

- **Android Unit Tests (`PairingViewModelTest`):**
  - `forgetSavedHostDelegatesToSavedHostRepository` verifies delegation to `SavedHostRepository.removeSavedHost`.
  - Existing discovery, `devMode` toggle restart, and `connectManual()` tests remain green.
- **Build & QA Gate:**
  - `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`
