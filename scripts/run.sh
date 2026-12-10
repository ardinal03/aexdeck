#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build.sh
AEXDECK_DEV=1 exec ./build/aexdeck

