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
| Local HTTP status | `127.0.0.1:<httpsPort+1000>` (`19443`) | `127.0.0.1:<httpsPort+1000>` (`9443`) |
| UDP discovery port | `18444` | `8444` |
| Logging | Microsecond timestamps → `<dataDir>/application.log` | Standard timestamps → `<dataDir>/application.log` |
| Shell scripts | Allowed (`scripts/{build,run,restart,package}.sh`) | Prohibited in package & runtime |

## Debian Packaging & Autostart

- **Installed files:**
  - `/usr/bin/ubuntu-control-panel` (`0755`)
  - `/usr/share/applications/ubuntu-control-panel.desktop` (manual launcher)
  - `/etc/xdg/autostart/ubuntu-control-panel.desktop` (`Terminal=false`, `X-GNOME-Autostart-enabled=true`, `StartupNotify=false`)
- **System dependencies:** `libc6 (>= 2.34)`, `libgtk-3-0`, `libayatana-appindicator3-1`, `avahi-daemon`.
- **Upgrade / removal:** Must preserve user config/data, exclude dev scripts/source, stop running instances on `prerm`, and restart cleanly on upgrade via `postinst`.

## Phase 1 Scope Exclusions

Excluded from Phase 1 foundation: advanced system dashboards, hardware/volume/brightness widgets, Bluetooth (permanently out of scope), network config UI, user auth UI, advanced settings.

## Acceptance Criteria (`[x]` done, `[~]` partial/unverified, `[ ]` todo)

- [x] Single standalone Go binary & dev/prod isolation (`config`, ports, dirs)
- [x] Native GTK3 window titled `Ubuntu Control Panel` with hide-on-close (`delete-event`)
- [x] Single-instance protection via Unix socket (`internal/singleinstance`)
- [x] Dev workflow scripts (`build.sh`, `run.sh`, `restart.sh`, `package.sh`) excluded from `.deb`
- [~] System tray with 2 items *(implemented, but label is `Open Control Panel` instead of `Open GUI`)*
- [~] Graceful shutdown *(closes services, but calls `os.Exit(0)` directly before normal GTK unwind)*
- [~] `.deb` install, autostart, launcher, upgrade/removal hooks *(implemented in `scripts/package.sh`, not yet verified end-to-end on target Ubuntu)*
- [ ] Real desktop verification matrix: GNOME Wayland, GNOME X11, AppIndicator visibility, logout/login autostart
