# Pluggable Extensions Architecture Plan (AEXDeck)

> **Status:** `Implemented — Core + All 6 Pluggable Extensions`  
> **Target:** Ubuntu 24.04–26.04 LTS+ (`Go 1.26 + GTK3`) + Android Client (`com.aexdeck.client`)

---

## 1. Core vs. Pluggable Extensions Split

### Core (`aexdeck` — bundled, zero extra hardware/GNOME setup)
- **Platform:** Ed25519 Host Identity, mDNS/UDP Discovery, TLS 1.2+ Connection Manager, Pairing & Trust, GTK3 Tray + Window (`Devices` & `Extensions` tabs), Extension Host Supervisor & IPC Router (`internal/extmanager/`), Extension SDK (`internal/extsdk/`), CLI (`aexdeck`, `doctor`, `ext`).
- **Bundled Core Features:**
  1. `apps` — App Launcher & Macro Deck Pinning
  2. `audio` — Master Volume & Audio Studio (Output/Mic routing, Mic control, Per-App Mixer)
  3. `media` — MPRIS2 Media Player & Artwork
  4. `lock_screen` — Lock Screen

### 6 Pluggable Out-of-Process Extensions (`aexdeck-ext-<id>`)
1. **`quickfocus`** — Window Switcher + `aexdeck-bridge@aexdeck.dev` GNOME Shell extension + `setup-quick-focus.sh`
2. **`notifications`** — Desktop Notification Mirroring
3. **`display`** — Display Brightness (Mutter / DDC-CI / Gamma) & Night Light + `60-aexdeck-i2c.rules` + `aexdeck-i2c.conf` + `setup-ddcutil.sh`
4. **`power`** — Power Profiles, Thermal/Fan Boost & System Resources + `60-aexdeck-fan.rules` + `setup-fan-control.sh`
5. **`battery`** — Battery & Peripherals (UPower, BlueZ, Galaxy Buds) + `setup-bluez-battery.sh`
6. **`web`** — Web Links & Chrome Profiles

Plus optional metapackage `aexdeck-extensions_<ver>_all.deb` to install all 6 official extensions together.

---

## 2. Security & Runtime Contract

- **Directories:**
  - Production: System `/usr/lib/aexdeck/extensions/<id>/` (root-owned, `mode & 0022 == 0`, auto-enabled unless explicitly disabled) and User `~/.local/share/aexdeck/extensions/<id>/` (user-owned, `mode & 0022 == 0`, disabled / `pending_approval` until explicitly enabled with binary SHA-256 recorded).
  - Development (`AEXDECK_DEV=1`): System `./build/extensions/<id>/` (override `AEXDECK_EXT_DIR`) and User `~/.local/share/aexdeck-dev/extensions/<id>/`.
- **Manifest (`manifest.json`):** Regular non-symlink file (`<= 64 KiB`), `api_version: 1`, strict `id`, relative `entrypoint` contained inside extension dir after symlink evaluation, declared `actions[]`, `state_types[]`, and optional `host_services[]`.
- **Action/State isolation:** Extensions cannot shadow reserved Core actions or another extension's actions/state types. Core routes `macro_cmd` and forwards `state_push` strictly against the extension's validated manifest.
- **IPC:** Core-supervised child process over a `0600` Unix domain socket inside a `0700` runtime directory, authenticated with a per-spawn 256-bit random hex token (`AEXDECK_EXT_TOKEN`), 4-byte length-prefixed JSON-RPC, bounded crash backoff (`1s -> 2s -> 5s -> 15s`, max 5 crashes in 2m -> `error`), and graceful `shutdown` -> `SIGTERM` -> `SIGKILL`.
- **Wire Protocol (`aexdeck-1`):** Adds `extensions_state` (including optional `icon_id`, `tile_actions` with `params_schema`, and `variables`) plus `extension_vars_state` host pushes (zero changes to canonical Ed25519 signing strings or existing feature DTOs). Android keeps legacy compatibility when connected to older hosts that do not emit `extensions_state`, dynamically hides uninstalled/disabled extensions once `extensions_state` is received, and lets users pin/configure Dynamic Macro Tiles with live variable badges and optional confirmation dialogs directly onto the Dashboard Grid without updating the APK.
- **Multi-Language Runtimes & `.aexext` Distribution:** Supports native ELF binaries (`/proc/self/fd/3` fd-exec) plus strict fixed-argv `python3` (`/usr/bin/python3 -I -B`) and `node` (`/usr/bin/node`) runtimes with full-directory SHA-256 tree integrity, `.aexext` tar.gz bundle installation (CLI + GTK3 Store Catalog backed by `registry/extensions.json`, always resetting upgrades to `pending_approval`), and zero-dependency Go/Python/Node SDKs. See [`docs/extension-sdk.md`](extension-sdk.md).
