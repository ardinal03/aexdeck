#!/usr/bin/env bash
# ==============================================================================
# Ubuntu Control Panel - System Service Uninstaller
# Stops, disables, and removes ubuntu-control-panel.service.
# Requires root privileges (e.g. sudo bash uninstall.sh [--purge]).
# ==============================================================================

set -e

BOLD='\033[1m'
GREEN='\033[0;32m'
CYAN='\033[0;36m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

if [ "$EUID" -ne 0 ]; then
    echo -e "${RED}[ERROR] Uninstall script must be run as root (e.g. sudo ./uninstall.sh).${NC}"
    exit 1
fi

SERVICE_NAME="ubuntu-control-panel.service"
USER_NAME="ubuntu-control-panel"
BIN_TARGET="/usr/bin/ubuntu-control-panel"
UNIT_TARGET="/etc/systemd/system/$SERVICE_NAME"
ETC_DIR="/etc/ubuntu-control-panel"
VAR_DIR="/var/lib/ubuntu-control-panel"

PURGE=false
if [ "$1" == "--purge" ]; then
    PURGE=true
fi

echo -e "${BOLD}==================================================================${NC}"
echo -e "${BOLD}  🗑️ UBUNTU CONTROL PANEL - SYSTEM SERVICE UNINSTALLER            ${NC}"
echo -e "${BOLD}==================================================================${NC}"

# 1. Stop and disable service
if systemctl list-unit-files | grep -q "$SERVICE_NAME"; then
    echo -e "${CYAN}[INFO]${NC} Stopping and disabling $SERVICE_NAME..."
    systemctl stop "$SERVICE_NAME" 2>/dev/null || true
    systemctl disable "$SERVICE_NAME" 2>/dev/null || true
fi

# 2. Remove systemd unit drop-in and unit file
rm -rf "/etc/systemd/system/$SERVICE_NAME.d"
if [ -f "$UNIT_TARGET" ]; then
    echo -e "${CYAN}[INFO]${NC} Removing systemd unit file..."
    rm -f "$UNIT_TARGET"
    systemctl daemon-reload
fi

# 3. Remove binary
if [ -f "$BIN_TARGET" ]; then
    echo -e "${CYAN}[INFO]${NC} Removing executable $BIN_TARGET..."
    rm -f "$BIN_TARGET"
fi

# 4. Handle persistent data
if [ "$PURGE" = true ]; then
    echo -e "${YELLOW}[WARN] Purging configuration and state directories...${NC}"
    rm -rf "$ETC_DIR" "$VAR_DIR"
    if id -u "$USER_NAME" &>/dev/null; then
        userdel "$USER_NAME" 2>/dev/null || true
    fi
    echo -e "${GREEN}[SUCCESS]${NC} Configuration and state purged completely."
else
    echo -e "${CYAN}[INFO]${NC} Persistent state retained at $VAR_DIR (use --purge to delete)."
fi

echo -e "${GREEN}[SUCCESS]${NC} Ubuntu Control Panel system service successfully uninstalled."
