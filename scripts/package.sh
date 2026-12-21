#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${AEXDECK_VERSION:-$(sed -n 's/^Version: //p' packaging/debian/control | head -n1)}"
VERSION="${VERSION#v}"
if [[ ! "$VERSION" =~ ^[0-9A-Za-z.+~-]+$ ]]; then
  echo "Invalid VERSION: ${VERSION}" >&2
  exit 1
fi
# Map first SemVer prerelease hyphen to Debian '~' so 2.2.0~rc.1 < 2.2.0 in dpkg.
DEB_VERSION="${VERSION/-/~}"
export AEXDECK_VERSION="${VERSION}"

./scripts/build.sh

ARCH=$(dpkg --print-architecture)
mkdir -p dist

rm -rf packaging/root packaging/root-ext-*

# ==============================================================================
# 1. Core Package: aexdeck (Platform + Apps, Audio, Media, Lock Screen)
# ==============================================================================
mkdir -p \
  packaging/root/DEBIAN \
  packaging/root/usr/bin \
  packaging/root/usr/lib/aexdeck/extensions \
  packaging/root/usr/share/applications \
  packaging/root/usr/share/icons/hicolor/scalable/apps \
  packaging/root/usr/share/icons/hicolor/48x48/apps \
  packaging/root/usr/share/icons/hicolor/64x64/apps \
  packaging/root/usr/share/icons/hicolor/128x128/apps \
  packaging/root/usr/share/icons/hicolor/256x256/apps \
  packaging/root/usr/lib/systemd/user

cp build/aexdeck packaging/root/usr/bin/aexdeck
chmod 0755 packaging/root/usr/bin/aexdeck

cp packaging/aexdeck.desktop packaging/root/usr/share/applications/aexdeck.desktop
cp packaging/icons/aexdeck.svg packaging/root/usr/share/icons/hicolor/scalable/apps/aexdeck.svg
for sz in 48x48 64x64 128x128 256x256; do
  cp "packaging/icons/hicolor/${sz}/apps/aexdeck.png" \
    "packaging/root/usr/share/icons/hicolor/${sz}/apps/aexdeck.png"
done
cp packaging/aexdeck.service packaging/root/usr/lib/systemd/user/aexdeck.service

chmod 0644 \
  packaging/root/usr/share/applications/aexdeck.desktop \
  packaging/root/usr/share/icons/hicolor/scalable/apps/aexdeck.svg \
  packaging/root/usr/share/icons/hicolor/48x48/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/64x64/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/128x128/apps/aexdeck.png \
  packaging/root/usr/share/icons/hicolor/256x256/apps/aexdeck.png \
  packaging/root/usr/lib/systemd/user/aexdeck.service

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
    # Never launch a GTK user-session daemon as root during dpkg configure.
    rm -f /run/aexdeck.was-running
    echo "AEXDeck installed. Launch from your Applications menu or run 'aexdeck'. Optional login auto-start: systemctl --user daemon-reload && systemctl --user enable --now aexdeck.service"
    ;;
esac
exit 0
EOF

cat > packaging/root/DEBIAN/prerm <<'EOF'
#!/bin/sh
set -e
stop_by_exe() {
  target="$1"
  pids=""
  for exe in /proc/[0-9]*/exe; do
    [ -L "$exe" ] || continue
    dest="$(readlink "$exe" 2>/dev/null || true)"
    case "$dest" in
      "$target"|"$target (deleted)")
        pid="${exe#/proc/}"
        pid="${pid%/exe}"
        pids="${pids} ${pid}"
        ;;
    esac
  done
  if [ -n "$pids" ]; then
    # shellcheck disable=SC2086
    kill -TERM $pids 2>/dev/null || true
    i=0
    while [ "$i" -lt 20 ]; do
      alive=0
      for pid in $pids; do
        if kill -0 "$pid" 2>/dev/null; then
          alive=1
          break
        fi
      done
      [ "$alive" -eq 0 ] && break
      sleep 0.1
      i=$((i + 1))
    done
  fi
}
case "$1" in
  remove|upgrade|deconfigure)
    # Gracefully stop any running packaged daemon instances (whether invoked as 'aexdeck' or '/usr/bin/aexdeck').
    stop_by_exe "/usr/bin/aexdeck"
    ;;
esac
exit 0
EOF

cat > packaging/root/DEBIAN/postrm <<'EOF'
#!/bin/sh
set -e
case "$1" in
  remove|purge|upgrade|disappear)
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

sed \
  -e "s/^Version: .*/Version: ${DEB_VERSION}/" \
  -e "s/^Architecture: .*/Architecture: ${ARCH}/" \
  packaging/debian/control > packaging/root/DEBIAN/control
chmod 0644 packaging/root/DEBIAN/control

DEB_PATH="dist/aexdeck_${DEB_VERSION}_${ARCH}.deb"
dpkg-deb --root-owner-group --build packaging/root "${DEB_PATH}"
echo "Built package: ${DEB_PATH}"

# ==============================================================================
# Helper for Pluggable Extension Packages
# ==============================================================================
prepare_ext_root() {
  local id="$1"
  local root="packaging/root-ext-${id}"
  mkdir -p "${root}/DEBIAN" "${root}/usr/lib/aexdeck/extensions/${id}"
  cp "build/extensions/${id}/aexdeck-ext-${id}" "${root}/usr/lib/aexdeck/extensions/${id}/aexdeck-ext-${id}"
  cp "build/extensions/${id}/manifest.json" "${root}/usr/lib/aexdeck/extensions/${id}/manifest.json"
  chmod 0755 "${root}/usr/lib/aexdeck/extensions/${id}/aexdeck-ext-${id}"
  chmod 0644 "${root}/usr/lib/aexdeck/extensions/${id}/manifest.json"

  cat > "${root}/DEBIAN/prerm" <<EOF
#!/bin/sh
set -e
stop_ext_by_exe() {
  target="/usr/lib/aexdeck/extensions/${id}/aexdeck-ext-${id}"
  pids=""
  for exe in /proc/[0-9]*/exe; do
    [ -L "\$exe" ] || continue
    dest="\$(readlink "\$exe" 2>/dev/null || true)"
    case "\$dest" in
      "\$target"|"\$target (deleted)")
        pid="\${exe#/proc/}"
        pid="\${pid%/exe}"
        pids="\${pids} \${pid}"
        ;;
    esac
  done
  if [ -n "\$pids" ]; then
    # shellcheck disable=SC2086
    kill -TERM \$pids 2>/dev/null || true
    i=0
    while [ "\$i" -lt 20 ]; do
      alive=0
      for pid in \$pids; do
        if kill -0 "\$pid" 2>/dev/null; then
          alive=1
          break
        fi
      done
      [ "\$alive" -eq 0 ] && break
      sleep 0.1
      i=\$((i + 1))
    done
  fi
}
case "\$1" in
  remove|upgrade|deconfigure)
    stop_ext_by_exe
    ;;
esac
exit 0
EOF
  chmod 0755 "${root}/DEBIAN/prerm"
}

write_ext_control() {
  local root="$1"
  local pkg="$2"
  local recommends="$3"
  local short_desc="$4"
  local long_desc="$5"
  local replaces_monolith="${6:-}"
  {
    printf 'Package: %s\n' "${pkg}"
    printf 'Version: %s\n' "${DEB_VERSION}"
    printf 'Section: utils\n'
    printf 'Priority: optional\n'
    printf 'Architecture: %s\n' "${ARCH}"
    printf 'Depends: aexdeck (= %s)\n' "${DEB_VERSION}"
    if [ "${replaces_monolith}" = "yes" ] && dpkg --compare-versions "${DEB_VERSION}" gt "2.1.0"; then
      printf 'Breaks: aexdeck (<= 2.1.0)\n'
      printf 'Replaces: aexdeck (<= 2.1.0)\n'
    fi
    if [ -n "${recommends}" ]; then
      printf 'Recommends: %s\n' "${recommends}"
    fi
    printf 'Maintainer: ardinal03 <ardinal.arif.s@gmail.com>\n'
    printf 'Homepage: https://github.com/ardinal03/aexdeck\n'
    printf 'Description: %s\n' "${short_desc}"
    printf ' %s\n' "${long_desc}"
  } > "${root}/DEBIAN/control"
  chmod 0644 "${root}/DEBIAN/control"
}

finalize_ext_deb() {
  local id="$1"
  local root="packaging/root-ext-${id}"
  find "${root}" -type d -exec chmod 0755 {} +
  local deb="dist/aexdeck-ext-${id}_${DEB_VERSION}_${ARCH}.deb"
  dpkg-deb --root-owner-group --build "${root}" "${deb}"
  echo "Built package: ${deb}"
}

# ==============================================================================
# 2. Extension: aexdeck-ext-quickfocus
# ==============================================================================
prepare_ext_root "quickfocus"
QF_ROOT="packaging/root-ext-quickfocus"
mkdir -p \
  "${QF_ROOT}/usr/share/aexdeck/scripts" \
  "${QF_ROOT}/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev"
cp scripts/setup-quick-focus.sh "${QF_ROOT}/usr/share/aexdeck/scripts/setup-quick-focus.sh"
cp packaging/gnome-shell-extension/aexdeck-bridge@aexdeck.dev/metadata.json \
  "${QF_ROOT}/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/metadata.json"
cp packaging/gnome-shell-extension/aexdeck-bridge@aexdeck.dev/extension.js \
  "${QF_ROOT}/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js"
chmod 0755 "${QF_ROOT}/usr/share/aexdeck/scripts/setup-quick-focus.sh"
chmod 0644 \
  "${QF_ROOT}/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/metadata.json" \
  "${QF_ROOT}/usr/share/gnome-shell/extensions/aexdeck-bridge@aexdeck.dev/extension.js"
write_ext_control "${QF_ROOT}" "aexdeck-ext-quickfocus" "" \
  "AEXDeck Quick Focus Extension (GNOME Window Switcher)" \
  "Pluggable out-of-process Quick Focus extension for AEXDeck, including the aexdeck-bridge@aexdeck.dev GNOME Shell extension and setup helper." \
  "yes"
cat > "${QF_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    echo "AEXDeck Quick Focus extension installed."
    echo "Enable the GNOME Shell bridge once with: /usr/share/aexdeck/scripts/setup-quick-focus.sh"
    echo "If AEXDeck is already running, click 'Rescan' in the Extensions tab."
    ;;
esac
exit 0
EOF
chmod 0755 "${QF_ROOT}/DEBIAN/postinst"
finalize_ext_deb "quickfocus"

# ==============================================================================
# 3. Extension: aexdeck-ext-notifications
# ==============================================================================
prepare_ext_root "notifications"
NT_ROOT="packaging/root-ext-notifications"
write_ext_control "${NT_ROOT}" "aexdeck-ext-notifications" "" \
  "AEXDeck Notification Mirroring Extension" \
  "Pluggable out-of-process desktop notification mirroring extension for AEXDeck."
cat > "${NT_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    echo "AEXDeck Notification Mirroring extension installed."
    echo "If AEXDeck is already running, click 'Rescan' in the Extensions tab."
    ;;
esac
exit 0
EOF
chmod 0755 "${NT_ROOT}/DEBIAN/postinst"
finalize_ext_deb "notifications"

# ==============================================================================
# 4. Extension: aexdeck-ext-display
# ==============================================================================
prepare_ext_root "display"
DP_ROOT="packaging/root-ext-display"
mkdir -p \
  "${DP_ROOT}/usr/lib/udev/rules.d" \
  "${DP_ROOT}/usr/lib/modules-load.d" \
  "${DP_ROOT}/usr/share/aexdeck/scripts"
cp packaging/60-aexdeck-i2c.rules "${DP_ROOT}/usr/lib/udev/rules.d/60-aexdeck-i2c.rules"
cp packaging/aexdeck-i2c.conf "${DP_ROOT}/usr/lib/modules-load.d/aexdeck-i2c.conf"
cp scripts/setup-ddcutil.sh "${DP_ROOT}/usr/share/aexdeck/scripts/setup-ddcutil.sh"
chmod 0644 \
  "${DP_ROOT}/usr/lib/udev/rules.d/60-aexdeck-i2c.rules" \
  "${DP_ROOT}/usr/lib/modules-load.d/aexdeck-i2c.conf"
chmod 0755 "${DP_ROOT}/usr/share/aexdeck/scripts/setup-ddcutil.sh"
write_ext_control "${DP_ROOT}" "aexdeck-ext-display" "ddcutil" \
  "AEXDeck Display & Night Light Extension" \
  "Pluggable out-of-process multi-monitor brightness (Mutter, DDC/CI, gamma) and GNOME Night Light extension for AEXDeck." \
  "yes"
cat > "${DP_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    if ! getent group i2c >/dev/null 2>&1; then
      groupadd --system i2c || true
    fi
    if command -v modprobe >/dev/null 2>&1; then
      modprobe i2c-dev || true
    fi
    if command -v udevadm >/dev/null 2>&1; then
      udevadm control --reload-rules || true
      udevadm trigger --subsystem-match=i2c-dev || true
    fi
    echo "AEXDeck Display extension installed. If AEXDeck is running, click 'Rescan' in the Extensions tab."
    ;;
esac
exit 0
EOF
cat > "${DP_ROOT}/DEBIAN/postrm" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  remove|purge|upgrade|disappear)
    if command -v udevadm >/dev/null 2>&1; then
      udevadm control --reload-rules || true
    fi
    ;;
esac
exit 0
EOF
chmod 0755 "${DP_ROOT}/DEBIAN/postinst" "${DP_ROOT}/DEBIAN/postrm"
finalize_ext_deb "display"

# ==============================================================================
# 5. Extension: aexdeck-ext-power
# ==============================================================================
prepare_ext_root "power"
PW_ROOT="packaging/root-ext-power"
mkdir -p \
  "${PW_ROOT}/usr/lib/udev/rules.d" \
  "${PW_ROOT}/usr/share/aexdeck/scripts"
cp packaging/60-aexdeck-fan.rules "${PW_ROOT}/usr/lib/udev/rules.d/60-aexdeck-fan.rules"
cp scripts/setup-fan-control.sh "${PW_ROOT}/usr/share/aexdeck/scripts/setup-fan-control.sh"
chmod 0644 "${PW_ROOT}/usr/lib/udev/rules.d/60-aexdeck-fan.rules"
chmod 0755 "${PW_ROOT}/usr/share/aexdeck/scripts/setup-fan-control.sh"
write_ext_control "${PW_ROOT}" "aexdeck-ext-power" "" \
  "AEXDeck Power, Fan Boost & System Resources Extension" \
  "Pluggable out-of-process GNOME Power Profiles, hwmon fan boost, thermal telemetry, system resources, and power actions extension for AEXDeck." \
  "yes"
cat > "${PW_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    if ! getent group aexdeck-fan >/dev/null 2>&1; then
      groupadd --system aexdeck-fan || true
    fi
    if command -v udevadm >/dev/null 2>&1; then
      udevadm control --reload-rules || true
      udevadm trigger --subsystem-match=hwmon || true
    fi
    echo "AEXDeck Power extension installed. Optional Fan Boost setup: sudo /usr/share/aexdeck/scripts/setup-fan-control.sh"
    ;;
esac
exit 0
EOF
cat > "${PW_ROOT}/DEBIAN/postrm" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  remove|purge|upgrade|disappear)
    if command -v udevadm >/dev/null 2>&1; then
      udevadm control --reload-rules || true
    fi
    ;;
esac
exit 0
EOF
chmod 0755 "${PW_ROOT}/DEBIAN/postinst" "${PW_ROOT}/DEBIAN/postrm"
finalize_ext_deb "power"

# ==============================================================================
# 6. Extension: aexdeck-ext-battery
# ==============================================================================
prepare_ext_root "battery"
BT_ROOT="packaging/root-ext-battery"
mkdir -p "${BT_ROOT}/usr/share/aexdeck/scripts"
cp scripts/setup-bluez-battery.sh "${BT_ROOT}/usr/share/aexdeck/scripts/setup-bluez-battery.sh"
chmod 0755 "${BT_ROOT}/usr/share/aexdeck/scripts/setup-bluez-battery.sh"
write_ext_control "${BT_ROOT}" "aexdeck-ext-battery" "bluez" \
  "AEXDeck Battery & Peripherals Extension" \
  "Pluggable out-of-process UPower, BlueZ, and Samsung Galaxy Buds battery monitoring extension for AEXDeck." \
  "yes"
cat > "${BT_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    echo "AEXDeck Battery extension installed. Optional BlueZ Experimental setup: sudo /usr/share/aexdeck/scripts/setup-bluez-battery.sh"
    ;;
esac
exit 0
EOF
chmod 0755 "${BT_ROOT}/DEBIAN/postinst"
finalize_ext_deb "battery"

# ==============================================================================
# 7. Extension: aexdeck-ext-web
# ==============================================================================
prepare_ext_root "web"
WB_ROOT="packaging/root-ext-web"
write_ext_control "${WB_ROOT}" "aexdeck-ext-web" "" \
  "AEXDeck Web Links & Chrome Profiles Extension" \
  "Pluggable out-of-process bookmarked web links and Google Chrome profile launcher extension for AEXDeck."
cat > "${WB_ROOT}/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
case "$1" in
  configure)
    echo "AEXDeck Web Links extension installed. If AEXDeck is running, click 'Rescan' in the Extensions tab."
    ;;
esac
exit 0
EOF
chmod 0755 "${WB_ROOT}/DEBIAN/postinst"
finalize_ext_deb "web"

# ==============================================================================
# 8. Meta-Package: aexdeck-extensions (Installs Core + all 6 official extensions)
# ==============================================================================
META_ROOT="packaging/root-ext-meta"
mkdir -p "${META_ROOT}/DEBIAN"
cat > "${META_ROOT}/DEBIAN/control" <<EOF
Package: aexdeck-extensions
Version: ${DEB_VERSION}
Section: metapackages
Priority: optional
Architecture: all
Depends: aexdeck (= ${DEB_VERSION}), aexdeck-ext-quickfocus (= ${DEB_VERSION}), aexdeck-ext-notifications (= ${DEB_VERSION}), aexdeck-ext-display (= ${DEB_VERSION}), aexdeck-ext-power (= ${DEB_VERSION}), aexdeck-ext-battery (= ${DEB_VERSION}), aexdeck-ext-web (= ${DEB_VERSION})
Maintainer: ardinal03 <ardinal.arif.s@gmail.com>
Homepage: https://github.com/ardinal03/aexdeck
Description: AEXDeck Official Extensions Bundle (Metapackage)
 Installs AEXDeck Core together with all six official pluggable extensions:
 Quick Focus, Notification Mirroring, Display & Night Light, Power/Fan/Resources,
 Battery & Peripherals, and Web Links & Chrome Profiles.
EOF
chmod 0644 "${META_ROOT}/DEBIAN/control"
find "${META_ROOT}" -type d -exec chmod 0755 {} +
META_DEB="dist/aexdeck-extensions_${DEB_VERSION}_all.deb"
dpkg-deb --root-owner-group --build "${META_ROOT}" "${META_DEB}"
echo "Built package: ${META_DEB}"
