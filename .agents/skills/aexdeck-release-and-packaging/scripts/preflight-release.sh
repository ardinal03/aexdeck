#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

SKIP_ANDROID=0
if [ "${1:-}" = "--skip-android" ]; then
  SKIP_ANDROID=1
fi

echo "==> 1. Checking version alignment across control, manifests, Gradle, and CHANGELOG"
CTRL_VER="$(sed -n 's/^Version: //p' packaging/debian/control | head -n1 | tr -d '[:space:]')"
GRADLE_VER="$(sed -n 's/.*aexdeckVersionName.*?: "\([^"]*\)".*/\1/p' android/app/build.gradle.kts | head -n1 | tr -d '[:space:]')"
echo "    packaging/debian/control : $CTRL_VER"
echo "    android/app/build.gradle : $GRADLE_VER"
if [ -z "$CTRL_VER" ] || [ "$CTRL_VER" != "$GRADLE_VER" ]; then
  echo "ERROR: Version mismatch between packaging/debian/control ($CTRL_VER) and android/app/build.gradle.kts ($GRADLE_VER)" >&2
  exit 1
fi
for ext in quickfocus notifications display power battery web; do
  MANIFEST_VER="$(sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "extensions/${ext}/manifest.json" | head -n1 | tr -d '[:space:]')"
  if [ "$MANIFEST_VER" != "$CTRL_VER" ]; then
    echo "ERROR: Version mismatch in extensions/${ext}/manifest.json ($MANIFEST_VER != $CTRL_VER)" >&2
    exit 1
  fi
done
if ! grep -q "^## \[$CTRL_VER\]" CHANGELOG.md; then
  echo "ERROR: CHANGELOG.md is missing section header '## [$CTRL_VER]'" >&2
  exit 1
fi

echo "==> 2. Running Go vet, race tests, and split .deb packaging"
go vet ./...
go test -race ./...
umask 0002
./scripts/package.sh
./build/aexdeck --version

ARCH="$(dpkg --print-architecture)"
DEB_VER="${CTRL_VER/-/~}"
DEB_FILE="dist/aexdeck_${DEB_VER}_${ARCH}.deb"
test -f "$DEB_FILE"
CONTENTS="$(dpkg-deb --contents "$DEB_FILE")"
for required in \
  "./usr/bin/aexdeck" \
  "./usr/lib/aexdeck/extensions/" \
  "./usr/share/icons/hicolor/scalable/apps/aexdeck.svg" \
  "./usr/share/icons/hicolor/256x256/apps/aexdeck.png" \
  "./usr/lib/systemd/user/aexdeck.service"; do
  echo "$CONTENTS" | grep -Fq "$required" || {
    echo "ERROR: core .deb missing required entry: $required" >&2
    exit 1
  }
done
for forbidden in \
  "graphical-session.target.wants" \
  "aexdeck-bridge@aexdeck.dev" \
  "60-aexdeck-i2c.rules" \
  "60-aexdeck-fan.rules" \
  "setup-bluez-battery.sh"; do
  if echo "$CONTENTS" | grep -Fq "$forbidden"; then
    echo "ERROR: core .deb must NOT contain: $forbidden" >&2
    exit 1
  fi
done
echo "    core .deb verified: $DEB_FILE"

for ext in quickfocus notifications display power battery web; do
  EXT_DEB="dist/aexdeck-ext-${ext}_${DEB_VER}_${ARCH}.deb"
  test -f "$EXT_DEB"
  EXT_CONTENTS="$(dpkg-deb --contents "$EXT_DEB")"
  echo "$EXT_CONTENTS" | grep -Fq "./usr/lib/aexdeck/extensions/${ext}/manifest.json"
  echo "$EXT_CONTENTS" | grep -Fq "./usr/lib/aexdeck/extensions/${ext}/aexdeck-ext-${ext}"
  if echo "$EXT_CONTENTS" | grep -E '^[d-][rwx-]{4}w|^[d-][rwx-]{7}w' | grep -Fq "./usr/lib/aexdeck/extensions"; then
    echo "ERROR: $EXT_DEB has group/world-writable path under /usr/lib/aexdeck/extensions" >&2
    exit 1
  fi
done

dpkg-deb --contents "dist/aexdeck-ext-quickfocus_${DEB_VER}_${ARCH}.deb" | grep -Fq "./usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js"
dpkg-deb --contents "dist/aexdeck-ext-display_${DEB_VER}_${ARCH}.deb" | grep -Fq "./usr/lib/udev/rules.d/60-aexdeck-i2c.rules"
dpkg-deb --contents "dist/aexdeck-ext-power_${DEB_VER}_${ARCH}.deb" | grep -Fq "./usr/lib/udev/rules.d/60-aexdeck-fan.rules"
dpkg-deb --contents "dist/aexdeck-ext-battery_${DEB_VER}_${ARCH}.deb" | grep -Fq "./usr/share/aexdeck/scripts/setup-bluez-battery.sh"

META_DEB="dist/aexdeck-extensions_${DEB_VER}_all.deb"
test -f "$META_DEB"
dpkg-deb --info "$META_DEB" | grep -Fq "aexdeck-ext-web"

if dpkg --compare-versions "$DEB_VER" gt "2.1.0"; then
  for ext in quickfocus display power battery; do
    EXT_DEB="dist/aexdeck-ext-${ext}_${DEB_VER}_${ARCH}.deb"
    dpkg-deb --info "$EXT_DEB" | grep -Fq "Breaks: aexdeck (<= 2.1.0)"
    dpkg-deb --info "$EXT_DEB" | grep -Fq "Replaces: aexdeck (<= 2.1.0)"
  done
fi
echo "    all 8 .deb packages verified"

if [ "$SKIP_ANDROID" -eq 0 ]; then
  echo "==> 3. Running Android unit tests, Lint, and R8 assembleRelease"
  (cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon)
else
  echo "==> 3. Skipping Android Gradle verification (--skip-android)"
fi

echo "OK: Release preflight passed for v${CTRL_VER}."
