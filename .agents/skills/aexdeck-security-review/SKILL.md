---
name: aexdeck-security-review
description: >-
  Use this skill when auditing security boundaries, reviewing pull requests,
  hardening transport/crypto/permissions, or verifying non-negotiable security
  invariants across the Ubuntu host daemon and Android client.
---

# AEXDeck Security Audit Runbook

Read [`SECURITY.md`](../../../SECURITY.md) and [`docs/architecture.md`](../../../docs/architecture.md) for the local-first TLS + mutual Ed25519 threat model.

## 1. Run Automated Invariant Audit First

```bash
./.agents/skills/aexdeck-security-review/scripts/audit-invariants.sh
```

## 2. Manual Review Checklist (When Reviewing PRs / Changes)

1. **Zero Arbitrary Shell Execution (`internal/service/`):**
   - Every remote action is explicitly switch-dispatched in `internal/service/macro.go`.
   - External commands use `exec.Command` / `exec.CommandContext` with discrete argv — NEVER `sh -c` or `bash -c` with remote input.
   - `app_launch` validates `desktop_id` against the discovered XDG catalog; `web_open_url` validates `http://`/`https://` URLs (`<= 2048`, no control chars/whitespace) and `profile_dir` (no leading `-`, `/`, `\`, `..`); `fan_set_mode` writes strictly `"2\n"`/`"0\n"` to discovered `hwmon` `pwm1_enable`.
2. **Mutual Ed25519 & DoS Bounds (`internal/connmanager/`, `internal/transport/`):**
   - `handshake_req`, `challenge_req`, `handshake_resp`, and UDP `connect_req` verify Ed25519 signatures and timestamp windows (`±5m` TLS, `±30s` UDP wake + replay cache).
   - Handshake deadline (`10s`), concurrent unauthenticated handshake cap (`16`), pending pairing cap (`16`), and frame size cap (`10 MiB`) remain enforced.
   - `RemoveDevice` revokes trust and closes active/pending connections immediately.
3. **Credential & Data Storage:**
   - **Host:** `host_key.pem`, `cert.pem`, `key.pem`, `known_devices.json`, and `application.log` written atomically with `0600` in `0700` XDG dir; `host_key.pem` load rejects `mode & 0077 != 0`.
   - **Android:** `Ed25519IdentityManager.kt` uses native Android Keystore AES-256-GCM (zero deprecated `security-crypto` alpha); `AndroidManifest.xml` keeps `android:allowBackup="false"`; `DiagnosticReportFormatter` never includes full private/public keys.
4. **Android Runtime & DB Safety:**
   - `AexDeckConnectionService.kt` handles `startForeground` failure via immediate `stopSelf()` and implements Android 15 `onTimeout`.
   - `CoreModules.kt` uses `.fallbackToDestructiveMigrationOnDowngrade()` (never `.fallbackToDestructiveMigration()`), and `AexDeckDatabase.kt` keeps `exportSchema = true`.

## 3. Security Verification Tests

```bash
go test -race ./internal/identity/... ./internal/connmanager/... ./internal/service/... -run "Hardening|Security|Permission|Allowlist|Validate|Deadline|Cert|Renew"
cd android && ./gradlew testDebugUnitTest --tests "com.aexdeck.client.data.crypto.*" --tests "com.aexdeck.client.presentation.common.DiagnosticReportTest" --no-daemon
```
