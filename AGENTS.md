# AGENTS.md — AEXDeck

Local-first Ubuntu 24.04+ GNOME desktop control daemon (**Go 1.26 + GTK3**) paired with an Android client (**Kotlin + Jetpack Compose + Hilt + Room**) over LAN TLS 1.2+ (`aexdeck-1` with mutual Ed25519 key-pinning). Zero cloud relay, zero arbitrary shell execution.

## Context Routing (Read Only What Your Task Needs)

| Task Area | Read First | Primary Code Paths |
|---|---|---|
| Runtime lifecycle, `systemd --user`, CLI `doctor`, discovery, pairing, trust, security, CI/packaging | [`docs/architecture.md`](docs/architecture.md) | `cmd/aexdeck/`, `internal/{config,connmanager,discovery,identity,desktop,singleinstance,buildinfo}/`, `packaging/`, `scripts/` |
| Wire protocol `aexdeck-1`, framing, signing strings, payload JSON schemas | [`docs/android-server-protocol.md`](docs/android-server-protocol.md) | `internal/transport/`, `android/.../data/protocol/AexDeckProtocol.kt`, `testdata/protocol_golden/fixtures.json` |
| Master volume, Audio Studio, Mic control, Per-App Mixer, MPRIS2 Media & artwork | [`docs/audio-and-media.md`](docs/audio-and-media.md) | `internal/service/{volume,audio*,media*}.go`, `android/.../presentation/{audio,dashboard}/` |
| Multi-monitor Display (Mutter/DDC/CI/gamma), Night Light, Battery (UPower/BlueZ/Galaxy Buds), Power/Thermal/Fan | [`docs/display-power-battery.md`](docs/display-power-battery.md) | `internal/service/{display*,battery*,power*}.go`, `android/.../presentation/{display,power,dashboard}/` |
| Hybrid XDG App Launcher, native icons, Macro Deck pinning, Web Links & Chrome profiles | [`docs/apps-and-web-links.md`](docs/apps-and-web-links.md) | `internal/service/{apps*,web*}.go`, `android/.../presentation/{apps,web}/` |
| Android client architecture (Hilt, Room, Keystore, FGS, Diagnostics) & Compose UI Design System | [`docs/android-ui-system.md`](docs/android-ui-system.md) | `android/app/src/main/java/com/aexdeck/client/{di,data,service,presentation/common,presentation/theme,presentation/dashboard,presentation/pairing}/` |
| Full-stack security & reliability audit playbook (5-phase workflow, grep checks, invariants) | [`docs/audit-workflow.md`](docs/audit-workflow.md) | `.agents/skills/aexdeck-security-review/`, `.github/workflows/`, `packaging/`, `scripts/` |

## Build & Verification Commands

```bash
# Ubuntu Host (Go 1.26 + CGO/GTK3)
./scripts/golangci-lint.sh
go vet ./...
go test -race -cover ./...
./scripts/build.sh                   # -> build/aexdeck (stamps buildinfo via -ldflags)
./scripts/package.sh                 # -> dist/aexdeck_<ver>_amd64.deb
./build/aexdeck doctor  # diagnose D-Bus, PipeWire, Avahi, DDC/CI, hwmon, BlueZ, UFW

# Android Client (JDK 21 + Android SDK 35; see android/local.properties)
./scripts/detekt.sh
cd android
./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon
```

## Non-Negotiable Invariants

1. **Zero arbitrary shell execution:** Every remote action MUST be explicitly allowlisted in `internal/service/macro.go` with strict parameter validation (`desktop_id` allowlist, `http://`/`https://` URL validation, numeric bounds).
2. **Protocol contract lockstep (`aexdeck-1`):** Any wire schema change MUST update `internal/transport/protocol.go`, `AexDeckProtocol.kt`, `testdata/protocol_golden/fixtures.json`, both contract tests (`internal/transport/contract_test.go` + `ProtocolContractTest.kt`), and `docs/android-server-protocol.md`. Never break canonical signing strings.
3. **Dev vs. Prod isolation:** Dev runs on `AEXDECK_DEV=1` (`TCP 18443` / `UDP 18444`, `aexdeck-dev` XDG dirs); Prod runs on `TCP 8443` / `UDP 8444`. Android `BuildConfig.DEBUG` defaults to dev mode; release builds default to prod mode.
4. **Non-destructive Android DB upgrades:** `AexDeckDatabase` uses `exportSchema = true` (`android/app/schemas/`) and `.fallbackToDestructiveMigrationOnDowngrade()`. Every schema bump requires an explicit `Migration` + test in `AexDeckDatabaseTest.kt`.
5. **Credential storage:** Host stores `host_key.pem` & `known_devices.json` as atomic `0600` files in `0700` XDG dir (so unattended `systemd --user` startup never blocks on GNOME Keyring) with strict mode check (`mode & 0077 == 0`). Android stores Ed25519 seed & pinned host keys via native Android Keystore AES-256-GCM (`Ed25519IdentityManager.kt`) with `allowBackup="false"`.
6. **Ubuntu 24.04 LTS+ `.deb` hygiene:** Production daemon runs as a single binary under `systemd --user` (`packaging/aexdeck.service`) and never executes shell scripts at runtime. `.gitignore` MUST keep `/aexdeck` anchored to root (never unanchored, which would hide `cmd/aexdeck/`).
7. **Protected `main` (PR/MR-only workflow):** Never push directly to `origin/main`. Every change and release prep MUST be committed on a dedicated branch (`feat/*`, `fix/*`, `chore/*`, `release/vX.Y.Z`) and merged via Pull Request / Merge Request (see `.agents/skills/aexdeck-git-pr-workflow/SKILL.md`). Create release tags (`vX.Y.Z`) on `main` only after the release PR/MR is merged.
8. **Strict local Git identity:** Only `ardinal03 <ardinal.arif.s@gmail.com>` is permitted to commit and push from this local repository. Always verify `git config user.name` and `git config user.email` match `ardinal03 <ardinal.arif.s@gmail.com>` before any `git commit` or `git push` (never commit/push using any other/work identity, and never bypass local `.git/hooks/{pre-commit,pre-push}` with `--no-verify`).
