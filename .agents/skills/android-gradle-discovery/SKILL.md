---
name: android-gradle-discovery
description: >-
  Use this skill when inspecting, configuring, building, linting, signing, or
  troubleshooting the Android Gradle project in android/. Guides fast discovery
  of local JDK, Android SDK, Gradle wrapper, and dependency caches, plus running
  unit tests, Android Lint, Room schema export, and R8 release APK builds.
---

# Android Gradle Discovery & Build Runbook

All Android build files live under `android/` (single module `:app`):
- `android/settings.gradle.kts` & `android/build.gradle.kts` — repositories & plugins
- `android/gradle/libs.versions.toml` — version catalog (AGP, Kotlin 2.0.21, KSP, Hilt, Compose BOM, Room)
- `android/app/build.gradle.kts` — `compileSdk = 37`, `minSdk = 24`, `targetSdk = 35`, Room `room.schemaLocation`, dynamic `aexdeckVersionName`/`aexdeckVersionCode`, and release `signingConfigs`
- `android/gradle/wrapper/gradle-wrapper.properties` — Gradle `8.13`
- `android/local.properties` — machine-local `sdk.dir` and optional `aexdeck.signing.*` (gitignored)

## 1. Inspect Local Toolchain & Caches First

Before bumping versions in `libs.versions.toml` or downloading toolchains, check what is already cached locally:

```bash
java -version 2>&1 | head -n 2
echo "JAVA_HOME=${JAVA_HOME:-unset} ANDROID_HOME=${ANDROID_HOME:-unset}"
ls "${ANDROID_HOME:-$HOME/Android/Sdk}/platforms" "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" 2>/dev/null
ls "$HOME/.gradle/wrapper/dists" 2>/dev/null
```

Check cached plugin/library versions to avoid redundant downloads:

```bash
CACHE="$HOME/.gradle/caches/modules-2/files-2.1"
for pkg in \
  com.android.tools.build/gradle \
  org.jetbrains.kotlin/kotlin-gradle-plugin \
  com.google.dagger/hilt-android \
  androidx.compose/compose-bom; do
  echo "== $pkg =="
  ls "$CACHE/$pkg" 2>/dev/null | sort -V | tail -n 5
done
```

## 2. Repair Missing Local Files (If Needed)

- Missing `android/local.properties`:
  ```bash
  printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > android/local.properties
  ```
- Missing `android/gradlew` (from cached Gradle 8.13):
  ```bash
  cd android && "$(echo "$HOME/.gradle/wrapper/dists/gradle-8.13-bin"/*/gradle-8.13/bin/gradle)" wrapper --gradle-version 8.13
  ```

## 3. Standard Verification Commands

Batch Gradle tasks into a single invocation when using `--no-daemon` to avoid repeated cold Kotlin compiler startup:

```bash
# Fast unit + contract + migration tests
cd android && ./gradlew testDebugUnitTest --no-daemon

# Full CI-equivalent gate (Detekt + tests + Android Lint + R8 minified release APK)
./scripts/detekt.sh
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon

# Version-stamped release build (signed if aexdeck.signing.* or AEXDECK_KEYSTORE_* are set)
cd android && ./gradlew assembleRelease -PaexdeckVersionName=2.0.0 -PaexdeckVersionCode=20000 --no-daemon
```

## 4. Validate Outputs

- Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `android/app/build/outputs/apk/release/app-release.apk` (or `app-release-unsigned.apk` when signing properties are not set)
- Room exported schema (must stay committed after DB changes): `android/app/schemas/com.aexdeck.client.data.local.AexDeckDatabase/`
- Lint HTML report (on lint failure): `android/app/build/reports/lint-results-debug.html`
