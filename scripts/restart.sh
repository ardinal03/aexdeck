#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build.sh

BIN_PATH="$PWD/build/ubuntu-control-panel"
ESCAPED_BIN="$(printf '%s' "$BIN_PATH" | sed 's/[][\.^$*+?(){}|\\]/\\&/g')"
PATTERN="^(${ESCAPED_BIN}|\\./build/ubuntu-control-panel)([[:space:]]|\$)"

mapfile -t PIDS < <(pgrep -u "$UID" -f "$PATTERN" || true)
if [ "${#PIDS[@]}" -gt 0 ]; then
  for pid in "${PIDS[@]}"; do
    kill -TERM "$pid" 2>/dev/null || true
  done
  for ((i = 0; i < 20; i++)); do
    if ! pgrep -u "$UID" -f "$PATTERN" >/dev/null 2>&1; then
      break
    fi
    sleep 0.1
  done
fi

LOG_DIR="${XDG_RUNTIME_DIR:-$HOME/.local/state/ubuntu-control-panel-dev}"
(umask 077 && mkdir -p "$LOG_DIR")
LOG_FILE="${LOG_DIR}/ubuntu-control-panel-dev.log"
(
  umask 077
  rm -f -- "$LOG_FILE"
  UCP_DEV=1 nohup "$BIN_PATH" </dev/null >"$LOG_FILE" 2>&1 &
)
