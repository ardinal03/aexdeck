#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
CGO_ENABLED=1 go build -trimpath -ldflags "-s -w" -o build/ubuntu-control-panel ./cmd/ubuntu-control-panel

