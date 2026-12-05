#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

echo "=== Running Processes ==="
pgrep -af "ubuntu-control-panel" || echo "none running"

echo ""
echo "=== Listening Ports (8443/8444 prod, 18443/18444 dev) ==="
ss -tulnp 2>/dev/null | grep -E ":(8443|8444|9443|18443|18444|19443)\b" || echo "no UCP ports listening"

echo ""
echo "=== Systemd User Unit ==="
echo "enabled: $(systemctl --user is-enabled ubuntu-control-panel.service 2>/dev/null || true)"
echo "active : $(systemctl --user is-active ubuntu-control-panel.service 2>/dev/null || true)"

echo ""
echo "=== Host Doctor ==="
if [ -x build/ubuntu-control-panel ]; then
  ./build/ubuntu-control-panel doctor || true
elif command -v ubuntu-control-panel >/dev/null 2>&1; then
  ubuntu-control-panel doctor || true
else
  echo "binary not built yet; run ./scripts/build.sh first"
fi
