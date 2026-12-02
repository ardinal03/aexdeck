#!/usr/bin/env bash
# ==============================================================================
# Ubuntu Control Panel - System Service Installer
# Installs ubuntu-control-panel.service as a persistent system-level systemd service.
# Requires root privileges (e.g. sudo bash install.sh).
# ==============================================================================

set -e

BOLD='\033[1m'
GREEN='\033[0;32m'
CYAN='\033[0;36m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

if [ "$EUID" -ne 0 ]; then
    echo -e "${RED}[ERROR] Install script must be run as root (e.g. sudo ./install.sh).${NC}"
    exit 1
fi

missing=()
for dependency in go jq systemctl ip loginctl dbus-daemon pactl; do
    if ! command -v "$dependency" >/dev/null 2>&1; then
        missing+=("$dependency")
    fi
done
if ! command -v google-chrome >/dev/null 2>&1 && ! command -v google-chrome-stable >/dev/null 2>&1; then
    missing+=("google-chrome")
fi

if [ "${#missing[@]}" -gt 0 ]; then
    echo -e "${RED}[ERROR] Missing dependencies: ${missing[*]}${NC}"
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
SERVICE_NAME="ubuntu-control-panel.service"
USER_NAME="ubuntu-control-panel"
BIN_TARGET="/usr/bin/ubuntu-control-panel"
UNIT_TARGET="/etc/systemd/system/$SERVICE_NAME"
ETC_DIR="/etc/ubuntu-control-panel"
VAR_DIR="/var/lib/ubuntu-control-panel"

echo -e "${BOLD}==================================================================${NC}"
echo -e "${BOLD}  🚀 UBUNTU CONTROL PANEL - SYSTEM SERVICE INSTALLER              ${NC}"
echo -e "${BOLD}==================================================================${NC}"

# 1. Compile backend binary
echo -e "${CYAN}[INFO]${NC} Compiling backend Go executable..."
cd "$BACKEND_DIR"
if go build -o bin/ubuntu-control-panel cmd/agent/main.go; then
    cp bin/ubuntu-control-panel "$BIN_TARGET"
    chmod 755 "$BIN_TARGET"
    chown root:root "$BIN_TARGET"
    echo -e "${GREEN}[SUCCESS]${NC} Executable installed to $BIN_TARGET"
else
    echo -e "${RED}[ERROR]${NC} Failed to compile backend Go binary!"
    exit 1
fi

# 2. Create system account & group
echo -e "${CYAN}[INFO]${NC} Creating dedicated system user '$USER_NAME'..."
if ! id -u "$USER_NAME" &>/dev/null; then
    useradd -r -s /usr/sbin/nologin -d "$VAR_DIR" -U "$USER_NAME"
    echo -e "${GREEN}[SUCCESS]${NC} System user '$USER_NAME' created."
else
    echo -e "${GREEN}[SUCCESS]${NC} System user '$USER_NAME' already exists."
fi

# 3. Setup directories & permissions
echo -e "${CYAN}[INFO]${NC} Setting up restrictive state and configuration directories..."
mkdir -p "$ETC_DIR" "$VAR_DIR"
chown -R root:"$USER_NAME" "$ETC_DIR"
chmod 750 "$ETC_DIR"

chown -R "$USER_NAME":"$USER_NAME" "$VAR_DIR"
chmod 750 "$VAR_DIR"

# 4. Install systemd unit
echo -e "${CYAN}[INFO]${NC} Installing systemd service unit..."
cp "$BACKEND_DIR/deploy/systemd/ubuntu-control-panel.service" "$UNIT_TARGET"
chmod 644 "$UNIT_TARGET"
chown root:root "$UNIT_TARGET"

LOCAL_IP=$(hostname -I 2>/dev/null | awk '{print $1}')
if [ -z "$LOCAL_IP" ]; then LOCAL_IP=127.0.0.1; fi
mkdir -p /etc/systemd/system/$SERVICE_NAME.d
cat > /etc/systemd/system/$SERVICE_NAME.d/lan.conf <<EOF
[Service]
Environment=UCP_LISTEN_HOST=$LOCAL_IP
Environment=UCP_STATE_DIR=$VAR_DIR
Environment=UCP_CONFIG_DIR=$ETC_DIR
Environment=UCP_MODE=system
EOF
DESKTOP_USER=""
for SESSION_ID in $(loginctl list-sessions --no-legend 2>/dev/null | awk '{print $1}'); do
  if loginctl show-session "$SESSION_ID" --property=Active --value 2>/dev/null | grep -qx yes; then
    DESKTOP_USER=$(loginctl show-session "$SESSION_ID" --property=Name --value 2>/dev/null)
    [ -n "$DESKTOP_USER" ] && break
  fi
done
if [ -n "$DESKTOP_USER" ]; then
  DESKTOP_UID=$(id -u "$DESKTOP_USER")
  cat >> /etc/systemd/system/$SERVICE_NAME.d/lan.conf <<EOF
Environment=XDG_RUNTIME_DIR=/run/user/$DESKTOP_UID
Environment=DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/$DESKTOP_UID/bus
EOF
fi
chmod 0644 /etc/systemd/system/$SERVICE_NAME.d/lan.conf

# 5. UFW Firewall rule
if command -v ufw &>/dev/null; then
    echo -e "${CYAN}[INFO]${NC} Configuring UFW Firewall for port 8080/tcp..."
    ufw allow in on any to "$LOCAL_IP" port 8080 proto tcp comment 'Ubuntu Control Panel Service' 2>/dev/null || true
fi

# 6. Enable and start systemd service
echo -e "${CYAN}[INFO]${NC} Reloading systemd and starting $SERVICE_NAME..."
systemctl daemon-reload
systemctl enable "$SERVICE_NAME"
systemctl restart "$SERVICE_NAME"

sleep 1.5

# 7. Check status and output PIN
if systemctl is-active --quiet "$SERVICE_NAME"; then
    echo -e "${GREEN}[SUCCESS]${NC} $SERVICE_NAME is ACTIVE (running)!"

    PAIRING_PIN=""
    if [ -f "$VAR_DIR/agent.json" ]; then
        PAIRING_PIN=$(jq -r '.pairing_pin // empty' "$VAR_DIR/agent.json" 2>/dev/null || true)
    fi
    if [ -z "$PAIRING_PIN" ]; then
        PAIRING_PIN=$(journalctl -u "$SERVICE_NAME" -n 30 --no-pager 2>/dev/null | grep -oP 'PAIRING PIN: \K\d{6}' | tail -n 1 || true)
    fi

    LOCAL_IP=$(hostname -I 2>/dev/null | awk '{print $1}')
    if [ -z "$LOCAL_IP" ]; then
        LOCAL_IP=$(ip route get 1.1.1.1 2>/dev/null | grep -oP 'src \K\S+' || echo "127.0.0.1")
    fi

    echo ""
    echo -e "${GREEN}${BOLD}==================================================================${NC}"
    echo -e "${GREEN}${BOLD}  SYSTEM SERVICE INSTALLED & STARTED SUCCESSFULLY!               ${NC}"
    echo -e "${GREEN}${BOLD}==================================================================${NC}"
    echo -e "  ${BOLD}Host IP     :${NC} ${CYAN}${BOLD}${LOCAL_IP}${NC}"
    echo -e "  ${BOLD}HTTPS Host  :${NC} ${CYAN}${BOLD}${LOCAL_IP}${NC}"
    echo -e "  ${BOLD}HTTPS Port  :${NC} ${CYAN}${BOLD}8080${NC}"
    echo -e "  ${BOLD}Pairing PIN :${NC} ${YELLOW}${BOLD}${PAIRING_PIN:-'Check journalctl -u ubuntu-control-panel'}${NC}"
    echo -e "  ${BOLD}Status      :${NC} ${GREEN}Active (running)${NC}"
    echo -e "${GREEN}${BOLD}==================================================================${NC}"
else
    echo -e "${RED}[ERROR]${NC} $SERVICE_NAME failed to start! Inspecting logs..."
    journalctl -u "$SERVICE_NAME" -n 20 --no-pager
    exit 1
fi
