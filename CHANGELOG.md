# Changelog

All notable changes to **AEXDeck** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [2.2.0] - 2026-12-21

### Added
- **Pluggable Out-of-Process Extensions Platform (v1 & v2):**
  - Split Ubuntu packaging into `aexdeck` Core (App Launcher, Audio Studio, MPRIS2 Media, Lock Screen, Extension Host) plus 6 optional official extension `.deb` packages (`aexdeck-ext-{quickfocus,notifications,display,power,battery,web}`) and convenience metapackage `aexdeck-extensions`, with `Breaks`/`Replaces: aexdeck (<= 2.1.0)` for clean upgrades.
  - Added out-of-process extension supervisor over private `0600` Unix domain sockets with `SO_PEERCRED` PID validation, 256-bit per-spawn auth tokens, `O_NOFOLLOW` + `/proc/self/fd/3` verified execution for native binaries, full-directory canonical SHA-256 tree digests, and explicit user approval (`pending_approval`) on install, upgrade, or file tampering.
  - **Dynamic Macro Tiles & Live Variables (`aexdeck-1`):** Extensions can declare `tile_actions` (`params_schema`, `kind`, `state_var`, `badge_var`, `accent`, `confirm`), `variables`, and custom `.png`/`.svg` icons (`ext_get_icon`) to pin live interactive tiles onto the Android Dashboard without updating the APK.
  - **Multi-Language Sandboxed Runtimes & SDKs:** Added zero-dependency Python 3 (`/usr/bin/python3 -I -B`, `sdk/python/aexdeck_ext.py`) and Node.js (`/usr/bin/node`, `sdk/node/aexdeck-ext.mjs`) SDKs alongside Go (`internal/extsdk`), plus the reference Python Pomodoro extension (`examples/ext-pomodoro-python/`) and `./scripts/pack-ext.sh`.
  - **`.aexext` Bundle Installer & Official GitHub Registry:** Added CLI (`aexdeck ext install/uninstall/catalog`) and GTK3 Extensions tab (`Install .aexext...`, `Store Catalog`, `Remove`) backed by an SSRF-hardened HTTPS-only catalog client (`registry/extensions.json`) with mandatory SHA-256 verification.
- **Android Dynamic Deck UI & Non-Destructive Room `v1 → v2` Migration:**
  - Added `+ Add` extension tile picker (`ExtensionTilePickerSheet`), typed parameter form (`DynamicParamFormSheet`), confirmation dialogs for `confirm: true` extension tiles and **Lock Screen**, live active/badge rendering from `extension_vars_state`, edit-mode parameter reconfiguration, and auto-hide when an extension is disabled without deleting saved tiles.
  - Added non-destructive `MIGRATION_1_2` preserving all existing saved hosts and pinned tiles with exported schema `android/app/schemas/.../2.json`.
- **Manual-First Host Lifecycle & Opt-In Login Autostart:**
  - Disabled automatic `systemd --user` startup on Ubuntu login by default; launching `aexdeck` manually opens the GTK3 desktop window alongside the system tray icon, while `systemctl --user enable --now aexdeck.service` remains available for opt-in background autostart.

### Security
- **Multi-Track Full-Stack Hardening:** Hardened extension subprocess environment allowlisting, `O_NOFOLLOW` file reads, atomic `0600` preference locking (`flock`), rollback on approval-reset failure, pre-install manifest ID enforcement in registry downloads, IPv4-mapped/CGNAT/reserved SSRF IP blocking, Unicode control/Bidi sanitization across Go and Android, and bounded IPC concurrency in Go, Python, and Node SDKs.

## [2.1.0] - 2026-12-16

### Added
- **Quick Focus (Ubuntu GNOME 45–50 Wayland & X11 + Android):**
  - Added bundled GNOME Shell ESM extension (`aexdeck-bridge@aexdeck.dev`) exposing local Session D-Bus `com.aexdeck.WindowBridge` (`GetVersion`, `ListWindows`, `FocusWindow`, and signal `WindowsChanged` with `80ms` structural debounce & `400ms` title throttle), packaged in the `.deb` alongside `/usr/share/aexdeck/scripts/setup-quick-focus.sh` and verified by `aexdeck doctor`.
  - Extended `aexdeck-1` protocol with host-pushed `windows_state` and allowlisted `windows_get` / `window_focus` actions, 3-tier `StartupWMClass` app/icon matching, and Mutter logical-coordinate monitor naming.
  - Added Android `QuickFocusScreen` (live search, workspace & monitor filter chips with counts, smooth `animateItem` reordering, and setup guidance card), live Dashboard Quick Focus pill, and Smart Pinned Apps (Option C: 0 windows → launch, 1 unfocused → 1-tap focus, 1 focused or 2+ windows → mini window picker bottom sheet with `Open New Window`).
- **Non-Intrusive Host Connect Notifications:** Emits transient Freedesktop desktop toast notifications via `HostConnectionNotifier` when a paired device connects instead of auto-opening the GTK window.

### Fixed
- **Android `NetworkMonitor` Identity Stability:** Uses `Network.networkHandle` (with `hashCode` fallback) and separates network-switch vs. IP-change checks to eliminate spurious reconnect epochs.

### Changed
- Updated GitHub Actions workflow dependencies (`actions/checkout`, `actions/download-artifact`, `actions/deploy-pages`).

## [2.0.1] - 2026-12-12

### Added
- **Android FOSS Store Readiness (F-Droid / IzzyOnDroid / Obtainium):**
  - Added complete `fastlane/metadata/android/en-US/` store metadata, release changelogs, `512×512` icon, `1024×500` feature graphic, and portrait/landscape PNG screenshots.
  - Added 1-click **Obtainium** auto-update tracking links in `README.md` and the showcase site.
- **Showcase Website Redesign & SEO:**
  - Redesigned interactive landing page (`site/`) with optimized WebP screenshots, `robots.txt`, `sitemap.xml`, and Google Search Console verification support.
  - Added a "Why AEXDeck?" comparison table and Compatibility & Roadmap section to `README.md`.

### Security
- **Android Reproducible FOSS Compliance:** Disabled Google's encrypted `DependencyInfoBlock` (`dependenciesInfo { includeInApk = false; includeInBundle = false }`) in `android/app/build.gradle.kts`.
- **Go Toolchain & Dependency Hardening:** Required Go `>=1.26.12` in CI/release workflows and bumped `golang.org/x/net` to `v0.65.0`.

## [2.0.0] - 2026-12-10

### Breaking Changes (Clean Break Rebrand)
- **Full Technical Rebrand to AEXDeck:**
  - Host daemon binary, Debian package, Go module, `systemd --user` service, udev rules, and XDG directories are now `aexdeck` (`aexdeck-dev` in dev mode) with `AEXDECK_*` environment variables.
  - Android client package & `applicationId` changed to `com.aexdeck.client`, Room database reset cleanly to `aexdeck_client.db` (`version = 1`), and Keystore/DataStore namespaces migrated to `aexdeck_*`.
  - Wire protocol updated to `aexdeck-1`, mDNS service type to `_aexdeck._tcp`, and UDP discovery service to `"aexdeck"` (ports unchanged: Prod `8443`/`8444`, Dev `18443`/`18444`).
  - **Clean Installation Guide:** Purge any previous host package, install `aexdeck_2.0.0_amd64.deb`, install the new `AEXDeck` Android APK, and pair once.

### Added
- **Redesigned Minimalist 2×2 Tiles Icon:** Clean dark-navy 2×2 rounded keycap silhouette with electric blue/cyan accent across Linux desktop SVG/PNGs, Android adaptive/monochrome/status-bar icons, and website favicon.
- **Full-Stack Surgical Hardening (80 Findings Across 10 Scopes):**
  - Hardened Audio Studio & Master Volume, MPRIS2 Media Player, Multi-Monitor Display & Night Light, Notification Mirroring, System Power/Profile/Fan/Thermal & Lock Screen, System Resources, Batteries & Peripherals, App Launcher & Macro Deck Pinning, Web Links & Chrome Profiles, and Pairing/Session/Connection Lifecycle across both Go host and Android client.
