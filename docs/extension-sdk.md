# AEXDeck Extension SDK & `.aexext` Developer Guide

AEXDeck runs extensions as **isolated out-of-process child processes** communicating with AEXDeck Core over a private `0600` Unix domain socket using 4-byte big-endian length-prefixed JSON frames.

Because the IPC wire protocol is plain JSON over Unix sockets, extensions can be written in **Go**, **Rust/C** (native ELF binary), **Python 3**, or **Node.js**, and immediately appear as **Dynamic Macro Tiles** with typed parameter forms and live variable badges on Android — **without modifying or updating the Android APK**.

---

## 1. Security Model

- **Zero shell execution:** Core only allows three runtimes in `manifest.json`:
  - `"binary"` (default): native executable launched via `O_NOFOLLOW` + `/proc/self/fd/3` fd-exec.
  - `"python3"`: fixed root-owned `/usr/bin/python3 -I -B <entrypoint>` (isolated mode, no user site-packages, no `.pyc` writes).
  - `"node"`: fixed root-owned `/usr/bin/node <entrypoint>`.
  - Custom `runtime_args` are strictly forbidden. `PYTHONPATH`, `NODE_PATH`, `NODE_OPTIONS`, and `LD_PRELOAD` are never passed to extension children.
- **Full-directory SHA-256 tree integrity:** Every regular file inside an extension directory (`manifest.json`, entrypoint, helper modules, custom icon) is hashed canonically. Modifying any file invalidates user approval and blocks execution pre-spawn.
- **Peer & token authentication:** Every child receives a one-time 256-bit `AEXDECK_EXT_TOKEN` and socket path `AEXDECK_EXT_SOCKET`, verified together with `SO_PEERCRED` PID matching. All official SDKs (`internal/extsdk`, `sdk/python/aexdeck_ext.py`, `sdk/node/aexdeck-ext.mjs`) immediately unset both environment variables on startup so subprocesses never inherit them.
- **Approval on install & upgrade:** Installing or upgrading any user-dir `.aexext` bundle (from local disk or the Official GitHub Registry `registry/extensions.json`) **always resets to `pending_approval`** until the user reviews version, Tree SHA-256, runtime, actions, and host services.

---

## 2. `manifest.json` Schema

```json
{
  "api_version": 1,
  "id": "pomodoro-sample",
  "name": "Pomodoro Timer",
  "description": "Focus countdown timer",
  "version": "1.0.0",
  "runtime": "python3",
  "entrypoint": "main.py",
  "icon": "icon.svg",
  "actions": ["pomodoro_toggle", "pomodoro_reset"],
  "tile_actions": [
    {
      "action": "pomodoro_toggle",
      "label": "Focus Timer",
      "description": "Start or pause focus countdown",
      "icon": "timer",
      "kind": "toggle",
      "state_var": "running",
      "badge_var": "remaining",
      "accent": "emerald",
      "params_schema": [
        { "key": "minutes", "label": "Duration (minutes)", "type": "int", "default": 25, "min": 1, "max": 120 },
        { "key": "label", "label": "Session Label", "type": "string", "default": "Focus", "max_length": 32 },
        { "key": "mode", "label": "Mode", "type": "enum", "default": "focus", "options": ["focus", "short_break", "long_break"] }
      ]
    },
    {
      "action": "pomodoro_reset",
      "label": "Reset Timer",
      "icon": "refresh",
      "kind": "trigger",
      "confirm": true,
      "confirm_title": "Reset Pomodoro Timer?",
      "confirm_body": "This will clear the remaining countdown."
    }
  ],
  "variables": [
    { "key": "running", "label": "Timer Running", "type": "bool" },
    { "key": "remaining", "label": "Remaining Time", "type": "string" }
  ]
}
```

### Allowed Values
- **Runtimes:** `"binary"` (default), `"python3"` (`.py`), `"node"` (`.mjs` / `.js`).
- **Built-in `tile_actions[].icon`:** `bolt`, `timer`, `play`, `pause`, `stop`, `video`, `mic`, `volume`, `display`, `nightlight`, `power`, `fan`, `battery`, `globe`, `terminal`, `code`, `docker`, `home`, `bell`, `window`, `lock`, `star`, `refresh`, `sync`, `extension`.
- **Optional custom icon:** `"icon": "icon.svg"` or `"icon.png"` (`<= 256 KiB`, relative path inside extension dir, safely rasterized to 96x96 PNG by Core on demand via `ext_get_icon`).
- **Accents:** `sky`, `blue`, `emerald`, `amber`, `rose`, `violet`.
- **Param field types (`params_schema`):** `string` (`max_length`), `int` (`min`, `max`), `bool`, `enum` (`options`). Core validates incoming params against `params_schema` before dispatching to the extension.
- **Variable types (`variables`):** `string` (sanitized <= 120 runes), `number` (finite), `bool`.

---

## 3. Language SDKs

- **Go:** `aexdeck/internal/extsdk` (`extsdk.Serve`, `host.SetVariables`, `host.PushState`, `host.CallHost`).
- **Python 3 (stdlib-only):** [`sdk/python/aexdeck_ext.py`](../sdk/python/aexdeck_ext.py) — see [`examples/ext-pomodoro-python/`](../examples/ext-pomodoro-python/).
- **Node.js (zero-dep ESM):** [`sdk/node/aexdeck-ext.mjs`](../sdk/node/aexdeck-ext.mjs).

---

## 4. Packaging & Installing `.aexext` Bundles

```bash
# 1. Pack extension directory into dist/<id>-<version>.aexext (auto-bundles Python/Node SDK)
./scripts/pack-ext.sh examples/ext-pomodoro-python

# 2. Install locally (or use GTK3 Extensions tab -> "Install .aexext...")
aexdeck ext install dist/pomodoro-sample-1.0.0.aexext

# 3. Inspect manifest, runtime, and Tree SHA-256, then approve & enable
aexdeck ext info pomodoro-sample
aexdeck ext enable pomodoro-sample

# Browse or install from the curated Official Registry (registry/extensions.json):
aexdeck ext catalog
aexdeck ext uninstall pomodoro-sample
```
