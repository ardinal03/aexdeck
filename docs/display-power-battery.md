# Display, Power, Thermal & Battery Context (`v1.0.0`)

Covers Multi-Monitor Display & GNOME Night Light, Host & Peripheral Battery (including Samsung Galaxy Buds), and Power Profiles / Fan Control / Thermal Telemetry / System Power Actions.

---

## 1. Multi-Monitor Display & GNOME Night Light

### Module Map
- **Host (Go):** `internal/service/display.go` (`DisplayController`), `display_dbus.go` (Mutter `DisplayConfig` + `SettingsDaemon.Color`/`gsettings` + `gsd_power`/`sysfs` fallbacks), `display_ddcutil.go` (`ddcutil` DDC/CI), `display_gamma.go` (`HybridExternalDisplayBackend` + Mutter CRTC gamma software dimming).
- **Android (Kotlin / Compose):** `data/repository/DeviceControlRepositories.kt` (`DisplayRepositoryImpl`), `presentation/display/DisplayScreen.kt`, `DisplayViewModel.kt`, Dashboard `DisplayBentoCard`.

### Host Backends & Hardware Invariants
- **Built-in panel priority:**
  1. `org.gnome.Mutter.DisplayConfig` (`GetCurrentState`, `Backlight` property, `SetBacklight(serial, connector, raw)` + `PropertiesChanged` / `MonitorsChanged` signals). Maps UI `0–100%` to Mutter's safe hardware `[min, max]` so `0%` stays dimly visible.
  2. Fallback: `org.gnome.SettingsDaemon.Power.Screen` (`0..100`) → `/sys/class/backlight/*` (enforcing `max(1, round(max * 0.01))` floor; writes via `login1.Session.SetBrightness` or writable sysfs).
  - Inactive built-in panels (clamshell mode, `active: false`) are omitted.
  - **Upstream GNOME Shell 50.1 quirk:** On GNOME 50.1 (Ubuntu 26.04), `SetBacklight` updates physical brightness and Mutter's `Backlight` property immediately, but GNOME Shell's `BrightnessManager._sync` leaves the top-right Quick Settings slider visually stale until locally nudged. UCP intentionally stays on the sanctioned `Mutter.DisplayConfig.SetBacklight` API.
- **External monitors (`HybridExternalDisplayBackend`):**
  1. **Primary — Hardware DDC/CI (`ddcutil`):** `ddcutil detect` (`8 s` timeout), `getvcp 10 --brief` / `setvcp 10 <raw> --noverify --bus <N>` (`3 s` timeout). Correlates with Mutter EDID/connector → stable ID `ext:<connector>`. Zero periodic I2C polling; re-probes only on startup, `MonitorsChanged` (`500 ms` debounce), entering `DisplayScreen`, or manual Refresh.
  2. **Automatic fallback — `mutter_gamma` CRTC software dimming:** If DDC/CI fails (missing `ddcutil`, `/dev/i2c-*` permission, USB-C dock, or unsupported monitor), probes `Mutter.DisplayConfig` (`GetResources`/`GetCrtcGamma`/`SetCrtcGamma`) and linearly scales the 16-bit gamma LUT across `[0.15, 1.0]` (`minSoftwareGammaScale = 0.15`).
  3. **Diagnostics:** Reports explicit `unavailable_reason` (`ddcutil_missing`, `i2c_permission_denied`, `ddc_unsupported`, `ddc_error`, `backlight_unavailable`) only if both DDC/CI and `mutter_gamma` fail.
- **Coalescing:** Host uses a latest-wins worker per display; `"all"` dispatches built-in and external updates concurrently. Android drag throttle: `40 ms` / `220 ms` settle for fast displays (`isBuiltin` or `mutter_gamma`); `180 ms` / `450 ms` settle for DDC/CI.
- **GNOME Night Light (`org.gnome.settings-daemon.plugins.color`):**
  - Enabling from Android checks whether GNOME would be active now; if restricted by schedule, persists original `night-light-schedule-{automatic,from,to}` to `<stateDir>/display_night_light_schedule.json` (`0600`) and sets full-day `0.0–23.99` so daytime activation is immediate.
  - Turning OFF (from Android or GNOME) restores the saved schedule and removes the override file.
  - Temperature (`1700K–6500K`, `50K` step snapping, `~100 ms` drag throttle).
  - **Gamma re-layering:** Because Night Light rewrites CRTC LUTs, `DisplayController.scheduleSoftwareBrightnessReapply()` re-applies active `mutter_gamma` dimming at `250 ms` and `600 ms` (`gammaOverwriteTolerance = 600`, `gammaFullPeakThreshold = 65400`).

### Android Display UX
- `DisplayBentoCard` in Dashboard right lane shows live `%`, `4.dp` bar, display count, and amber `Night` badge.
- `DisplayScreen`: 4 Quick Presets (`Night 15%`, `Dim 40%`, `Normal 75%`, `Max 100%`, always `target: "all"`), `Linked` / `Separate` toggle when `displays.size >= 2` (persisted in DataStore `linkDisplays`, default `true`), `UnavailableNoticeStrip` for uncontrollable external displays, and expandable `NightLightCard`. Portrait = 1 column; Landscape = 2 columns.

---

## 2. Host & Peripheral Battery Monitor (+ Galaxy Buds)

### Module Map
- **Host (Go):** `internal/service/battery.go` (`BatteryController`), `battery_dbus.go` (UPower + BlueZ System D-Bus), `battery_galaxybuds.go` (`GalaxyBudsBatteryMonitor`).
- **Android (Kotlin / Compose):** `data/repository/DeviceControlRepositories.kt` (`BatteryRepositoryImpl`), `presentation/dashboard/PeripheralBatteryCard.kt` (Bento card + reusable `BatteryDeviceDetailCard`, `BatteryComponentsGrid`, `BlueZExperimentalHintBanner` rendered inside `PowerScreen`).

### Host Collection, Deduplication & Galaxy Buds Invariants
- **Sources (System D-Bus, zero polling):**
  - **UPower (`org.freedesktop.UPower`):** Enumerates present devices, excluding `DisplayDevice` and `Type == 1` (`LinePower`). Supports laptop `BAT0` (`is_host_battery = true`), kernel HID++ wireless peripherals, and BlueZ mirrors. Detects coarse levels (`BatteryLevel ∈ {3,4,6,7,8}` → `is_coarse = true`, `coarse_level`).
  - **BlueZ (`org.bluez`):** Reads `Device1` (`Address`, `Alias`, `Icon`, `Connected`) and `Battery1` (`Percentage`).
  - **Deduplication:** Matches Bluetooth devices by normalized lowercase MAC → `bt:<mac>`. Drops stale UPower mirrors if `BlueZ Device1.Connected == false`. Prefers BlueZ `Alias` for name.
  - **BlueZ `Experimental` detection gotcha:** On BlueZ 5.85+, `org.bluez.BatteryProviderManager1` exists even when `Experimental = false`. Detection MUST inspect `/etc/bluetooth/main.conf` (`[General]` → `Experimental = true`) and `/proc/<pid>/cmdline` for `bluetoothd` (`-E`/`--experimental`). `bluez_hint.show = !experimental_enabled && len(missing_devices) > 0`.
  - **Samsung Galaxy Buds RFCOMM SPP (`battery_galaxybuds.go`):** Opens RFCOMM sockets (UUIDs `2e73a4ad-332d-41fc-90e2-16bef06523f2` / `00001102-0000-1000-8000-00805f9b34fd`, fast-path channel `27` with `sdptool records` fallback), decodes `0x60`/`0x61` frames with CRC-16/XMODEM, overlays ordered `left`/`right`/`case` `components` (retaining last-known case charge with `stale: true`), and sets headline percentage to minimum active bud.
- **Noise suppression:** `250 ms` D-Bus signal debounce; diff comparator ignores `updated_at` so voltage/timestamp-only UPower ticks never flood TLS.
- **Stable UI ordering:** Host battery pinned first (`is_host_battery`), external peripherals sorted alphabetically by name (`id` tie-breaker). Color thresholds: `≤ 10%` or `critical`/`action` = `RoseError`; `≤ 20%` or `low` = `AmberPending`; charging/normal = `EmeraldConnected`.

---

## 3. Power Profiles, Thermal, Fan Control & Power Actions

### Module Map
- **Host (Go):** `internal/service/power.go` (`PowerController`), `power_dbus.go` (`UPower.PowerProfiles` + `net.hadess.PowerProfiles` fallback; `org.freedesktop.login1.Manager` + `systemctl` fallback), `power_hwmon.go` (`SysfsHwmonBackend`, injectable `/sys/class/hwmon` root).
- **Packaging / Setup:** `packaging/60-ubuntu-control-panel-fan.rules` (`ucp-fan` group, `0664` on `pwm*_enable`), `scripts/setup-fan-control.sh` (also bundled at `/usr/share/ubuntu-control-panel/scripts/setup-fan-control.sh`; applies `setfacl` so fan writes work immediately without re-login).
- **Android (Kotlin / Compose):** `data/repository/DeviceControlRepositories.kt` (`PowerRepositoryImpl`), `domain/usecase/PowerUseCases.kt`, `presentation/power/PowerScreen.kt`, `PowerViewModel.kt`, `PowerRoute(focusDeviceId: String? = null)`.

### Host & Firmware Invariants
- **Power Profiles:** Read/write `power-saver`, `balanced`, `performance` via System D-Bus (zero sudo) with `PropertiesChanged` push. **Firmware quirk:** On some HP OMEN BIOS revisions, switching profile resets `pwm1_enable` to `2` (`auto`); `PowerController.SetProfile` always re-reads `hwmon` before broadcasting `power_state`.
- **Fan & Thermal (`power_hwmon.go`):**
  - Auto-discovers `hwmon*` exposing `pwm1_enable` (preferring laptop EC drivers like `hp`, `asus-nb-wmi`, `dell_smm`, `thinkpad`, `acer`, `msi-ec`, `nct*`): `"2"` = `auto`, `"0"` = `max`, `"1"` = `manual`. Checks `unix.Access(path, unix.W_OK)` → `setup_required = supported && !controllable`. Writes `"2\n"` or `"0\n"` directly (no shell).
  - CPU temp priority: `k10temp`, `coretemp`, `zenpower`, `cpu_thermal` (prefer `Tctl`/`Package id 0`/`Tdie`), fallback `acpitz`. GPU temp priority: `amdgpu`, `nouveau`, `nvidia` (prefer `edge`/`junction`).
- **Destructive Power Actions (`power_suspend`, `power_restart`, `power_shutdown`):** Validate `logind` `Can*` capability, return `macro_resp { success: true }` immediately, wait **`150 ms`** for TLS flush before calling `logind` (`interactive = false`), guarded by a `5 s` anti-double-trigger cooldown.

### Android Power UX & Polling Rule
- **Dashboard integration:**
  - Tapping the left-lane `Power` Bento card (`PeripheralBatteryCard`, which also shows active profile badge in footer) navigates to `PowerRoute(focusDeviceId)` (replaced the older `BatteryDetailBottomSheet`).
  - Full-width 4-slot Quick Actions Strip (`Lock` · `Mic` · `Fan` · `Night`) sits below `MediaControlCard` in Portrait and pinned above `PinnedApps` (Right Pane) in Landscape. If `powerState.fan.supported` is false, Slot 3 falls back to direct in-place **Power Profile** cycling (`Saver` → `Balanced` → `Performance`); if `fan.setupRequired`, tapping `Fan` opens `PowerScreen`.
- **Dedicated `PowerScreen`:** Consolidates Power Profile selector, Fan (`Auto` ↔ `Max Boost`) & Thermal telemetry (`<75°C` normal, `75–87°C` amber, `≥88°C` rose), **`SYSTEM RESOURCES`** card (`CPU%`, `RAM`/`Swap` in `GiB`, per-mount physical disks `/` & `/data` from `/proc/mounts`, live `↓ / ↑` network speed, and `Uptime`), 2×2 System Power actions (`Lock` immediate via `org.gnome.ScreenSaver.Lock`; `Suspend`/`Restart`/`Shutdown` guarded by `AlertDialog`), and full Host/Peripheral Battery cards + Galaxy Buds grid + `BlueZExperimentalHintBanner`.
- **Visibility-gated telemetry polling:** `PowerViewModel` polls `power_refresh` every **`2,500 ms`** strictly while `PowerScreen` is visible (`STARTED`) and connected; navigating away or backgrounding cancels immediately (**0% idle polling**). Host `/proc` & `unix.Statfs` reads execute in `< 0.2 ms` with zero subprocesses and strict zero-sleep delta handling.
