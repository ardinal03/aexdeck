# Ubuntu Control Panel

Single-binary Go desktop daemon for Ubuntu GNOME (Wayland/X11) with AppIndicator tray, GTK3 UI, local network discovery (mDNS + UDP fallback), Ed25519 device authentication, and allowlisted macro execution for Android (Huawei) clients over local Wi-Fi/LAN. Bluetooth is out of scope.

**Status:** Core Phase 1 (lifecycle/packaging) and Phase 2 (discovery, pairing, outbound connect, reconnect, basic macro allowlist) implemented; `go test ./...` passes. Open gaps and next actions are tracked in `docs/debt.md`.

## Commands

| Task | Command | Notes |
|---|---|---|
| Run tests | `go test ./...` | Unit & loopback integration tests |
| Build binary | `./scripts/build.sh` | Outputs `build/ubuntu-control-panel` (`CGO_ENABLED=1`) |
| Run (dev) | `./scripts/run.sh` | Builds and runs foreground with `UCP_DEV=1` |
| Restart (dev) | `./scripts/restart.sh` | Stops prior dev instance, launches background (`UCP_DEV=1`) |
| Build `.deb` | `./scripts/package.sh` | Outputs `dist/ubuntu-control-panel_<ver>_<arch>.deb` |
| Setup DDC/CI (external monitor) | `sudo ./scripts/setup-ddcutil.sh` | Installs `ddcutil` + `i2c-dev` udev rule (`uaccess`) for non-root external brightness |
| Setup BlueZ battery (optional) | `sudo ./scripts/setup-bluez-battery.sh` | Enables `Experimental = true` in `/etc/bluetooth/main.conf` for Bluetooth peripheral battery reporting |
| Build Android APK | `cd android && ./gradlew testDebugUnitTest assembleDebug` | Outputs `android/app/build/outputs/apk/debug/app-debug.apk` |

Runtime env overrides: `UCP_DEV=1` (isolated dev dirs/ports), `UCP_HTTPS_PORT=<port>`.

## Layout

- `cmd/ubuntu-control-panel/` — Entrypoint, logging, signals, single-instance bootstrap
- `internal/config/` — Dev/prod runtime names, XDG dirs, ports
- `internal/singleinstance/` — Per-session Unix socket lock + foreground activation
- `internal/service/` — Background lifecycle, TLS cert, HTTP status endpoint, macro executor
- `internal/connmanager/` — Inbound/outbound sessions, `ucp-1` handshake, challenge, reconnect
- `internal/discovery/` — mDNS announcer/browser (`_ubuntu-control._tcp`) + UDP fallback
- `internal/identity/` — Host Ed25519 keypair + trusted device store (`known_devices.json`)
- `internal/transport/` — 4-byte length-prefixed JSON framing, `ucp-1` schemas, IP/TLS listener & dialer
- `internal/desktop/` — GTK3 Known Devices window, pairing dialog, AppIndicator tray (CGo)
- `packaging/` & `scripts/` — `.desktop` files, Debian control, dev/package scripts (dev-only)
- `android/` — Minimal Android client (Jetpack Compose, Hilt, Clean Architecture, `ucp-1` over TLS + Ed25519)

## Documentation

Read only what your task needs:

| File | Read when working on |
|---|---|
| `docs/debt.md` | Current status, remaining P0–P2 gaps, prioritized backlog |
| `docs/startup-spec.md` | App lifecycle, tray/GTK3 rules, dev vs prod isolation, `.deb` packaging |
| `docs/connection-management-spec.md` | Discovery, Ed25519 pairing/trust, transport priority, UI requirements |
| `docs/android-server-protocol.md` | Wire protocol (`ucp-1`), framing, JSON schemas, signing canonical strings |
| `docs/display-control-spec.md` | Multi-monitor brightness (Mutter + DDC/CI), quick presets, GNOME Night Light |
| `docs/battery-monitor-spec.md` | Host & peripheral battery monitor (UPower + BlueZ D-Bus, Dashboard Live Card) |
