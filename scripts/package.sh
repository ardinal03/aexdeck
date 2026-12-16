#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${AEXDECK_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z.+~-]+$ ]]; then
  echo "Invalid VERSION: ${VERSION}" >&2
  exit 1
fi
export AEXDECK_VERSION="${VERSION}"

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
  packaging/root/usr/share/aexdeck/scripts \
  packaging/root/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev \
  packaging/root/usr/lib/systemd/user/graphical-session.target.wants \
  packaging/root/usr/lib/udev/rules.d \
  packaging/root/usr/lib/modules-load.d

cp build/aexdeck packaging/root/usr/bin/aexdeck
chmod 0755 packaging/root/usr/bin/aexdeck

cp packaging/aexdeck.desktop packaging/root/usr/share/applications/aexdeck.desktop
cp packaging/icons/aexdeck.svg packaging/root/usr/share/icons/hicolor/scalable/apps/aexdeck.svg
for sz in 48x48 64x64 128x128 256x256; do
  cp "packaging/icons/hicolor/${sz}/apps/aexdeck.png" \
    "packaging/root/usr/share/icons/hicolor/${sz}/apps/aexdeck.png"
done
cp packaging/aexdeck.service packaging/root/usr/lib/systemd/user/aexdeck.service
ln -sf ../aexdeck.service packaging/root/usr/lib/systemd/user/graphical-session.target.wants/aexdeck.service

cp packaging/60-aexdeck-i2c.rules packaging/root/usr/lib/udev/rules.d/60-aexdeck-i2c.rules
cp packaging/60-aexdeck-fan.rules packaging/root/usr/lib/udev/rules.d/60-aexdeck-fan.rules
cp packaging/aexdeck-i2c.conf packaging/root/usr/lib/modules-load.d/aexdeck-i2c.conf

cp scripts/setup-ddcutil.sh packaging/root/usr/share/aexdeck/scripts/setup-ddcutil.sh
cp scripts/setup-bluez-battery.sh packaging/root/usr/share/aexdeck/scripts/setup-bluez-battery.sh
cp scripts/setup-fan-control.sh packaging/root/usr/share/aexdeck/scripts/setup-fan-control.sh
cp scripts/setup-quick-focus.sh packaging/root/usr/share/aexdeck/scripts/setup-quick-focus.sh
cp packaging/gnome-shell-extension/aexdeck-bridge@aexdeck.dev/metadata.json \
  packaging/root/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/metadata.json
cp packaging/gnome-shell-extension/aexdeck-bridge@aexdeck.dev/extension.js \
  packaging/root/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js

chmod 0644 \
  packaging/root/usr/share/applications/aexdeck.desktop \
  packaging/root/usr/share/icons/hicolor/scalable/apps/aexdeck.svg \
  packaging/root/usr/share/icons/hicolor/48x48/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/64x64/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/128x128/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/256x256/apps/aexdeck.png \
  packaging/root/usr/lib/systemd/user/aexdeck.service \
  packaging/root/usr/lib/udev/rules.d/60-aexdeck-i2c.rules \
  packaging/root/usr/lib/udev/rules.d/60-aexdeck-fan.rules \
  packaging/root/usr/lib/modules-load.d/aexdeck-i2c.conf \
  packaging/root/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/metadata.json \
  packaging/root/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js

chmod 0755 \
  packaging/root/usr/share/aexdeck/scripts/setup-ddcutil.sh \
  packaging/root/usr/share/aexdeck/scripts/setup-bluez-battery.sh \
  packaging/root/usr/share/aexdeck/scripts/setup-fan-control.sh \
  packaging/root/usr/share/aexdeck/scripts/setup-quick-focus.sh

find packaging/root -type d -exec chmod 0755 {} +

cat > packaging/root/DEBIAN/postinst <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    # Clean up legacy pre-1.0.0 XDG autostart entry when upgrading to systemd --user.
    rm -f /etc/xdg/autostart/aexdeck.desktop
    if command -v update-desktop-database >/dev/null 2>&1; then
      update-desktop-database -q /usr/share/applications || true
    fi
    if command -v gtk-update-icon-cache >/dev/null 2>&1; then
      gtk-update-icon-cache -f -t -q /usr/share/icons/hicolor || true
    fi
    if ! getent group i2c >/dev/null 2>&1; then
      groupadd --system i2c || true
    fi
    if ! getent group aexdeck-fan >/dev/null 2>&1; then
      groupadd --system aexdeck-fan || true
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
    rm -f /run/aexdeck.was-running
    echo "AEXDeck installed. Start now with: systemctl --user daemon-reload && systemctl --user enable --now aexdeck.service"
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
      if pgrep -f '^/usr/bin/aexdeck([[:space:]]|$)' >/dev/null 2>&1; then
        pkill -TERM -f '^/usr/bin/aexdeck([[:space:]]|$)' || true
        i=0
        while pgrep -f '^/usr/bin/aexdeck([[:space:]]|$)' >/dev/null 2>&1 && [ "$i" -lt 20 ]; do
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
DEB_PATH="dist/aexdeck_${VERSION}_${ARCH}.deb"
dpkg-deb --root-owner-group --build packaging/root "${DEB_PATH}"
echo "Built package: ${DEB_PATH}"
