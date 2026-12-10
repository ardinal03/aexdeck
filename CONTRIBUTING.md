# Contributing to AEXDeck

Thank you for your interest in contributing to AEXDeck!

## Development Prerequisites

### Ubuntu Host (Ubuntu 24.04 LTS+)
- **Go 1.26+**
- Native GTK3 / GdkPixbuf / PipeWire / Avahi packages:
  ```bash
  sudo apt update
  sudo apt install -y pkg-config libgtk-3-dev libayatana-appindicator3-dev \
    libgdk-pixbuf-2.0-dev librsvg2-common libglib2.0-bin avahi-daemon pulseaudio-utils
  ```

### Android Client
- **JDK 21**
- **Android SDK** (API 35) configured via `android/local.properties` (`sdk.dir=/path/to/Android/Sdk`)

## Dev vs Production Isolation

Both the dev host (`./scripts/run.sh`, `./scripts/restart.sh`) and Android debug builds default to **Dev Mode** (`TCP 18443` / `UDP 18444`) and isolated XDG paths (`aexdeck-dev`), so local development never interferes with an installed production `.deb` daemon (`TCP 8443` / `UDP 8444`).

## Local Verification Checklist

Before opening a pull request, run:

```bash
# 1. Ubuntu Host (Go)
./scripts/golangci-lint.sh
go vet ./...
go test -race ./...
./scripts/package.sh

# 2. Android Client (Kotlin)
./scripts/detekt.sh
cd android
./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon
```

If you change any `aexdeck-1` wire message schema:
1. Update both Go (`internal/transport/protocol.go`) and Android (`AexDeckProtocol.kt`).
2. Update `testdata/protocol_golden/fixtures.json` and both contract tests (`internal/transport/contract_test.go` and `ProtocolContractTest.kt`).
3. Update `docs/android-server-protocol.md`.

## Release Signing & Publishing (Maintainers)

Unified releases are built automatically when pushing a SemVer tag (`vX.Y.Z`) via [`.github/workflows/release.yml`](.github/workflows/release.yml).

### GitHub Actions Secrets (for signed release APKs)
Configure these repository secrets in **Settings → Secrets and variables → Actions**:
- `AEXDECK_KEYSTORE_BASE64`: Base64-encoded release `.jks` keystore (`base64 -w0 release.jks`)
- `AEXDECK_KEYSTORE_PASSWORD`: Keystore password
- `AEXDECK_KEY_ALIAS`: Signing key alias
- `AEXDECK_KEY_PASSWORD`: Signing key password

### Local Signed APK Builds
Add the following keys to your gitignored `android/local.properties`:
```properties
aexdeck.signing.storeFile=/absolute/path/to/release.jks
aexdeck.signing.storePassword=...
aexdeck.signing.keyAlias=...
aexdeck.signing.keyPassword=...
```
Then run:
```bash
cd android && ./gradlew assembleRelease -PaexdeckVersionName=2.0.0 -PaexdeckVersionCode=20000 --no-daemon
```
