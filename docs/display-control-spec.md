# DISPLAY_CONTROL_SPEC.md

## 1. Overview

Implement a **Display Control** feature in Ubuntu Control Panel to manage screen brightness for both the built-in laptop panel and connected external monitors, along with Quick Brightness Presets and GNOME Night Light.

Architecture:
- **Ubuntu Host (Go):** Native display & brightness controller combining GNOME/Mutter D-Bus (`org.gnome.Mutter.DisplayConfig`, `org.gnome.SettingsDaemon.Power`, `org.gnome.SettingsDaemon.Color` + `gsettings`) for built-in displays, monitor discovery/hotplug, and Night Light, paired with `HybridExternalDisplayBackend` (`internal/service/display_ddcutil.go` + `internal/service/display_gamma.go`) for external monitors (hardware DDC/CI via `ddcutil`, automatically falling back to Mutter CRTC gamma LUT software dimming `mutter_gamma` when DDC/CI is unavailable), broadcasting real-time `display_state` updates over `ucp-1`.
- **Android Client (Jetpack Compose):** Surfaces live display brightness & Night Light status directly in the **`DisplayBentoCard`** (right lane of the Dashboard's 2-Column Staggered Bento block; see `docs/dashboard-redesign-spec.md`), navigating to a dedicated `DisplayScreen` styled with `ucpAmbientBackdrop`, selective `ucpGlassSurface`, `UcpTactilePillSlider`, Soft Blue `UcpColors`, and `UcpScrollbarOverlay`.

## 2. Scope

### Included in v1
- **Multi-Monitor Brightness Control:** Independent and linked (`0–100%`) brightness control for built-in laptop panel(s) and external monitor(s) (via hardware DDC/CI `ddcutil` or automatic Mutter CRTC gamma software dimming `mutter_gamma` fallback).
- **Link / Sync Toggle:** Available when 2 or more displays are connected (Link ON → single uniform Master slider; Link OFF → per-display individual sliders).
- **Quick Brightness Presets:** Built-in 1-tap presets (`Night 15%`, `Dim 40%`, `Normal 75%`, `Max 100%`).
- **GNOME Night Light:** Toggle ON/OFF with immediate daytime activation plus a Color Temperature slider (`1700K–6500K`) when enabled.
- **Live Dashboard Bento Summary:** `DisplayBentoCard` on `DashboardScreen` displays live brightness percentage, slim progress bar, display count/label, and an amber `Night` badge when Night Light is active.

### Explicitly Out of Scope (Deferred)
- Turn Off / Blank Display (`PowerSaveMode`) — covered sufficiently by `Lock Screen` for v1.
- Keep Screen Awake (Caffeine / Idle Inhibit).
- Additional external monitor DDC/CI controls (Contrast, Input Source Switcher).
- Display Layout / Mode Switcher (Extend, Mirror, Single-Screen).
- Custom user-saved brightness preset profiles.

## 3. UI & Navigation Design

### 3.1 Dashboard Entry Point (`DisplayBentoCard` — Updated by `docs/dashboard-redesign-spec.md`)
- Elevated from the former `slot-display` Macro Deck tile into a dedicated subtle-glass **Display Bento Card** in the right lane of `SystemBentoBlock` (above the `Lock` / `Mic` quick actions; Room `slot-display` row remains intact for zero-migration compatibility).
- Tapping `DisplayBentoCard` navigates to `DisplayScreen` via `UcpNavHost`.
- **Live Readout:**
  - Prominent monospace brightness percentage (`75%` or `--` if unavailable) + slim `4.dp` brightness indicator bar.
  - Compact amber **`Night`** pill badge when `nightLight.enabled || nightLight.active`.
  - Concise subtitle (`"2 displays"`, `"Laptop display"`, `"External"`, `"Night Light"`, or `"Unavailable"`).

### 3.2 Dedicated `DisplayScreen`
- **Top Bar:** Back button to Dashboard, `"Display"` title, and a **Refresh** icon button (triggers `display_refresh`, including re-reading external DDC/CI brightness).
- **Brightness Section:**
  - **Quick Brightness Presets Row:** 4 compact preset chips — `Night (15%)`, `Dim (40%)`, `Normal (75%)`, `Max (100%)`. Highlight the active chip when all controllable displays match that preset value.
  - **1 Display Connected:** Hide Link/Sync toggle; display a single brightness card with display name, type badge (`Built-in` / `External`), percentage badge, brightness icon, and `0–100%` slider.
  - **≥2 Displays Connected:** Show a **`Linked` / `Separate`** toggle pill in the Brightness section header:
    - **Linked ON:** Display a single **All Displays** Master slider card (Uniform behavior). Individual sliders are hidden to keep the screen clean, while any unavailable monitors still surface as `UnavailableNoticeStrip` cards below the Master slider.
    - **Separate (Link OFF):** Hide the Master slider and display stacked individual cards for each detected monitor (Built-in first, then External monitors; `mutter_gamma` displays show `"Software dimming"`).
  - **Unavailable External Monitor State:** If an external monitor cannot be controlled via either hardware DDC/CI or Mutter CRTC gamma software dimming (e.g., `ddcutil` not installed, `/dev/i2c-*` permission missing, or DDC/CI disabled/unsupported and CRTC gamma probe fails), show the monitor card in a disabled/unavailable visual state with a clear, actionable hint (e.g., *"Enable DDC/CI in monitor OSD"* or *"Run `sudo ./scripts/setup-ddcutil.sh` on Ubuntu"*) and a Retry action, while keeping built-in laptop control fully functional.
- **GNOME Night Light Section (`COLOR FILTER`):**
  - Dedicated card below Brightness with title `"Night Light"`, live status subtitle (`"Off · Warm color filter for all screens"` or `Active · 2700K`), and an ON/OFF switch.
  - Smoothly expands (`AnimatedVisibility`) to reveal a warm amber **Color Temperature** `UcpTactilePillSlider` (`1700K` Warm ↔ `6500K` Neutral, snapping to `50K` increments) when Night Light is enabled.
- **Visual Language & Responsive Layout:**
  - Uses `Modifier.ucpAmbientBackdrop()` with selective `ucpGlassSurface` on brightness slider cards and `NightLightCard`, `UcpTactilePillSlider` (`46.dp` height, `14.dp` radius), while Quick Preset chips use simple tonal surfaces; attaches `UcpScrollbarOverlay(scrollState)` to every scroll container.
  - Portrait (`maxHeight >= maxWidth`, phones & portrait tablets): Single scrollable vertical column.
  - Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`): Balanced 2-column split (Left: Presets + Brightness; Right: Night Light) with independent scrollbars.

## 4. Brightness Control Behavior

### 4.1 Range & Safety Floor
- UI slider range is `0–100%` (integer steps).
- **Built-in Laptop Display:** Maps `0%` to the hardware/Mutter reported `min` value (e.g., `655` out of `65535` on `amdgpu_bl2`) and `100%` to `max` (`65535`). Because Mutter exposes a safe non-zero hardware minimum, `0%` reaches the dimmest visible level without turning the backlight completely pitch-black. If using direct `/sys/class/backlight` fallback where `0` can disable the backlight, enforce a minimum floor of `max(1, round(max_brightness * 0.01))`.
- **External Monitor (Hardware DDC/CI):** Maps `0–100%` linearly to the monitor's VCP `0x10` `0..max_value` range (typically `0..100`), which corresponds to the monitor's own lowest usable OSD brightness.
- **External Monitor (Software Dimming — `mutter_gamma`):** When DDC/CI fails and CRTC gamma is supported, linearly maps `0–100%` to a `0.15..1.0` scaling factor (`minSoftwareGammaScale = 0.15`) applied to the 16-bit CRTC gamma LUT so `0%` remains readable.

### 4.2 Link / Sync Mode Behavior
- **Link ON (Uniform / Absolute):**
  - Moving the Master slider to `X%` sets every controllable display to `X%`.
  - When toggling Link from OFF → ON while monitors have different brightness values, display the current average (or primary display's value) on the Master slider without immediately jumping monitors until the user drags the Master slider or taps a preset.
- **Link OFF (Independent):**
  - Each display slider adjusts only its target `display_id`.
- **Quick Presets:**
  - Tapping a preset (`15%`, `40%`, `75%`, `100%`) applies uniformly to all controllable displays in one command (`target: "all"`), regardless of whether Link is ON or OFF. When Link is OFF, the user can immediately fine-tune any individual monitor afterward.
- Persist the user's preferred `link_displays` toggle locally on Android (`DataStore` preferences), defaulting to `true` (Linked).

### 4.3 Drag Throttling & Coalescing (Real-Time Without I2C Lag)
Because built-in D-Bus `SetBacklight` and `mutter_gamma` `SetCrtcGamma` execute in ~1ms while external DDC/CI `ddcutil setvcp` takes ~50–150ms per I2C transaction:
- **Android Client:**
  - Keep local slider state smooth during drag (`isLocalDragging`), suppressing incoming state echo jitter until settled (same pattern as `VolumeControlCard`).
  - Throttle outgoing `display_set_brightness` commands during drag:
    - Fast displays (`isBuiltin` or `backend == "mutter_gamma"`, or `"all"` when every controllable display is fast): `40 ms` throttle / `220 ms` settle window.
    - Hardware DDC/CI external displays or `"all"` including DDC/CI: `180 ms` throttle / `450 ms` settle window.
  - Always send the exact final integer value on slider release (`onValueChangeFinished`) if it differs from the last sent value.
- **Ubuntu Host (Go):**
  - Maintain a **latest-wins coalescing worker per display** (single in-flight operation per display; newer target values overwrite any queued pending value rather than stacking a backlog).
  - For `"all"` requests, dispatch built-in and external updates concurrently so built-in brightness responds immediately without waiting for I2C completion.

## 5. GNOME Night Light Behavior

### 5.1 Immediate Daytime Activation
GNOME Night Light (`org.gnome.settings-daemon.plugins.color`) defaults to a night-only schedule (e.g., `20:00–06:00`), meaning toggling `night-light-enabled = true` during daytime will not visually warm the display.

To ensure the Android toggle always provides immediate visual feedback:
- **When toggling Night Light ON from Android:**
  1. Read current `night-light-schedule-automatic`, `night-light-schedule-from`, and `night-light-schedule-to`.
  2. If GNOME's `NightLightActive` would not be active at the current local time (or schedule is restricted), persist the user's original schedule settings to `<stateDir>/display_night_light_schedule.json` (`0600`, only if not already overridden by UCP) and apply a full-day manual schedule (`night-light-schedule-automatic = false`, `from = 0.0`, `to = 23.99`).
  3. Set `night-light-enabled = true` (and `DisabledUntilTomorrow = false` if set).
- **When toggling Night Light OFF (from Android or externally on Ubuntu):**
  1. Set `night-light-enabled = false` (when triggered from Android).
  2. If UCP previously overrode the schedule, restore the saved `night-light-schedule-automatic`, `night-light-schedule-from`, and `night-light-schedule-to` values cleanly and remove the override file.
- **Color Temperature Slider (`1700K–6500K`):**
  - Writes `org.gnome.settings-daemon.plugins.color night-light-temperature` (`uint32`, clamped to `1700..6500`, `50K` step snapping on Android).
  - Throttled during drag (~100ms) with final value guaranteed on release.
- **External Sync & Software Gamma Re-Layering:**
  - Listen to `org.gnome.SettingsDaemon.Color` `PropertiesChanged` (`NightLightActive`, `Temperature`) and reflect changes made via Ubuntu Quick Settings automatically.
  - Because GNOME Night Light rewrites CRTC gamma LUTs, `DisplayController.scheduleSoftwareBrightnessReapply()` re-applies any active `mutter_gamma` software dimming at `250 ms` and `600 ms` after Night Light changes (detecting LUT overwrite via `gammaOverwriteTolerance = 600` / `gammaFullPeakThreshold = 65400`, capturing the updated Night Light base LUT, and re-scaling it).

## 6. Ubuntu Host Technical Architecture

### 6.1 Built-in Display Backend
1. **Primary (GNOME Wayland / Mutter 48+ / Ubuntu 26.04):**
   - Connect to session D-Bus `org.gnome.Mutter.DisplayConfig` (`/org/gnome/Mutter/DisplayConfig`).
   - Read displays via `GetCurrentState` (connector name e.g. `eDP-1`, display name e.g. `Built-in display`, vendor/product/serial, `is-builtin` flag).
   - Read backlight state via property `Backlight` (`(u aa{sv})` → `serial` + list of `{connector, active, min, max, value}`).
   - Write brightness via `SetBacklight(serial, connector, raw_value)`.
   - Subscribe to `PropertiesChanged` (`Backlight`) and `MonitorsChanged` signals for zero-polling real-time sync.
2. **Fallback (Older GNOME / Non-Mutter sessions):**
   - `org.gnome.SettingsDaemon.Power.Screen` (`Brightness` property, `0..100`) if present.
   - `/sys/class/backlight/*` (read `brightness` / `max_brightness`; write via `org.freedesktop.login1.Session.SetBrightness` or writable sysfs node).

### 6.2 External Monitor Backend (Hybrid DDC/CI + Mutter CRTC Gamma Fallback)
- **`HybridExternalDisplayBackend` (`internal/service/display_ddcutil.go` + `display_gamma.go`):**
  - **Primary — Hardware DDC/CI (`ddcutil`):** Runs `ddcutil detect`, `getvcp 10 --brief`, and `setvcp 10 <raw> --noverify` with explicit `--bus <i2c-bus>` targeting (`8s` detect timeout, `3s` get/set timeouts). Correlates detected displays with Mutter `GetCurrentState` external monitors (using DRM connector / EDID model & serial), giving stable IDs `ext:<connector>` (fallback `ext:external`) and human-readable names (e.g., `MSI MD241P`).
  - **Automatic Fallback — Mutter CRTC Gamma Software Dimming (`mutter_gamma`):** Whenever an external monitor fails DDC/CI (missing `ddcutil`, `/dev/i2c-*` permission denied, USB-C dock/adapter, or `ddc_unsupported`), probes `ProbeSoftwareBrightness(ctx, connector)` via `org.gnome.Mutter.DisplayConfig` (`GetResources`, `GetCrtcGamma`, `SetCrtcGamma`). If supported, exposes the monitor as `available: true`, `backend: "mutter_gamma"`, `unavailable_reason: ""` with cached base LUTs and Night Light re-layering.
  - Caches detected I2C bus mappings in memory and invalidates/re-detects on Mutter `MonitorsChanged` (hotplug) or explicit `display_refresh`.
- **Availability Diagnostics:** Distinguish and report clear `unavailable_reason` codes when a display cannot be controlled:
  - `ddcutil_missing` — `ddcutil` binary not found in `PATH`.
  - `i2c_permission_denied` — `/dev/i2c-*` devices exist but current user lacks read/write access.
  - `ddc_unsupported` — Monitor detected via Mutter but does not respond to DDC/CI VCP `0x10` (DDC/CI disabled in OSD or unsupported by cable/dock/monitor).
  - `ddc_error` — Transient I2C communication failure.
  - `backlight_unavailable` — Built-in backlight interface unavailable.
- **Debian Packaging & Host Setup (Implemented):**
  - `packaging/debian/control` includes `Recommends: ddcutil, bluez`.
  - Ships `/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules`, `/etc/modules-load.d/ubuntu-control-panel-i2c.conf`, `scripts/package.sh` `postinst` (`i2c` group / `modprobe i2c-dev` / `udevadm`), and `scripts/setup-ddcutil.sh` for local dev setups.

### 6.3 Synchronization & Hotplug
- **Event-driven (zero background I2C polling):**
  - Built-in brightness changes (`Fn+Brightness`, GNOME Quick Settings) → instant `PropertiesChanged` push.
  - Night Light changes (GNOME Quick Settings / scheduled activation) → instant `PropertiesChanged` push (+ software gamma re-layering if active).
  - Monitor plug/unplug (`MonitorsChanged`) → debounced (~500ms) re-enumeration of Mutter monitors + `ddcutil detect` / `mutter_gamma` probe + `getvcp 10`, then push updated `display_state`.
- **On-Demand DDC/CI Refresh:**
  - Performed on: host startup / first client connect, `MonitorsChanged` hotplug, entering `DisplayScreen` on Android (`display_refresh`), and tapping the manual Refresh button.
  - Never run periodic background `ddcutil` polling loops (prevents I2C contention and monitor flicker).

## 7. Protocol Contract (`ucp-1`)

### 7.1 Envelope Addition
`display_state` is a session push message type alongside `volume_state`, `media_state`, `battery_state`, and `audio_state`.

### 7.2 `display_state` Payload (Host → Client Push & `display_get` / `display_refresh` Output)
```json
{
  "available": true,
  "displays": [
    {
      "id": "builtin:eDP-1",
      "name": "Built-in display",
      "connector": "eDP-1",
      "is_builtin": true,
      "brightness": 70,
      "available": true,
      "backend": "mutter",
      "unavailable_reason": ""
    },
    {
      "id": "ext:DP-1",
      "name": "MSI MD241P",
      "connector": "DP-1",
      "is_builtin": false,
      "brightness": 60,
      "available": true,
      "backend": "ddcutil",
      "unavailable_reason": ""
    }
  ],
  "night_light": {
    "supported": true,
    "enabled": false,
    "active": false,
    "temperature": 2700,
    "min_temperature": 1700,
    "max_temperature": 6500
  }
}
```
`backend` values: `"mutter"`, `"gsd_power"`, `"sysfs"`, `"ddcutil"`, `"mutter_gamma"`.

### 7.3 Allowlisted `macro_cmd` Actions (Client → Host)
- `display_get` — Returns cached/current `display_state` JSON in `macro_resp.output` (fast, no forced DDC re-probe).
- `display_refresh` — Re-reads current display list, built-in backlight, external DDC/CI (or `mutter_gamma`) brightness, and Night Light state; broadcasts and returns fresh `display_state`.
- `display_set_brightness` — Params:
  - Single display: `{"display_id":"ext:DP-1","brightness":60}`
  - All controllable displays (Linked / Preset): `{"target":"all","brightness":40}`
  - Clamps `brightness` to `0..100`, applies via latest-wins worker, broadcasts updated `display_state`, and returns it in `output`.
- `display_set_night_light` — Params:
  - `{"enabled":true,"temperature":2700}` (either field optional so toggle and temperature slider can update independently).
  - Applies immediate daytime activation/restore rules (and software gamma re-layering when needed), broadcasts updated `display_state`, and returns it in `output`.

## 8. Edge Cases & Error Handling

- **No DDC/CI or Missing Permissions:** Automatically falls back to `mutter_gamma` software dimming when CRTC gamma is supported; if neither DDC/CI nor CRTC gamma works, laptop brightness and Night Light continue working normally while the external monitor shows unavailable state with specific guidance (`sudo ./scripts/setup-ddcutil.sh` / monitor OSD).
- **External Monitor Unplugged Mid-Drag:** `MonitorsChanged` removes the display cleanly; in-flight DDC write errors are absorbed without crashing the host or disconnecting Android.
- **External Monitor Sleeping / Standby:** DDC/CI commands may time out; enforce bounded command timeouts (`8s` detect, `3s` get/set) and fall back or mark display temporarily unavailable until next refresh/wake.
- **Laptop Lid Closed (Clamshell Mode):** If `eDP-1` is inactive (`active: false` in Mutter `Backlight`), omit it or mark it inactive so only active monitors appear (avoiding phantom sliders).
- **Single-Display Mode:** Automatically hide Link/Sync toggle when fewer than 2 displays are active.
- **Session Disconnect / Reconnect:** Cancel pending debounced brightness/temperature jobs on disconnect; refresh state cleanly upon reconnection.
- **Host Restart While Night Light Schedule Overridden:** Persist the saved original GNOME Night Light schedule to `<stateDir>/display_night_light_schedule.json` so turning Night Light OFF after a restart still restores the user's original schedule.
- **GNOME Shell 50.1 Quick Settings Slider UI Sync Quirk (Upstream):** On GNOME Shell 50.1 (Ubuntu 26.04), `org.gnome.SettingsDaemon.Power.Screen` has been removed and `org.gnome.Mutter.DisplayConfig.SetBacklight` is the sole official D-Bus backlight API. While `SetBacklight` updates the physical built-in backlight immediately and keeps Mutter's `Backlight` property + UCP Android in sync, GNOME Shell's `misc/brightnessManager.js` (`BrightnessManager._sync`) sets `_inhibitUpdates = true` before calling `scale.syncWithBacklight()`, preventing `scale._scaleChanged` from being flagged and leaving `globalScale` (the top-right Quick Settings brightness slider) visually stale until adjusted locally or patched upstream. UCP intentionally stays on the sanctioned `Mutter.DisplayConfig.SetBacklight` API without workarounds. (External monitors controlled via `ddcutil` or `mutter_gamma` are also outside GNOME Quick Settings' built-in backlight slider.)

## 9. Acceptance Criteria

- [x] `DisplayBentoCard` in Dashboard `SystemBentoBlock` displays live brightness/Night Light summary and navigates to `DisplayScreen`.
- [x] Built-in laptop display brightness (`0–100%`) updates smoothly in real time via Mutter D-Bus without turning the backlight completely off at `0%`.
- [x] External monitor brightness (`0–100%`) updates reliably via `ddcutil` (with coalesced throttling and no I2C queue lag) or automatic `mutter_gamma` software dimming fallback.
- [x] When ≥2 displays are connected, **Linked / Separate** toggle switches cleanly between a single uniform Master slider (Linked) and individual per-display sliders (Separate).
- [x] When only 1 display is connected, Link toggle is hidden and a single slider is shown.
- [x] Quick Presets (`Night 15%`, `Dim 40%`, `Normal 75%`, `Max 100%`) apply uniformly across all controllable displays in 1 tap.
- [x] GNOME Night Light toggle activates warm tint immediately even during daytime, restores original GNOME schedule when turned off (including external GNOME off-toggles), adjusts temperature smoothly (`1700K–6500K`), and preserves active `mutter_gamma` dimming.
- [x] External changes on Ubuntu (keyboard brightness keys, GNOME Quick Settings, monitor plug/unplug) sync automatically to Android without polling.
- [x] Missing `ddcutil`, missing `/dev/i2c-*` permissions, or DDC-unsupported monitors fall back to `mutter_gamma` when possible or degrade gracefully with actionable UI messaging and zero crashes.

## 10. Implementation Summary

### Phase 1 — Protocol & Ubuntu Built-in + Night Light Engine *(Completed)*
- Updated `docs/android-server-protocol.md` and Go protocol structs (`display_state` + allowlisted actions).
- Implemented `internal/service/display.go` & `display_dbus.go` (Mutter `DisplayConfig` backlight + `MonitorsChanged` + `gsd_power`/`sysfs` fallback, `SettingsDaemon.Color` / `gsettings` Night Light with daytime schedule override & restore, unit tests in `display_test.go`).
- Wired `DisplayController` into `background.go` and `macro.go`.

### Phase 2 — External Monitor DDC/CI, Software Gamma Fallback & Packaging *(Completed)*
- Implemented `internal/service/display_ddcutil.go` (`ddcutil` detection, EDID/connector correlation, bus caching, latest-wins per-display coalescing worker, availability diagnostics) and `internal/service/display_gamma.go` (`HybridExternalDisplayBackend` + `mutter_gamma` CRTC software dimming + Night Light re-layering), with unit tests in `display_ddcutil_test.go` and `display_gamma_test.go`.
- Added packaging support (`packaging/debian/control`, `packaging/60-ubuntu-control-panel-i2c.rules`, `packaging/ubuntu-control-panel-i2c.conf`, `scripts/package.sh` `postinst`, and `scripts/setup-ddcutil.sh`).

### Phase 3 — Android Client (`DisplayBentoCard` + `DisplayScreen`) *(Completed)*
- Added domain models (`DisplayState`, `DisplayInfo`, `NightLightState`), wire codec, repository, use cases, and `DataStore` persistence for `linkDisplays`.
- Surfaced live Display status in `DisplayBentoCard` inside Dashboard `SystemBentoBlock` (retaining `slot-display` in `UcpDatabase.DEFAULT_TILES` for backward compatibility).
- Built `DisplayScreen` and `DisplayViewModel` in `UcpNavHost` with `Linked`/`Separate` toggle, Quick Presets, `UcpTactilePillSlider` coalesced drag sliders, Night Light card (`50K` step), manual Refresh, `UnavailableNoticeStrip`, and graceful unavailable hints.
- Verified with Go tests (`go test ./...`), Android unit tests (`DisplayViewModelTest`), and live testing on Ubuntu + external monitor.
