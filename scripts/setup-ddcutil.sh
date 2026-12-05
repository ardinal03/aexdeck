#!/bin/bash
set -euo pipefail
export PATH="/usr/sbin:/usr/bin:/sbin:/bin"

# One-time Ubuntu setup for non-root external monitor brightness control (DDC/CI via ddcutil).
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

if ! command -v ddcutil >/dev/null 2>&1; then
  echo "Installing ddcutil..."
  DEBIAN_FRONTEND=noninteractive apt-get update
  DEBIAN_FRONTEND=noninteractive apt-get install -y ddcutil
fi

if ! getent group i2c >/dev/null 2>&1; then
  groupadd --system i2c
fi

if [ "$HAS_VALID_TARGET_USER" -eq 1 ]; then
  usermod -aG i2c -- "$TARGET_USER"
fi

SRC_MODULES_CONF="$REPO_ROOT/packaging/ubuntu-control-panel-i2c.conf"
SRC_UDEV_RULES="$REPO_ROOT/packaging/60-ubuntu-control-panel-i2c.rules"

if [ -f "$SRC_MODULES_CONF" ]; then
  install -D -m 0644 -- "$SRC_MODULES_CONF" /usr/lib/modules-load.d/ubuntu-control-panel-i2c.conf
elif [ ! -f /usr/lib/modules-load.d/ubuntu-control-panel-i2c.conf ] && [ ! -f /etc/modules-load.d/ubuntu-control-panel-i2c.conf ]; then
  echo "Error: missing ubuntu-control-panel-i2c.conf in /usr/lib/modules-load.d/ or /etc/modules-load.d/." >&2
  exit 1
fi

if [ -f "$SRC_UDEV_RULES" ]; then
  install -D -m 0644 -- "$SRC_UDEV_RULES" /usr/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules
elif [ ! -f /usr/lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules ] && [ ! -f /lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules ]; then
  echo "Error: missing 60-ubuntu-control-panel-i2c.rules in /usr/lib/udev/rules.d/ or /lib/udev/rules.d/." >&2
  exit 1
fi

modprobe i2c-dev || true
udevadm control --reload-rules
udevadm trigger --subsystem-match=i2c-dev

echo "DDC/CI setup complete. Checking /dev/i2c-* permissions:"
shopt -s nullglob
I2C_DEVS=(/dev/i2c-*)
if [ "${#I2C_DEVS[@]}" -gt 0 ]; then
  ls -la -- "${I2C_DEVS[@]:0:5}" || true
fi
echo "You can now test with: ddcutil detect"
