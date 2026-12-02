---
name: android-gradle-discovery
description: >-
  Use this skill when inspecting, configuring, building, or troubleshooting
  the Android Gradle project in this repository. Guides fast discovery of
  project Gradle files and locally cached SDK, JDK, Gradle wrapper, and
  plugin/dependency versions on this machine.
---

# Android Gradle Discovery

## 1. Project Gradle Layout

All Android build files live under `android/` (single module `:app`):

- `android/settings.gradle.kts` — repositories & module list
- `android/build.gradle.kts` — root plugin declarations
- `android/gradle/libs.versions.toml` — version catalog (AGP, Kotlin, KSP, Hilt, Compose BOM, deps)
- `android/app/build.gradle.kts` — `compileSdk`/`minSdk`/`targetSdk`, dependencies, Kotlin/Compose options
- `android/gradle.properties` — JVM & AndroidX flags
- `android/gradle/wrapper/gradle-wrapper.properties` — pinned Gradle distribution version
- `android/local.properties` — machine-local `sdk.dir` (gitignored; recreate if missing)

## 2. Inspect Machine Toolchain & Local Caches First

Before changing versions in `libs.versions.toml` or downloading toolchains, run one command to inspect what is already installed and cached locally:

```bash
java -version 2>&1 | head -n 2
echo "JAVA_HOME=${JAVA_HOME:-unset} ANDROID_HOME=${ANDROID_HOME:-unset}"
ls "$HOME/Android/Sdk/platforms" "$HOME/Android/Sdk/build-tools" 2>/dev/null
ls "$HOME/.gradle/wrapper/dists" 2>/dev/null
```

To check cached plugin/library versions (avoids redundant downloads):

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

## 3. Known Local Machine Paths

- **JDK:** Android Studio bundled JBR (`$HOME/.local/share/JetBrains/Toolbox/apps/android-studio/jbr`, OpenJDK 21)
- **Android SDK:** `$HOME/Android/Sdk` (platforms 34–37 installed)
- **Gradle Wrapper:** `8.13` (cached under `$HOME/.gradle/wrapper/dists/gradle-8.13-bin/`)

If `android/local.properties` is missing, generate it:

```bash
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > android/local.properties
```

If `android/gradlew` is missing, regenerate it from the cached Gradle binary:

```bash
cd android && "$(echo ~/.gradle/wrapper/dists/gradle-8.13-bin/*/gradle-8.13/bin/gradle)" wrapper --gradle-version 8.13
```

## 4. Build & Verify

```bash
cd android && ./gradlew testDebugUnitTest assembleDebug --no-daemon
```

Expected APK output: `android/app/build/outputs/apk/debug/app-debug.apk`.
