#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build

VERSION="${UCP_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z.+~-]+$ ]]; then
  echo "Invalid VERSION: ${VERSION}" >&2
  exit 1
fi
COMMIT="$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
BUILD_DATE="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

LDFLAGS="-s -w -X ubuntu-control-panel/internal/buildinfo.Version=${VERSION} -X ubuntu-control-panel/internal/buildinfo.Commit=${COMMIT} -X ubuntu-control-panel/internal/buildinfo.BuildDate=${BUILD_DATE}"

CGO_ENABLED=1 go build -trimpath -ldflags "${LDFLAGS}" -o build/ubuntu-control-panel ./cmd/ubuntu-control-panel
