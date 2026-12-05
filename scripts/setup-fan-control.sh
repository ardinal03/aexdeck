#!/bin/bash
set -euo pipefail
export PATH="/usr/sbin:/usr/bin:/sbin:/bin"

# One-time Ubuntu setup for non-root laptop fan Auto/Max control (/sys/class/hwmon/*/pwm*_enable).
if [ "${EUID:-$(id -u)}" -ne 0 ]; then
  echo "Please run with sudo: sudo $0" >&2
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_USER="${SUDO_USER:-}"
HAS_VALID_TARGET_USER=0
if [ -n "$TARGET_USER" ] && [ "$TARGET_USER" != "root" ] && [[ "$TARGET_USER" =~ ^[a-z_][a-z0-9_-]*[$]?$ ]] && id -- "$TARGET_USER" >/dev/null 2>&1; then
  HAS_VALID_TARGET_USER=1
fi

if ! getent group ucp-fan >/dev/null 2>&1; then
  groupadd --system ucp-fan
fi

if [ "$HAS_VALID_TARGET_USER" -eq 1 ]; then
  usermod -aG ucp-fan -- "$TARGET_USER"
fi

SRC_UDEV_RULES="$REPO_ROOT/packaging/60-ubuntu-control-panel-fan.rules"
if [ -f "$SRC_UDEV_RULES" ]; then
  install -D -m 0644 -- "$SRC_UDEV_RULES" /usr/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules
elif [ ! -f /usr/lib/udev/rules.d/60-ubuntu-control-panel-fan.rules ] && [ ! -f /lib/udev/rules.d/60-ubuntu-control-panel-fan.rules ]; then
  echo "Error: missing 60-ubuntu-control-panel-fan.rules in /usr/lib/udev/rules.d/ or /lib/udev/rules.d/." >&2
  exit 1
fi

udevadm control --reload-rules
udevadm trigger --subsystem-match=hwmon

# Apply group/mode (and immediate ACL for the current login session so no logout is required).
FOUND=0
for pwm in /sys/class/hwmon/hwmon*/pwm*_enable; do
  if [ -e "$pwm" ]; then
    FOUND=1
    chgrp ucp-fan -- "$pwm" || true
    chmod 0664 -- "$pwm" || true
    if [ "$HAS_VALID_TARGET_USER" -eq 1 ] && command -v setfacl >/dev/null 2>&1; then
      setfacl -m "u:${TARGET_USER}:rw" -- "$pwm" || true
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
