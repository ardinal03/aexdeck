#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build.sh
rm -rf packaging/root
mkdir -p packaging/root/DEBIAN packaging/root/usr/bin packaging/root/usr/share/applications packaging/root/etc/xdg/autostart
cp build/ubuntu-control-panel packaging/root/usr/bin/ubuntu-control-panel
chmod 0755 packaging/root/usr/bin/ubuntu-control-panel
cp packaging/ubuntu-control-panel.desktop packaging/root/usr/share/applications/ubuntu-control-panel.desktop
cp packaging/ubuntu-control-panel-autostart.desktop packaging/root/etc/xdg/autostart/ubuntu-control-panel.desktop
cat > packaging/root/DEBIAN/postinst <<'EOF'
#!/bin/sh
set -e
chmod 755 /usr/bin/ubuntu-control-panel
chmod 644 /usr/share/applications/ubuntu-control-panel.desktop
chmod 644 /etc/xdg/autostart/ubuntu-control-panel.desktop
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database -q /usr/share/applications || true
fi
if [ "${1:-}" = configure ] && [ -f /run/ubuntu-control-panel.was-running ]; then
  rm -f /run/ubuntu-control-panel.was-running
  nohup /usr/bin/ubuntu-control-panel >/dev/null 2>&1 </dev/null &
fi
exit 0
EOF
cat > packaging/root/DEBIAN/prerm <<'EOF'
#!/bin/sh
set -e
# Stop the instance for both removal and upgrade, then postinst restarts only upgrades.
if pgrep -x ubuntu-control-panel >/dev/null 2>&1; then
  if [ "${1:-}" = upgrade ] || [ "${1:-}" = remove ]; then
    : > /run/ubuntu-control-panel.was-running
  fi
  pkill -TERM -x ubuntu-control-panel || true
  i=0
  while pgrep -x ubuntu-control-panel >/dev/null 2>&1 && [ "$i" -lt 20 ]; do
    sleep 0.1
    i=$((i + 1))
  done
fi
exit 0
EOF
chmod 755 packaging/root/DEBIAN/postinst packaging/root/DEBIAN/prerm
cp packaging/debian/control packaging/root/DEBIAN/control
mkdir -p dist
VERSION=$(sed -n 's/^Version: //p' packaging/root/DEBIAN/control)
ARCH=$(dpkg --print-architecture)
dpkg-deb --build packaging/root "dist/ubuntu-control-panel_${VERSION}_${ARCH}.deb"