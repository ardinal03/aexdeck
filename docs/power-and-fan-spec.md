# POWER_AND_FAN_SPEC.md

## 1. Overview

Implement a cohesive **Power, Thermal & Fan Control** module in Ubuntu Control Panel (`ubuntu-control-panel`), upgrading the existing Dashboard `Power` card entry point into a dedicated **`PowerScreen`** and adding a 1-tap **Fan Auto/Max** quick toggle directly on `DashboardScreen`:

1. **Power Profile Control:** Bidirectional sync with Ubuntu GNOME Power Profiles (`Power Saver`, `Balanced`, `Performance`) via System D-Bus (`org.freedesktop.UPower.PowerProfiles`, with `net.hadess.PowerProfiles` fallback) — zero sudo required.
2. **Fan Control (`Auto` ↔ `Max/Boost`) & Live Thermal Telemetry:** Generic Linux `hwmon` auto-discovery (empirically verified on HP OMEN `hp-wmi` / `hwmon6`) exposing `pwm1_enable` (`2 = Auto`, `0 = Max/Boost`), live **Fan 1 & Fan 2 RPM**, and live **CPU & GPU temperatures** — polled gently (`2.5s`) **only while `PowerScreen` is visible**, with zero background polling when idle.
3. **Confirmed Power Actions:** Native `Suspend`, `Restart`, and `Shutdown` via `org.freedesktop.login1.Manager` (plus existing `Lock Screen`), every destructive action protected by a confirmation dialog.
4. **Unified `PowerScreen` & Dashboard Integration:**
   - **Dashboard (`DashboardScreen`):** Right-lane Quick Actions row under `Display` expands cleanly from 2 tiles (`Lock` | `Mic`) to **3 compact tiles (`Lock` | `Mic` | `Fan`)** when fan hardware is detected (automatically collapsing back to 2 tiles on hosts without fan hwmon). Tapping the left-lane `Power` Bento card now navigates to **`PowerScreen`** (upgrading and replacing `BatteryDetailBottomSheet`).
   - **`PowerScreen`:** Consolidates Power Profile, Fan & Thermal Control, Power Actions (`Lock`, `Suspend`, `Restart`, `Shutdown`), and the full Host & Peripheral Battery monitor (including Samsung Galaxy Buds `Left / Right / Case` breakdown and `BlueZExperimentalHintBanner`).
5. **Companion Android Bugfix (Same Android Implementation Phase):** Fix the drag-and-drop jumping/glitch bug in `WebLinksScreen` / `WebLinksViewModel` by adding synchronous optimistic reorder state, debounced Room persistence (`120 ms`), and Room emission reconciliation (matching `DashboardViewModel`).

---

## 2. Empirical Research Findings (Ubuntu Host Audit)

Audited directly on the target host (**Ubuntu 26.04.1 LTS**, GNOME Wayland, **HP OMEN Laptop 15-en0xxx**):

1. **Power Profiles (`org.freedesktop.UPower.PowerProfiles`, System D-Bus, v0.30):**
   - Fully readable and writable by a non-root active desktop session via `dbus.SystemBus()`.
   - Exposes:
     - `ActiveProfile` (`readwrite s`): `"power-saver"`, `"balanced"`, `"performance"`.
     - `Profiles` (`readonly aa{sv}`): list of available profile dicts containing `"Profile"` and `"Driver"`/`"PlatformDriver"`.
     - `PerformanceDegraded` (`readonly s`): non-empty string (e.g., `"high-operating-temperature"` or `"lap-detected"`) when degraded.
     - `PerformanceInhibited` (`readonly s`): deprecated/optional inhibition reason.
   - Emits `org.freedesktop.DBus.Properties.PropertiesChanged` whenever changed in GNOME Quick Settings or CLI (`powerprofilesctl`).

2. **System Power Actions (`org.freedesktop.login1.Manager` at `/org/freedesktop/login1`, System D-Bus):**
   - Verified Polkit policy on this host:
     - `org.freedesktop.login1.suspend`: `implicit active: yes`
     - `org.freedesktop.login1.reboot`: `implicit active: yes`
     - `org.freedesktop.login1.power-off`: `implicit active: yes`
   - Methods: `CanSuspend() -> s`, `CanReboot() -> s`, `CanPowerOff() -> s`, `Suspend(b interactive)`, `Reboot(b interactive)`, `PowerOff(b interactive)`.
   - Calling with `interactive = false` executes cleanly from the active local user session with zero password prompt.

3. **Fan & Thermal Sensors (`/sys/class/hwmon/hwmon*`):**
   - **HP OMEN `hp-wmi` (`hwmon6`, `name = "hp"`):**
     - `fan1_input` (`-r--r--r--`): live RPM (e.g., `2576`–`3395`)
     - `fan2_input` (`-r--r--r--`): live RPM (e.g., `2308`–`3120`)
     - `pwm1_enable` (`-rw-r--r-- root:root`): `2` = Auto (EC/BIOS curve), `0` = Max / Full Speed (Boost).
   - **CPU Thermal (`hwmon5`, `name = "k10temp"`):**
     - `temp1_label = "Tctl"`, `temp1_input = 45625` (`45.6°C`).
   - **GPU Thermal (`hwmon7`, `name = "amdgpu"`):**
     - `temp1_label = "edge"`, `temp1_input = 45000` (`45.0°C`).
   - **Permission nuance for sysfs `pwm1_enable`:** Because `pwm1_enable` is a sysfs attribute (not a `/dev/*` node), udev `TAG+="uaccess"` alone does not grant write access. Non-root control uses a dedicated system group (`ucp-fan`) + udev `RUN+` rule (`chgrp ucp-fan` & `chmod 0664`), plus `setfacl -m u:$SUDO_USER:rw` inside `scripts/setup-fan-control.sh` so write access takes effect **immediately** without requiring a logout/re-login.

---

## 3. Scope

### Included
- **Power Profile Control:** Read/set `power-saver`, `balanced`, `performance`; real-time D-Bus `PropertiesChanged` push to Android.
- **Fan Control (`Auto` ↔ `Max/Boost`):** Generic `hwmon` auto-discovery for `pwm*_enable` + `fan*_input`, 1-tap toggle from both `DashboardScreen` (Quick Actions 3rd tile) and `PowerScreen`, plus actionable setup hint when `pwm1_enable` exists but is read-only.
- **Live Thermal & Fan Telemetry:** Fan 1 / Fan 2 RPM + CPU & GPU temperatures (°C), refreshed on-demand (`2.5s` gentle polling strictly while `PowerScreen` is visible and connected; zero idle polling).
- **Power Actions:** `Suspend`, `Restart`, `Shutdown` (via `logind` D-Bus with `systemctl` fallback) + existing `Lock`, all destructive actions guarded by Material 3 confirmation dialogs.
- **Dedicated `PowerScreen`:** Replaces `BatteryDetailBottomSheet` as the tap destination of the Dashboard `Power` card; houses Power Profile, Fan & Thermal, Power Actions, and the full Host & Peripheral Battery list (including Galaxy Buds `Left / Right / Case` & `BlueZExperimentalHintBanner`).
- **Host Setup Script & Packaging:** `packaging/60-ubuntu-control-panel-fan.rules` and `scripts/setup-fan-control.sh` (and bundled in `scripts/package.sh` `.deb` build, mirroring `60-ubuntu-control-panel-i2c.rules`).
- **WebLinks Drag-and-Drop Glitch Fix:** Synchronous optimistic reordering + debounced Room persistence + Room reconciliation in `WebLinksViewModel` / `WebLinksScreen`.

### Explicitly Out of Scope (Audited & Excluded)
- **Quick Settings exclusions:** Wi-Fi on/off or Wi-Fi status, Bluetooth on/off, Do Not Disturb, Screenshot, and a separate Dashboard Night Light quick toggle (Night Light remains in `DisplayScreen`).
- **Detailed Battery Charging Telemetry:** Extra wattage/voltage/Wh/cycle-count/AC-adapter telemetry (existing `BatteryMonitor` fields remain unchanged).
- **Update Manager:** Entirely excluded (check updates, package list, download/install progress, APT history, restart-required indicator).
- **Custom Fan Curve / Arbitrary PWM % Sliders:** `hp-wmi` exposes discrete `Auto (2)` vs `Max (0)` modes only.
- **Hibernate / Hybrid-Sleep:** Excluded to avoid swap/Secure Boot fragility; only `Lock`, `Suspend`, `Restart`, `Shutdown`.

---

## 4. UI & Interaction Design (Android)

### 4.1 Dashboard Updates (`DashboardScreen.kt`, `PeripheralBatteryCard.kt`)
- **Left Lane — `Power` Bento Card (`PeripheralBatteryCard`):**
  - Retains existing compact glass card (`ucpGlassSurface`, up to 3 battery rows, low/critical border highlights, manual Refresh icon, subtle `7.dp` amber dot if `bluezHint.show`).
  - Optional compact profile badge in the footer alongside `"Details ›"` (e.g., `Balanced · Details ›` / `Perf · Details ›` / `Saver · Details ›` when `powerState.profileAvailable`), giving at-a-glance profile awareness without adding vertical height.
  - **Tap Interaction:** Tapping the card or any device row navigates to `PowerRoute(focusDeviceId = deviceId)` instead of opening `BatteryDetailBottomSheet`.
- **Right Lane — Quick Actions Row (Under `DisplayBentoCard`):**
  - Layout adapts cleanly without adding vertical height:
    - **When `powerState.fan.supported == true` (3-Tile Compact Row, `Arrangement.spacedBy(8.dp)`):**
      - `Lock` | `Mic` (or `Audio` fallback) | `Fan`
      - Compact horizontal padding (`6–8.dp`), `18.dp` radius, height `~76–82dp` (identical height to existing 2-tile row so Bento alignment with the left lane never shifts!).
    - **When `powerState.fan.supported == false` (2-Tile Row, unchanged):**
      - `Lock` | `Mic` (or `Audio` fallback) — identical to existing Dashboard on non-fan-controllable hosts.
  - **`Fan` Quick Action Tile States:**
    - **Auto (`mode == "auto"`):** Neutral tonal surface (`SlateSurface`), fan icon (`Icons.Rounded.Air` or `Icons.Rounded.Toys`) in `TextSecondary`, label `"Fan Auto"` (or `"Auto"`).
    - **Max / Boost (`mode == "max"`):** Highlighted tonal surface (`AccentBlue.copy(alpha = 0.20f)` + `AccentSky` border/tint, or warm amber tint), label `"Fan Max"` (or `"Max"`).
    - **Executing:** Inline small `CircularProgressIndicator`.
    - **Setup Required (`supported && !controllable`):** Neutral muted style with tiny amber dot; tapping opens `PowerScreen` so the user sees the actionable `setup-fan-control.sh` hint.

### 4.2 Dedicated `PowerScreen` (`presentation/power/PowerScreen.kt`)
Follows the exact visual language of `AudioScreen` and `DisplayScreen` (`Modifier.ucpAmbientBackdrop()`, selective `Modifier.ucpGlassSurface(...)`, simple tonal inner controls, and `UcpScrollbarOverlay`).

- **Top Bar:**
  - Back button (`ArrowBack` → `onNavigateBack`), title `"Power & Thermal"`, subtitle showing active profile + fan mode (e.g., `"Balanced · Fan Auto"`), and trailing manual **Refresh** button (`power_refresh` + `battery_refresh`).
- **Responsive Layout (`maxWidth > maxHeight && windowWidthSizeClass != Compact`):**
  - **Portrait:** Single `verticalScroll` column wrapped with `UcpScrollbarOverlay(scrollState)`:
    1. **Power Profile Card** (`ucpGlassSurface`, `22.dp` radius)
    2. **Fan & Thermal Card** (`ucpGlassSurface`, `22.dp` radius — hidden only if neither fan nor thermal sensors are available)
    3. **Power Actions Card** (clean tonal/glass card with `Lock`, `Suspend`, `Restart`, `Shutdown`)
    4. **Power & Peripherals Section** (full Battery device cards, Galaxy Buds `Left / Right / Case` grid, and `BlueZExperimentalHintBanner`)
  - **Landscape / Tablet:** Two-pane split with independent `UcpScrollbarOverlay(scrollState)`:
    - **Left Pane (`weight(1f)`):** Power Profile Card + Fan & Thermal Card + Power Actions Card.
    - **Right Pane (`weight(1f)`):** Power & Peripherals (Host Battery + Bluetooth/HID Peripherals + Galaxy Buds + BlueZ hint).

#### Card Details Inside `PowerScreen`

1. **Power Profile Card:**
   - Header: `"POWER PROFILE"` + active driver caption (`platform_profile`) or unavailable status.
   - 3-way segmented pill selector (`Power Saver`, `Balanced`, `Performance`) filtered to `powerState.availableProfiles`:
     - `Power Saver`: `Icons.Rounded.EnergySavingsLeaf` (`EmeraldConnected` accent when active).
     - `Balanced`: `Icons.Rounded.Balance` or `Icons.Rounded.Speed` (`AccentBlue` accent when active).
     - `Performance`: `Icons.Rounded.Bolt` (`AmberPending` accent when active).
   - If `performanceDegraded` is non-empty, displays a subtle muted caption below (e.g., `"Performance degraded: high-operating-temperature"`).

2. **Fan & Thermal Card:**
   - Header: `"FAN & THERMAL"` + live mode pill (`AUTO` in neutral/emerald or `MAX BOOST` in `AccentSky`/`AmberPending`).
   - **Auto ↔ Max Toggle Control** (shown when `fan.supported`):
     - Clean 2-segment selector: **`Auto`** (EC/BIOS managed) vs **`Max Boost`** (Full speed cooling).
     - Disabled when `!fan.controllable` (setup required) or while toggling.
   - **Setup Hint Banner** (shown only when `fan.setupRequired == true`):
     - Amber info card (`AmberPending.copy(alpha = 0.12f)`, `1.dp` amber border):
       `"Fan hardware detected, but write permission is not configured. Run sudo ./scripts/setup-fan-control.sh on Ubuntu to enable Auto/Max control."`
   - **Live Telemetry Chips Row (2×2 grid or responsive `Row`s):**
     - **Fans (`fan.fans`):** e.g., `Fan 1` → `2,576 RPM`, `Fan 2` → `2,308 RPM` (`UbuntuMonoFontFamily`, bold).
     - **Temperatures (`thermal.sensors`):** e.g., `CPU` → `46°C`, `GPU` → `45°C` (`UbuntuMonoFontFamily`, bold):
       - `< 75°C`: `TextPrimary` / `EmeraldConnected` icon
       - `75–87°C`: `AmberPending`
       - `≥ 88°C`: `RoseError`

3. **Power Actions Card:**
   - Header: `"SYSTEM POWER"`.
   - 2×2 grid of tactile tonal buttons (`height ~56.dp`, `16.dp` radius):
     - **Lock** (`Icons.Rounded.Lock`, neutral/blue) — executes immediately (same as Dashboard `lock_screen`).
     - **Suspend** (`Icons.Rounded.Bedtime`, `AccentSky` tint) — opens confirmation dialog.
     - **Restart** (`Icons.Rounded.RestartAlt`, `AmberPending` tint) — opens confirmation dialog.
     - **Shutdown** (`Icons.Rounded.PowerSettingsNew`, `RoseError` tint) — opens confirmation dialog.
   - **Confirmation Dialog (`AlertDialog`, `containerColor = UcpColors.SlateSurface`):**
     - **Suspend:** Title `"Suspend Ubuntu?"`, body `"Your laptop will enter sleep mode and disconnect from Android."`, Confirm `"Suspend"` (`AccentBlue`), Cancel `"Cancel"`.
     - **Restart:** Title `"Restart Ubuntu?"`, body `"All open applications will close and your laptop will reboot. Unsaved work may be lost."`, Confirm `"Restart"` (`AmberPending`/`RoseError`), Cancel `"Cancel"`.
     - **Shutdown:** Title `"Shut down Ubuntu?"`, body `"Your laptop will power off completely. Unsaved work may be lost."`, Confirm `"Shut Down"` (`RoseError`), Cancel `"Cancel"`.
   - **Double-Tap Guard:** Disable confirm action and show inline spinner while `executingPowerAction != null`.

4. **Power & Peripherals Section (Migrated from `BatteryDetailBottomSheet`):**
   - Reuses the existing composables in `PeripheralBatteryCard.kt` (refactored into reusable internal composables `BatteryDeviceDetailCard`, `BatteryComponentsGrid`, `BlueZExperimentalHintBanner`, `BatteryUnavailableRow`), preserving `focusDeviceId` highlighting, Galaxy Buds `Left / Right / Case` grid, and auto-clearing focus if a focused peripheral disconnects.
   - Removes the redundant `BatteryDetailBottomSheet` modal from `DashboardScreen`.

---

## 5. Ubuntu Host Technical Architecture (Go)

### 5.1 Components
- `internal/service/power.go`: `PowerController` holding thread-safe cached `transport.PowerStatePayload`, diff/debounce broadcaster, `GetState`, `Refresh`, `SetProfile`, `SetFanMode`, `ExecutePowerAction` (`suspend` / `restart` / `shutdown`), and `StartWatcher` lifecycle (matching `BatteryController` / `DisplayController`).
- `internal/service/power_dbus.go`: `DBusPowerBackend` implementing `PowerBackend` interface using `github.com/godbus/dbus/v5` (`dbus.SystemBus()`):
  - **PowerProfiles:** Queries/sets `org.freedesktop.UPower.PowerProfiles` at `/org/freedesktop/UPower/PowerProfiles`, falling back automatically to `net.hadess.PowerProfiles` at `/net/hadess/PowerProfiles` on older Ubuntu releases.
  - **System Power Actions:** Queries `CanSuspend` / `CanReboot` / `CanPowerOff` and invokes `Suspend(false)` / `Reboot(false)` / `PowerOff(false)` on `org.freedesktop.login1` (`/org/freedesktop/login1`, interface `org.freedesktop.login1.Manager`), with `systemctl` fallback if D-Bus fails.
- `internal/service/power_hwmon.go`: `SysfsHwmonBackend` implementing `HwmonBackend` interface (injectable root path `/sys/class/hwmon` so every discovery/parsing/write branch is 100% unit-testable with `t.TempDir()`!):
  - **Fan discovery:** Scans `<root>/hwmon*`:
    - Reads `name`, `fan[1-9]_input`, and `pwm[1-9]_enable`.
    - Selects the hwmon directory exposing `pwm1_enable` (preferring known laptop EC drivers such as `hp`, `asus-nb-wmi`, `dell_smm`, `thinkpad`, `acer`, `msi-ec`, `nct*`, or any hwmon with both `pwm1_enable` and `fan1_input`).
    - Reads RPM from each `fan*_input` (ignoring unreadable or negative values; keeps `0 RPM` when fans are stopped in quiet mode).
    - Maps `pwm1_enable`: `"2"` → `"auto"`, `"0"` → `"max"`, `"1"` → `"manual"`, otherwise `"unknown"`.
    - Checks write permission on `pwm1_enable` (`unix.Access(path, unix.W_OK) == nil`):
      - `supported = true` when `pwm1_enable` exists.
      - `controllable = true` when writable.
      - `setup_required = supported && !controllable`.
    - Writing mode: `"auto"` writes `"2\n"`, `"max"` writes `"0\n"` directly to the discovered `pwm1_enable` path (strict allowlist — no arbitrary file writes, no shell commands).
  - **Thermal discovery:** Scans `<root>/hwmon*`:
    - **CPU sensor:** Priority match `name` in `["k10temp", "coretemp", "zenpower", "cpu_thermal"]` (preferring label `"Tctl"`, `"Package id 0"`, `"Tdie"`, else lowest `temp*_input`), fallback to `"acpitz"` `temp1_input`.
    - **GPU sensor:** Priority match `name` in `["amdgpu", "nouveau", "nvidia"]` (preferring label `"edge"`, `"junction"`, else lowest `temp*_input`).
    - Parses millidegrees Celsius (`45625` → `45.6`, clamped to sane range `-20..150`).
- `internal/service/macro.go` & `internal/service/background.go`:
  - Wire `powerCtrl` into `Background`, push initial `transport.TypePowerState` on `OnSessionStart`, start `powerCtrl.StartWatcher(bgCtx)` (D-Bus `PropertiesChanged` watcher only — zero hwmon polling!), and register allowlisted actions in `macro.go`.

### 5.2 Delayed Flush for Destructive Power Actions
When executing `power_suspend`, `power_restart`, or `power_shutdown`:
1. Validate capability (`can_suspend` / `can_restart` / `can_shutdown` is not `"no"` / `"na"`).
2. Return `macro_resp { success: true, output: "Suspending Ubuntu..." }` immediately over TLS.
3. Dispatch the actual `logind` D-Bus call in a goroutine after a **`150 ms` flush grace delay** so the TLS frame reaches Android cleanly before the host suspends or tears down networking.
4. Use an atomic/mutex in-flight guard (`5s` cooldown) to prevent duplicate concurrent invocations.

### 5.3 Host Setup Script & `.deb` Packaging
Following the exact convention of `scripts/setup-ddcutil.sh` and `packaging/60-ubuntu-control-panel-i2c.rules`:
- **`packaging/60-ubuntu-control-panel-fan.rules`:**
  ```udev
  # Allow members of the ucp-fan group to toggle hwmon fan auto/max mode (pwm*_enable) without root.
  ACTION=="add|change", SUBSYSTEM=="hwmon", TEST=="pwm1_enable", RUN+="/bin/sh -c 'chgrp ucp-fan /sys%p/pwm*_enable 2>/dev/null || true; chmod 0664 /sys%p/pwm*_enable 2>/dev/null || true'"
  ```
- **`scripts/setup-fan-control.sh`:**
  - Requires `sudo` (`EUID == 0`).
  - Creates system group `ucp-fan` (`groupadd --system ucp-fan`) and adds `$SUDO_USER` to `ucp-fan`.
  - Installs `packaging/60-ubuntu-control-panel-fan.rules` to `/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules`.
  - Runs `udevadm control --reload-rules && udevadm trigger --subsystem-match=hwmon`.
  - Immediately applies `chgrp ucp-fan` + `chmod 0664` (and `setfacl -m u:$SUDO_USER:rw` if `setfacl` is installed) on existing `/sys/class/hwmon/hwmon*/pwm*_enable` so control works **immediately** in the active desktop session without needing a logout!
  - Prints verification output showing discovered `hwmon` paths and permissions.
- **`scripts/package.sh`:**
  - Bundle `60-ubuntu-control-panel-fan.rules` into `/lib/udev/rules.d/` and ensure `groupadd --system ucp-fan` + `udevadm trigger --subsystem-match=hwmon` in `DEBIAN/postinst` (matching `i2c` rules).

---

## 6. Protocol Contract (`ucp-1`)

### 6.1 Envelope Addition
Add `power_state` alongside `volume_state`, `media_state`, `display_state`, `battery_state`, and `audio_state`:
- Go (`internal/transport/protocol.go`): `TypePowerState = "power_state"`
- Android (`UcpProtocol.kt`): `TYPE_POWER_STATE = "power_state"`

### 6.2 `power_state` Payload (Host → Client Push & `power_get` / `power_refresh` Output)
```json
{
  "available": true,
  "profile_available": true,
  "active_profile": "balanced",
  "available_profiles": ["power-saver", "balanced", "performance"],
  "performance_degraded": "",
  "actions": {
    "can_suspend": true,
    "can_restart": true,
    "can_shutdown": true
  },
  "fan": {
    "supported": true,
    "controllable": true,
    "setup_required": false,
    "mode": "auto",
    "driver": "hp",
    "fans": [
      { "id": "fan1", "label": "Fan 1", "rpm": 2576 },
      { "id": "fan2", "label": "Fan 2", "rpm": 2308 }
    ]
  },
  "thermal": {
    "available": true,
    "sensors": [
      { "id": "cpu", "label": "CPU", "temp_c": 45.6, "source": "k10temp" },
      { "id": "gpu", "label": "GPU", "temp_c": 45.0, "source": "amdgpu" }
    ]
  }
}
```

#### Field Specifications
- `active_profile`: `"power-saver"` | `"balanced"` | `"performance"` | `""`
- `available_profiles`: ordered subset of `["power-saver", "balanced", "performance"]`
- `fan.mode`: `"auto"` | `"max"` | `"manual"` | `"unknown"`
- `fan.supported`: `true` if a `pwm*_enable` control file was discovered on any `hwmon`
- `fan.controllable`: `true` if `pwm*_enable` is writable by the UCP daemon user
- `fan.setup_required`: `true` when `fan.supported && !fan.controllable`
- `thermal.sensors[].id`: `"cpu"` | `"gpu"`
- `thermal.sensors[].temp_c`: float rounded to 1 decimal place (`°C`)

### 6.3 Allowlisted `macro_cmd` Actions (Client → Host)
| Action | Params JSON | Behavior |
|---|---|---|
| `power_get` | *(none)* | Returns current `power_state` JSON (fast snapshot) |
| `power_refresh` | *(none)* | Live re-read of PowerProfiles, `logind` caps, `hwmon` fans/temps; broadcasts & returns `power_state` JSON |
| `power_set_profile` | `{"profile": "power-saver" \| "balanced" \| "performance"}` | Sets GNOME PowerProfile via D-Bus, broadcasts & returns updated `power_state` JSON |
| `fan_set_mode` | `{"mode": "auto" \| "max"}` | Writes `2` (`auto`) or `0` (`max`) to `pwm1_enable`, broadcasts & returns updated `power_state` JSON |
| `power_suspend` | *(none)* | Flushes `macro_resp` then triggers `logind.Suspend(false)` after `150 ms` |
| `power_restart` | *(none)* | Flushes `macro_resp` then triggers `logind.Reboot(false)` after `150 ms` |
| `power_shutdown` | *(none)* | Flushes `macro_resp` then triggers `logind.PowerOff(false)` after `150 ms` |

### 6.4 Session Start & Foreground Telemetry Sync
- **On Session Start (`background.go`):** Push initial `power_state` asynchronously alongside `volume_state`, `media_state`, `display_state`, `battery_state`, and `audio_state`.
- **Foreground Telemetry Polling (Android `PowerScreen` only):**
  - `PowerViewModel` runs a lifecycle-bound coroutine loop (`repeatOnLifecycle(Lifecycle.State.STARTED)` inside `PowerScreen` or explicit `setTelemetryPollingActive(true/false)` via `DisposableEffect`) that calls `power_refresh` every **`2,500 ms`** while `PowerScreen` is visible and connected.
  - Navigating back to `DashboardScreen` or backgrounding the app cancels the loop immediately → **0% idle polling**.

---

## 7. Companion Bugfix — WebLinks Drag-and-Drop Glitch

### Root Cause (Audited in `WebLinksViewModel.kt` & `WebLinksScreen.kt`)
1. `WebLinksViewModel.reorderLinks(fromIndex, toIndex)` previously did **not** update UI state synchronously; it launched an async coroutine calling `webLinksRepository.reorderWebLinks(orderedIds)` and waited for Room's `observeWebLinks()` `Flow` to emit.
2. `sh.calvin.reorderable` (`rememberReorderableLazyGridState`) requires the grid's backing list to update **synchronously** inside `onMove`. Because it didn't, subsequent drag frames re-triggered `onMove` with stale indices and launched overlapping Room transactions, causing cards to jump back and forth.
3. Unlike `DashboardViewModel` (`expectedReorderedTileIds` + `TILE_REORDER_DEBOUNCE_MS = 120ms` + `reconcileObservedTilesWithPendingReorder`), `WebLinksViewModel` had neither debounced persistence nor Room emission reconciliation.

### Fix Design
1. Convert `WebLinksViewModel` to hold a direct synchronous `_uiState = MutableStateFlow(WebLinksUiState())` (mirroring `DashboardViewModel`) so `reorderLinks(fromIndex, toIndex)` mutates `_uiState.value` **synchronously** before `onMove` returns.
2. Track `expectedReorderedLinkIds: List<String>?` and `reorderPersistJob: Job?`:
   - Reorder `_uiState`'s `links` and `filteredLinks` synchronously in `reorderLinks(fromIndex, toIndex)`.
   - Debounce Room persistence (`LINK_REORDER_DEBOUNCE_MS = 120L`), and provide `flushPendingReorder()` called from `onDragStopped` in `WebLinksScreen` so releasing a card persists immediately.
   - Reconcile incoming `observeWebLinks()` Room emissions via `reconcileObservedLinksWithPendingReorder(...)` so stale in-flight DB snapshots never bounce cards backward while dragging.
3. In `WebLinksScreen.kt`:
   - Guard bounds cleanly (`fromIdx in state.filteredLinks.indices && toIdx in state.filteredLinks.indices`).
   - Add tactile swap haptic (`HapticFeedbackType.TextHandleMove`) inside `onMove` and call `viewModel.flushPendingReorder()` inside `onDragStopped` (matching `DashboardScreen`).

---

## 8. Edge Cases & Error Handling

- **Laptop Without Writable Fan Control (e.g., Desktop PC or Unconfigured `hp-wmi`):**
  - If no `pwm*_enable` exists anywhere in `/sys/class/hwmon`: `fan.supported = false` → Dashboard stays at 2 Quick Action tiles (`Lock` | `Mic`), and `PowerScreen` hides the Fan toggle while still showing any available CPU/GPU temperatures or fan RPM sensors.
  - If `pwm1_enable` exists but is read-only (`root:root 0644`): `fan.supported = true`, `fan.controllable = false`, `fan.setup_required = true` → Fan toggle displays disabled state + clear setup banner for `sudo ./scripts/setup-fan-control.sh`; `fan_set_mode` returns a clear actionable error instead of a raw OS permission trace.
- **No `power-profiles-daemon` Installed:**
  - `profile_available = false`; `PowerScreen` gracefully shows `"Power profiles unavailable"` without breaking Fan Control, Power Actions, or Batteries.
- **Profile Switch Resets Fan Mode (HP OMEN Firmware Behavior):**
  - On some HP OMEN BIOS revisions, switching `platform_profile` may reset `pwm1_enable` back to `2` (`auto`). After `SetProfile(...)` succeeds, `PowerController` re-reads `hwmon` state before broadcasting `power_state` so the Android `Fan` tile stays 100% accurate.
- **Host Disconnects Right After `Suspend` / `Restart` / `Shutdown`:**
  - `150 ms` flush delay ensures Android receives `macro_resp { success: true }`, displays the confirmation banner, and transitions cleanly when the TLS socket closes.
- **Backward Compatibility:**
  - Old Android clients ignore unknown `power_state` push envelopes.
  - New Android clients talking to an older host degrade gracefully (`powerState.synced == false` / unavailable) while keeping existing Battery Monitor, Display, Audio, Media, Apps, and Web Links unaffected.

---

## 9. File Impact Summary

### Ubuntu Host (Go) & Packaging
- **New:**
  - `internal/service/power.go` — `PowerController` (caching, diffing, D-Bus watcher, delayed power action dispatch).
  - `internal/service/power_dbus.go` — `DBusPowerBackend` (`UPower.PowerProfiles` + `net.hadess.PowerProfiles` fallback, `login1.Manager` + `systemctl` fallback).
  - `internal/service/power_hwmon.go` — `SysfsHwmonBackend` (generic `hwmon` fan RPM, `pwm1_enable` read/write, CPU/GPU temperature discovery).
  - `internal/service/power_test.go` — Unit tests with fake backends and `t.TempDir()` sysfs fixtures (HP OMEN `hp` + `k10temp` + `amdgpu`, read-only `setup_required`, missing hwmon, profile switch re-sync, delayed power actions).
  - `packaging/60-ubuntu-control-panel-fan.rules` — udev rule granting `ucp-fan` write access to `pwm*_enable`.
  - `scripts/setup-fan-control.sh` — Idempotent one-time sudo setup script for non-root fan control.
- **Modified:**
  - `internal/transport/protocol.go` — `TypePowerState`, `PowerStatePayload`, `PowerActionsPayload`, `FanStatePayload`, `FanReadingPayload`, `ThermalStatePayload`, `ThermalSensorPayload`.
  - `internal/service/macro.go` — Allowlist `power_get`, `power_refresh`, `power_set_profile`, `fan_set_mode`, `power_suspend`, `power_restart`, `power_shutdown`.
  - `internal/service/background.go` — Wire `powerCtrl`, initial `power_state` push on `OnSessionStart`, start `powerCtrl.StartWatcher`.
  - `scripts/package.sh` — Bundle `60-ubuntu-control-panel-fan.rules` & `ucp-fan` group setup in `.deb`.
  - `docs/android-server-protocol.md` & `README.md` — Document `power_state`, new macro actions, and `scripts/setup-fan-control.sh`.

### Android Client (Kotlin / Compose)
- **New:**
  - `android/app/src/main/java/com/ucp/client/domain/usecase/PowerUseCases.kt` — `GetPowerStateUseCase`, `RefreshPowerStateUseCase`, `SetPowerProfileUseCase`, `SetFanModeUseCase`, `ExecutePowerActionUseCase`.
  - `android/app/src/main/java/com/ucp/client/presentation/power/PowerViewModel.kt` — Unified state for Power Profile, Fan/Thermal, Power Actions, Batteries + `2.5s` foreground-only polling.
  - `android/app/src/main/java/com/ucp/client/presentation/power/PowerScreen.kt` — Portrait & Landscape 2-pane `PowerScreen` with confirmation dialogs and `UcpScrollbarOverlay`.
  - `android/app/src/test/java/com/ucp/client/presentation/power/PowerViewModelTest.kt` — Unit tests for profile switching, fan toggle, confirmation action guards, and polling lifecycle.
- **Modified:**
  - `android/app/src/main/java/com/ucp/client/data/protocol/UcpProtocol.kt` — `TYPE_POWER_STATE` + DTOs (plus parser tests in `UcpProtocolTest.kt`).
  - `android/app/src/main/java/com/ucp/client/domain/model/Models.kt`, `domain/repository/Repositories.kt`, `data/remote/UcpTlsClient.kt`, `data/repository/RepositoryImpls.kt`, `di/AppModule.kt` — Wire `PowerState`, `PowerRepository`, and new `macro_cmd` RPCs.
  - `android/app/src/main/java/com/ucp/client/presentation/navigation/UcpNavHost.kt` — Add `PowerRoute(focusDeviceId: String? = null)` (included in disconnect auto-return check).
  - `android/app/src/main/java/com/ucp/client/presentation/dashboard/DashboardScreen.kt`, `DashboardViewModel.kt`, `PeripheralBatteryCard.kt` — 3-tile Quick Actions (`Lock` | `Mic` | `Fan`) when fan supported, `Power` card navigates to `PowerRoute`, remove `BatteryDetailBottomSheet`, expose reusable battery detail composables.
  - `android/app/src/main/java/com/ucp/client/presentation/web/WebLinksViewModel.kt` & `WebLinksScreen.kt` (+ `WebLinksViewModelTest.kt`) — Fix drag-and-drop glitch with synchronous optimistic reorder + debounced persistence + Room reconciliation.

---

## 10. Verification Plan

### Automated Tests
- **Ubuntu Host (Go):**
  - `go test ./...` — Verify `power_test.go` (sysfs HP OMEN discovery, read-only setup hint, Auto ↔ Max writes, CPU/GPU temperature parsing, D-Bus profile switching, delayed power actions) + `macro.go` allowlist tests + all existing packages remain green.
- **Android Client (JVM Unit Tests & Build):**
  - `cd android && ./gradlew testDebugUnitTest assembleDebug --no-daemon`
  - Verify `UcpProtocolTest` (`power_state` decoding), `PowerViewModelTest`, `DashboardViewModelTest` (3-tile fan quick toggle + power navigation), and `WebLinksViewModelTest` (rapid sequential drag moves produce deterministic order without bounce under out-of-order Room emissions).

### Manual Verification Checklist (Ubuntu HP OMEN + Android)
1. **Power Profile Sync:** Switch `Power Saver` / `Balanced` / `Performance` from Android `PowerScreen` → verify GNOME Quick Settings updates immediately; switch from GNOME → verify Android updates in real time.
2. **Fan Control (Before & After Setup):**
   - Before running `sudo ./scripts/setup-fan-control.sh`: verify `PowerScreen` displays live Fan 1 & Fan 2 RPM + CPU/GPU temps and shows the amber setup hint banner.
   - Run `sudo ./scripts/setup-fan-control.sh` → tap Refresh (no logout needed!) → verify hint clears and toggling `Auto` ↔ `Max` works from both `DashboardScreen` and `PowerScreen` (audible fan ramp-up & RPM jump).
3. **Zero Idle Polling:** Leave Android on `DashboardScreen` and verify zero periodic `power_refresh` traffic; open `PowerScreen` and verify RPM/temps update every ~2.5s; press Back and verify polling stops immediately.
4. **Power Actions Confirmation:** Tap `Suspend`, `Restart`, and `Shutdown` → verify confirmation dialog appears for all 3; Cancel aborts cleanly; confirming `Suspend` puts Ubuntu to sleep cleanly after showing banner.
5. **Battery & Peripherals Parity:** Tap `Power` card or specific peripheral row on Dashboard → verify `PowerScreen` opens with that device highlighted, Galaxy Buds `Left / Right / Case` intact, and `BlueZExperimentalHintBanner` intact when applicable.
6. **WebLinks Drag & Drop:** Drag multiple web link cards rapidly across rows/columns in `WebLinksScreen` → verify buttery-smooth reordering with zero card jumping and persisted order after leaving & reopening `WebLinksScreen`.
