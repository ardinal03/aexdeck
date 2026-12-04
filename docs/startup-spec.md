# Phase 1: Starter Engine & Packaging Spec

**Binary:** `ubuntu-control-panel` (single Go ELF) | **Target:** Ubuntu GNOME (Wayland & X11) | **Format:** `.deb`

## Core Runtime Rules

- **Single self-contained process:** Background services (TLS listener, status HTTPS server, mDNS, UDP fallback), AppIndicator tray, GTK3 window, and lifecycle manager run in one Go binary.
- **Zero shell-script runtime in production:** Production must never invoke shell scripts or dev tools (`scripts/*.sh` are strictly for local dev and packaging).
- **Silent background-first startup:** Starts without a terminal or auto-opened GUI; initializes services and registers the tray icon immediately.
- **System tray (AppIndicator / StatusNotifierItem):** Exactly two menu items: `Open GUI` and `Quit`.
- **Native GTK3 window:** Title `Ubuntu Control Panel`. Closing (`X`) hides the window only — never stops tray or background services.
- **Single-instance per user session:** Repeated launches must not duplicate services/tray; instead signal the running instance to foreground its GUI.
- **Coordinated graceful shutdown (`Quit` / `SIGINT` / `SIGTERM` / `SIGHUP`):** Stop accepting requests, close TLS/HTTP servers, stop mDNS/UDP discovery, release locks, destroy GUI/tray, exit cleanly with no leaked goroutines.

## Dev vs. Production Isolation

| Aspect | Development (`UCP_DEV=1`) | Production (`.deb`) |
|---|---|---|
| Runtime ID | `ubuntu-control-panel-dev` | `ubuntu-control-panel` |
| Config / Data dirs | `~/.config/` & `~/.local/share/ubuntu-control-panel-dev` | `~/.config/` & `~/.local/share/ubuntu-control-panel` |
| TLS / mDNS port | `18443` (override: `UCP_HTTPS_PORT`) | `8443` (override: `UCP_HTTPS_PORT`) |
| Local HTTPS status | `https://127.0.0.1:<httpsPort+1000>` (`19443`) | `https://127.0.0.1:<httpsPort+1000>` (`9443`) |
| UDP discovery port | `18444` | `8444` |
| Logging | Microsecond timestamps → `<dataDir>/application.log` (rotates to `.1` at `5 MiB`) | Standard timestamps → `<dataDir>/application.log` (rotates to `.1` at `5 MiB`) |
| Shell scripts | Allowed (`scripts/{build,run,restart,package,setup-ddcutil,setup-bluez-battery}.sh`) | Prohibited in package & runtime |

## Debian Packaging & Autostart

- **Installed files:**
  - `/usr/bin/ubuntu-control-panel` (`0755`)
  - `/usr/share/applications/ubuntu-control-panel.desktop` (`0644`, manual launcher)
  - `/etc/xdg/autostart/ubuntu-control-panel.desktop` (`0644`, `Terminal=false`, `X-GNOME-Autostart-enabled=true`, `StartupNotify=false`)
  - `/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules` (`0644`, grants `uaccess` + `i2c` group `0660` permissions on `/dev/i2c-*`)
  - `/etc/modules-load.d/ubuntu-control-panel-i2c.conf` (`0644`, loads `i2c-dev` kernel module at boot)
- **System dependencies (`packaging/debian/control`):**
  - `Depends`: `libc6 (>= 2.34)`, `libgtk-3-0`, `libayatana-appindicator3-1`, `libgdk-pixbuf-2.0-0`, `librsvg2-common`, `libglib2.0-bin`, `pulseaudio-utils`, `avahi-daemon`.
  - `Recommends`: `ddcutil`, `bluez`.
- **Upgrade / removal:** Preserves user config/data, excludes dev scripts/source, gracefully stops running instances on `prerm` (`pkill -TERM -x ubuntu-control-panel`), and refreshes desktop database + `i2c` group / `i2c-dev` module / `udevadm` rules in `postinst` without spawning the GTK user-session daemon as root during `dpkg` configure (user relaunches from app menu or next login autostart).

## Phase 1 Scope Exclusions

Excluded from the original Phase 1 foundation & minimal GTK3 host window: host-side system dashboards/widgets, network config UI, user auth UI, advanced host settings, and Bluetooth control transport *(note: later phases added background D-Bus/PipeWire/DDC/CI/XDG/Chrome services and BlueZ/Galaxy Buds peripheral battery telemetry controlled from the Android client while keeping the host GTK3 UI minimal)*.

## Acceptance Criteria (`[x]` done, `[~]` partial/unverified, `[ ]` todo)

- [x] Single standalone Go binary & dev/prod isolation (`config`, ports, dirs)
- [x] Native GTK3 window titled `Ubuntu Control Panel` with hide-on-close (`delete-event`)
- [x] Single-instance protection via Unix socket (`internal/singleinstance`)
- [x] Dev & setup shell scripts (`scripts/*.sh`) excluded from `.deb`
- [x] System tray with exact 2 items (`Open GUI`, `Quit`)
- [x] Graceful shutdown via `QuitCurrent()` + `gtk.MainQuit()` + `defer` cleanup
- [~] `.deb` install, autostart, launcher, upgrade/removal hooks *(built & verified contents in `dist/*.deb`; live `apt` install/upgrade untested on target Ubuntu)*
- [ ] Real desktop verification matrix: GNOME Wayland, GNOME X11, AppIndicator visibility, logout/login autostart
