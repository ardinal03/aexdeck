# DISPLAY_CONTROL_SPEC.md

## 1. Overview

Implement a **Display Control** feature in Ubuntu Control Panel to manage screen brightness for both the built-in laptop panel and connected external monitors, along with Quick Brightness Presets and GNOME Night Light.

Architecture:
- **Ubuntu Host (Go):** Native display & brightness controller combining GNOME/Mutter D-Bus (`org.gnome.Mutter.DisplayConfig`, `org.gnome.SettingsDaemon.Color` + `gsettings`) for built-in displays, monitor discovery/hotplug, and Night Light, paired with hardware DDC/CI via `ddcutil` for external monitors, broadcasting real-time `display_state` updates over `ucp-1`.
- **Android Client (Jetpack Compose):** Surfaces live display brightness & Night Light status directly in the **`DisplayBentoCard`** (right lane of the Dashboard's 2-Column Staggered Bento block; see `docs/dashboard-redesign-spec.md`), navigating to a dedicated `DisplayScreen` styled with `ucpGridBackdrop`, selective `ucpGlassSurface`, Soft Blue `UcpColors`, and `UcpScrollbarOverlay`.

## 2. Scope

### Included in v1
- **Multi-Monitor Brightness Control:** Independent and linked (`0–100%`) brightness control for built-in laptop panel(s) and external DDC/CI-compatible monitor(s).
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
  - **≥2 Displays Connected:** Show a **Link / Sync All** toggle in the Brightness section header:
    - **Link ON:** Display a single **All Displays** Master slider card (Uniform behavior). Individual sliders are hidden to keep the screen clean.
    - **Link OFF:** Hide the Master slider and display stacked individual cards for each detected monitor (Built-in first, then External monitors).
  - **Unavailable External Monitor State:** If an external monitor cannot be controlled (e.g., `ddcutil` not installed, `/dev/i2c-*` permission missing, or DDC/CI disabled/unsupported), show the monitor card in a disabled/unavailable visual state with a clear, actionable hint (e.g., *"Enable DDC/CI in monitor OSD"* or *"Install ddcutil & grant i2c permission on Ubuntu"*) and a Retry action, while keeping built-in laptop control fully functional.
- **GNOME Night Light Section:**
  - Dedicated card below Brightness with title `"Night Light"`, live status subtitle (e.g., `Off` or `Active · 2700K`), and an ON/OFF switch.
  - Smoothly expands (`AnimatedVisibility`) to reveal a **Color Temperature** slider (`1700K` Warm ↔ `6500K` Neutral) when Night Light is enabled.
- **Visual Language & Responsive Layout:**
  - Uses `Modifier.ucpGridBackdrop()` with selective `ucpGlassSurface` on brightness slider cards and `NightLightCard`, while Quick Preset chips use simple tonal surfaces; attaches `UcpScrollbarOverlay(scrollState)` to every scroll container.
  - Portrait (`maxHeight >= maxWidth`, phones & portrait tablets): Single scrollable vertical column.
  - Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`): Balanced 2-column split (Left: Presets + Brightness; Right: Night Light) with independent scrollbars.

## 4. Brightness Control Behavior

### 4.1 Range & Safety Floor
- UI slider range is `0–100%` (integer steps).
- **Built-in Laptop Display:** Maps `0%` to the hardware/Mutter reported `min` value (e.g., `655` out of `65535` on `amdgpu_bl2`) and `100%` to `max` (`65535`). Because Mutter exposes a safe non-zero hardware minimum, `0%` reaches the dimmest visible level without turning the backlight completely pitch-black. If using direct `/sys/class/backlight` fallback where `0` can disable the backlight, enforce a minimum floor of `max(1, round(max_brightness * 0.01))`.
- **External Monitor (DDC/CI):** Maps `0–100%` linearly to the monitor's VCP `0x10` `0..max_value` range (typically `0..100`), which corresponds to the monitor's own lowest usable OSD brightness.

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
Because built-in D-Bus `SetBacklight` executes in ~1ms while external DDC/CI `ddcutil setvcp` takes ~50–150ms per I2C transaction:
- **Android Client:**
  - Keep local slider state smooth during drag (`isLocalDragging`), suppressing incoming state echo jitter until settled (same pattern as `VolumeControlCard`).
  - Throttle outgoing `display_set_brightness` commands during drag:
    - Built-in target only: `~40ms` trailing/leading coalesce window.
    - External or `"all"` target: `~180ms` coalesce window.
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
  2. If GNOME's `NightLightActive` would not be active at the current local time (or schedule is restricted), persist the user's original schedule settings in host config/state (only if not already overridden by UCP) and apply a full-day manual schedule (`night-light-schedule-automatic = false`, `from = 0.0`, `to = 23.99`, or `0.0` to `0.0` if GNOME treats equal bounds as inactive — verify exact GNOME 50 behavior during implementation, e.g., `from = (now - 1h) mod 24`, `to = (now - 0.1h) mod 24` or `0.0`–`24.0`).
  3. Set `night-light-enabled = true` (and `DisabledUntilTomorrow = false` if set).
- **When toggling Night Light OFF from Android:**
  1. Set `night-light-enabled = false`.
  2. If UCP previously overrode the schedule, restore the saved `night-light-schedule-automatic`, `night-light-schedule-from`, and `night-light-schedule-to` values cleanly.
- **Color Temperature Slider (`1700K–6500K`):**
  - Writes `org.gnome.settings-daemon.plugins.color night-light-temperature` (`uint32`, clamped to `1700..6500`, step `100K` or smooth).
  - Throttled during drag (~100ms) with final value guaranteed on release.
- **External Sync:** Listen to `org.gnome.SettingsDaemon.Color` `PropertiesChanged` (`NightLightActive`, `Temperature`) and reflect changes made via Ubuntu Quick Settings automatically.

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

### 6.2 External Monitor Backend (Hardware DDC/CI)
- Use `ddcutil` CLI (`ddcutil detect --terse` / `getvcp 10 --brief` / `setvcp 10 <val>`) with explicit bus/display targeting (`--bus <i2c-bus>`) to avoid slow full re-detection on every write.
- Correlate `ddcutil` detected displays with Mutter `GetCurrentState` external monitors (using DRM connector / EDID model & serial) so each display has a stable `display_id` (e.g., `ext:DP-1` or `ext:i2c-5`) and human-readable name (e.g., `MSI MD241P`).
- Cache detected I2C bus mappings in memory and invalidate/re-detect on Mutter `MonitorsChanged` (hotplug) or explicit `display_refresh`.
- **Availability Diagnostics:** Distinguish and report clear `unavailable_reason` codes per external display:
  - `ddcutil_missing` — `ddcutil` binary not found in `PATH`.
  - `i2c_permission_denied` — `/dev/i2c-*` devices exist but current user lacks read/write access.
  - `ddc_unsupported` — Monitor detected via Mutter but does not respond to DDC/CI VCP `0x10` (DDC/CI disabled in OSD or unsupported by cable/dock/monitor).
  - `ddc_error` — Transient I2C communication failure.
- **Debian Packaging & Host Setup:**
  - Add `ddcutil` to `Recommends` (or `Depends`) in `packaging/debian/control`.
  - Include udev rule / `i2c-dev` module setup guidance (and optional `postinst` configuration for `i2c` group / udev rule `KERNEL=="i2c-[0-9]*", GROUP="i2c", MODE="0660"` or `TAG+="uaccess"`) so desktop users get plug-and-play external monitor control without running the server as root.

### 6.3 Synchronization & Hotplug
- **Event-driven (zero background I2C polling):**
  - Built-in brightness changes (`Fn+Brightness`, GNOME Quick Settings) → instant `PropertiesChanged` push.
  - Night Light changes (GNOME Quick Settings / scheduled activation) → instant `PropertiesChanged` push.
  - Monitor plug/unplug (`MonitorsChanged`) → debounced (~500ms) re-enumeration of Mutter monitors + `ddcutil detect` + `getvcp 10`, then push updated `display_state`.
- **On-Demand DDC/CI Refresh:**
  - Performed on: host startup / first client connect, `MonitorsChanged` hotplug, entering `DisplayScreen` on Android (`display_refresh`), and tapping the manual Refresh button.
  - Never run periodic background `ddcutil` polling loops (prevents I2C contention and monitor flicker).

## 7. Protocol Contract (`ucp-1`)

### 7.1 Envelope Addition
Add `display_state` to session push message types alongside `volume_state` and `media_state`.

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

### 7.3 Allowlisted `macro_cmd` Actions (Client → Host)
- `display_get` — Returns cached/current `display_state` JSON in `macro_resp.output` (fast, no forced DDC re-probe).
- `display_refresh` — Re-reads current display list, built-in backlight, external DDC/CI brightness, and Night Light state; broadcasts and returns fresh `display_state`.
- `display_set_brightness` — Params:
  - Single display: `{"display_id":"ext:DP-1","brightness":60}`
  - All controllable displays (Linked / Preset): `{"target":"all","brightness":40}`
  - Clamps `brightness` to `0..100`, applies via latest-wins worker, broadcasts updated `display_state`, and returns it in `output`.
- `display_set_night_light` — Params:
  - `{"enabled":true,"temperature":2700}` (either field optional so toggle and temperature slider can update independently).
  - Applies immediate daytime activation/restore rules, broadcasts updated `display_state`, and returns it in `output`.

## 8. Edge Cases & Error Handling

- **No DDC/CI or Missing Permissions:** Laptop brightness and Night Light continue working normally; external monitor shows unavailable state with specific guidance instead of failing the whole Display page.
- **External Monitor Unplugged Mid-Drag:** `MonitorsChanged` removes the display cleanly; in-flight DDC write errors are absorbed without crashing the host or disconnecting Android.
- **External Monitor Sleeping / Standby:** DDC/CI commands may time out; enforce short command timeouts (~2s) and mark display temporarily unavailable until next refresh/wake.
- **Laptop Lid Closed (Clamshell Mode):** If `eDP-1` is inactive (`active: false` in Mutter `Backlight`), omit it or mark it inactive so only active monitors appear (avoiding phantom sliders).
- **Single-Display Mode:** Automatically hide Link/Sync toggle when fewer than 2 displays are active.
- **Session Disconnect / Reconnect:** Cancel pending debounced brightness/temperature jobs on disconnect; refresh state cleanly upon reconnection.
- **Host Restart While Night Light Schedule Overridden:** Persist the saved original GNOME Night Light schedule to host state/config file so turning Night Light OFF after a restart still restores the user's original schedule.

## 9. Acceptance Criteria

- [x] `Display` tile in Macro Deck is enabled, reorderable, displays live summary subtitle, and navigates to `DisplayScreen`.
- [x] Built-in laptop display brightness (`0–100%`) updates smoothly in real time via Mutter D-Bus without turning the backlight completely off at `0%`.
- [x] External monitor brightness (`0–100%`) updates reliably via `ddcutil` with coalesced throttling and no I2C queue lag.
- [x] When ≥2 displays are connected, **Link / Sync** toggle switches cleanly between a single uniform Master slider (Link ON) and individual per-display sliders (Link OFF).
- [x] When only 1 display is connected, Link toggle is hidden and a single slider is shown.
- [x] Quick Presets (`Night 15%`, `Dim 40%`, `Normal 75%`, `Max 100%`) apply uniformly across all controllable displays in 1 tap.
- [x] GNOME Night Light toggle activates warm tint immediately even during daytime, restores original GNOME schedule when turned off, and adjusts temperature smoothly (`1700K–6500K`).
- [x] External changes on Ubuntu (keyboard brightness keys, GNOME Quick Settings, monitor plug/unplug) sync automatically to Android without polling.
- [x] Missing `ddcutil`, missing `/dev/i2c-*` permissions, or DDC-unsupported monitors degrade gracefully with actionable UI messaging and zero crashes.

## 10. Implementation Phases

### Phase 1 — Protocol & Ubuntu Built-in + Night Light Engine
- Update `docs/android-server-protocol.md` and Go protocol structs (`display_state` + allowlisted actions).
- Implement `internal/service/display.go` (Mutter `DisplayConfig` backlight + `MonitorsChanged` + fallback, `SettingsDaemon.Color` / `gsettings` Night Light with daytime schedule override & restore, unit tests).
- Wire `DisplayController` into `background.go` and `macro.go`.

### Phase 2 — External Monitor DDC/CI Support & Packaging
- Implement `ddcutil` detection, EDID/connector correlation, bus caching, latest-wins per-display coalescing worker, and availability diagnostics (`ddcutil_missing`, `i2c_permission_denied`, `ddc_unsupported`).
- Add packaging support (`packaging/debian/control` + udev/i2c setup docs/scripts).

### Phase 3 — Android Client (`Display` Tile + `DisplayScreen`)
- Add domain models (`DisplayState`, `DisplayInfo`, `NightLightState`), wire codec, repository, use cases, and `DataStore` persistence for `linkDisplays`.
- Activate `slot-display` tile with dynamic live subtitle in `DashboardScreen` / `UcpDatabase`.
- Build `DisplayScreen` and `DisplayViewModel` in `UcpNavHost` with Link/Sync toggle, Quick Presets, coalesced drag sliders, Night Light card, manual Refresh, and graceful unavailable hints.
- Verify with Go tests, Android unit tests, and live testing on Ubuntu + external monitor.
