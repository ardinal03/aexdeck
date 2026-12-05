#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${UCP_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
export UCP_VERSION="${VERSION}"

./scripts/build.sh

rm -rf packaging/root
mkdir -p \
  packaging/root/DEBIAN \
  packaging/root/usr/bin \
  packaging/root/usr/share/applications \
  packaging/root/usr/share/ubuntu-control-panel/scripts \
  packaging/root/usr/lib/systemd/user/graphical-session.target.wants \
  packaging/root/lib/udev/rules.d \
  packaging/root/etc/modules-load.d

cp build/ubuntu-control-panel packaging/root/usr/bin/ubuntu-control-panel
chmod 0755 packaging/root/usr/bin/ubuntu-control-panel

cp packaging/ubuntu-control-panel.desktop packaging/root/usr/share/applications/ubuntu-control-panel.desktop
cp packaging/ubuntu-control-panel.service packaging/root/usr/lib/systemd/user/ubuntu-control-panel.service
ln -sf ../ubuntu-control-panel.service packaging/root/usr/lib/systemd/user/graphical-session.target.wants/ubuntu-control-panel.service

cp packaging/60-ubuntu-control-panel-i2c.rules packaging/root/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules
cp packaging/60-ubuntu-control-panel-fan.rules packaging/root/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules
cp packaging/ubuntu-control-panel-i2c.conf packaging/root/etc/modules-load.d/ubuntu-control-panel-i2c.conf

cp scripts/setup-ddcutil.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-ddcutil.sh
cp scripts/setup-bluez-battery.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-bluez-battery.sh
cp scripts/setup-fan-control.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-fan-control.sh

chmod 0644 \
  packaging/root/usr/share/applications/ubuntu-control-panel.desktop \
  packaging/root/usr/lib/systemd/user/ubuntu-control-panel.service \
  packaging/root/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules \
  packaging/root/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules \
  packaging/root/etc/modules-load.d/ubuntu-control-panel-i2c.conf

chmod 0755 \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-ddcutil.sh \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-bluez-battery.sh \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-fan-control.sh

find packaging/root -type d -exec chmod 0755 {} +

cat > packaging/root/DEBIAN/postinst <<'EOF'
#!/bin/sh
set -e
chmod 755 /usr/bin/ubuntu-control-panel
chmod 644 /usr/share/applications/ubuntu-control-panel.desktop
chmod 644 /usr/lib/systemd/user/ubuntu-control-panel.service
chmod 644 /lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules
chmod 644 /lib/udev/rules.d/60-ubuntu-control-panel-fan.rules
chmod 644 /etc/modules-load.d/ubuntu-control-panel-i2c.conf
# Clean up legacy pre-1.2.0 XDG autostart entry when upgrading to systemd --user.
rm -f /etc/xdg/autostart/ubuntu-control-panel.desktop
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database -q /usr/share/applications || true
fi
if ! getent group i2c >/dev/null 2>&1; then
  groupadd --system i2c || true
fi
if ! getent group ucp-fan >/dev/null 2>&1; then
  groupadd --system ucp-fan || true
fi
if command -v modprobe >/dev/null 2>&1; then
  modprobe i2c-dev || true
fi
if command -v udevadm >/dev/null 2>&1; then
  udevadm control --reload-rules || true
  udevadm trigger --subsystem-match=i2c-dev || true
  udevadm trigger --subsystem-match=hwmon || true
fi
# Never launch a GTK user-session daemon as root during dpkg configure.
rm -f /run/ubuntu-control-panel.was-running
echo "Ubuntu Control Panel installed. Start now with: systemctl --user daemon-reload && systemctl --user enable --now ubuntu-control-panel.service"
exit 0
EOF

cat > packaging/root/DEBIAN/prerm <<'EOF'
#!/bin/sh
set -e
# Gracefully stop any running instances during package removal or upgrade.
if pgrep -x ubuntu-control-panel >/dev/null 2>&1; then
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

ARCH=$(dpkg --print-architecture)
sed \
  -e "s/^Version: .*/Version: ${VERSION}/" \
  -e "s/^Architecture: .*/Architecture: ${ARCH}/" \
  packaging/debian/control > packaging/root/DEBIAN/control

mkdir -p dist
DEB_PATH="dist/ubuntu-control-panel_${VERSION}_${ARCH}.deb"
dpkg-deb --root-owner-group --build packaging/root "${DEB_PATH}"
echo "Built package: ${DEB_PATH}"
