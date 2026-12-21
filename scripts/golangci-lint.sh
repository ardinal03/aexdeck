#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

GOLANGCI_LINT_VERSION="2.15.0"

case "$(uname -m)" in
  x86_64|amd64)
    ARCH="amd64"
    # Official GitHub Release SHA-256 for golangci-lint-2.15.0-linux-amd64.tar.gz
    TARBALL_SHA256="9b7fe6a6bf6334b98decf8d86b11415ea7889afdabdd1959fdce23af2a9ebcea"
    ;;
  aarch64|arm64)
    ARCH="arm64"
    # Official GitHub Release SHA-256 for golangci-lint-2.15.0-linux-arm64.tar.gz
    TARBALL_SHA256="b4d8f17068b35ee6060cc2f69a16fb48740d706fbba81661c318649c114a6998"
    ;;
  *)
    echo "Unsupported architecture for golangci-lint: $(uname -m)" >&2
    exit 1
    ;;
esac

CACHE_DIR="${AEXDECK_CACHE_DIR:-${XDG_CACHE_HOME:-$HOME/.cache}/aexdeck/tools}"
(umask 077 && mkdir -p "$CACHE_DIR")
chmod 0700 "$CACHE_DIR"
LINT_BIN="${CACHE_DIR}/golangci-lint-${GOLANGCI_LINT_VERSION}-linux-${ARCH}"
LINT_BIN_SHA="${LINT_BIN}.sha256"

if [ ! -x "$LINT_BIN" ] || [ ! -f "$LINT_BIN_SHA" ] || ! sha256sum -c "$LINT_BIN_SHA" >/dev/null 2>&1; then
  TMP_DIR="$(mktemp -d "${CACHE_DIR}/golangci-lint.XXXXXX")"
  trap 'rm -rf "$TMP_DIR"' EXIT
  TARBALL="${TMP_DIR}/golangci-lint.tar.gz"
  curl --fail --show-error --silent --location --proto '=https' --tlsv1.2 --retry 3 --retry-delay 2 \
    "https://github.com/golangci/golangci-lint/releases/download/v${GOLANGCI_LINT_VERSION}/golangci-lint-${GOLANGCI_LINT_VERSION}-linux-${ARCH}.tar.gz" \
    -o "$TARBALL"
  printf '%s  %s\n' "$TARBALL_SHA256" "$TARBALL" | sha256sum -c -
  tar -xzf "$TARBALL" -C "$TMP_DIR" --strip-components=1 \
    "golangci-lint-${GOLANGCI_LINT_VERSION}-linux-${ARCH}/golangci-lint"
  chmod 0755 "${TMP_DIR}/golangci-lint"
  mv -f "${TMP_DIR}/golangci-lint" "$LINT_BIN"
  sha256sum "$LINT_BIN" > "${TMP_DIR}/bin.sha256"
  mv -f "${TMP_DIR}/bin.sha256" "$LINT_BIN_SHA"
  rm -rf "$TMP_DIR"
  trap - EXIT
fi

if [ "$#" -eq 0 ]; then
  set -- run ./...
fi

exec "$LINT_BIN" "$@"
