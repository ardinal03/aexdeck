# Changelog

All notable changes to **Ubuntu Control Panel** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses **Unified Semantic Versioning** across the Ubuntu Host daemon (`.deb`) and Android Client (`.apk`).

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
