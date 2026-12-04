# Technical Debt & Hardening Status Tracker

**Status:** Hardening pass completed (v1.1.0 host / v1.0.0 Android) | **Go checks:** `go vet ./...` & `go test -race ./...` passing | **Android checks:** `testDebugUnitTest`, `assembleDebug`, and R8-minified `assembleRelease` passing | **Scope:** Local Wi-Fi/LAN (`ucp-1`)

---

## Resolved Debt & Hardening

### Core Transport, Security & Lifecycle
- **Handshake deadlines & DoS bounds (`internal/connmanager/manager.go`, `internal/transport/transport.go`):** Enforced `10s` inbound & outbound handshake/challenge deadline via `DeadlineConn` (cleared before `pending_approval` wait or upon session promotion), bounded concurrent unauthenticated handshakes (`16`), and capped pending pairing queue (`16`).
- **TLS certificate lifecycle & local HTTPS status timeouts (`internal/service/background.go`):** Automatic renewal of self-signed TLS certs within 30 days of expiry or on corruption via atomic `fsync` writes (`0600`), plus `ReadHeaderTimeout` (`5s`) / `ReadTimeout` (`10s`) / `WriteTimeout` (`10s`) / `IdleTimeout` (`30s`) on the loopback HTTPS status server.
- **Single-instance startup race closed (`internal/desktop/desktop.go`):** Buffered repeat-launch `OpenCurrent()` calls via `pendingOpen` before GTK window creation and flushed immediately once `current` is ready.
- **Bounded host logging (`cmd/ubuntu-control-panel/main.go`):** Automatic startup rotation (`application.log` → `application.log.1`, `0600`) when log size reaches `5 MiB`.
- **Host credential storage (`internal/identity/identity.go`, `internal/identity/store.go`):** **Documented architectural decision** — keep `0600` file storage inside `0700` XDG data dir so silent XDG autostart never blocks or prompts on a locked GNOME Keyring, hardened with strict permission rejection on `host_key.pem` load (`mode & 0077 != 0`), key-generation PEM buffer zeroing, and atomic `0600` `fsync` persistence for both `host_key.pem` and `known_devices.json`.
- **Previous Phase 1–2 items:** mDNS + UDP fallback & signed host wake, outbound `ConnectDevice` with `Wi-Fi > LAN` failover, mandatory `host_signature` & `30s` single-use challenges, `2m` pending pairing timeout, clean GTK shutdown via `QuitCurrent()`.

### Feature Allowlist & Packaging
- **Expanded allowlisted macro engine (`internal/service/macro.go`):** Full allowlist covering System (`lock_screen`), Volume, Audio Studio & Mic Control (`audio_*`), MPRIS Media (`media_*`), Multi-Monitor Display & Night Light (`display_*`), Host/Peripheral/Galaxy Buds Battery (`battery_*`), Hybrid Application Launcher (`apps_*` / `app_*`), and Web Links & Chrome Profiles (`web_*`) — zero arbitrary shell execution.
- **Debian `.deb` dependencies & verification (`packaging/debian/control`, `scripts/package.sh`):** Updated to `v1.1.0` with complete runtime dependencies (`libgdk-pixbuf-2.0-0`, `librsvg2-common`, `libglib2.0-bin`, `pulseaudio-utils`, `Recommends: ddcutil, bluez`) and verified package structure/scripts/metadata.
- **Android Release Readiness (`android/app/`):** Default `devMode` now tracks `BuildConfig.DEBUG` (release APKs default to prod ports `8443`/`8444`), version bumped to `1.0.0` (`versionCode = 2`), and ProGuard/R8 rules verified via minified `assembleRelease`.
- **Automated Verification & CI:** Added loopback TLS + Ed25519 E2E test, handshake deadline test, certificate renewal test, key-permission rejection test, and GitHub Actions CI (`.github/workflows/ci.yml` running `go vet`, `go test -race`, `./scripts/build.sh`, and Android `testDebugUnitTest`; `assembleDebug`/`assembleRelease` verified locally).

---

## Remaining Manual / Optional Items

| Pri | Area | Notes |
|---|---|---|
| **P2** | Real `apt install` / `apt remove` `.deb` cycle | Package structure, `postinst`/`prerm`, and dependencies are verified statically; run `sudo apt install ./dist/ubuntu-control-panel_1.1.0_amd64.deb` manually when ready to promote from dev to system-wide install. |
| **P3** | Android release signing keystore | `assembleRelease` builds and verifies R8 minification cleanly; configure a local release signing key in `android/local.properties` when publishing signed APKs outside local side-loading. |
| **P3** | On-device E2E UI instrumentation | Core protocol, ViewModels, and loopback TLS E2E are covered by automated unit/integration tests; physical phone ↔ Ubuntu checks remain manual on target hardware. |
