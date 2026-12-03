#!/usr/bin/env bash
set -euo pipefail

# One-time Ubuntu setup for non-root external monitor brightness control (DDC/CI via ddcutil).
if [ "${EUID:-$(id -u)}" -ne 0 ]; then
  echo "Please run with sudo: sudo $0" >&2
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

if ! command -v ddcutil >/dev/null 2>&1; then
  echo "Installing ddcutil..."
  apt-get update
  apt-get install -y ddcutil
fi

if ! getent group i2c >/dev/null 2>&1; then
  groupadd --system i2c
fi

if [ -n "${SUDO_USER:-}" ] && id "$SUDO_USER" >/dev/null 2>&1; then
  usermod -aG i2c "$SUDO_USER"
fi

install -m 0644 \
  "$REPO_ROOT/packaging/ubuntu-control-panel-i2c.conf" \
  /etc/modules-load.d/ubuntu-control-panel-i2c.conf

install -m 0644 \
  "$REPO_ROOT/packaging/60-ubuntu-control-panel-i2c.rules" \
  /lib/udev/rules.d/60-ubuntu-control-panel-i2c.rules

modprobe i2c-dev || true
udevadm control --reload-rules
udevadm trigger --subsystem-match=i2c-dev

echo "DDC/CI setup complete. Checking /dev/i2c-* permissions:"
ls -la /dev/i2c-* 2>/dev/null | head -n 5 || true
echo "You can now test with: ddcutil detect"
