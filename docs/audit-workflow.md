# Full-Stack Security & Reliability Audit Playbook

This playbook defines a repeatable, 5-phase parallel audit workflow for **Ubuntu Control Panel** across the Go host daemon, desktop service backends, Android client, and packaging/CI layers. Use it before every release tag or major protocol/feature PR.

---

## Non-Negotiable Invariants

1. **Zero arbitrary shell execution:** Every remote macro action must be allowlisted in `internal/service/macro.go` with strict parameter bounds, `desktop_id` allowlisting, and `http://`/`https://` URL validation.
2. **Protocol contract lockstep (`ucp-1`):** Any wire schema change must update `internal/transport/protocol.go`, `android/app/src/main/java/com/ucp/client/data/protocol/UcpProtocol.kt`, `testdata/protocol_golden/fixtures.json`, both contract tests (`internal/transport/contract_test.go` and `ProtocolContractTest.kt`), and `docs/android-server-protocol.md`.
3. **Dev vs. Prod isolation:** Dev runs on `UCP_DEV=1` (`TCP 18443` / `UDP 18444`, `ubuntu-control-panel-dev` XDG dirs); Prod runs on `TCP 8443` / `UDP 8444`.
4. **Non-destructive Android DB upgrades:** `UcpDatabase.kt` uses `exportSchema = true` (`android/app/schemas/`) and `.fallbackToDestructiveMigrationOnDowngrade()`. Never drop forward user data.
5. **Fail-closed credential & trust storage:** Host `host_key.pem` and `known_devices.json` enforce `0700` dir + `0600` regular file (no symlinks via `O_NOFOLLOW`). Android stores its Ed25519 seed and pinned host keys via Android Keystore AES-256-GCM without silent plaintext fallback.

---

## Phase 0 — Baseline & Static Gates

Run baseline automated checks before diving into code review:

```bash
# 1. Repo-wide security invariants (shell exec, Room DB, manifest, tracked secrets, hardening tests)
./.agents/skills/ucp-security-review/scripts/audit-invariants.sh

# 2. Protocol contract lockstep
./.agents/skills/ucp-protocol-feature/scripts/verify-protocol-lockstep.sh

# 3. Go static analysis, race tests, and script linting
./scripts/golangci-lint.sh
go vet ./...
go test -race -count=1 ./...
bash -n scripts/*.sh
shellcheck scripts/*.sh .agents/skills/ucp-security-review/scripts/audit-invariants.sh

# 4. Android static analysis, unit tests, Lint, and R8 release build
./scripts/detekt.sh
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon
```

---

## Phase 1 — Parallel 4-Track Deep Audit

Split the audit across four independent tracks so each reviewer/agent owns disjoint paths:

### Track 1: Go Host Core & Networking
**Scope:** `cmd/ubuntu-control-panel/`, `internal/{config,connmanager,desktop,discovery,identity,singleinstance,transport}/`

Checklist:
- **Challenge/Auth boundaries:** Verify 64-char hex nonce validation before Ed25519 signing, timestamp window (`±5m`), and `DeviceID == sha256(PublicKey)`.
- **Trust revocation & session lifecycle:** Verify `RemoveDevice` removes from `Store` before closing active/pending sessions, `registerSession` re-verifies trust under lock, and `OnSessionEnd` fires cleanly on disconnect/revocation.
- **Framing & DoS bounds:** Verify pre-auth frame limit (`PreAuthMaxMessageSize`), incremental reads for large frames, bounded write deadlines on handshakes/broadcasts/expiry, bounded macro concurrency per session, and `DeviceName` length + control/Bidi sanitization.
- **Identity & single-instance locks:** Verify `O_NOFOLLOW` + `f.Stat()` mode checks (`mode & 0077 == 0`), atomic `CreateTemp` + `Chmod(0600)` + dir `fsync`, `Store` rollback on `saveLocked()` failure, and `flock` around single-instance socket takeover.
- **GTK3 / CGO thread safety:** Verify `runtime.LockOSThread()`, `quitting` guards inside `glib.IdleAdd`, window resolution on the GTK thread, and `g_object_unref` cleanup.

### Track 2: Go Host Desktop Services
**Scope:** `internal/service/`

Checklist:
- **Macro allowlist & parameter presence:** Verify required numeric/bool params use pointer types (`*int`, `*int64`, `*bool`), numeric bounds (`offset_us`, brightness, volume), and `--` option terminators on external desktop CLIs (`gio`, `gtk-launch`, `pactl`).
- **SSRF & media bounds (`media.go`):** Verify HTTP artwork client blocks loopback, RFC1918/ULA, link-local (`169.254.169.254`), CGNAT, and multicast IPs, caps redirects, checks `image.DecodeConfig` dimensions before `image.Decode`, validates `RIFF....WEBP` magic bytes, and bounds `data:` URI lengths and `file://` reads.
- **XDG / Icon / Chrome reads:** Verify path-traversal rejection (`..`, `/`, `\`, leading `-`, control chars), `Mode().IsRegular()` + size caps before CGO `gdk_pixbuf` rasterization or `Local State` parsing, and immediate `devNull.Close()` after `cmd.Start()`.
- **Concurrency & D-Bus lifecycle:** Verify controller mutation serialization, generation guards on async refresh/sync, `resetConn(failed)` identity checks, `Close()` wired from `Background.Shutdown()`, `TLSConfig.Clone()` set before serving, and `NaN`/`Inf` rejection on sysfs/D-Bus floats.

### Track 3: Android Client & Room DB
**Scope:** `android/`

Checklist:
- **Crypto & Keystore:** Verify `AndroidKeystoreSecretStore` retries Keystore failures under lock, fails closed (never writes plaintext fallback or overwrites `"v1:..."` entries), uses `.commit()`, and unpins `trusted_host_pub_<hostId>` when the last matching `saved_hosts` row is forgotten.
- **TLS & Challenge safety:** Verify `UcpProtocol.isValidChallengeHex` before signing, `connectManual()` resolving saved `hostId` as `expectedHostId`, `socketStateLock` protecting `socket`/`pendingPong`/`pendingMacro`/`_state`, and `https://`-only `artworkUrl` sanitization.
- **FGS, Wake & Discovery:** Verify `UcpConnectionService` complies with Android 8–15 `startForeground` requirements before `stopSelf(startId)`, `UdpConnectRequestListener` handles bind errors gracefully, `CancellationException` is rethrown in discovery loops, and DataStore handles `CorruptionException`/`IOException`.
- **Manifest & Caches:** Verify `allowBackup="false"`, `usesCleartextTraffic="false"`, `dataExtractionRules`, byte-bounded icon/artwork caches, and `WebLinksRepository.clearSessionCache()` on host switch/disconnect.

### Track 4: Packaging, Systemd, Udev, Scripts & CI
**Scope:** `packaging/`, `scripts/`, `.github/workflows/`, `.golangci.yml`, `.gitignore`, `SECURITY.md`

Checklist:
- **GitHub Actions security:** Verify minimal `permissions` (`contents: read` at workflow level), no `${{ ... }}` interpolation inside `run:` scripts (pass via `env:`), pinned tool versions (`govulncheck@v1.10.0`), and SHA-256 verification of downloaded binaries/JARs.
- **Root setup & Debian packaging:** Verify `#!/bin/bash`, safe `PATH`, `SUDO_USER` validation, `DEBIAN_FRONTEND=noninteractive`, atomic `/etc/bluetooth/main.conf` edits, scoped udev rules (GPU `ATTRS{class}=="0x03*"` for I2C, quoted args for fan PWM), and `$1` branching in `postinst`/`prerm`/`postrm`.
- **Systemd & `.deb` contents:** Verify `StartLimit*`, `KillMode=process`, and `dpkg-deb --contents` layout in `/usr/lib/{systemd/user,udev/rules.d,modules-load.d}`.

---

## High-Signal Grep Patterns

```bash
# Go: unexpected command execution or shell invocation
rg -n 'exec\.Command|StartProcess|syscall\.Exec|/bin/sh|bash -c' cmd/ internal/

# Go: unchecked chmod / ReadFile / missing O_NOFOLLOW on sensitive paths
rg -n 'os\.ReadFile|os\.WriteFile|tls\.Config|InsecureSkipVerify' cmd/ internal/

# Android: logging leaks, plaintext prefs, destructive migrations, unvalidated URI/scheme
rg -n 'android\.util\.Log|fallbackToDestructiveMigration|usesCleartextTraffic|allowBackup' android/app/src/

# CI / Scripts: workflow interpolation & unquoted shell variables
rg -n '\$\{\{' .github/workflows/
```

---

## Phase 2–4 — Correlation, Hardening & Final Gate

1. **Phase 2 (Cross-Stack Correlation):** Confirm host and Android enforce symmetric constraints (e.g., 64-char hex challenge validation on both sides, matching `ucp-1` timestamps/framing, mutual unpairing/revocation behavior).
2. **Phase 3 (Lockstep Hardening & Regression Tests):** Fix verified issues in small, backward-compatible changes and add targeted regression tests for every High/Medium finding.
3. **Phase 4 (Full-Stack Verification Gate):** Re-run all Phase 0 gates (`audit-invariants.sh`, `verify-protocol-lockstep.sh`, `scripts/golangci-lint.sh`, `go vet`, `go test -race -count=1 ./...`, `scripts/package.sh`, `shellcheck`, `scripts/detekt.sh`, and Android `testDebugUnitTest lintDebug assembleRelease`) and inspect `git diff` before tagging.

---

## Reusable AI Reviewer Prompt Template

```text
Run a full-stack security, concurrency, and reliability audit of Ubuntu Control Panel
following docs/audit-workflow.md (Phases 0-4). Preserve 100% ucp-1 wire compatibility,
zero arbitrary shell execution, and non-destructive Room DB migrations. Report verified
findings by severity (High / Medium / Low) with exact file:line citations, propose
minimal fixes, and add regression unit tests before running the Phase 4 verification gate.
```
