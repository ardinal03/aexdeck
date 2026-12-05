# Changelog

All notable changes to **Ubuntu Control Panel** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project uses **Unified Semantic Versioning** across the Ubuntu Host daemon (`.deb`) and Android Client (`.apk`).

## [1.2.0] - 2026-12-05

### Added
- **Power, Thermal & Fan Control (`PowerScreen`):** Switch Ubuntu Power Profiles (`Power Saver`, `Balanced`, `Performance`), toggle laptop Fan `Auto <-> Max Boost` (with 1-tap Dashboard quick action), view live Fan RPM and CPU/GPU temperatures, and trigger confirmed Suspend / Restart / Shutdown via `systemd-logind`.
- **Host CLI & Structured Logging:** Added `ubuntu-control-panel --version`, `--debug`, `doctor` (checks D-Bus, PipeWire, Avahi, DDC/CI, `hwmon` fan permissions, BlueZ Experimental, and UFW rules), build-time version stamping (`-ldflags`), and Go `log/slog` logging.
- **Systemd User Service Packaging:** `.deb` package now installs `/usr/lib/systemd/user/ubuntu-control-panel.service` (`Restart=on-failure`, bound to `graphical-session.target`) and bundles optional hardware setup scripts under `/usr/share/ubuntu-control-panel/scripts/`.
- **Android About & Diagnostics:** Added `host_version` reporting in `ucp-1` handshake responses, an in-app **About & Diagnostics** sheet on the Dashboard and Pairing Settings, and 1-tap sanitized Markdown diagnostic report copying.
- **Cross-Stack Protocol Contract Tests:** Added shared `testdata/protocol_golden/fixtures.json` verified simultaneously by Go (`internal/transport`) and Android (`ProtocolContractTest`).
- **Automated CI Quality Gates & Release Pipeline:** Added `golangci-lint`, `govulncheck`, `.deb` smoke verification, Android Lint, R8 `assembleRelease` check, Detekt, Dependabot, and tag-triggered GitHub Releases (`.deb`, `.apk`, `SHA256SUMS.txt`).
- **Open-Source Community Documentation:** Added `CHANGELOG.md`, `SECURITY.md`, `CONTRIBUTING.md`, `docs/audit-workflow.md` (5-phase full-stack audit playbook), GitHub Issue/PR templates, and README troubleshooting guide.

### Changed
- **Ubuntu Official Target:** Standardized `.deb` packaging and CI officially on **Ubuntu 24.04 LTS+** (`noble` and `26.04+`).
- **Android Key Storage Modernization:** Migrated `Ed25519IdentityManager` off deprecated `androidx.security:security-crypto` alpha to native Android Keystore AES-256-GCM encryption. *(Note for pre-1.2.0 dev testers: existing devices that used alpha `EncryptedSharedPreferences` will generate a fresh identity and prompt to pair once.)*
- **Android Database Safety:** Enabled Room `exportSchema = true` (`android/app/schemas/`), replaced `.fallbackToDestructiveMigration()` with `.fallbackToDestructiveMigrationOnDowngrade()`, and added migration tests.
- **Core Codebase Modularity:** Split `internal/connmanager` into `manager.go`, `handshake.go`, `session.go`, and `outbound.go`; split Android `RepositoryImpls.kt` by domain; extracted `DashboardUiState.kt`.

### Removed
- Removed unused Android `Retrofit`, `retrofit-converter-kotlinx-serialization`, `okhttp-logging-interceptor`, and `UcpHostApi`.

### Fixed
- Hardened Android 14/15 `UcpConnectionService` foreground service promotion (`CHANGE_NETWORK_STATE`, immediate `stopSelf()` on promotion failure, and Android 15 `onTimeout` handling).
- **Full-Stack Security & Reliability Hardening:** Enforced strict 64-char hex challenge nonce validation on both Go and Android, atomic trust revocation (`RemoveDevice`) & Keystore fail-closed storage with key unpinning on host removal, bounded pre-auth framing & write deadlines, SSRF/image-bomb/WebP-magic guards in `MediaController`, XDG/icon path traversal & CGO bounds, GTK3 thread/lifecycle safety, scoped `udev` rules (`0x03*` I2C & `pwm*_enable`), `flock` single-instance locking, and hardened CI/release workflows.

## [1.1.0] - 2026-12-03

### Added
- Web Links & Chrome Profile Launcher (`web_profiles_get`, `web_open_url`, `WebLinksScreen`).
- Audio Studio with PipeWire output/input switcher, Mic Mute/Gain, live "Mic in use" indicator, and per-app volume/routing mixer.
- Bento Dashboard redesign, Horizon Signal Pairing redesign, and auto-dismiss floating banner notifications.
- Protocol security hardening (handshake/challenge deadlines, concurrent handshake bounds, TLS certificate auto-renewal, strict host key permissions).
