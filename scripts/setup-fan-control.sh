#!/usr/bin/env bash
set -euo pipefail

# One-time Ubuntu setup for non-root laptop fan Auto/Max control (/sys/class/hwmon/*/pwm*_enable).
if [ "${EUID:-$(id -u)}" -ne 0 ]; then
  echo "Please run with sudo: sudo $0" >&2
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_USER="${SUDO_USER:-}"

if ! getent group ucp-fan >/dev/null 2>&1; then
  groupadd --system ucp-fan
fi

if [ -n "$TARGET_USER" ] && id "$TARGET_USER" >/dev/null 2>&1; then
  usermod -aG ucp-fan "$TARGET_USER"
fi

install -m 0644 \
  "$REPO_ROOT/packaging/60-ubuntu-control-panel-fan.rules" \
  /lib/udev/rules.d/60-ubuntu-control-panel-fan.rules

udevadm control --reload-rules
udevadm trigger --subsystem-match=hwmon

# Apply group/mode (and immediate ACL for the current login session so no logout is required).
FOUND=0
for pwm in /sys/class/hwmon/hwmon*/pwm*_enable; do
  if [ -e "$pwm" ]; then
    FOUND=1
    chgrp ucp-fan "$pwm" || true
    chmod 0664 "$pwm" || true
    if [ -n "$TARGET_USER" ] && command -v setfacl >/dev/null 2>&1; then
      setfacl -m "u:${TARGET_USER}:rw" "$pwm" || true
    fi
  fi
done

echo "Fan control setup complete."
if [ "$FOUND" -eq 1 ]; then
  echo "Configured pwm*_enable attributes:"
  ls -la /sys/class/hwmon/hwmon*/pwm*_enable 2>/dev/null || true
else
  echo "Warning: No /sys/class/hwmon/hwmon*/pwm*_enable attributes detected right now."
fi
echo "Note: Group membership takes effect across reboots; current desktop session access was applied immediately when setfacl is available."
