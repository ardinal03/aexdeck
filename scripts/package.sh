#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${UCP_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z.+~-]+$ ]]; then
  echo "Invalid VERSION: ${VERSION}" >&2
  exit 1
fi
export UCP_VERSION="${VERSION}"

./scripts/build.sh

rm -rf packaging/root
mkdir -p \
  packaging/root/DEBIAN \
  packaging/root/usr/bin \
  packaging/root/usr/share/applications \
  packaging/root/usr/share/icons/hicolor/scalable/apps \
  packaging/root/usr/share/icons/hicolor/48x48/apps \
  packaging/root/usr/share/icons/hicolor/64x64/apps \
  packaging/root/usr/share/icons/hicolor/128x128/apps \
  packaging/root/usr/share/icons/hicolor/256x256/apps \
  packaging/root/usr/share/ubuntu-control-panel/scripts \
  packaging/root/usr/lib/systemd/user/graphical-session.target.wants \
  packaging/root/usr/lib/udev/rules.d \
  packaging/root/usr/lib/modules-load.d

cp build/ubuntu-control-panel packaging/root/usr/bin/ubuntu-control-panel
chmod 0755 packaging/root/usr/bin/ubuntu-control-panel

cp packaging/ubuntu-control-panel.desktop packaging/root/usr/share/applications/ubuntu-control-panel.desktop
cp packaging/icons/ubuntu-control-panel.svg packaging/root/usr/share/icons/hicolor/scalable/apps/ubuntu-control-panel.svg
for sz in 48x48 64x64 128x128 256x256; do
  cp "packaging/icons/hicolor/${sz}/apps/ubuntu-control-panel.png" \
    "packaging/root/usr/share/icons/hicolor/${sz}/apps/ubuntu-control-panel.png"
done
cp packaging/ubuntu-control-panel.service packaging/root/usr/lib/systemd/user/ubuntu-control-panel.service
ln -sf ../ubuntu-control-panel.service packaging/root/usr/lib/systemd/user/graphical-session.target.wants/ubuntu-control-panel.service

cp packaging/60-ubuntu-control-panel-i2c.rules packaging/root/usr/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules
cp packaging/60-ubuntu-control-panel-fan.rules packaging/root/usr/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules
cp packaging/ubuntu-control-panel-i2c.conf packaging/root/usr/lib/modules-load.d/ubuntu-control-panel-i2c.conf

cp scripts/setup-ddcutil.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-ddcutil.sh
cp scripts/setup-bluez-battery.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-bluez-battery.sh
cp scripts/setup-fan-control.sh packaging/root/usr/share/ubuntu-control-panel/scripts/setup-fan-control.sh

chmod 0644 \
  packaging/root/usr/share/applications/ubuntu-control-panel.desktop \
  packaging/root/usr/share/icons/hicolor/scalable/apps/ubuntu-control-panel.svg \
  packaging/root/usr/share/icons/hicolor/48x48/apps/ubuntu-control-panel.png \
  packaging/root/usr/share/icons/hicolor/64x64/apps/ubuntu-control-panel.png \
  packaging/root/usr/share/icons/hicolor/128x128/apps/ubuntu-control-panel.png \
  packaging/root/usr/share/icons/hicolor/256x256/apps/ubuntu-control-panel.png \
  packaging/root/usr/lib/systemd/user/ubuntu-control-panel.service \
  packaging/root/usr/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules \
  packaging/root/usr/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules \
  packaging/root/usr/lib/modules-load.d/ubuntu-control-panel-i2c.conf

chmod 0755 \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-ddcutil.sh \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-bluez-battery.sh \
  packaging/root/usr/share/ubuntu-control-panel/scripts/setup-fan-control.sh

find packaging/root -type d -exec chmod 0755 {} +

cat > packaging/root/DEBIAN/postinst <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    # Clean up legacy pre-1.0.0 XDG autostart entry when upgrading to systemd --user.
    rm -f /etc/xdg/autostart/ubuntu-control-panel.desktop
    if command -v update-desktop-database >/dev/null 2>&1; then
      update-desktop-database -q /usr/share/applications || true
    fi
    if command -v gtk-update-icon-cache >/dev/null 2>&1; then
      gtk-update-icon-cache -f -t -q /usr/share/icons/hicolor || true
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
    ;;
esac
exit 0
EOF

cat > packaging/root/DEBIAN/prerm <<'EOF'
#!/bin/sh
set -e
case "$1" in
  remove|upgrade|deconfigure)
    # Gracefully stop any running packaged daemon instances during package removal or upgrade.
    if command -v pgrep >/dev/null 2>&1 && command -v pkill >/dev/null 2>&1; then
      if pgrep -f '^/usr/bin/ubuntu-control-panel([[:space:]]|$)' >/dev/null 2>&1; then
        pkill -TERM -f '^/usr/bin/ubuntu-control-panel([[:space:]]|$)' || true
        i=0
        while pgrep -f '^/usr/bin/ubuntu-control-panel([[:space:]]|$)' >/dev/null 2>&1 && [ "$i" -lt 20 ]; do
          sleep 0.1
          i=$((i + 1))
        done
      fi
    fi
    ;;
esac
exit 0
EOF

cat > packaging/root/DEBIAN/postrm <<'EOF'
#!/bin/sh
set -e
case "$1" in
  remove|purge|upgrade|disappear)
    if command -v udevadm >/dev/null 2>&1; then
      udevadm control --reload-rules || true
    fi
    if command -v update-desktop-database >/dev/null 2>&1; then
      update-desktop-database -q /usr/share/applications || true
    fi
    if command -v gtk-update-icon-cache >/dev/null 2>&1; then
      gtk-update-icon-cache -f -t -q /usr/share/icons/hicolor || true
    fi
    ;;
esac
exit 0
EOF

chmod 0755 \
  packaging/root/DEBIAN/postinst \
  packaging/root/DEBIAN/prerm \
  packaging/root/DEBIAN/postrm

ARCH=$(dpkg --print-architecture)
sed \
  -e "s/^Version: .*/Version: ${VERSION}/" \
  -e "s/^Architecture: .*/Architecture: ${ARCH}/" \
  packaging/debian/control > packaging/root/DEBIAN/control
chmod 0644 packaging/root/DEBIAN/control

mkdir -p dist
DEB_PATH="dist/ubuntu-control-panel_${VERSION}_${ARCH}.deb"
dpkg-deb --root-owner-group --build packaging/root "${DEB_PATH}"
echo "Built package: ${DEB_PATH}"
