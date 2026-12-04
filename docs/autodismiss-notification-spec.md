# AUTODISMISS_NOTIFICATION_SPEC.md

## 1. Overview

Unify and upgrade all transient **in-app notifications / status & error banners** across the Ubuntu Control Panel Android app (`DashboardScreen`, `AppsScreen`, `DisplayScreen`, `AudioScreen`, and `WebLinksScreen`) so they **auto-dismiss cleanly**, **never shift layout**, **visually distinguish Success / Info vs Error**, and **support instant tap/swipe dismissal**.

Architecture:
- **Shared Presentation Helper (`presentation/common/InAppBanner.kt`):**
  - Introduces `BannerSeverity` (`INFO`, `SUCCESS`, `ERROR`), `InAppBanner(id: Long, message: String, severity: BannerSeverity)`, and a lightweight ViewModel-scoped `InAppBannerController` (using `CoroutineScope` + cancellable `Job`) that manages monotonic IDs, per-severity auto-dismiss timers (`3_000 ms` Info/Success, `5_000 ms` Error), timer resets on repeat/same-text emissions, and manual dismissal.
- **Shared Floating Overlay Composable (`UcpFloatingBannerHost`):**
  - Renders as a **non-layout-shifting floating bottom overlay** (`Box` + `AnimatedVisibility(fadeIn + slideInVertically)` / `fadeOut + slideOutVertically`) above navigation-bar / bottom padding, with color-coded styling, a tap `×` close button, and axis-locked swipe-to-dismiss fly-out animation.

---

## 2. Historical Pre-Migration Audit (Resolved)

Prior to adopting `InAppBannerController` + `UcpFloatingBannerHost` (now fully migrated across all 5 control screens):
1. **`DashboardScreen` (`DashboardViewModel.lastMessage`):**
   - Previously started with `lastMessage = "Connected"` and rendered `StatusFooterPill` in-flow — never clearing and styling errors identically to info. *(Now starts `""`, legacy `StatusFooterPill` removed.)*
2. **`AppsScreen` (`AppsViewModel.statusMessage` & `errorMessage`):**
   - Previously rendered `AppsStatusFooter` in-flow without auto-dismiss. *(Legacy `AppsStatusFooter` removed; full-screen empty error `AppsErrorState` remains persistent with Retry CTA.)*
3. **`DisplayScreen` (`DisplayViewModel.statusMessage`):**
   - Previously rendered `DisplayStatusBanner` in-flow below the TopBar without clearing. *(Legacy `DisplayStatusBanner` removed.)*
4. **`AudioScreen` (`AudioViewModel.statusMessage`):**
   - Previously rendered `AudioStatusBanner` in-flow below the TopBar without clearing or distinguishing error severity. *(Legacy `AudioStatusBanner` removed.)*
5. **`PairingScreen` (`HorizonSignalStage` & `EmptyHostsCard`):**
   - Displays live scanning / offline network state. These are **live status indicators**, not transient toast notifications, so they **remain persistent**.
6. **`UcpConnectionService` (Android System Notification):**
   - Ongoing Foreground Service notification required by Android while the background TCP/TLS session is active — **unchanged**.

---

## 3. Scope & Behavior Rules

### Included Screens & Triggers
- **`DashboardScreen`** (`DashboardViewModel`):
  - Initial state starts **empty (`null` / `""`)** — the green host status dot in the Unified Top Header already communicates active connection; no redundant `"Connected"` toast on open.
  - All transient macro/action/media/volume/ping feedback and errors show via the floating banner and auto-dismiss.
- **`AppsScreen`** (`AppsViewModel`):
  - App launch (`"Launched ..."`), pin/unpin (`"Pinned ..."` / `"Unpinned ..."`), refresh summary (`"Found N Ubuntu apps"`), and non-empty refresh errors (`catalog.apps.isNotEmpty()`) show via the floating banner and auto-dismiss.
  - Full-screen empty-state error (`AppsErrorState` when `catalog.apps.isEmpty()`) remains **persistent** with Retry button.
- **`DisplayScreen`** (`DisplayViewModel`):
  - Brightness/Night Light/refresh errors (and any future status confirmations) show via the floating banner and auto-dismiss.
- **`AudioScreen`** (`AudioViewModel`):
  - Output/mic switch confirmations, stream routing confirmations, and `pactl`/RPC errors show via the floating banner and auto-dismiss.
- **`WebLinksScreen`** (`WebLinksViewModel`):
  - Uses `InAppBannerController` + `UcpFloatingBannerHost` (`banner: InAppBanner? = null` in `WebLinksUiState`) for link launch confirmations, Chrome profile refresh status, validation/launch errors, and CRUD feedback.

### Explicit Exclusions (Stay Persistent)
- `PairingScreen`: Live scan/network status in `HorizonSignalStage` and `EmptyHostsCard`.
- `AppsScreen`: Full-screen empty error state (`AppsErrorState` when `catalog.apps.isEmpty()`).
- `UcpConnectionService`: Ongoing Android Foreground Service notification.
- Card-level unavailable states (e.g., `MediaUnavailableRow`, `VolumeControlCard` unavailable Retry state, `PeripheralBatteryCard` unavailable state).

### Timing, Re-Trigger & Dismissal Rules
- **Auto-dismiss durations:**
  - `BannerSeverity.SUCCESS` & `BannerSeverity.INFO`: **`3,000 ms`**
  - `BannerSeverity.ERROR`: **`5,000 ms`**
- **Same-message re-trigger & timer reset:**
  - Every `show(...)` call increments a monotonic `id: Long` and cancels/restarts the timer `Job`.
  - Tapping the same action twice (e.g. `"Lock Screen executed"` → dismissed → tap again, or tapped again at 2s) reliably **re-appears** and **resets the full 3s countdown**.
- **Manual fast-dismiss:**
  - Tapping the **`×`** close button immediately cancels the active timer and dismisses the banner; **swiping** the pill (axis-locked horizontal or downward drag past distance/velocity threshold) smoothly animates it off-screen (`160 ms`) and then cancels the timer and dismisses.
- **Lifecycle safety:**
  - Timer lives in `viewModelScope` (not inside a composable `LaunchedEffect`), so screen rotation does not reset or drop the banner mid-countdown, and timers are cleanly cancelled on `ViewModel.onCleared()`.

---

## 4. Visual & Layout Design

### 4.1 Floating Bottom Overlay (Zero Layout Shift)
- Each supported screen wraps its root content inside a `Box(modifier = Modifier.fillMaxSize())` (within `Scaffold` `innerPadding`, or alongside existing bottom padding).
- `UcpFloatingBannerHost` is aligned `Alignment.BottomCenter` with horizontal padding (`18.dp`) and bottom margin (`14.dp`), floating cleanly over the bottom edge so scrolling grids, sliders, and cards **never jump or resize** when a banner enters or exits.
- Entrance / exit transition:
  - Enter: `fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 }`
  - Exit: `fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 }`
- Keep it clean and minimal — **no countdown progress bar** inside the pill.

### 4.2 Color-Coded Severity Styling
| Severity | Background | Border | Leading Indicator | Text Color |
|---|---|---|---|---|
| `SUCCESS` | `UcpColors.SlateSurfaceHigh` | `UcpColors.EmeraldConnected.copy(alpha = 0.45f)` | `Icons.Rounded.CheckCircle` (`16.dp`, `EmeraldConnected`) | `UcpColors.TextPrimary` |
| `INFO` | `UcpColors.SlateSurfaceHigh` | `UcpColors.SlateBorder` | `8.dp` `UcpColors.AccentSky` (`UbuntuCoral` alias) dot | `UcpColors.TextPrimary` |
| `ERROR` | `UcpColors.RoseError.copy(alpha = 0.16f)` (layered over `SlateSurface` so opaque over scrolled cards) | `UcpColors.RoseError.copy(alpha = 0.55f)` | `Icons.Rounded.WarningAmber` (`RoseError`) | `UcpColors.TextPrimary` |

- Trailing **`×` (`Icons.Rounded.Close`)** icon button (`32.dp` touch target) with `contentDescription = "Dismiss notification"` to close immediately.
- Pill chrome: `widthIn(max = 520.dp)`, `RoundedCornerShape(14.dp)`, `shadow(8.dp)`, `semantics { liveRegion = LiveRegionMode.Polite }`, and `lastRenderedBanner` state caching so exit `AnimatedVisibility` keeps rendering text smoothly while fading out.
- Axis-locked drag gesture (`detectDragGestures` with `VelocityTracker` and `Animatable` `offsetX`/`offsetY`, downward-only vertical drag via `coerceAtLeast(0f)`): once dragged past `48.dp` or `600.dp/s` velocity in the locked axis, animates off-screen (`±500.dp` X or `+200.dp` Y over `160 ms` while fading `dragAlpha` to `0f`) and then calls `onDismiss()`; otherwise springs back to `(0f, 0f)`.
- **Important opacity note:** Because the floating pill sits *over* scrollable cards/grids, the pill background MUST be **opaque** (e.g., `UcpColors.SlateSurfaceHigh` or composite over `UcpColors.SlateSurface`) so underlying card text does not bleed through and reduce legibility.

---

## 5. Implementation Structure

### 5.1 Shared Banner Controller (`presentation/common/InAppBanner.kt`)
```kotlin
enum class BannerSeverity { INFO, SUCCESS, ERROR }

data class InAppBanner(
  val id: Long,
  val message: String,
  val severity: BannerSeverity,
)
```
- `InAppBannerController(scope: CoroutineScope, infoDurationMs: Long = DEFAULT_INFO_DURATION_MS, errorDurationMs: Long = DEFAULT_ERROR_DURATION_MS, onUpdate: (InAppBanner?) -> Unit)`:
  - `show(message: String, severity: BannerSeverity = BannerSeverity.INFO)` — ignores blank messages; cancels prior timer; emits `InAppBanner(nextId, message, severity)`; schedules `delay(durationMs)` where `ERROR -> 5_000L`, else `3_000L`, then clears `if (current?.id == nextId) onUpdate(null)`.
  - `dismiss()` — cancels timer and emits `null`.
- ViewModel integration:
  - `DashboardUiState`, `AppsUiState`, `DisplayUiState`, `AudioUiState`, and `WebLinksUiState` expose `banner: InAppBanner? = null` (with legacy `lastMessage` / `statusMessage` / `errorMessage` fields kept in sync where retained, and `DashboardUiState.lastMessage` defaulting to `""`).
  - Legacy `StatusFooterPill`, `AppsStatusFooter`, `DisplayStatusBanner`, and `AudioStatusBanner` composables are removed (preserving `AppsErrorState` for empty-catalog errors).

### 5.2 Shared Composable (`presentation/common/UcpFloatingBannerHost.kt`)
- Composable accepting `banner: InAppBanner?`, `onDismiss: () -> Unit`, and `modifier: Modifier = Modifier`.
- Handles `AnimatedVisibility` (with `lastRenderedBanner` caching), opaque dark surface + severity border, leading icon/dot, `maxLines = 2` ellipsis text, `×` close button, and axis-locked swipe-to-dismiss fly-out animation.

---

## 6. Verification Plan

- **Unit Tests (JVM):**
  - `InAppBannerControllerTest`:
    - `INFO`/`SUCCESS` auto-dismisses at `3_000 ms` (verified with `StandardTestDispatcher` + `advanceTimeBy`).
    - `ERROR` stays visible at `3_000 ms` and auto-dismisses at `5_000 ms`.
    - Calling `show(...)` with the **same message** generates a new `id` and resets the timer cleanly.
    - Calling `dismiss()` immediately clears the banner and cancels the pending timer.
  - Verified across `DashboardViewModelTest`, `AppsViewModelTest`, `DisplayViewModelTest`, `AudioViewModelTest`, and `WebLinksViewModelTest` (including `DashboardUiState().lastMessage == ""`).
- **Build & QA Gate:**
  - `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`
