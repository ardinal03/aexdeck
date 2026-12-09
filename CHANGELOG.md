# Changelog

All notable changes to **Ubuntu Control Panel** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses **Unified Semantic Versioning** across the Ubuntu Host daemon (`.deb`) and Android Client (`.apk`).

## [1.2.0] - 2026-12-09

### Added
- **Desktop Notification Mirroring (`ucp-1` `notification_event`, Ubuntu → Android):**
  - Added a dedicated private Session D-Bus monitor (`dbus.SessionBusPrivate()` + `BecomeMonitor` + `Eavesdrop`) watching both `org.freedesktop.Notifications.Notify` and `org.gtk.Notifications.AddNotification` with GNOME 2ms double-forward deduplication, self-loop filtering, GNOME Do Not Disturb (`show-banners`) respect, GNOME `"is ready"` / OSD noise filtering, HTML/Pango sanitization, length caps, and burst rate-limiting.
  - Added native Android notification posting on a dedicated `Ubuntu Notifications` channel (`IMPORTANCE_DEFAULT`, grouped, `VISIBILITY_PRIVATE`), persistent DataStore Pause/Mute & per-app mute list, inline `Mute <App>` quick action right in the Android notification shade (`NotificationMuteActionReceiver`, `exported="false"`), TopBar Bell button with unread badge, and an in-memory 20-item **Notification History Sheet** with 1-tap unmute chips.
- **Zero-Overhead System Resources Telemetry (`PowerScreen` + `PowerState.resources`):**
  - Added direct `/proc` & `unix.Statfs` host telemetry (`internal/service/power_resources.go`, `< 0.2 ms/poll`, zero subprocess, strict zero-sleep) reporting delta CPU%, `MemTotal - MemAvailable` RAM & Swap, multi-disk physical mount usage (`/` & `/data` via `/proc/mounts`, cached 30s), physical-NIC live Network speed (`↓ / ↑`), and Uptime.
  - Added the **`SYSTEM RESOURCES`** glass card in `PowerScreen` (Portrait below `Fan & Thermal`; Landscape top of Right Pane above `Batteries`) with `GiB`/`MiB` units matching Linux `free -h` / `df -h`, polled strictly while `PowerScreen` is visible.
- **Battery-Aware Keep Screen Awake & Upgraded `Settings & Diagnostics` Sheet:**
  - Added reactive `FLAG_KEEP_SCREEN_ON` control in `MainActivity` across all connected screens based on connection state, DataStore preference (default ON, `30%` minimum battery), and `Intent.ACTION_BATTERY_CHANGED` (level + charging override).
  - Upgraded the Dashboard TopBar Info button to a **Settings (gear)** icon opening **Settings & Diagnostics** (Client Preferences with live status pill, `15% · 20% · 30% · 50% · Always` chips, and Mirror Desktop Notifications toggle above `AboutDiagnosticsCard`).
- **Host Network Interface Monitoring (`internal/discovery` + `connmanager`):** Automatically detects local LAN/Wi-Fi interface handoffs and triggers reconnection/wake without manual intervention.

### Changed
- **Homepage Bento Layout & Quick Actions Strip Redesign (`DashboardScreen.kt`):**
  - Balanced `Power & Battery` and an enriched per-monitor `Display` card into a symmetrical 2-column Bento row (`IntrinsicSize.Min` + `fillMaxHeight()`).
  - Extracted Quick Actions into a full-width 4-slot strip (**`Lock` · `Mic` · `Fan` · `Night`** with automatic `Audio Studio`, in-place `Power Profile` cycle, and `Display` fallbacks), placed **below Media Player in Portrait** and **pinned at the top of the Right Pane above Pinned Apps in Landscape**, backed by structurally dynamic `PortraitDashboardHeaderSlot` index mapping for safe Pinned Apps drag-to-reorder.
  - Compacted Dashboard TopBar Ping into a 36dp squircle and surfaced `DEV · <ip>:<port>` when connected to non-production ports, plus Dev/Prod port preference in `AppSessionViewModel` auto-reconnect.

### Fixed
- **`lock_screen` Polkit Admin Password Dialog (`internal/service/lock_screen.go`):** Replaced `loginctl lock-sessions` (plural, which triggered `auth_admin_keep`) with Session D-Bus `org.gnome.ScreenSaver.Lock` → `org.freedesktop.ScreenSaver.Lock` → current-user singular `logind` `LockSession` / `loginctl lock-session <id>` fallback.
- **External Monitor DDC/CI Warning Flash (`internal/service/display.go`, `display_gamma.go`, `DisplayScreen.kt`):** Coalesced concurrent `DisplayController.Refresh` calls (singleflight), cached known no-DDC monitors already controlled by `mutter_gamma` for instant `< 5 ms` refreshes, ensured `mutter_gamma` probes run with a fresh bounded context if `ddcutil` exhausts the caller deadline, and suppressed transient amber DDC warnings while `DisplayScreen` is actively refreshing.

## [1.1.0] - 2026-12-08

### Added
- **Coordinated Two-Way Auto-Reconnection (`ucp-1` `disconnect` notice + backoff):**
  - Added backward-compatible bidirectional `disconnect` wire message (`manual_disconnect`, `host_shutdown`, `trust_revoked`) across Go, Android, shared golden fixtures, contract tests, and protocol documentation so explicit user disconnects from either Ubuntu or Android are respected without wake-back loops while unexpected drops and host restarts reconnect automatically.
  - Upgraded Ubuntu Host (`internal/connmanager`) to support bounded exponential-backoff reconnection/UDP wake (`2s → 4s → 8s → 15s → 30s`) on unexpected drops of both inbound and outbound trusted sessions.
  - Upgraded Android (`AppSessionViewModel`, `UcpTlsClient`, `AppPreferencesDataSource`, `UcpConnectionService`, `PairingScreen`) with persistent DataStore `manualDisconnect` tracking (including Foreground Service notification Disconnect and cold-start hydration gating), exponential backoff auto-reconnect across cold-start / drop / Wi-Fi recovery / foreground resume, mDNS/UDP `hostId` discovery fallback for DHCP IP changes, and an unobtrusive `Reconnecting…` banner with a `Cancel` button.
- **One-Command Daily Maintenance Script (`scripts/daily-check.sh`):** Added `./scripts/daily-check.sh` (with `--quick` mode) covering `golangci-lint`, `go vet`, security invariants, ShellCheck/govulncheck (when installed), `go test -race -cover`, Detekt, Android unit tests / Lint / R8 `assembleRelease`, host binary rebuild, and `doctor`.

### Fixed
- **XDG App Launcher Activation & Readiness (`internal/service/apps_xdg.go`):** Added Session D-Bus `org.freedesktop.Application.Activate` support for `DBusActivatable` entries, 3-stage launch sequence (`D-Bus` → `gio launch` → `gtk-launch`) with `/proc` process readiness verification across native, Flatpak, and `snap run` executables, and context cancellation checks before fallback stages.
- **Atomic Per-Write Deadlines (`internal/transport/transport.go`):** Added `WriteDeadlineConn` (`(*FrameConn).WriteMessageWithDeadline`) so `SetWriteDeadline` executes atomically under `FrameConn.writeMu`, eliminating a concurrent deadline-clear race on stalled peers.

### Changed
- **CI & Tooling Hygiene:** Updated GitHub Actions (`actions/configure-pages@v6`, `actions/upload-pages-artifact@v5`, `softprops/action-gh-release@v3`), hardened `scripts/detekt.sh` with `0700` cache directory creation and `curl --retry 3`, and updated showcase/docs metadata to `v1.1.0`.

## [1.0.1] - 2026-12-05

### Added
- **Unified Cross-Platform App Icon & Desktop Integration:** Added a single master Dark Slate + Sky Blue 2×2 Macropad & Radar vector icon (`ubuntu-control-panel.svg`) across all surfaces: freedesktop `hicolor` SVG + `48`–`256px` PNG icons in the Ubuntu `.deb` package (with `gtk-update-icon-cache` hooks), embedded GTK3 default window/dialog icon & AppIndicator tray icon (with user-private `0700` XDG cache fallback for uninstalled dev builds), Android 13+ Material You `<monochrome>` themed launcher icon, dedicated monochrome foreground-service status bar silhouette (`ic_stat_ucp`), `README.md` hero emblem, and web favicons.
- **Official Product Showcase Site & GitHub Pages Pipeline:** Added static `site/` landing page featuring an interactive 7-screen `2560×1600` tablet showcase, full-resolution lightbox, `ucp-1` security architecture overview, copyable CLI install snippets, OpenGraph preview card, and automated `.github/workflows/pages.yml` deployment.

### Changed
- Aligned Android Adaptive/legacy launcher icons and splash screen background (`#0D1017` `SlateBg`) with the unified Dark Slate + Periwinkle Sky Blue design system, and switched `ubuntu-control-panel.desktop` from `Icon=applications-system` to `Icon=ubuntu-control-panel`.

## [1.0.0] - 2026-12-05

### Added
- **Local-First Architecture & Mutual Ed25519 Transport (`ucp-1`):** Self-contained Go 1.26 + GTK3 Ubuntu 24.04 LTS+ host daemon paired over LAN TLS 1.2+ with mutual Ed25519 key-pinning, single-use 64-char hex challenge nonces, mDNS + UDP broadcast discovery, interactive GTK3 pairing approval dialog, and AppIndicator tray.
- **Audio Studio & MPRIS2 Media Control:** Master volume, PipeWire output/input device switcher, Mic Mute/Gain with live "Mic in use" indicator, per-application volume & sink routing mixer, and native D-Bus MPRIS2 media playback controls with album artwork streaming.
- **Multi-Monitor Display & GNOME Night Light:** Per-display brightness control across laptop panels (Mutter D-Bus / `sysfs`) and external monitors (`ddcutil` DDC/CI with Mutter CRTC gamma software dimming fallback), plus GNOME Night Light toggle, schedule, and color temperature controls.
- **Power, Thermal & Fan Control (`PowerScreen`):** Switch Ubuntu Power Profiles (`Power Saver`, `Balanced`, `Performance`), toggle laptop Fan `Auto <-> Max Boost` (including a 1-tap Dashboard quick action), view live Fan RPM and CPU/GPU thermal sensors, and trigger confirmed Suspend / Restart / Shutdown via `systemd-logind`.
- **Host & Peripheral Battery Telemetry:** Real-time laptop battery status via UPower, Bluetooth peripheral batteries via BlueZ, and Samsung Galaxy Buds per-earbud & charging case telemetry.
- **Hybrid XDG Application Launcher & Web Links:** Native XDG desktop catalog with `gdk-pixbuf` PNG/SVG icon rasterization, customizable Dashboard Pinned Apps Macro Deck, and Web Links & Chrome Profile launcher (`web_profiles_get`, `web_open_url`).
- **Android Jetpack Compose Client:** Bento Dashboard and Horizon Signal Pairing UI, `UcpSteppedSliderState` asynchronous slider state reconciliation, auto-dismiss floating banner notifications, Room v3 persistence with schema export and migration tests, Android 14/15 `connectedDevice` foreground service lifecycle handling, and an in-app **About & Diagnostics** sheet with 1-tap sanitized Markdown report copying.
- **Host CLI, Systemd Packaging & Hardware Rules:** Added `ubuntu-control-panel --version`, `--debug`, and `doctor` diagnostics; Ubuntu 24.04+ `.deb` packaging with `/usr/lib/systemd/user/ubuntu-control-panel.service` (`Restart=on-failure`, bound to `graphical-session.target`), scoped `udev` rules (`0x03*` I2C & `pwm*_enable` `ucp-fan`), and optional hardware setup helpers under `/usr/share/ubuntu-control-panel/scripts/`.
- **Full-Stack Security Hardening & CI/Release Pipeline:** Strict macro action allowlist (`internal/service/macro.go`) with zero arbitrary shell execution, native Android Keystore AES-256-GCM fail-closed key storage, atomic `0600`/`0700` host credential storage & `flock` single-instance locking, SSRF/image-bomb/WebP-magic guards in `MediaController`, restricted `0700` directory permissions in helper scripts, shared Go/Android `ucp-1` golden contract tests, `golangci-lint` + `govulncheck` + Detekt + Android Lint + R8 `assembleRelease` CI gates, and automated tag-triggered GitHub Releases (`.deb`, `.apk`, `SHA256SUMS.txt`).
