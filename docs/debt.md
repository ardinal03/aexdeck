# Technical Debt & Hardening Status Tracker

**Status:** Public Release Maturity Ready (`v1.2.0` unified Host + Android) | **Go checks:** `golangci-lint`, `govulncheck`, `go vet`, `go test -race -cover`, `.deb` smoke check | **Android checks:** `testDebugUnitTest`, `lintDebug`, R8 `assembleRelease`, Detekt | **Scope:** Local Wi-Fi/LAN (`ucp-1`)

---

## Resolved Debt & Maturity Milestones

### Core Transport, Security & Lifecycle
- **Handshake deadlines & DoS bounds (`internal/connmanager/handshake.go`, `internal/transport/transport.go`):** Enforced `10s` inbound & outbound handshake/challenge deadline via `DeadlineConn` (cleared before `pending_approval` wait or upon session promotion), bounded concurrent unauthenticated handshakes (`16`), and capped pending pairing queue (`16`).
- **TLS certificate lifecycle & local HTTPS status timeouts (`internal/service/background.go`):** Automatic renewal of self-signed TLS certs within 30 days of expiry or on corruption via atomic `fsync` writes (`0600`), plus `ReadHeaderTimeout` / `ReadTimeout` / `WriteTimeout` / `IdleTimeout` on the loopback HTTPS status server.
- **Single-instance startup race closed (`internal/desktop/desktop.go`):** Buffered repeat-launch `OpenCurrent()` calls via `pendingOpen` before GTK window creation and flushed immediately once `current` is ready.
- **Structured logging & bounded rotation (`cmd/ubuntu-control-panel/main.go`):** Migrated to Go `log/slog` (`--debug` flag + journald stderr mirroring) with automatic `5 MiB` startup log rotation (`0600`).
- **Host credential storage (`internal/identity/identity.go`, `internal/identity/store.go`):** Documented architectural decision — keep `0600` file storage inside `0700` XDG data dir so unattended `systemd --user` startup never blocks on a locked GNOME Keyring, hardened with strict permission rejection on `host_key.pem` load (`mode & 0077 != 0`), key-generation PEM buffer zeroing, and atomic `0600` `fsync` persistence.
- **Android Keystore modernization (`Ed25519IdentityManager.kt`):** Replaced deprecated `androidx.security:security-crypto:1.1.0-alpha06` with native Android Keystore AES-256-GCM encryption + AAD key binding and JVM unit tests.
- **Android 14/15 Foreground Service hardening (`UcpConnectionService.kt`, `AndroidManifest.xml`):** Added `CHANGE_NETWORK_STATE`, immediate `stopSelf()` on foreground promotion failure, and Android 15 `onTimeout` handling.

### Architecture, Packaging & Release Engineering
- **Core modularity refactor:** Split `internal/connmanager` into `manager.go`, `handshake.go`, `session.go`, `outbound.go`; split Android `RepositoryImpls.kt` by domain; extracted `DashboardUiState.kt`; removed dead `Retrofit` / `UcpHostApi` / `okhttp-logging-interceptor` dependencies.
- **Room database safety (`UcpDatabase.kt`, `CoreModules.kt`):** Enabled `exportSchema = true` (`android/app/schemas/`), replaced `.fallbackToDestructiveMigration()` with `.fallbackToDestructiveMigrationOnDowngrade()`, and added migration unit tests.
- **Systemd user service & CLI diagnostics (`packaging/ubuntu-control-panel.service`, `cmd/ubuntu-control-panel/doctor.go`):** Migrated `.deb` autostart to `systemd --user` (`Restart=on-failure`), bundled optional setup scripts under `/usr/share/ubuntu-control-panel/scripts/`, standardized target on **Ubuntu 24.04 LTS+**, and added `--version` + `doctor` CLI commands.
- **Cross-stack verification & CI/CD (`.github/workflows/ci.yml`, `.github/workflows/release.yml`):** Added shared `testdata/protocol_golden/fixtures.json` contract tests (Go + Kotlin), `internal/transport` (97.7%) & `internal/transport/ip` (71.1%) tests, `golangci-lint`, `govulncheck`, Android Lint, Detekt, R8 `assembleRelease`, Dependabot, and unified SemVer tag releases with `SHA256SUMS.txt`.
- **Android About & Diagnostics (`AboutDiagnosticsSheet.kt`):** Exposed `host_version` in `HandshakeResponse` and added an in-app About & Diagnostics sheet with 1-tap sanitized report copy.

---

## Remaining Manual / Release Setup Items

| Pri | Area | Notes |
|---|---|---|
| **P2** | Configure GitHub Actions signing secrets | Add `UCP_KEYSTORE_BASE64`, `UCP_KEYSTORE_PASSWORD`, `UCP_KEY_ALIAS`, and `UCP_KEY_PASSWORD` in repository Settings before pushing the `v1.2.0` tag so release APKs are signed automatically (see `CONTRIBUTING.md`). |
| **P2** | Real `apt install` / `apt remove` `.deb` cycle | Run `sudo apt install ./dist/ubuntu-control-panel_1.2.0_amd64.deb` and `systemctl --user enable --now ubuntu-control-panel.service` on a real Ubuntu 24.04+ session to verify end-to-end packaging promotion. |
| **P3** | On-device physical E2E check | Verify physical phone ↔ Ubuntu pairing, media, display, fan boost, and lockscreen FGS after installing the `v1.2.0` release APK and `.deb`. |
