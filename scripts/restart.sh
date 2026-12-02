#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build.sh
for pid in $(pgrep -u "$UID" -f 'build/ubuntu-control-panel' || true); do kill -TERM "$pid" 2>/dev/null || true; done
UCP_DEV=1 nohup ./build/ubuntu-control-panel >/tmp/ubuntu-control-panel-dev.log 2>&1 &

