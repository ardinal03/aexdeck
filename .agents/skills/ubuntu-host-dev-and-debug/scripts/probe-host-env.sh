#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

echo "=== Running Processes ==="
pgrep -af "aexdeck" || echo "none running"

echo ""
echo "=== Listening Ports (8443/8444 prod, 18443/18444 dev) ==="
ss -tulnp 2>/dev/null | grep -E ":(8443|8444|9443|18443|18444|19443)\b" || echo "no AEXDeck ports listening"

echo ""
echo "=== Systemd User Unit ==="
echo "enabled: $(systemctl --user is-enabled aexdeck.service 2>/dev/null || true)"
echo "active : $(systemctl --user is-active aexdeck.service 2>/dev/null || true)"

echo ""
echo "=== Host Doctor ==="
if [ -x build/aexdeck ]; then
  ./build/aexdeck doctor || true
elif command -v aexdeck >/dev/null 2>&1; then
  aexdeck doctor || true
else
  echo "binary not built yet; run ./scripts/build.sh first"
fi
