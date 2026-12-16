# Quick Focus (`aexdeck-1`) — Research & Implementation Plan

> **Status:** `Approved Design (Ready for Implementation)`  
> **Target:** Ubuntu 24.04–26.04 LTS+ (GNOME Shell 46–50, Wayland-first) + Android Client (`com.aexdeck.client`)

---

## 1. Context & Roadmap Alignment

From the public roadmap in [`site/index.html`](../site/index.html) (`WHAT'S NEXT`):

> **Quick Focus:** *Jump straight to any open app or window on Ubuntu with one tap—bringing it cleanly to the front without digging through Alt+Tab or stacked monitors.*

Quick Focus also serves as the architectural foundation for Roadmap #3 (**Window Management**: *snap, tile, resize, switch workspaces, and move windows smoothly across multiple monitors*). Designing the GNOME Shell window bridge cleanly once avoids throwaway workhips later.

---

## 2. Empirical Research Findings (Ubuntu 26.04.1 LTS · GNOME Shell 50.1 · Wayland)

Live probes executed on this host (`Ubuntu 26.04.1 LTS`, `GNOME Shell 50.1`, `XDG_SESSION_TYPE=wayland`):

1. **`org.gnome.Shell.Introspect` is blocked and read-only:**
   - Calling `GetRunningApplications` and `GetWindows` over Session D-Bus returns:
     `GDBus.Error:org.freedesktop.DBus.Error.AccessDenied: GetWindows is not allowed`
   - Even when permitted, `Introspect` exposes zero window-activation/focus methods.
2. **`org.gnome.Shell` exposes no public window-focus D-Bus API on Wayland:**
   - `org.gnome.Shell.Eval` is disabled by default for security and is unacceptable for production AEXDeck invariants.
   - X11 tools (`wmctrl` / `xdotool`) cannot list or focus native Wayland surfaces.
3. **Single ESM extension spans Ubuntu 24.04 LTS → 26.04 LTS:**
   - Inspecting `/usr/share/gnome-shell/extensions/ubuntu-dock@ubuntu.com/metadata.json` confirms GNOME Shell 45–50 share the modern ESM extension model (`shell-version: ["45", "46", "47", "48", "49", "50"]`).

### Architecture Options & Trade-offs

| Option | Pros | Cons | Verdict |
|---|---|---|---|
| **A. Bundled AEXDeck GNOME Shell Extension** (`aexdeck-bridge@aexdeck.dev`, local Session D-Bus) | Event-driven (`WindowsChanged` signal, zero polling), native `Main.activateWindow()` without `"<App> is ready"` banner, works on Wayland + X11 GNOME, reusable for Window Management | First-time Wayland install requires **log out → log in** for `gnome-shell` to discover a newly added extension | **Recommended** |
| **B. Bundled Extension + X11 EWMH fallback** | Works on X11 without enabling extension | Extra X11/CGO or `wmctrl` dependency for a legacy session type | Defer unless requested |
| **C. Third-party extension** (e.g., *Window Calls*) | No JS code in AEXDeck | External dependency outside `.deb`, unpinned D-Bus API, polling required | Rejected |
| **D. Extension-less (`app_launch` / `gio launch` only)** | Zero extension setup | Cannot list individual windows, cannot switch between multiple windows of same app, triggers `"<App> is ready"` steal-prevention | Rejected |

---

## 3. Proposed Technical Design

```
Android Client (QuickFocusScreen + Dashboard Pill + Smart Pinned Apps)
       │  TLS aexdeck-1 (push: windows_state | RPC: windows_get, window_focus, app_launch)
       ▼
Ubuntu Host Daemon (Go: WindowsController + AppsController + DisplayController)
       │  Session D-Bus: com.aexdeck.WindowBridge (event-driven, zero polling)
       ▼
Bundled GNOME Shell Extension (aexdeck-bridge@aexdeck.dev · GNOME 45–50)
       └─ Meta.Window / Shell.WindowTracker / Main.activateWindow()
```

### A. Bundled GNOME Shell Extension (`packaging/gnome-shell-extension/aexdeck-bridge@aexdeck.dev/`)

- **`metadata.json`:** `uuid: "aexdeck-bridge@aexdeck.dev"`, `shell-version: ["45", "46", "47", "48", "49", "50"]`.
- **`extension.js`** (~150 lines ESM JS, zero external dependencies, zero `eval`/subprocesses):
  - Exports Session D-Bus object `/com/aexdeck/WindowBridge` on `com.aexdeck.WindowBridge`:
    - `GetVersion() -> (s)` — returns `"1"`.
    - `ListWindows() -> (s json)` — returns a JSON object (`bridge_version`, `active_workspace`, `workspace_count`, `focused_window_id`, `windows[]`) for normal user windows (`Meta.WindowType.NORMAL`, `!win.is_skip_taskbar()`, excluding `aexdeck`), including `id`, `title`, `wm_class`, `wm_class_instance`, `app_id`, `app_name`, `pid`, `workspace_index`, `monitor_index`, `monitor_x`, `monitor_y`, `monitor_primary`, `focused`, `minimized`, `demands_attention`, `user_time`, pre-sorted (`focused` → `demands_attention` non-minimized → active non-minimized by `user_time` desc → `minimized` by `user_time` desc).
    - `FocusWindow(s windowId) -> (b ok, s err)` — string-encoded `uint64` ID lookup (avoids 32-bit overflow and GJS BigInt coercion edge cases), `unminimize()` if minimized, `workspace.activate(now)` if on another workspace, then `Main.activateWindow(win, global.get_current_time())`.
    - Signal `WindowsChanged()` — `80ms` debounce for structural events (`window-created`, `unmanaged`, `notify::focus-window`, `notify::minimized`, `workspace-changed`, `active-workspace-changed`, `window-entered-monitor`), plus a `400ms` throttle for title-only updates (`notify::title`) to avoid spamming `windows_state` when switching browser tabs.
- **Packaging, Setup & Doctor:**
  - `scripts/package.sh`: installs extension under `/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/` and setup script under `/usr/share/aexdeck/scripts/setup-quick-focus.sh`.
  - `scripts/setup-quick-focus.sh`: idempotent user helper (symlinks/installs for dev if needed, runs `gnome-extensions enable`, and pre-registers `aexdeck-bridge@aexdeck.dev` in `org.gnome.shell enabled-extensions` via `gsettings` when GNOME Shell has not yet discovered it in the current Wayland session so it auto-enables upon log out → log in without a second script run).
  - `cmd/aexdeck/doctor.go`: adds `[OK/WARN] Quick Focus Bridge` probing `com.aexdeck.WindowBridge` over Session D-Bus.

### B. `aexdeck-1` Wire Protocol Lockstep

Following [`.agents/skills/aexdeck-protocol-feature/SKILL.md`](../.agents/skills/aexdeck-protocol-feature/SKILL.md):

- **Host-pushed state message:** `type: "windows_state"`
  ```json
  {
    "available": true,
    "setup_required": false,
    "setup_hint": "",
    "bridge_version": "1",
    "active_workspace": 0,
    "workspace_count": 2,
    "focused_window_id": "1048576",
    "windows": [
      {
        "id": "1048576",
        "title": "AEXDeck — Visual Studio Code",
        "app_name": "Visual Studio Code",
        "desktop_id": "code.desktop",
        "icon_id": "a1b2c3d4e5f60718",
        "workspace_index": 0,
        "monitor_index": 0,
        "monitor_name": "DP-1",
        "focused": true,
        "minimized": false,
        "demands_attention": false
      }
    ]
  }
  ```
- **Allowlisted macro actions (`internal/service/macro.go`):**
  - `windows_get` — returns current `WindowsStatePayload`.
  - `window_focus` (`{"window_id": "1048576"}`) — validates `uint64 > 0` and active-window membership, invokes `FocusWindow`, returns refreshed `WindowsStatePayload`.
- **Lockstep artifacts:**
  1. `internal/transport/protocol.go`
  2. `android/app/src/main/java/com/aexdeck/client/data/protocol/AexDeckProtocol.kt`
  3. `testdata/protocol_golden/fixtures.json`
  4. `internal/transport/contract_test.go` + `ProtocolContractTest.kt`
  5. `docs/android-server-protocol.md`

### C. Ubuntu Host Service (`internal/service/windows.go`, `windows_dbus.go`, `windows_test.go`)

- **`WindowBackend` interface + `DBusWindowBackend`:**
  - Dedicated `dbus.ConnectSessionBus()` for RPC calls + private Session D-Bus listener watching `WindowsChanged` and `NameOwnerChanged` for `com.aexdeck.WindowBridge` (auto-recovers if the user enables/disables the extension without restarting `aexdeck`).
- **Enrichment & Sanitization:**
  - Enriches `desktop_id -> icon_id` via `AppsController` with 3-tier matching (`exact app_id` → `case-insensitive & StartupWMClass` parsed in `XDGAppsBackend` → `wm_class` stem fallback), reusing the existing icon LRU + PNG rasterizer.
  - Enriches `monitor_index` / `(monitor_x, monitor_y)` -> `monitor_name` via `DisplayController` / Mutter logical monitors.
  - Sanitizes window titles (`<= 160` runes, strips control chars) and caps window list at `64` entries.
  - Degrades cleanly when the bridge is missing/disabled: `available = false`, `setup_required = true`, `setup_hint` with actionable command.
- **Pure Host `app_launch` (`internal/service/macro.go`):**
  - `app_launch` remains **100% pure / as-is** (always launches via `AppsController.LaunchApp` with zero hidden focus side effects). Window focusing goes strictly through `window_focus`, while Smart Pinned Apps routing lives on the Android client.
- **Lifecycle (`internal/service/background.go`):**
  - Starts `WindowsController` watcher in `Start()`, pushes initial `windows_state` in `OnSessionStart`, broadcasts diffs on `WindowsChanged`.

### D. Android Client Architecture

- **Data & Domain:**
  - `DesktopWindow` & `WindowsState` in `Models.kt`.
  - `AexDeckTlsClient`: `_windowsState: StateFlow<WindowsState>`, decodes `TYPE_WINDOWS_STATE`, resets on disconnect/reconnect.
  - `WindowsRepository` + `WindowsUseCases` (`ObserveWindowsStateUseCase`, `RefreshWindowsUseCase`, `FocusWindowUseCase`), bound in `AppModule.kt`.
  - Reuses `AppsRepository.getAppIconBytes(iconId)` + `AppIconBitmapCache` (zero new icon RPCs).
- **Navigation (`AexDeckNavHost.kt`):**
  - Add `@Serializable data object QuickFocusRoute` and include it in the `onSessionScreen` disconnect auto-return guard.
- **Dashboard Entry, Smart Pinned Apps (Option C) & Dedicated Screen:**
  - **Dashboard (`DashboardScreen.kt` & `DashboardViewModel.kt`):**
    - Compact live Quick Focus glass bar placed right above Pinned Apps (Portrait: between `QuickActionsStrip` and `PinnedAppsHeader`; Landscape: Right Pane between `QuickActionsStrip` and `PinnedAppsHeader`), showing the currently focused app/window + active window count (or `"Setup"` badge when `setupRequired`), 1-tap to `QuickFocusRoute`.
    - **Smart Pinned Apps (Option C):** `CompactPinnedAppTile` displays a subtle Ubuntu-Dock-style running indicator (`0` dot = not running, `1` dot = 1 window, `2+` dot / mini count badge = multi-window):
      - `0` matching windows (or `!windowsState.available`) → tap invokes `app_launch` (*as is*).
      - `1` matching window & `!focused` → immediate 1-tap `window_focus(id)`.
      - `1` matching window & `focused` → opens mini bottom-sheet picker (active window + `Open New Window`).
      - `>= 2` matching windows → opens an **App Windows mini bottom-sheet picker** listing only that app's open windows (title, monitor, workspace, `Focused` / `Minimized` status) + an **`Open New Window`** button calling `app_launch`.
  - **`QuickFocusScreen.kt` & `QuickFocusViewModel.kt`** (strictly **focus-only** in v1; Minimize/Close/Snap/Tile deferred to Window Management; adheres to [`docs/android-ui-system.md`](android-ui-system.md)):
    - `aexDeckAmbientBackdrop`, `AexDeckScrollbarOverlay`, `AexDeckFloatingBannerHost`, unified top bar (`headlineSmall` + `38.dp` squircle buttons).
    - Search bar (`aexDeckGlassSurface`) + filter chips (**All**, **Workspace** when `workspaceCount > 1`, **Monitor** when multi-monitor).
    - Portrait `LazyColumn` / wide landscape 2-col `LazyVerticalGrid` (`maxWidth > maxHeight && windowWidthSizeClass != WindowWidthSizeClass.Compact`).
    - Window cards: native Ubuntu app icon, emerald highlight for `focused`, subtitle `App · Monitor · WS`, `Minimized` / `Attention` badges, 1-tap focus with in-flight job guard + disconnect cancellation.
    - `Setup Required` card (mirroring Fan Boost UX in `PowerScreen`) with copyable setup command and Retry action.

---

## 4. Security & Reliability Invariants

1. **Zero arbitrary shell execution / zero `eval`:** Extension exposes fixed D-Bus methods only; Go host never executes shell strings.
2. **Local Session D-Bus boundary:** `com.aexdeck.WindowBridge` is bound exclusively to the user's Session D-Bus; remote Android clients can only invoke allowlisted `windows_get` / `window_focus` over mutually-authenticated Ed25519 TLS.
3. **Strict ID & payload bounds:** `window_id` parsed as `uint64 > 0` and checked against current snapshot; titles sanitized and capped at `160` runes; list capped at `64` windows; `aexdeck` itself excluded.
4. **Zero background polling:** Pure signal-driven updates (`WindowsChanged` + `NameOwnerChanged`).
5. **Graceful degradation:** Missing/disabled extension never breaks existing Dashboard/Apps features and surfaces clear `setup_required` guidance.

---

## 5. Phased Delivery & Verification Checklist

1. **Phase 1 — GNOME Shell Extension & Live Probe:** Implement `aexdeck-bridge@aexdeck.dev` + `scripts/setup-quick-focus.sh`; verify `GetVersion`, `ListWindows`, `FocusWindow`, and `WindowsChanged` via `gdbus` on GNOME 50.1 Wayland.
2. **Phase 2 — Protocol Lockstep (`aexdeck-1`):** Update Go/Kotlin DTOs, golden fixtures, contract tests, and `docs/android-server-protocol.md`; run `./.agents/skills/aexdeck-protocol-feature/scripts/verify-protocol-lockstep.sh`.
3. **Phase 3 — Host Go Controller, Pure `app_launch` + 3-tier `StartupWMClass` matching, `doctor`, `.deb`:** Run `./scripts/golangci-lint.sh`, `go vet ./...`, `go test -race -cover ./...`, `./scripts/build.sh`.
4. **Phase 4 — Android Client (`QuickFocusScreen`, Dashboard Pill, Tests):** Run `./scripts/detekt.sh`, `cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon`.
5. **Phase 5 — Live E2E & Docs/Site Update:** Cross-monitor/workspace test on physical Android devices; update domain docs and `site/index.html` roadmap status on release.

---

## 6. Locked Design Decisions

1. **Smart Pinned Apps (Option C) with Pure Host `app_launch`:** Host `app_launch` stays strictly *as is*; `DashboardViewModel` routes Pinned App taps using `windowsState` (`0` windows → `app_launch`, `1` window → 1-tap `window_focus`, `>= 2` windows → mini bottom-sheet picker + `Open New Window`).
2. **Dedicated `QuickFocusScreen` + Dashboard Pill:** Keep `QuickFocusRoute` with search and Workspace/Monitor filters for jumping to any open window (including unpinned apps), paired with the compact live Dashboard pill and multi-window mini picker.
3. **Strict v1 Focus-Only Scope:** v1 only unminimizes, switches workspace if needed, and brings the target window to the front; Minimize/Close/Snap/Tile actions are deferred to the **Window Management** milestone on top of the same extension bridge.
4. **Wayland Onboarding:** Accepting the one-time **log out → log in** requirement after `.deb` install / `setup-quick-focus.sh` so `gnome-shell` discovers the new ESM extension cleanly without X11-only workarounds.
5. **Event Cadence & Noise Control:** Push `windows_state` on `WindowsChanged` with `80ms` debounce for structural window/focus/workspace events and `400ms` throttle for `notify::title`-only changes.
6. **Dashboard Quick Focus Pill Placement:** Compact glass bar right above Pinned Apps (Portrait & Landscape Right Pane: between `QuickActionsStrip` and `PinnedAppsHeader`).
7. **Smart Pinned Apps 1-Focused-Window Rule:** If a pinned app has `1` window and it is not focused, 1-tap calls `window_focus(id)`; if that `1` window is already focused, tap opens the mini bottom-sheet picker with `Open New Window` (preserving long-press for drag-to-reorder).
8. **Window Sorting & Default Filter:** Sort `windows_state` as `focused` → `demands_attention` non-minimized → active non-minimized by `user_time` desc → `minimized` at bottom; default `QuickFocusScreen` filter chip to `All` with optional `Workspace` / `Monitor` filters.
9. **3-Tier `StartupWMClass` Matching & Onboarding Pre-Registration:** Parse `StartupWMClass` in `XDGAppsBackend` for 3-tier matching (`exact app_id` → `case-insensitive & StartupWMClass` → `wm_class` stem fallback); `setup-quick-focus.sh` pre-registers `org.gnome.shell enabled-extensions` via `gsettings` when needed so log out → log in auto-activates the extension in one pass.
