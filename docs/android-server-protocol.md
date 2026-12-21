# Android–Ubuntu Wire Protocol (`aexdeck-1`)

## Transport & Discovery

- **Channel:** TLS ≥1.2 over TCP on configured HTTPS port (`8443` prod / `18443` dev).
- **Trust model:** Self-signed TLS provides transport confidentiality; peer identity is pinned and cryptographically enforced via mutual `aexdeck-1` Ed25519 handshake + challenge (clients/dialers may skip X.509 CA verification only when enforcing `aexdeck-1` Ed25519 verification).
- **Framing:** 4-byte big-endian uint32 length prefix + UTF-8 JSON `Message` bytes (max 10 MiB).
- **mDNS service:** `_aexdeck._tcp.local` (instance name `"AEXDeck"` in prod / `"AEXDeck Development"` in dev; TXT records: `status=running`, `host_id=<sha256-ed25519-pub>`, `protocol=aexdeck-1`, `version=1.0`).
- **UDP fallback & host-initiated wake:** Port `8444` (prod) / `18444` (dev).
  - Discovery request (Client → Host): `{"type":"discover_req"}`
  - Discovery response (Host → Client): `{"type":"discover_resp","service":"aexdeck","host_id":"<hex>","host_name":"AEXDeck","tcp_port":8443,"protocol":"tcp_tls","protocol_version":"aexdeck-1"}`
  - Signed connect wake (Host → Client, unicast to `last_ip` + Linux ARP neighbors + IPv4 LAN broadcast + periodic local `/24` unicast sweep on retry every `1500ms`):
    `{"type":"connect_req","protocol_version":"aexdeck-1","host_id":"<hex>","host_name":"AEXDeck","host_ip":"192.168.1.10","target_device_id":"<hex>","tcp_port":8443,"timestamp":0,"signature":"<b64>"}`
    - Canonical string signed by host Ed25519 private key (`\n`-separated): `aexdeck-1\nconnect_req\n<host_id>\n<target_device_id>\n<tcp_port>\n<timestamp>\n<host_ip>` (bound to the actual outgoing interface IPv4 address).
    - Clients verify `target_device_id`, `host_ip == UDP source IP`, `±30s` timestamp window, replay deduplication (`120s` TTL / max `64` entries), and `signature` against their pinned host public key before opening a standard outbound TLS `aexdeck-1` connection to `host_ip:tcp_port` (strictly pinning `expectedHostId == host_id`).

## Envelope

`{"type":"<type>","payload":{...}}`

Types: `handshake_req`, `handshake_resp`, `challenge_req`, `challenge_resp`, `ping`, `pong`, `macro_cmd`, `macro_resp`, `volume_state`, `media_state`, `display_state`, `battery_state`, `audio_state`, `power_state`, `notification_event`, `windows_state`, `extensions_state`, `disconnect`.

**Cross-Stack Contract Verification:** All wire envelope and payload schemas below are locked by shared golden fixtures in `testdata/protocol_golden/fixtures.json`, verified in CI by both Go (`internal/transport/contract_test.go`) and Android (`ProtocolContractTest.kt`).

## Handshake & Mutual Authentication

Timestamps are Unix seconds and must be within **±5 minutes** of peer clock. `device_id` / `host_id` = hex SHA-256 of raw Ed25519 public key.

### 1. `handshake_req` (Client → Host)
```json
{"protocol_version":"aexdeck-1","device_id":"<hex>","device_name":"<name>","public_key":"<b64>","timestamp":0,"signature":"<b64>"}
```
Canonical string signed by client private key (`\n`-separated):
```text
aexdeck-1
<device_id>
<device_name>
<public_key>
<timestamp>
```

### 2. `challenge_req` (Host → Client)
```json
{"protocol_version":"aexdeck-1","challenge_hex":"<32-random-bytes-hex>","timestamp":0,"host_signature":"<b64>"}
```
`host_signature` (**required**) signs: `aexdeck-1\n<challenge_hex>\n<timestamp>`. Challenge nonces are single-use and expire after **30s**.

### 3. `challenge_resp` (Client → Host)
```json
{"protocol_version":"aexdeck-1","signature_base64":"<b64-ed25519-sig-of-utf8-challenge_hex>"}
```

### 4. `handshake_resp` (Host → Client)
```json
{"protocol_version":"aexdeck-1","status":"pending_approval|approved|rejected|error","host_id":"<hex>","host_public_key":"<b64>","host_version":"<optional>","timestamp":0,"signature":"<b64>","error":"<optional>"}
```
Canonical string signed by host private key:
```text
aexdeck-1
<status>
<host_id>
<host_public_key>
<timestamp>
```
Unanswered `pending_approval` requests expire after **2m** (host sends `status: "error"` and closes the connection).

**Handshake & Session Bounds / Timeouts:**
- Host enforces a `10s` deadline on inbound/outbound handshake & challenge phases (cleared before `pending_approval` wait or session promotion), max `16` concurrent unauthenticated handshakes, and max `16` pending pairing approvals.
- Android client enforces `5s` TCP connect, `15s` handshake read, `130s` `pending_approval` wait, and `20s` command/ping timeouts.

## Session Messages (Authenticated Only)

- **Heartbeat:** `ping` ↔ `pong` (client omits `payload`; host responds `{"type":"pong","payload":null}`).
- **Graceful Disconnect Notice (`disconnect`, Host ↔ Client):** `{"reason":"manual_disconnect|host_shutdown|trust_revoked"}` sent best-effort before closing an active session. Android suppresses automatic reconnection for `manual_disconnect` and `trust_revoked`, while continuing bounded auto-reconnect for `host_shutdown` or unexpected socket drops; Ubuntu Host likewise suppresses automatic reconnect/wake when a client sends `manual_disconnect`.
- **`macro_cmd` (Client → Host):**
  `{"macro_id":"<non-blank-id>","action":"<allowlisted_action>","params":{...}}` (`params` optional; host enforces a `15s` execution timeout).
  - System actions: `lock_screen`.
  - Volume actions: `volume_get`, `volume_set` (`{"volume":0..100}`), `volume_toggle_mute`, `volume_set_mute` (`{"muted":bool}`).
  - Media actions:
    - `media_get` — returns current `media_state` JSON in `output`.
    - `media_play_pause` — toggles Play/Pause on the selected MPRIS session.
    - `media_next` / `media_previous` — skips track when supported.
    - `media_seek_relative` (`{"offset_us": <signed_int64_microseconds>}`) — relative seek (Android pools rapid ±10s taps into multi-step offsets such as `±20000000`); host prefers MPRIS `SetPosition(trackID, targetPos)` when valid `Position` and `mpris:trackid` exist (clamped safely to `[0, duration_us]`), falling back to `Seek(offset)`.
    - `media_select_player` (`{"player_id":"org.mpris.MediaPlayer2.<name>"}`) — switches active target session when multiple players exist.
    - `media_get_artwork` (`{"artwork_id":"<hex>"}`) — fetches cached/resolved thumbnail (`{"artwork_id":"<hex>","mime_type":"image/jpeg|image/webp","data_base64":"..."}`).
  - Display actions:
    - `display_get` — returns current cached `display_state` JSON in `output`.
    - `display_refresh` — re-reads monitors, built-in backlight, external DDC/CI (or `mutter_gamma` software dimming fallback) brightness, and Night Light state; broadcasts and returns fresh `display_state`.
    - `display_set_brightness` (`{"display_id":"builtin:eDP-1","brightness":70}` or `{"target":"all","brightness":40}`) — sets brightness (`0..100`) for one display or all controllable displays; broadcasts and returns updated `display_state`.
    - `display_set_night_light` (`{"enabled":true,"temperature":2700}`) — toggles GNOME Night Light (with immediate daytime activation/restore) and/or sets color temperature (`1700..6500`); broadcasts and returns updated `display_state`.
  - Battery actions:
    - `battery_get` — returns current cached `battery_state` JSON in `output`.
    - `battery_refresh` — re-checks BlueZ `Experimental` config, performs best-effort UPower refresh, re-reads UPower + BlueZ + Samsung Galaxy Buds RFCOMM battery state, broadcasts and returns fresh `battery_state`.
  - Application Launcher actions:
    - `apps_list` — returns cached (60s TTL) usable GUI `.desktop` catalog JSON (`{"available":true,"updated_at":0,"apps":[{"desktop_id":"google-chrome.desktop","name":"Google Chrome","comment":"...","category":"dev|internet|system|utilities","is_favorite":true,"favorite_order":0,"icon_id":"<16-hex>","source":"local|snap|flatpak|system"}]}`) in `output`.
    - `apps_refresh` — forces full XDG `.desktop` rescan (excluding `NoDisplay`, `Hidden`, `Terminal=true`, `ConsoleOnly`, non-GNOME `OnlyShowIn`/`NotShowIn`, missing `TryExec`/`Exec` binaries, and self-entry), re-reads GNOME favorites, rebuilds icon index, and returns fresh catalog JSON.
    - `app_get_icon` (`{"icon_id":"<16-hex>"}`) — resolves and rasterizes the native PNG/SVG icon to `96×96` PNG (falling back to `64×64` if > `64 KiB`; host LRU cap `128`; `{"icon_id":"<16-hex>","mime_type":"image/png","data_base64":"..."}`).
    - `app_launch` (`{"desktop_id":"google-chrome.desktop"}`) — strictly validates `desktop_id` against the host's discovered `.desktop` allowlist, launches via `gio launch` (fallback `gtk-launch`), and returns `{"desktop_id":"...","name":"...","launched":true}`.
  - Web Links & Chrome Profile actions:
    - `web_profiles_get` — reads Google Chrome profiles from `~/.config/google-chrome/Local State` and returns `{"chrome_available":true,"default_browser_fallback":true,"profiles":[{"profile_dir":"Default","name":"Personal","gaia_name":"Display Name","user_name":"user@example.com","is_last_used":true}]}` in `output`.
    - `web_open_url` (`{"url":"https://...","profile_dir":"Default","open_mode":"new_tab|new_window|incognito|app"}`) — validates `http://`/`https://` URL (max `2048` chars, no whitespace/control chars), `open_mode` (default `"new_tab"`), and `profile_dir` (empty, `Default`/`Profile N`, or listed in Chrome `Local State`), launches detached via `google-chrome` (or falls back to `xdg-open` / `gio open`), and returns `{"opened":true,"browser":"google-chrome|xdg-open|gio","profile_dir":"Default","open_mode":"new_tab"}` in `output`.
  - Audio Studio & Mic actions:
    - `audio_get` / `audio_refresh` — returns cached or freshly queried `audio_state` JSON in `output`.
    - `audio_set_default_sink` (`{"sink_name":"...","move_streams":true}`) — switches default PipeWire/PulseAudio output and optionally moves active playback streams (`move_streams` optional, defaults to `true`).
    - `audio_set_default_source` (`{"source_name":"...","move_streams":true}`) — switches default microphone and optionally moves active recording streams (`move_streams` optional, defaults to `true`).
    - `audio_set_mic_volume` (`{"volume":0..100}`) — sets default microphone gain (auto-mutes at `0`, unmutes `> 0`).
    - `audio_toggle_mic_mute` / `audio_set_mic_mute` (`{"muted":bool}`) — toggles or sets default microphone mute state.
    - `audio_set_app_volume` (`{"stream_id":1382,"volume":0..100}`) & `audio_set_app_mute` (`{"stream_id":1382,"muted":bool}`) — controls per-app playback stream volume and mute.
    - `audio_move_app_sink` (`{"stream_id":1382,"sink_name":"..."}`) — routes an individual playback stream to a chosen output sink.
  - Power, Thermal & Fan Control actions:
    - `power_get` / `power_refresh` — returns cached or freshly queried `power_state` JSON in `output` (PowerProfiles, `logind` capabilities, `hwmon` fan RPM & mode, CPU/GPU temperatures).
    - `power_set_profile` (`{"profile":"power-saver|balanced|performance"}`) — sets Ubuntu GNOME PowerProfile via `org.freedesktop.UPower.PowerProfiles` (fallback `net.hadess.PowerProfiles`), re-reads `hwmon`, and broadcasts updated `power_state`.
    - `fan_set_mode` (`{"mode":"auto|max"}`) — toggles discovered `hwmon` `pwm1_enable` (`2` = Auto, `0` = Max/Boost; requires one-time `sudo /usr/share/aexdeck/scripts/setup-fan-control.sh` or `sudo ./scripts/setup-fan-control.sh`), broadcasts and returns updated `power_state`.
    - `power_suspend` / `power_restart` / `power_shutdown` — validates `logind` capability, flushes `macro_resp` (`success: true`), then invokes `org.freedesktop.login1.Manager` (`Suspend`/`Reboot`/`PowerOff`, fallback `systemctl`) after a `150ms` response flush delay (5s anti-double-trigger cooldown).
  - Quick Focus (Window Switching) actions:
    - `windows_get` — returns current `windows_state` JSON in `output` (or `available:false, setup_required:true` when the `aexdeck-bridge@aexdeck.dev` GNOME Shell extension is not active).
    - `window_focus` (`{"window_id":"1048576"}`) — validates `window_id` (`uint64 > 0` in active snapshot), unminimizes if needed, switches workspace if needed, activates the window via `com.aexdeck.WindowBridge.FocusWindow`, and returns refreshed `windows_state` JSON in `output`.
- **`macro_resp` (Host → Client):**
  `{"success":true,"output":"<optional>","error":"<optional>"}`
- **`volume_state` (Host → Client push):**
  `{"volume":50,"muted":false,"available":true,"sink_name":"...","last_non_zero_volume":50}`
- **`media_state` (Host → Client push):**
  Sent on session start and D-Bus MPRIS events (`NameOwnerChanged`, `PropertiesChanged`):
  ```json
  {
    "available": true,
    "has_active_player": true,
    "player_id": "org.mpris.MediaPlayer2.spotify",
    "player_name": "Spotify",
    "desktop_entry": "spotify",
    "title": "Track Title",
    "artist": "Artist Name",
    "album": "Album Name",
    "playback_status": "Playing",
    "can_play": true,
    "can_pause": true,
    "can_go_next": true,
    "can_go_previous": true,
    "can_seek": true,
    "artwork_id": "<16-hex>",
    "artwork_url": "https://...",
    "artwork_inline": false,
    "players": [
      {"player_id": "org.mpris.MediaPlayer2.spotify", "player_name": "Spotify", "playback_status": "Playing"}
    ]
  }
  ```
- **`display_state` (Host → Client push):**
  Sent on session start and GNOME/Mutter D-Bus events (`PropertiesChanged` on `org.gnome.Mutter.DisplayConfig`, `org.gnome.SettingsDaemon.Power`, `org.gnome.SettingsDaemon.Color`; `MonitorsChanged`):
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
  `backend` values: `"mutter"`, `"gsd_power"`, `"sysfs"`, `"ddcutil"`, `"mutter_gamma"` (CRTC gamma software dimming fallback). `unavailable_reason` values: `""`, `"ddcutil_missing"`, `"i2c_permission_denied"`, `"ddc_unsupported"`, `"ddc_error"`, `"backlight_unavailable"`.
- **`battery_state` (Host → Client push):**
  Sent on session start, System D-Bus UPower/BlueZ events (`DeviceAdded`, `DeviceRemoved`, `InterfacesAdded`, `InterfacesRemoved`, `PropertiesChanged`), and Samsung Galaxy Buds RFCOMM SPP telemetry updates (`0x60`/`0x61`):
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
        "source": "upower",
        "components": [
          {
            "id": "left",
            "label": "Left",
            "percentage": 85,
            "available": true,
            "charging": false,
            "stale": false,
            "placement": "wearing",
            "updated_at": 1796290314
          }
        ]
      }
    ],
    "bluez_hint": {
      "show": false,
      "experimental_enabled": false,
      "missing_devices": []
    }
  }
  ```
  `components` (`omitempty`) is populated for multi-part earbuds (ordered `left`, `right`, `case`; `placement` ∈ `"disconnected"|"wearing"|"idle"|"in_open_case"|"in_closed_case"|"charging"|""`). `source` values: `"upower"`, `"bluez"`, `"galaxybuds"`, `"upower+bluez"`, `"upower+galaxybuds"`, `"bluez+galaxybuds"`, `"upower+bluez+galaxybuds"`.
- **`audio_state` (Host → Client push):**
  Sent on session start and PipeWire/PulseAudio `pactl subscribe` events (`sink`, `source`, `sink-input`, `source-output`, `server`, `card`):
  ```json
  {
    "available": true,
    "default_sink_name": "alsa_output.usb-0c76_USB_PnP_Audio_Device-00.analog-stereo",
    "default_source_name": "bluez_input.78:C1:1D:C0:83:4C",
    "mic_volume": 80,
    "mic_muted": false,
    "mic_available": true,
    "mic_in_use": true,
    "mic_active_apps": ["Google Chrome"],
    "sinks": [
      {"index": 965, "name": "...", "description": "USB PnP Audio Device Analog Stereo", "device_type": "usb", "volume": 65, "muted": false, "is_default": true, "state": "RUNNING"}
    ],
    "sources": [
      {"index": 1139, "name": "...", "description": "Galaxy Buds3 FE", "device_type": "bluetooth", "volume": 80, "muted": false, "is_default": true}
    ],
    "app_streams": [
      {"id": 1382, "app_name": "Google Chrome", "stream_name": "Playback", "binary": "chrome", "sink_index": 965, "sink_name": "...", "volume": 75, "muted": false}
    ]
  }
  ```
- **`power_state` (Host → Client push):**
  Sent on session start, `org.freedesktop.UPower.PowerProfiles` / `net.hadess.PowerProfiles` `PropertiesChanged` signals, and `power_refresh` / `power_set_profile` / `fan_set_mode`:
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
        {"id": "fan1", "label": "Fan 1", "rpm": 2576},
        {"id": "fan2", "label": "Fan 2", "rpm": 2308}
      ]
    },
    "thermal": {
      "available": true,
      "sensors": [
        {"id": "cpu", "label": "CPU", "temp_c": 45.6, "source": "k10temp"},
        {"id": "gpu", "label": "GPU", "temp_c": 45.0, "source": "amdgpu"}
      ]
    },
    "resources": {
      "available": true,
      "cpu_percent": 24.5,
      "memory_used_bytes": 8589934592,
      "memory_total_bytes": 17179869184,
      "memory_percent": 50.0,
      "swap_used_bytes": 1073741824,
      "swap_total_bytes": 4294967296,
      "disk_used_bytes": 128849018880,
      "disk_total_bytes": 536870912000,
      "disk_percent": 24.0,
      "disks": [
        {"mount": "/", "used_bytes": 96636764160, "total_bytes": 491773755392, "percent": 19.6},
        {"mount": "/data", "used_bytes": 7838315315, "total_bytes": 503584915456, "percent": 1.6}
      ],
      "net_rx_bytes_per_sec": 1250000,
      "net_tx_bytes_per_sec": 320000,
      "uptime_sec": 14400
    }
  }
  ```
  `resources` is optional (`omitempty`) for backward compatibility. `cpu_percent`, `net_rx_bytes_per_sec`, and `net_tx_bytes_per_sec` are omitted (`null`) when no fresh delta baseline exists (cold start or last sample > 10s ago; strict zero-sleep).
- **`notification_event` (Host → Client push):**
  Unidirectional push emitted by the Ubuntu host's dedicated private Session D-Bus monitor (`dbus.SessionBusPrivate()` + `BecomeMonitor` on `org.freedesktop.Notifications.Notify`) after self-loop, GNOME Do Not Disturb (`show-banners`), OSD/noise filtering, HTML/Pango sanitization, length capping, and rate-limiting:
  ```json
  {
    "id": "notif-1765000030000-1",
    "app_name": "Slack",
    "summary": "New message from Alice",
    "body": "Build v1.2.0 is ready to test",
    "replaces_id": 42,
    "urgency": "normal",
    "timestamp": 1765000030
  }
  ```
  `replaces_id` (`omitempty`) allows Android to update/deduplicate existing mirrored notifications in-place. Per-app mute and Pause/Mute preferences are enforced client-side on Android.
- **`windows_state` (Host → Client push):**
  Sent on session start and `com.aexdeck.WindowBridge.WindowsChanged` / `NameOwnerChanged` Session D-Bus signals:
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
- **`extensions_state` (Host → Client push):**
  Sent on session start and whenever an out-of-process host extension is installed, enabled, disabled, rescanned, or enters an error state:
  ```json
  {
    "extensions": [
      {
        "id": "quickfocus",
        "name": "Quick Focus",
        "version": "2.2.0",
        "status": "running",
        "icon_id": "ext-0123456789abcdef",
        "actions": ["windows_get", "window_focus"],
        "state_types": ["windows_state"],
        "tile_actions": [
          {
            "action": "window_focus",
            "label": "Focus Window",
            "description": "Focus a specific desktop window",
            "icon": "window",
            "kind": "trigger",
            "badge_var": "active_window",
            "accent": "sky",
            "confirm": false,
            "params_schema": [
              {
                "key": "window_id",
                "label": "Window ID",
                "type": "string",
                "required": true,
                "placeholder": "1048576",
                "max_length": 32
              }
            ]
          }
        ],
        "variables": [
          {
            "key": "active_window",
            "label": "Active Window",
            "type": "string"
          }
        ]
      },
      {
        "id": "notifications",
        "name": "Notification Mirroring",
        "version": "2.2.0",
        "status": "disabled",
        "state_types": ["notification_event"]
      }
    ]
  }
  ```
  `status` is one of `"running"`, `"disabled"`, `"pending_approval"`, or `"error"` (with optional `error` string). Optional additive fields `icon_id`, `tile_actions` (including `params_schema`, `kind`, `state_var`, `badge_var`, `accent`, `confirm`), and `variables` enable Android clients to dynamically discover, configure, and pin Macro Grid tiles for any extension without updating the APK. If `icon_id` is present, Android may fetch the 96x96 PNG via Core macro action `ext_get_icon` (`{"icon_id": "..."}`), which returns the same `AppIconPayload` JSON as `app_get_icon`.

- **`extension_vars_state` (Host → Client push):**
  Pushes live sanitized variable values (up to 32 keys per extension, values normalized to strings <= 120 runes) for dynamic tile badges and toggle active highlights:
  ```json
  {
    "extension_id": "quickfocus",
    "variables": {
      "active_window": "Visual Studio Code"
    },
    "updated_at": 1765000040
  }
  ```
  Core automatically clears an extension's variables when it is disabled, removed, or stopped; Android drops variable updates for disabled extensions and clears all variables on disconnect/host switch.
