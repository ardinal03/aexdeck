#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

SKIP_ANDROID=0
if [ "${1:-}" = "--skip-android" ]; then
  SKIP_ANDROID=1
fi

echo "==> 1. Checking version alignment across control, Gradle, and CHANGELOG"
CTRL_VER="$(sed -n 's/^Version: //p' packaging/debian/control | head -n1 | tr -d '[:space:]')"
GRADLE_VER="$(sed -n 's/.*aexdeckVersionName.*?: "\([^"]*\)".*/\1/p' android/app/build.gradle.kts | head -n1 | tr -d '[:space:]')"
echo "    packaging/debian/control : $CTRL_VER"
echo "    android/app/build.gradle : $GRADLE_VER"
if [ -z "$CTRL_VER" ] || [ "$CTRL_VER" != "$GRADLE_VER" ]; then
  echo "ERROR: Version mismatch between packaging/debian/control ($CTRL_VER) and android/app/build.gradle.kts ($GRADLE_VER)" >&2
  exit 1
fi
if ! grep -q "^## \[$CTRL_VER\]" CHANGELOG.md; then
  echo "ERROR: CHANGELOG.md is missing section header '## [$CTRL_VER]'" >&2
  exit 1
fi

echo "==> 2. Running Go vet, race tests, and .deb packaging"
go vet ./...
go test -race ./...
./scripts/package.sh
./build/aexdeck --version

DEB_FILE="dist/aexdeck_${CTRL_VER}_$(dpkg --print-architecture).deb"
test -f "$DEB_FILE"
CONTENTS="$(dpkg-deb --contents "$DEB_FILE")"
for required in \
  "./usr/bin/aexdeck" \
  "./usr/share/icons/hicolor/scalable/apps/aexdeck.svg" \
  "./usr/share/icons/hicolor/256x256/apps/aexdeck.png" \
  "./usr/lib/systemd/user/aexdeck.service" \
  "./usr/lib/systemd/user/graphical-session.target.wants/aexdeck.service" \
  "./usr/share/aexdeck/scripts/setup-ddcutil.sh" \
  "./usr/share/aexdeck/scripts/setup-bluez-battery.sh" \
  "./usr/share/aexdeck/scripts/setup-fan-control.sh" \
  "./usr/share/aexdeck/scripts/setup-quick-focus.sh" \
  "./usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/metadata.json" \
  "./usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js" \
  "./usr/lib/udev/rules.d/60-aexdeck-i2c.rules" \
  "./usr/lib/udev/rules.d/60-aexdeck-fan.rules" \
  "./usr/lib/modules-load.d/aexdeck-i2c.conf"; do
  echo "$CONTENTS" | grep -Fq "$required" || {
    echo "ERROR: .deb missing required entry: $required" >&2
    exit 1
  }
done
echo "    .deb verified: $DEB_FILE"

if [ "$SKIP_ANDROID" -eq 0 ]; then
  echo "==> 3. Running Android unit tests, Lint, and R8 assembleRelease"
  (cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon)
else
  echo "==> 3. Skipping Android Gradle verification (--skip-android)"
fi

echo "OK: Release preflight passed for v${CTRL_VER}."
