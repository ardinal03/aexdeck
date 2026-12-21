#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build

VERSION="${AEXDECK_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z.+~-]+$ ]]; then
  echo "Invalid VERSION: ${VERSION}" >&2
  exit 1
fi
COMMIT="$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
BUILD_DATE="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

LDFLAGS="-s -w -X aexdeck/internal/buildinfo.Version=${VERSION} -X aexdeck/internal/buildinfo.Commit=${COMMIT} -X aexdeck/internal/buildinfo.BuildDate=${BUILD_DATE}"

CGO_ENABLED=1 go build -trimpath -ldflags "${LDFLAGS}" -o build/aexdeck ./cmd/aexdeck

mkdir -p build/extensions
chmod 0755 build/extensions

for ext in quickfocus notifications display power battery web; do
  EXT_OUT="build/extensions/${ext}"
  mkdir -p "${EXT_OUT}"
  CGO_ENABLED=1 go build -trimpath -ldflags "${LDFLAGS}" -o "${EXT_OUT}/aexdeck-ext-${ext}" "./extensions/${ext}"
  sed "s/\"version\": \"[^\"]*\"/\"version\": \"${VERSION}\"/" "extensions/${ext}/manifest.json" > "${EXT_OUT}/manifest.json"
  chmod 0755 "${EXT_OUT}" "${EXT_OUT}/aexdeck-ext-${ext}"
  chmod 0644 "${EXT_OUT}/manifest.json"
done
