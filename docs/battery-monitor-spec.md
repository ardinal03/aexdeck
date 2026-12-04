# BATTERY_MONITOR_SPEC.md

## 1. Overview

Implement a **Peripheral & Host Battery Monitor** feature in Ubuntu Control Panel to display real-time battery levels for connected peripherals (Bluetooth audio/input, wireless HID devices supported by the Linux kernel, game controllers) alongside the Ubuntu host laptop battery (`BAT0`).

Architecture:
- **Ubuntu Host (Go):** Native event-driven battery controller querying **UPower** (`org.freedesktop.UPower`) and **BlueZ** (`org.bluez`) over System D-Bus via `github.com/godbus/dbus/v5`, plus native **Samsung Galaxy Buds RFCOMM SPP** telemetry (`internal/service/battery_galaxybuds.go`), merging/deduplicating devices, detecting BlueZ `Experimental` battery reporting status, and pushing real-time `battery_state` updates over `ucp-1`.
- **Android Client (Jetpack Compose):** A compact **Live Battery Bento Card** (`PeripheralBatteryCard`, subtle frosted glass via `ucpGlassSurface`) placed in the **left lane of the 2-Column Staggered Bento block** below `VolumeControlCard` on `DashboardScreen`, showing up to 3 compact device rows with mini progress bars, color-coded low-battery indicators, and opening **`BatteryDetailBottomSheet` (`ModalBottomSheet`)** on tap for full device details, Galaxy Buds L/R/Case breakdown, and BlueZ hints (see `docs/dashboard-redesign-spec.md`).

---

## 2. Empirical Research Findings (Ubuntu Host Audit)

Audited directly on the target Ubuntu host (`UPower 1.91.1`, `BlueZ 5.85`):

1. **UPower (`org.freedesktop.UPower`, System D-Bus):**
   - Fully readable by a non-root desktop user via `dbus.SystemBus()`.
   - Exposes `EnumerateDevices()`, `DeviceAdded`, `DeviceRemoved`, and per-device `org.freedesktop.DBus.Properties.PropertiesChanged` (`org.freedesktop.UPower.Device`).
   - Aggregates:
     - Internal laptop battery (`BAT0`, `PowerSupply = true`, `Type = 2`, `Percentage`, `State`, `WarningLevel`, `TimeToEmpty`, `TimeToFull`, `Capacity`, `UpdateTime`).
     - Kernel-supported wireless HID / HID++ peripherals (e.g., Logitech Unifying/Bolt, Apple Magic devices, DualSense/Xbox controllers via `/sys/class/power_supply/hid-*`).
     - Bluetooth peripherals mirrored automatically by UPower from BlueZ `org.bluez.Battery1`.
   - Also exposes AC adapter (`line_power_ACAD`, `Type = 1`) and synthetic `DisplayDevice` — both must be excluded from the device list.
   - Some HID mice/keyboards report **coarse battery levels** via `BatteryLevel` (`3=Low`, `4=Critical`, `6=Normal`, `7=High`, `8=Full`) instead of exact percentages (`BatteryLevel == 1` means exact `Percentage`).

2. **BlueZ (`org.bluez`, v5.85, System D-Bus):**
   - Fully readable by a non-root desktop user via `org.freedesktop.DBus.ObjectManager.GetManagedObjects()`.
   - Paired audio peripherals on this host (`KiiP-Y6`, `Galaxy Buds3 FE`) both expose HFP UUID (`0000111e-0000-1000-8000-00805f9b34fb`), where BlueZ exposes `org.bluez.Battery1` (`Percentage: byte`, `Source: string`) once BlueZ experimental features are enabled.
   - `/etc/bluetooth/main.conf` is world-readable (`-rw-r--r--`), currently with `#Experimental = false` commented out, and `bluetoothd` runs without `-E` / `--experimental`.
   - **Important nuance:** On BlueZ 5.85, `org.bluez.BatteryProviderManager1` is present on `/org/bluez/hci0` even when `Experimental = false`. Therefore, detecting whether `Experimental` is enabled must inspect `/etc/bluetooth/main.conf` (`[General]` → `Experimental = true`) and `/proc/<pid>/cmdline` for `bluetoothd` (`-E` / `--experimental`), rather than checking `BatteryProviderManager1`.

3. **Proprietary 2.4GHz USB Dongles (Observed, Deferred):**
   - Connected USB receivers on this host (`25a7:fa70` Areson 2.4G, `a8a5:2255` AJAZZ 2.4G) do not expose `/sys/class/power_supply/*` entries or UPower devices; their `/dev/hidraw*` nodes are `root:root 0600` and require vendor-specific HID feature reports + custom udev rules. These are intentionally deferred out of v1.

---

## 3. Scope

### Included in v1
- **Standard Linux Battery Sources:** All present battery-reporting devices from UPower (`org.freedesktop.UPower`) and BlueZ (`org.bluez.Battery1`), including Bluetooth headsets/earbuds/mice/keyboards, wireless HID peripherals supported by the Linux kernel, game controllers, UPS, and the host laptop battery (`BAT0`).
- **Smart Deduplication:** Merge peripherals that appear in both UPower and BlueZ (matched by Bluetooth MAC address) into a single canonical device entry.
- **Dashboard Bento Card & Detail Bottom Sheet:** Compact 1-column `Power` card in the 2-Column Staggered Bento block (Portrait and Landscape) displaying up to 3 devices with progress bars and manual Refresh button; tapping opens **`BatteryDetailBottomSheet`** with full device cards, connection/power badges, coarse/exact accuracy notes, time remaining, health/capacity, relative timestamps, and `BlueZExperimentalHintBanner`.
- **Samsung Galaxy Buds Per-Component Breakdown:** Implemented (`internal/service/battery_galaxybuds.go` + `BatteryComponentsGrid` inside `BatteryDetailBottomSheet`) displaying individual `Left`, `Right`, and `Case` battery levels, charging state, placement status, and last-known charging case retention (`stale: true`).
- **Visual Low-Battery Highlighting:** Color-coded states inside the card and bottom sheet (`AmberPending` at `≤ 20%` or `warning_level = low`; `RoseError` at `≤ 10%` or `warning_level = critical/action`).
- **BlueZ `Experimental` Actionable Hint:** Only display devices that report battery data; when ≥1 connected Bluetooth device lacks battery data and BlueZ `Experimental` is disabled, surface a subtle amber indicator dot on the Bento card and display the actionable hint banner inside `BatteryDetailBottomSheet`.
- **Host Setup Helper Script:** Optional `scripts/setup-bluez-battery.sh` (mirroring `scripts/setup-ddcutil.sh`) to safely enable `Experimental = true` in `/etc/bluetooth/main.conf` and restart `bluetooth.service`, documented in this spec and `README.md`.

### Explicitly Out of Scope (Deferred)
- Proprietary 2.4GHz USB dongle battery polling via raw `/dev/hidraw*` (e.g., AJAZZ, Areson, custom vendor protocols) or third-party daemons (`solaar`, `openrazer`, `rivalcfg`).
- Android system notifications / push alerts for low peripheral battery.
- Dedicated full-screen Battery route (promoted directly to a Dashboard Bento Card + `BatteryDetailBottomSheet`).
- Showing non-battery-reporting USB/Bluetooth devices with `"N/A"` pills.

---

## 4. UI & Interaction Design (Android)

### 4.1 Dashboard Placement (Updated by `docs/dashboard-redesign-spec.md`)
- Place `PeripheralBatteryCard` in the **left lane of the 2-Column Staggered Bento block** directly below `VolumeControlCard` (paired with `DisplayBentoCard` + `QuickActionsBentoRow` in the right lane):
  - **Portrait (`maxHeight >= maxWidth`, phones & portrait tablets):** Unified vertical flow is `VolumeControlCard` → `SystemBentoBlock` (`PeripheralBatteryCard` | `Display` + `Lock`/`Mic`) → `MediaControlCard` → `PinnedAppsHeader` → `Pinned Apps` grid (`headerItemCount = 4`).
  - **Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`):** Placed in the left pane's `SystemBentoBlock` directly under `VolumeControlCard`.

### 4.2 Card Anatomy (`PeripheralBatteryCard` & `BatteryDetailBottomSheet`)
Styled with `Modifier.ucpGlassSurface(shape = RoundedCornerShape(22.dp))` matching the primary Dashboard Bento cards:

- **Card Border Highlight:**
  - `!batteryState.available` → `UcpColors.RoseError`
  - Any device critical (`≤ 10%` or `critical`/`action`) → `UcpColors.RoseError`
  - Any device low (`≤ 20%` or `low`) → `UcpColors.AmberPending`
  - Normal → subtle specular glass rim (`White 16% → AccentSky 9% → White 4%`)

- **Header Row (Compact, single line):**
  - Left: Label `"Power"` (`titleSmall`, `FontWeight.SemiBold`) + subtle `7.dp` `AmberPending` dot when `bluezHint.show` is true.
  - Right: Compact `28.dp` **Refresh** squircle button (`Icons.Rounded.Refresh`, triggers `battery_refresh`, spinning `CircularProgressIndicator` while refreshing).

- **Compact Vertical Device Rows (up to 3 inline):**
  - Displays up to 3 devices stacked cleanly; each row shows category icon (`15.dp`, severity tint), 1-line truncated device name, monospace percentage (`UbuntuMonoFontFamily`, bold, + `Bolt` icon when charging), and a `3.5.dp` rounded colored progress bar below.
  - Footer shows `"+N more ›"` when >3 devices exist, or `"Details ›"`.
  - Tapping the card or any device row opens **`BatteryDetailBottomSheet`** (pre-highlighting the tapped device with `AccentBlue` focus border).
  - **Stable Ordering:**
    1. Host laptop battery (`is_host_battery == true`, e.g., `BAT0`) pinned first so slot 0 never jumps.
    2. External peripherals sorted alphabetically by display `name` (case-insensitive, `id` tie-breaker).

- **Device Category Icon Mapping:**
  - `laptop` / `computer` → `Icons.Rounded.Laptop`
  - `headset` → `Icons.Rounded.HeadsetMic`
  - `headphones` / `audio` → `Icons.Rounded.Headphones`
  - `speaker` → `Icons.Rounded.Speaker`
  - `mouse` → `Icons.Rounded.Mouse`
  - `keyboard` → `Icons.Rounded.Keyboard`
  - `gamepad` → `Icons.Rounded.SportsEsports`
  - `phone` → `Icons.Rounded.Smartphone`
  - `tablet` → `Icons.Rounded.Tablet`
  - `pen` → `Icons.Rounded.Draw`
  - `wearable` → `Icons.Rounded.Watch`
  - `battery` / `ups` / `unknown` → `Icons.Rounded.BatteryStd`

- **Color Coding (Low-Battery Visual Highlights):**
  - **Charging / Fully Charged:** `UcpColors.EmeraldConnected` (`#10B981`)
  - **Critical (`percentage <= 10` or `warning_level` in `["critical", "action"]`):** `UcpColors.RoseError` (`#EF4444`)
  - **Low (`percentage <= 20` or `warning_level == "low"`):** `UcpColors.AmberPending` (`#F59E0B`)
  - **Normal (`> 20%`):** `UcpColors.TextPrimary` (text) & `UcpColors.EmeraldConnected` (icon/accent)

### 4.3 `BatteryDetailBottomSheet` (`ModalBottomSheet`)
Opens when tapping `PeripheralBatteryCard` or any inline device row, displaying a scrollable list (with `UcpScrollbarOverlay` wrapped in `Modifier.matchParentSize()`) of full device panels:
- **Row 1:** Category icon squircle + full device name (`titleSmall`, `TextPrimary`) + Connection badge (`Internal` / `Bluetooth` / `Wireless HID` / `USB` / `Peripheral`) + Power state pill (`Charging` / `Discharging` / `Full` / `Empty` / `Plugged in` / `Unknown`) + bold monospace percentage.
- **Row 2 (Progress Bar or Component Grid):** For multi-component devices (e.g., Samsung Galaxy Buds), renders `BatteryComponentsGrid` (`Left`, `Right`, `Case` tiles with individual bars & placement status); otherwise renders a `5.dp` rounded linear battery bar.
- **Row 3 (Metadata Caption Row):**
  - Coarse note (only if `is_coarse == true`): e.g., `Approximate (Normal)`.
  - Time remaining (only if `time_to_empty_sec > 0` while discharging or `time_to_full_sec > 0` while charging): e.g., `3h 20m left` or `45m to full`.
  - Health / Capacity (only if `capacity_percent > 0`, primarily laptop battery): e.g., `Health 96%`.
  - Updated time (if `updated_at > 0`): relative caption e.g., `Updated just now` / `Updated 2m ago`.
- **Auto-clear:** If the focused device disconnects (no longer in `devices`), `selectedBatteryDeviceId` clears automatically while keeping the sheet open; dismissing the sheet calls `clearSelectedBatteryDevice()`.

### 4.4 BlueZ `Experimental` Hint Banner
Displayed **inside `BatteryDetailBottomSheet`** as a subtle compact info row (`UcpColors.AmberPending.copy(alpha = 0.12f)` background, `1.dp` amber border, info icon) **only when** `bluez_hint.show == true` (while `PeripheralBatteryCard` stays clean with a `7.dp` amber dot beside `"Power"`, plus `"Tap for Bluetooth hint"` when `devices.isEmpty()`):
- Example copy (1 device): `"Galaxy Buds3 FE connected without battery info. Run scripts/setup-bluez-battery.sh on Ubuntu to enable BlueZ battery reporting."`
- Example copy (≥2 devices): `"2 Bluetooth devices connected without battery info. Run scripts/setup-bluez-battery.sh on Ubuntu to enable BlueZ battery reporting."`

### 4.5 Empty & Unavailable States
- **On `PeripheralBatteryCard` (Bento card):**
  - **Unavailable (`available == false`):** `"Monitor unavailable"` + `"Tap to retry"` (whole card clickable, triggers `battery_refresh`).
  - **Initial syncing (`!synced && devices.isEmpty()`):** `"Syncing battery status..."`.
  - **No battery devices (`available == true && devices.isEmpty()`):** `"No battery devices"` (plus `"Tap for Bluetooth hint"` when `bluez_hint.show == true`).
- **Inside `BatteryDetailBottomSheet`:**
  - **Unavailable (`available == false`):** `BatteryUnavailableRow` (`"Battery monitor unavailable"` + `"Retry"` pill triggering `battery_refresh`).
  - **No battery devices (`available == true && devices.isEmpty()`):** `"No battery-powered devices detected on Ubuntu."` (plus `BlueZExperimentalHintBanner` below if `bluez_hint.show == true`).

---

## 5. Ubuntu Host Technical Architecture (Go)

### 5.1 Components
- `internal/service/battery.go`: `BatteryController` holding thread-safe cached `transport.BatteryStatePayload`, debounce/diff broadcaster, Galaxy Buds component overlay, and `GetState` / `Refresh` / `StartWatcher` lifecycle (matching `VolumeController`, `MediaController`, `DisplayController`).
- `internal/service/battery_dbus.go`: `DBusBatteryBackend` implementing a `BatteryBackend` interface using `github.com/godbus/dbus/v5` (`dbus.SystemBus()`), making the controller unit-testable with fake backends.
- `internal/service/battery_galaxybuds.go`: `GalaxyBudsBatteryMonitor` (`GalaxyBudsBatteryProvider`) wired via `SetGalaxyBudsProvider(...)` in `background.go`; opens Linux Bluetooth RFCOMM SPP sockets (UUIDs `2e73a4ad-332d-41fc-90e2-16bef06523f2` / `00001102-0000-1000-8000-00805f9b34fd`, fast-path channel `27` with `sdptool records` SDP fallback), decodes Samsung `0x60` (`STATUS_UPDATED`) and `0x61` (`EXTENDED_STATUS_UPDATED`) frames with CRC-16/XMODEM, preserves last-known charging case level (`stale: true`), and overlays `Left`/`Right`/`Case` `components` plus exact minimum-earbud headline percentage onto the matching Bluetooth device.
- `internal/service/macro.go` & `internal/service/background.go`:
  - Wire `batteryCtrl` (with `GalaxyBudsBatteryMonitor`) into `Background`, `OnSessionStart` initial push (`transport.TypeBatteryState`), and allowlisted macro actions `battery_get` and `battery_refresh`.

### 5.2 Dual-Source Collection & Normalization

#### Source A: UPower (`org.freedesktop.UPower`)
1. Call `org.freedesktop.UPower.EnumerateDevices()` on `/org/freedesktop/UPower`.
2. For each device object path:
   - Skip `/org/freedesktop/UPower/devices/DisplayDevice`.
   - Call `org.freedesktop.DBus.Properties.GetAll("org.freedesktop.UPower.Device")`.
   - Skip if `Type == 1` (`LinePower`) or `IsPresent == false`.
   - Extract:
     - `NativePath`, `Vendor`, `Model`, `Serial`, `Type`, `PowerSupply`, `Percentage`, `BatteryLevel`, `State`, `WarningLevel`, `TimeToEmpty`, `TimeToFull`, `Capacity`, `UpdateTime`, `IconName`.
   - Derive `connection_type`:
     - `PowerSupply == true && (Type == 2 || Type == 0)` → `"internal"` (`is_host_battery = true`)
     - `NativePath` contains `/org/bluez/` or `dev_XX_XX_XX_XX_XX_XX` (or object path contains `_dev_XX_XX_XX_XX_XX_XX`) → `"bluetooth"` (extract normalized MAC `xx:xx:xx:xx:xx:xx`)
     - `NativePath` starts with `hidpp_`, `hid-`, or `usb` → `"wireless_hid"` (or `"usb"`)
     - Otherwise → `"unknown"`
   - Derive `is_coarse` & `coarse_level`:
     - If `BatteryLevel` is in `{3, 4, 6, 7, 8}` → `is_coarse = true`, map to `"low"`, `"critical"`, `"normal"`, `"high"`, `"full"`.
     - If `BatteryLevel == 1` (`None`) or `0` (`Unknown`) → `is_coarse = false`.
   - Derive friendly `name`:
     - If `is_host_battery` and (`Model` is empty or case-insensitively `"Primary"` or `"Battery"`): use `"Laptop"`; otherwise use `Model`.
     - Otherwise prefer `Model`, fallback to `Vendor + " " + kindLabel`, fallback to `NativePath`.

#### Source B: BlueZ (`org.bluez`)
1. Call `org.freedesktop.DBus.ObjectManager.GetManagedObjects()` on destination `org.bluez`, path `/`.
2. Iterate managed objects containing `org.bluez.Device1`:
   - Read `Address` (normalized lowercase MAC), `Alias` (fallback `Name`), `Icon`, `Connected` (`bool`).
   - Check if the same object also contains `org.bluez.Battery1`:
     - If present: read `Percentage` (`byte` → `0..100`) and optional `Source` (`string`).
   - Track two maps:
     - `btConnectedStatus[mac] = Connected` (used to filter stale UPower mirrors when disconnected).
     - `btBatteryDevices[mac]` (for merging with UPower or adding directly if UPower has not mirrored it yet).
     - `btConnectedWithoutBattery[]` (devices where `Connected == true` and neither BlueZ `Battery1` nor UPower reports a battery for that MAC).

#### Deduplication & Merge Algorithm
- **Bluetooth devices (`mac != ""`):**
  1. If `btConnectedStatus[mac]` exists and is `false`, drop the entry (prevents stale UPower Bluetooth ghosts right after disconnect).
  2. Stable ID: `bt:<mac>` (e.g., `bt:78:c1:1d:c0:83:4c`).
  3. If present in **both** UPower and BlueZ:
     - Prefer BlueZ `Alias` for `name` (reflects user-customized Bluetooth names in GNOME Settings; fallback to UPower `Model`).
     - Prefer BlueZ `Battery1.Percentage` if UPower `Percentage` is `0` while BlueZ has a non-zero reading; otherwise UPower `Percentage` (rounded integer `0..100`).
     - Map `category` from UPower `Type` when specific (not `0`/`2`/`28`), else infer from BlueZ `Device1.Icon` (`audio-headset` → `headset`, `audio-headphones` → `headphones`, `input-mouse` → `mouse`, `input-keyboard` → `keyboard`, `input-gaming` → `gamepad`, etc.).
     - Preserve UPower `State`, `WarningLevel`, `BatteryLevel`, `UpdateTime`, `TimeToEmpty`, `TimeToFull`.
  4. If present in **BlueZ only** (`Connected == true` + `Battery1` present):
     - Emit device with `id = "bt:<mac>"`, `connection_type = "bluetooth"`, `percentage = int(Battery1.Percentage)`, `state = "unknown"`, `source = "bluez"`.
- **Non-Bluetooth UPower devices:**
  - Stable ID: `upower:<sanitized-native-path-or-object-basename>` (e.g., `upower:BAT0`, `upower:hidpp_battery_0`).
  - Keep all UPower fields directly (`source = "upower"`).

#### BlueZ `Experimental` Detection & Hint Generation
1. Detect `bluezExperimentalEnabled` via two read-only checks (no root required):
   - Parse `/etc/bluetooth/main.conf`: track current INI section `[Section]`; within `[General]`, look for uncommented `Experimental = true` (case-insensitive trim).
   - Fallback check: scan running `bluetoothd` process `/proc/<pid>/cmdline` for `-E` or `--experimental`.
   - If either is true → `experimental_enabled = true`.
2. Compute `bluez_hint`:
   - `missing_devices`: connected Bluetooth device names that have no battery entry after UPower + BlueZ merge.
   - `show = (!experimental_enabled) && len(missing_devices) > 0`.

### 5.3 Event-Driven Synchronization (Zero Background Polling)
Subscribe on `dbus.SystemBus()` using D-Bus signal match rules:
1. `type='signal',sender='org.freedesktop.UPower',interface='org.freedesktop.UPower',member='DeviceAdded'`
2. `type='signal',sender='org.freedesktop.UPower',interface='org.freedesktop.UPower',member='DeviceRemoved'`
3. `type='signal',sender='org.freedesktop.UPower',interface='org.freedesktop.DBus.Properties',member='PropertiesChanged',arg0='org.freedesktop.UPower.Device'`
4. `type='signal',sender='org.bluez',interface='org.freedesktop.DBus.ObjectManager',member='InterfacesAdded'`
5. `type='signal',sender='org.bluez',interface='org.freedesktop.DBus.ObjectManager',member='InterfacesRemoved'`
6. `type='signal',sender='org.bluez',interface='org.freedesktop.DBus.Properties',member='PropertiesChanged',arg0='org.bluez.Device1'`
7. `type='signal',sender='org.bluez',interface='org.freedesktop.DBus.Properties',member='PropertiesChanged',arg0='org.bluez.Battery1'`

**Coalescing & Diffing:**
- Debounce incoming D-Bus signals by **`250ms`** before performing a snapshot read (avoids burst broadcasts when a Bluetooth device connects and fires multiple `InterfacesAdded` + `PropertiesChanged` signals in quick succession).
- **Noise Suppression:** Compare the new snapshot against the last broadcast state **ignoring `updated_at`**. Only broadcast `battery_state` if device membership, percentages, states, warning levels, coarse levels, time estimates (rounded to minute), or `bluez_hint` actually changed! (Prevents unnecessary network wakeups on Android when UPower periodically bumps `UpdateTime` or voltage without changing battery percentage.)
- Re-evaluate `bluezExperimentalEnabled` on startup and on `battery_refresh` (so if the user runs `setup-bluez-battery.sh` while UCP is running and taps Refresh, the hint disappears immediately).

### 5.4 On-Demand Refresh (`battery_refresh`)
1. Re-check `bluezExperimentalEnabled`.
2. Optionally call `org.freedesktop.UPower.Device.Refresh()` best-effort (with short per-device timeout, e.g. `1s`, ignoring `AccessDenied` / unsupported errors).
3. Re-read full UPower + BlueZ snapshot.
4. Update cache, broadcast `battery_state` to connected clients, and return JSON in `macro_resp.output`.

### 5.5 Optional Host Setup Script (`scripts/setup-bluez-battery.sh`)
Follows the exact convention of `scripts/setup-ddcutil.sh`:
- Requires `sudo` (`EUID == 0`).
- Backs up `/etc/bluetooth/main.conf` once (`/etc/bluetooth/main.conf.ucp.bak` if backup doesn't already exist).
- Ensures `Experimental = true` is set under `[General]` (uncomments `#Experimental = ...` or inserts `Experimental = true` right under `[General]` idempotently).
- Runs `systemctl restart bluetooth.service`.
- Prints verification output (`grep` check + `systemctl is-active bluetooth.service`) and reminds the user to reconnect their Bluetooth peripheral if already connected.

---

## 6. Protocol Contract (`ucp-1`)

### 6.1 Envelope Addition
Add `battery_state` to session push message types alongside `volume_state`, `media_state`, and `display_state`:
- Go (`internal/transport/protocol.go`): `TypeBatteryState = "battery_state"`
- Android (`UcpProtocol.kt`): `TYPE_BATTERY_STATE = "battery_state"`

### 6.2 `battery_state` Payload (Host → Client Push & `battery_get` / `battery_refresh` Output)
```json
{
  "available": true,
  "devices": [
    {
      "id": "upower:BAT0",
      "name": "Laptop",
      "category": "laptop",
      "connection_type": "internal",
      "is_host_battery": true,
      "percentage": 100,
      "is_coarse": false,
      "coarse_level": "",
      "state": "fully_charged",
      "warning_level": "none",
      "time_to_empty_sec": 0,
      "time_to_full_sec": 0,
      "capacity_percent": 100,
      "updated_at": 1796290314,
      "source": "upower"
    },
    {
      "id": "bt:78:c1:1d:c0:83:4c",
      "name": "Galaxy Buds3 FE",
      "category": "headset",
      "connection_type": "bluetooth",
      "is_host_battery": false,
      "percentage": 80,
      "is_coarse": false,
      "coarse_level": "",
      "state": "discharging",
      "warning_level": "none",
      "time_to_empty_sec": 0,
      "time_to_full_sec": 0,
      "capacity_percent": 0,
      "updated_at": 1796290320,
      "source": "upower+bluez+galaxybuds",
      "components": [
        {
          "id": "left",
          "label": "Left",
          "percentage": 85,
          "available": true,
          "charging": false,
          "stale": false,
          "placement": "wearing",
          "updated_at": 1796290320
        },
        {
          "id": "right",
          "label": "Right",
          "percentage": 80,
          "available": true,
          "charging": false,
          "stale": false,
          "placement": "wearing",
          "updated_at": 1796290320
        },
        {
          "id": "case",
          "label": "Case",
          "percentage": 64,
          "available": true,
          "charging": false,
          "stale": true,
          "placement": "",
          "updated_at": 1796290100
        }
      ]
    }
  ],
  "bluez_hint": {
    "show": false,
    "experimental_enabled": true,
    "missing_devices": []
  }
}
```

#### Field Specifications
- `category`: `"laptop"` | `"headset"` | `"headphones"` | `"speaker"` | `"mouse"` | `"keyboard"` | `"gamepad"` | `"phone"` | `"tablet"` | `"pen"` | `"wearable"` | `"ups"` | `"battery"` | `"unknown"`
- `connection_type`: `"internal"` | `"bluetooth"` | `"wireless_hid"` | `"usb"` | `"unknown"`
- `percentage`: integer `0..100` (clamped)
- `state`: `"charging"` | `"discharging"` | `"fully_charged"` | `"empty"` | `"pending_charge"` | `"pending_discharge"` | `"unknown"`
- `warning_level`: `"none"` | `"low"` | `"critical"` | `"action"` | `"unknown"`
- `source`: `"upower"` | `"bluez"` | `"galaxybuds"` | `"upower+bluez"` | `"upower+galaxybuds"` | `"bluez+galaxybuds"` | `"upower+bluez+galaxybuds"`
- `components` (optional, `omitempty`): ordered `left`, `right`, `case` entries (`id`, `label`, `percentage`, `available`, `charging`, `stale`, `placement` ∈ `"disconnected"|"wearing"|"idle"|"in_open_case"|"in_closed_case"|"charging"|""`, `updated_at`).
- `updated_at`: Unix epoch seconds (`0` if unavailable)

### 6.3 Allowlisted `macro_cmd` Actions (Client → Host)
- `battery_get` — Returns cached/current `battery_state` JSON in `macro_resp.output` (fast, no forced `Device.Refresh()`).
- `battery_refresh` — Re-checks BlueZ config + refreshes UPower/BlueZ/Galaxy Buds state, broadcasts `battery_state`, and returns fresh JSON in `macro_resp.output`.

### 6.4 Session Start Sync
In `internal/service/background.go` (`OnSessionStart`), push initial `battery_state` asynchronously alongside `volume_state`, `media_state`, `display_state`, and `audio_state`.

---

## 7. Edge Cases & Error Handling

- **UPower Running, BlueZ Stopped / No Bluetooth Hardware:** Do not mark `available = false`; degrade gracefully to UPower-only devices with `bluez_hint.show = false`.
- **Desktop PC (No Laptop Battery):** Works cleanly — `devices` contains only external peripherals (or empty state `"No battery devices"` on the Bento card / `"No battery-powered devices detected on Ubuntu."` inside the sheet).
- **Duplicate UPower + BlueZ Entries:** Normalized MAC deduplication guarantees a Bluetooth mouse/headset never appears twice.
- **Stale UPower Bluetooth Entry After Disconnect:** Cross-checking `org.bluez.Device1.Connected` suppresses disconnected devices immediately instead of waiting for UPower cleanup.
- **Coarse Battery Peripherals (e.g., Logitech HID++ 3-level mouse):** Display `~70%` in the Bento row and `"Approximate (Normal)"` in `BatteryDetailBottomSheet` so the user isn't misled into thinking it's exact 1% telemetry.
- **Rapid Connect/Disconnect Flapping:** `250ms` D-Bus debounce coalesces burst signals into a single clean push.
- **`UpdateTime`-Only UPower Noise:** Diff comparator ignores `updated_at` so unchanged battery states don't flood the TLS link.
- **System D-Bus Watcher Recovery:** If System D-Bus connection drops or `upowerd`/`bluetoothd` restarts, log and retry watcher connection with bounded backoff (consistent with `media_dbus.go` / `display_dbus.go`).
- **Selected Device Disconnects While Detail Sheet Is Open:** Android `DashboardViewModel` automatically clears `selectedBatteryDeviceId` cleanly while keeping `BatteryDetailBottomSheet` open showing the remaining devices.
- **Backward Compatibility:** Old Android clients ignore unknown `battery_state` envelopes; new Android clients handle old hosts (where `battery_get` returns not-allowlisted) by showing the graceful unavailable state without affecting Volume, Media, Display, or Macros.

---

## 8. Implemented Architecture & Verification Summary

### Implemented Files
- **Ubuntu Host (Go):**
  - `internal/transport/protocol.go` — `TypeBatteryState`, `BatteryStatePayload`, `BatteryDevicePayload`, `BatteryComponentPayload`, and `BatteryBlueZHintPayload`.
  - `internal/service/battery.go`, `internal/service/battery_dbus.go`, & `internal/service/battery_galaxybuds.go` — Controller + UPower/BlueZ D-Bus backend + Samsung Galaxy Buds RFCOMM SPP monitor.
  - `internal/service/battery_test.go` & `internal/service/battery_galaxybuds_test.go` — Unit tests for deduplication, coarse mapping, MAC extraction, BlueZ `main.conf` parser, diff suppression, disconnect filtering, and Galaxy Buds RFCOMM frame decoding.
  - `internal/service/macro.go` & `internal/service/background.go` — Wired `battery_get`, `battery_refresh`, initial push, and watcher startup.
  - `scripts/setup-bluez-battery.sh` — Optional idempotent BlueZ `Experimental = true` setup helper.
  - `docs/android-server-protocol.md` & `README.md` — Documented `battery_state`, `components`, `battery_get`, `battery_refresh`, and optional BlueZ setup.
- **Android Client (Kotlin / Compose):**
  - `data/protocol/UcpProtocol.kt` — `TYPE_BATTERY_STATE` + DTOs (including `BatteryComponentDto`) + parser tests in `UcpProtocolTest.kt`.
  - `domain/model/Models.kt`, `domain/repository/Repositories.kt`, `domain/usecase/BatteryUseCases.kt` — Domain models, `BatteryRepository`, `GetBatteryStateUseCase`, `RefreshBatteryStateUseCase`.
  - `data/remote/UcpTlsClient.kt`, `data/repository/RepositoryImpls.kt`, `di/AppModule.kt` — Wired `batteryState: StateFlow<BatteryState>` and `battery_get`/`battery_refresh`.
  - `presentation/dashboard/PeripheralBatteryCard.kt` — Compact Bento battery summary card (up to 3 rows) + `BatteryDetailBottomSheet` (`ModalBottomSheet` with `UcpScrollbarOverlay`, `BatteryComponentsGrid`, and `BlueZExperimentalHintBanner`).
  - `presentation/dashboard/DashboardScreen.kt` & `DashboardViewModel.kt` — Placed in the left lane of `SystemBentoBlock` (`headerItemCount = 4`), exposed `refreshBattery`, `selectBatteryDevice`, and `clearSelectedBatteryDevice`, covered by `DashboardViewModelTest.kt` and `PeripheralBatteryCardTest.kt`.

### Manual Verification Checklist (Ubuntu + Android)
1. Laptop only (`BAT0` present, no BT connected): Bento card displays `Laptop` row (`100%` + bolt/full indicator), tapping opens `BatteryDetailBottomSheet` with health & state.
2. Connect Bluetooth headset (`Galaxy Buds3 FE` or `KiiP-Y6`) **before** enabling BlueZ Experimental: Verify amber dot appears on the Bento card and `BlueZExperimentalHintBanner` appears inside `BatteryDetailBottomSheet` with the device name.
3. Run `sudo ./scripts/setup-bluez-battery.sh`, reconnect headset, tap Refresh: Verify hint disappears and headset appears as a single deduplicated entry (with `Left`/`Right`/`Case` breakdown for Galaxy Buds).
4. Disconnect Bluetooth headset: Verify entry disappears within ~1s and `selectedBatteryDeviceId` clears cleanly if that device was focused.
5. Verify Portrait (`maxHeight >= maxWidth`) and Landscape (`maxWidth > maxHeight && windowWidthSizeClass != Compact`) layouts + Pinned Apps drag-to-reorder still reorder accurately with `headerItemCount = 4`.

---

## 9. Acceptance Criteria

- [x] Ubuntu host discovers and merges UPower + BlueZ + Samsung Galaxy Buds RFCOMM battery devices with zero background polling and no duplicate Bluetooth entries.
- [x] `battery_state` pushes automatically on session connect and on device add/remove/percentage/state changes (ignoring `updated_at`-only noise).
- [x] `battery_get` and `battery_refresh` macro actions work cleanly over `ucp-1`.
- [x] Android Dashboard displays `PeripheralBatteryCard` in the left lane of `SystemBentoBlock` in both Portrait and Landscape layouts without breaking Pinned Apps drag-to-reorder.
- [x] Tapping the Bento card or any row opens `BatteryDetailBottomSheet` (`ModalBottomSheet`) with full device details & Galaxy Buds `Left`/`Right`/`Case` breakdown, and clears focus cleanly if the selected device disconnects.
- [x] Low (`≤ 20%`) and critical (`≤ 10%`) batteries highlight visually (`AmberPending` / `RoseError`) without spamming Android notifications.
- [x] BlueZ `Experimental` hint banner appears inside `BatteryDetailBottomSheet` (with subtle amber dot on the Bento card) only when a connected Bluetooth device lacks battery reporting and `Experimental` is disabled, and clears once enabled via `scripts/setup-bluez-battery.sh`.
- [x] Go unit tests (`go test ./...`) and Android unit tests (`./gradlew testDebugUnitTest`) pass.
