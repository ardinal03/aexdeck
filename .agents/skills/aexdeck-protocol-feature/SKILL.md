---
name: aexdeck-protocol-feature
description: >-
  Use this skill when adding, modifying, or debugging any aexdeck-1 wire message,
  allowlisted macro action, or host-pushed state payload across Go and Android.
  Ensures strict cross-stack lockstep across protocol DTOs, macro allowlisting,
  golden contract fixtures, unit tests, and protocol documentation.
---

# `aexdeck-1` Cross-Stack Protocol Feature Runbook

Read [`docs/android-server-protocol.md`](../../../docs/android-server-protocol.md) first for the canonical wire format, signing strings, and existing action/payload schemas.

## 1. Non-Negotiable Protocol Rules

- **Never break canonical signing strings** (`handshake_req`, `challenge_req`, `handshake_resp`, `connect_req`). New optional metadata fields (like `host_version`) MUST use `omitempty` in Go and default values in Kotlin (`ignoreUnknownKeys = true`).
- **Zero arbitrary shell execution:** Every new remote action MUST be allowlisted in `internal/service/macro.go` with strict parameter validation and `exec.CommandContext` discrete argv (never `sh -c`).
- **Zero background polling:** Prefer event-driven watchers (D-Bus signals, `pactl subscribe`) or foreground-screen-only polling.

## 2. Lockstep Implementation Checklist

### A. Ubuntu Host (Go)
1. **Wire structs (`internal/transport/protocol.go`):** Add message type constant (if pushing unsolicited state) and JSON-tagged structs.
2. **Service controller (`internal/service/`):** Implement or extend controller with a mockable backend interface + unit tests (`*_test.go`).
3. **Allowlist dispatch (`internal/service/macro.go`):** Register the action in `executeMacroWithServices`, validate/clamp every param, and add macro dispatch test coverage.
4. **Session bootstrap & broadcast (`internal/service/background.go`):** Wire controller into `Background`, push initial state in `OnSessionStart` (for state pushes), and start watcher in `Start()`.

### B. Android Client (Kotlin)
1. **Wire DTOs & parser (`android/app/src/main/java/com/aexdeck/client/data/protocol/AexDeckProtocol.kt`):** Add `TYPE_*` constant, `@Serializable` DTOs with `@SerialName` matching Go JSON keys, and defensive `parse*` helper (clamping ranges & guarding object keys).
2. **Domain models & repository (`domain/model/Models.kt`, `domain/repository/Repositories.kt`, `data/repository/`):** Update domain state and add RPC methods in the domain-matched repository file (`ConnectionRepositories.kt`, `MacroAndMediaRepositories.kt`, `DeviceControlRepositories.kt`, `AppsRepositoryImpl.kt`, or `WebAndPreferencesRepositories.kt`).
3. **TLS client & push stream (`data/remote/AexDeckTlsClient.kt`):** Decode new push envelope in the reader loop, update its `StateFlow`, and reset it on reconnect/disconnect.
4. **Use cases & ViewModel (`domain/usecase/`, `presentation/`):** Wire into ViewModel and update/add unit tests.

### C. Shared Contract Fixtures & Docs
1. Add/update the wire JSON example in `testdata/protocol_golden/fixtures.json`.
2. Add assertions to BOTH:
   - `internal/transport/contract_test.go` (Go)
   - `android/app/src/test/java/com/aexdeck/client/data/protocol/ProtocolContractTest.kt` (Kotlin)
3. Update `docs/android-server-protocol.md` and the relevant domain doc in `docs/`.

## 3. Validation

Run the lockstep verification helper script:
```bash
./.agents/skills/aexdeck-protocol-feature/scripts/verify-protocol-lockstep.sh
```

Then run full tests if service/ViewModel logic also changed (`go test -race ./...` and `cd android && ./gradlew testDebugUnitTest --no-daemon`).
