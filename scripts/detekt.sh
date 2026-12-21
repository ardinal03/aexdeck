#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

DETEKT_VERSION="1.23.8"
# Official Maven Central SHA-256 for detekt-cli-1.23.8-all.jar
DETEKT_SHA256="3afe89a11120303c73c9bdda3d8fe558dd9070a6937d27819ddc04b275381245"

CACHE_DIR="${AEXDECK_CACHE_DIR:-${XDG_CACHE_HOME:-$HOME/.cache}/aexdeck/tools}"
(umask 077 && mkdir -p "$CACHE_DIR")
chmod 0700 "$CACHE_DIR"
DETEKT_JAR="${CACHE_DIR}/detekt-cli-${DETEKT_VERSION}-all.jar"

if [ ! -f "$DETEKT_JAR" ] || ! printf '%s  %s\n' "$DETEKT_SHA256" "$DETEKT_JAR" | sha256sum -c - >/dev/null 2>&1; then
  TMP_JAR="$(mktemp "${CACHE_DIR}/detekt-cli.XXXXXX.jar")"
  trap 'rm -f "$TMP_JAR"' EXIT
  DOWNLOADED=0
  for URL in \
    "https://github.com/detekt/detekt/releases/download/v${DETEKT_VERSION}/detekt-cli-${DETEKT_VERSION}-all.jar" \
    "https://repo1.maven.org/maven2/io/gitlab/arturbosch/detekt/detekt-cli/${DETEKT_VERSION}/detekt-cli-${DETEKT_VERSION}-all.jar"; do
    if curl --fail --show-error --silent --location --proto '=https' --tlsv1.2 --retry 3 --retry-delay 2 "$URL" -o "$TMP_JAR" &&
      printf '%s  %s\n' "$DETEKT_SHA256" "$TMP_JAR" | sha256sum -c -; then
      DOWNLOADED=1
      break
    fi
  done
  if [ "$DOWNLOADED" -ne 1 ]; then
    echo "Error: failed to download and verify detekt-cli ${DETEKT_VERSION}" >&2
    exit 1
  fi
  mv -f "$TMP_JAR" "$DETEKT_JAR"
  trap - EXIT
fi

exec java -jar "$DETEKT_JAR" \
  --input android/app/src/main/java,android/app/src/test/java \
  --config android/config/detekt/detekt.yml \
  --build-upon-default-config \
  "$@"
