# Android–Ubuntu Wire Protocol (`ucp-1`)

## Transport & Discovery

- **Channel:** TLS ≥1.2 over TCP on configured HTTPS port (`8443` prod / `18443` dev).
- **Trust model:** Self-signed TLS provides transport confidentiality; peer identity is pinned and cryptographically enforced via mutual `ucp-1` Ed25519 handshake + challenge (clients/dialers may skip X.509 CA verification only when enforcing `ucp-1` Ed25519 verification).
- **Framing:** 4-byte big-endian uint32 length prefix + UTF-8 JSON `Message` bytes (max 10 MiB).
- **mDNS service:** `_ubuntu-control._tcp.local` (TXT includes `host_id=<sha256-ed25519-pub>`).
- **UDP fallback & host-initiated wake:** Port `8444` (prod) / `18444` (dev).
  - Discovery request (Client → Host): `{"type":"discover_req"}`
  - Discovery response (Host → Client): `{"type":"discover_resp","service":"ubuntu-control-panel","host_id":"<hex>","host_name":"Ubuntu Control Panel","tcp_port":8443,"protocol":"tcp_tls","protocol_version":"ucp-1"}`
  - Signed connect wake (Host → Client, unicast to `last_ip` + LAN broadcast):
    `{"type":"connect_req","protocol_version":"ucp-1","host_id":"<hex>","host_name":"Ubuntu Control Panel","host_ip":"192.168.1.10","target_device_id":"<hex>","tcp_port":8443,"timestamp":0,"signature":"<b64>"}`
    - Canonical string signed by host Ed25519 private key (`\n`-separated): `ucp-1\nconnect_req\n<host_id>\n<target_device_id>\n<tcp_port>\n<timestamp>\n<host_ip>` (bound to the actual outgoing interface IPv4 address).
    - Clients verify `target_device_id`, `host_ip == UDP source IP`, `±30s` timestamp window, replay deduplication, and `signature` against their pinned host public key before opening a standard outbound TLS `ucp-1` connection to `host_ip:tcp_port` (strictly pinning `expectedHostId == host_id`).

## Envelope

`{"type":"<type>","payload":{...}}`

Types: `handshake_req`, `handshake_resp`, `challenge_req`, `challenge_resp`, `ping`, `pong`, `macro_cmd`, `macro_resp`, `volume_state`, `media_state`, `display_state`, `battery_state`, `audio_state`.

## Handshake & Mutual Authentication

Timestamps are Unix seconds and must be within **±5 minutes** of peer clock. `device_id` / `host_id` = hex SHA-256 of raw Ed25519 public key.

### 1. `handshake_req` (Client → Host)
```json
{"protocol_version":"ucp-1","device_id":"<hex>","device_name":"<name>","public_key":"<b64>","timestamp":0,"signature":"<b64>"}
```
Canonical string signed by client private key (`\n`-separated):
```text
ucp-1
<device_id>
<device_name>
<public_key>
<timestamp>
```

### 2. `challenge_req` (Host → Client)
```json
{"protocol_version":"ucp-1","challenge_hex":"<32-random-bytes-hex>","timestamp":0,"host_signature":"<b64>"}
```
`host_signature` (**required**) signs: `ucp-1\n<challenge_hex>\n<timestamp>`. Challenge nonces are single-use and expire after **30s**.

### 3. `challenge_resp` (Client → Host)
```json
{"protocol_version":"ucp-1","signature_base64":"<b64-ed25519-sig-of-utf8-challenge_hex>"}
```

### 4. `handshake_resp` (Host → Client)
```json
{"protocol_version":"ucp-1","status":"pending_approval|approved|rejected|error","host_id":"<hex>","host_public_key":"<b64>","timestamp":0,"signature":"<b64>","error":"<optional>"}
```
Canonical string signed by host private key:
```text
ucp-1
<status>
<host_id>
<host_public_key>
<timestamp>
```
Unanswered `pending_approval` requests expire after **2m** (host sends `status: "error"` and closes the connection).

## Session Messages (Authenticated Only)

- **Heartbeat:** `ping` ↔ `pong` (empty or `{}` payload).
- **`macro_cmd` (Client → Host):**
  `{"macro_id":"<id>","action":"<allowlisted_action>","params":{...}}` (`params` optional).
  - System actions: `lock_screen`.
  - Volume actions: `volume_get`, `volume_set` (`{"volume":0..100}`), `volume_toggle_mute`, `volume_set_mute` (`{"muted":bool}`).
  - Media actions:
    - `media_get` — returns current `media_state` JSON in `output`.
    - `media_play_pause` — toggles Play/Pause on the selected MPRIS session.
    - `media_next` / `media_previous` — skips track when supported.
    - `media_seek_relative` (`{"offset_us": -10000000 | 10000000}`) — relative seek clamped safely to `[0, duration_us]` when duration is known.
    - `media_select_player` (`{"player_id":"org.mpris.MediaPlayer2.<name>"}`) — switches active target session when multiple players exist.
    - `media_get_artwork` (`{"artwork_id":"<hex>"}`) — fetches cached/resolved thumbnail (`{"artwork_id":"<hex>","mime_type":"image/jpeg","data_base64":"..."}`).
  - Display actions:
    - `display_get` — returns current cached `display_state` JSON in `output`.
    - `display_refresh` — re-reads monitors, built-in backlight, external DDC/CI brightness, and Night Light state; broadcasts and returns fresh `display_state`.
    - `display_set_brightness` (`{"display_id":"builtin:eDP-1","brightness":70}` or `{"target":"all","brightness":40}`) — sets brightness (`0..100`) for one display or all controllable displays; broadcasts and returns updated `display_state`.
    - `display_set_night_light` (`{"enabled":true,"temperature":2700}`) — toggles GNOME Night Light (with immediate daytime activation/restore) and/or sets color temperature (`1700..6500`); broadcasts and returns updated `display_state`.
  - Battery actions:
    - `battery_get` — returns current cached `battery_state` JSON in `output`.
    - `battery_refresh` — re-checks BlueZ `Experimental` config, performs best-effort UPower refresh, re-reads UPower + BlueZ battery state, broadcasts and returns fresh `battery_state`.
  - Application Launcher actions:
    - `apps_list` — returns cached (60s TTL) usable GUI `.desktop` catalog JSON (`{"available":true,"updated_at":0,"apps":[{"desktop_id":"google-chrome.desktop","name":"Google Chrome","comment":"...","category":"dev|internet|system|utilities","is_favorite":true,"favorite_order":0,"icon_id":"<16-hex>","source":"local|snap|flatpak|system"}]}`) in `output`.
    - `apps_refresh` — forces full XDG `.desktop` rescan (excluding `NoDisplay`, `Hidden`, `Terminal=true`, `ConsoleOnly`, non-GNOME `OnlyShowIn`/`NotShowIn`, missing `TryExec`/`Exec` binaries, and self-entry), re-reads GNOME favorites, rebuilds icon index, and returns fresh catalog JSON.
    - `app_get_icon` (`{"icon_id":"<16-hex>"}`) — resolves and rasterizes the native PNG/SVG icon to `96×96` PNG (`{"icon_id":"<16-hex>","mime_type":"image/png","data_base64":"..."}`, cached in host LRU).
    - `app_launch` (`{"desktop_id":"google-chrome.desktop"}`) — strictly validates `desktop_id` against the host's discovered `.desktop` allowlist, launches via `gio launch` (fallback `gtk-launch`), and returns `{"desktop_id":"...","name":"...","launched":true}`.
  - Audio Studio & Mic actions:
    - `audio_get` / `audio_refresh` — returns cached or freshly queried `audio_state` JSON in `output`.
    - `audio_set_default_sink` (`{"sink_name":"...","move_streams":true}`) — switches default PipeWire/PulseAudio output and optionally moves active playback streams.
    - `audio_set_default_source` (`{"source_name":"...","move_streams":true}`) — switches default microphone and optionally moves active recording streams.
    - `audio_set_mic_volume` (`{"volume":0..100}`) — sets default microphone gain (auto-mutes at `0`, unmutes `> 0`).
    - `audio_toggle_mic_mute` / `audio_set_mic_mute` (`{"muted":bool}`) — toggles or sets default microphone mute state.
    - `audio_set_app_volume` (`{"stream_id":1382,"volume":0..100}`) & `audio_set_app_mute` (`{"stream_id":1382,"muted":bool}`) — controls per-app playback stream volume and mute.
    - `audio_move_app_sink` (`{"stream_id":1382,"sink_name":"..."}`) — routes an individual playback stream to a chosen output sink.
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
  Sent on session start and GNOME/Mutter D-Bus events (`PropertiesChanged` on `org.gnome.Mutter.DisplayConfig` / `org.gnome.SettingsDaemon.Color`, `MonitorsChanged`):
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
- **`battery_state` (Host → Client push):**
  Sent on session start and System D-Bus UPower/BlueZ events (`DeviceAdded`, `DeviceRemoved`, `InterfacesAdded`, `InterfacesRemoved`, `PropertiesChanged`):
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
      }
    ],
    "bluez_hint": {
      "show": false,
      "experimental_enabled": false,
      "missing_devices": []
    }
  }
  ```
- **`audio_state` (Host → Client push):**
  Sent on session start and PipeWire/PulseAudio `pactl subscribe` events (`sink`, `source`, `sink-input`, `source-output`, `server`):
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
