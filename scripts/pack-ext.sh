#!/usr/bin/env bash
set -euo pipefail

# Package an AEXDeck extension directory into a reproducible .aexext (tar.gz) bundle.
# Automatically bundles the matching zero-dependency Python/Node SDK if needed.
# Usage: ./scripts/pack-ext.sh <extension-dir> [output-dir]

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
  echo "Usage: $0 <extension-dir> [output-dir]" >&2
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EXT_DIR="$(cd "$1" && pwd)"
OUT_DIR="${2:-$(pwd)/dist}"

if [ ! -f "${EXT_DIR}/manifest.json" ]; then
  echo "ERROR: manifest.json not found in ${EXT_DIR}" >&2
  exit 1
fi

if [ -n "$(find "${EXT_DIR}" -type l -print -quit)" ]; then
  echo "ERROR: symlinks are forbidden inside AEXDeck extension bundles (${EXT_DIR})" >&2
  exit 1
fi

ID="$(sed -n 's/.*"id"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "${EXT_DIR}/manifest.json" | head -n1 | tr -d '[:space:]')"
VERSION="$(sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "${EXT_DIR}/manifest.json" | head -n1 | tr -d '[:space:]')"
RUNTIME="$(sed -n 's/.*"runtime"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "${EXT_DIR}/manifest.json" | head -n1 | tr -d '[:space:]')"
if [ -z "$ID" ] || [ -z "$VERSION" ]; then
  echo "ERROR: failed to read id/version from ${EXT_DIR}/manifest.json" >&2
  exit 1
fi

STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGE_DIR"' EXIT
cp -a "${EXT_DIR}/." "${STAGE_DIR}/"

if [ "${RUNTIME}" = "python3" ] && [ ! -f "${STAGE_DIR}/aexdeck_ext.py" ] && [ -f "${REPO_ROOT}/sdk/python/aexdeck_ext.py" ]; then
  cp "${REPO_ROOT}/sdk/python/aexdeck_ext.py" "${STAGE_DIR}/aexdeck_ext.py"
  chmod 0644 "${STAGE_DIR}/aexdeck_ext.py"
fi
if [ "${RUNTIME}" = "node" ] && [ ! -f "${STAGE_DIR}/aexdeck-ext.mjs" ] && [ -f "${REPO_ROOT}/sdk/node/aexdeck-ext.mjs" ]; then
  cp "${REPO_ROOT}/sdk/node/aexdeck-ext.mjs" "${STAGE_DIR}/aexdeck-ext.mjs"
  chmod 0644 "${STAGE_DIR}/aexdeck-ext.mjs"
fi

# Strip group/world write bits so the unpacked extension satisfies AEXDeck strict scanner mode checks.
find "${STAGE_DIR}" -type d -exec chmod 0755 {} +
find "${STAGE_DIR}" -type f -exec chmod go-w {} +

mkdir -p "${OUT_DIR}"
BUNDLE="${OUT_DIR}/${ID}-${VERSION}.aexext"

tar \
  --sort=name \
  --owner=0 --group=0 --numeric-owner \
  --exclude='__pycache__' \
  --exclude='*.pyc' \
  --exclude='.git*' \
  --exclude='.DS_Store' \
  -C "${STAGE_DIR}" \
  -czf "${BUNDLE}" .

SHA="$(sha256sum "${BUNDLE}" | awk '{print $1}')"
echo "Packed: ${BUNDLE}"
echo "SHA256: ${SHA}"
