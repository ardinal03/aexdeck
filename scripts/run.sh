#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build.sh
UCP_DEV=1 exec ./build/ubuntu-control-panel

