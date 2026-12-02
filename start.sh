#!/usr/bin/env bash
# ==============================================================================
# Ubuntu Control Panel - Automated Setup & Launcher Script
# Supports persistent systemd system service management & unprivileged user mode.
# ==============================================================================

set -e

# Terminal Colors
BOLD='\033[1m'
GREEN='\033[0;32m'
CYAN='\033[0;36m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m' # No Color

# Paths
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$SCRIPT_DIR"
BACKEND_DIR="$PROJECT_ROOT/backend"
SYSTEM_SERVICE_NAME="ubuntu-control-panel.service"
USER_SERVICE_NAME="ubuntu-control-panel.service"

CONFIG_DIR="$HOME/.config/ubuntu-control-panel"
USER_STATE_DIR="$HOME/.local/state/ubuntu-control-panel"
VAR_LIB_DIR="/var/lib/ubuntu-control-panel"
SYSTEMD_USER_DIR="$HOME/.config/systemd/user"
SERVICE_FILE="$SYSTEMD_USER_DIR/$USER_SERVICE_NAME"
DESKTOP_DIR="$HOME/Desktop"
DESKTOP_APPS_DIR="$HOME/.local/share/applications"

log_info() {
    echo -e "${CYAN}[INFO]${NC} $1"
}

log_success() {
    echo -e "${GREEN}[SUCCESS]${NC} $1"
}

log_warn() {
    echo -e "${YELLOW}[WARN]${NC} $1"
}

log_error() {
    echo -e "${RED}[ERROR]${NC} $1"
}

is_system_service_active() {
    systemctl is-active --quiet "$SYSTEM_SERVICE_NAME" 2>/dev/null
}

is_system_service_installed() {
    systemctl list-unit-files "$SYSTEM_SERVICE_NAME" 2>/dev/null | grep -q "$SYSTEM_SERVICE_NAME"
}

COMMAND="${1:-run}"
shift 1 2>/dev/null || true

case "$COMMAND" in
    install)
        log_info "Menjalankan Pemasangan Layanan Sistem Systemd (ubuntu-control-panel.service)..."
        if [ "$EUID" -eq 0 ]; then
            bash "$BACKEND_DIR/scripts/install.sh" "$@"
        elif command -v pkexec &>/dev/null && { [ -n "${DISPLAY:-}" ] || [ -n "${WAYLAND_DISPLAY:-}" ]; }; then
            pkexec bash "$BACKEND_DIR/scripts/install.sh" "$@"
        else
            sudo bash "$BACKEND_DIR/scripts/install.sh" "$@"
        fi
        exit 0
        ;;
    uninstall)
        log_info "Menjalankan Penghapusan Layanan Sistem Systemd..."
        if [ "$EUID" -eq 0 ]; then
            bash "$BACKEND_DIR/scripts/uninstall.sh" "$@"
        elif command -v pkexec &>/dev/null && { [ -n "${DISPLAY:-}" ] || [ -n "${WAYLAND_DISPLAY:-}" ]; }; then
            pkexec bash "$BACKEND_DIR/scripts/uninstall.sh" "$@"
        else
            sudo bash "$BACKEND_DIR/scripts/uninstall.sh" "$@"
        fi
        exit 0
        ;;

    status)
        log_info "Memeriksa status layanan Ubuntu Control Panel..."
        if is_system_service_installed; then
            systemctl status "$SYSTEM_SERVICE_NAME" || true
        else
            systemctl --user status "$USER_SERVICE_NAME" || true
        fi
        exit 0
        ;;
    logs)
        log_info "Menampilkan log layanan (Tekan Ctrl+C untuk keluar)..."
        if is_system_service_installed; then
            journalctl -u "$SYSTEM_SERVICE_NAME" -n 50 -f
        else
            journalctl --user -u "$USER_SERVICE_NAME" -n 50 -f
        fi
        exit 0
        ;;
    stop)
        log_info "Menghentikan layanan Ubuntu Control Panel..."
        if is_system_service_installed; then
            if [ "$EUID" -eq 0 ]; then
                systemctl stop "$SYSTEM_SERVICE_NAME"
            elif command -v pkexec &>/dev/null; then
                pkexec systemctl stop "$SYSTEM_SERVICE_NAME"
            else
                sudo systemctl stop "$SYSTEM_SERVICE_NAME"
            fi
        else
            systemctl --user stop "$USER_SERVICE_NAME"
        fi
        log_success "Layanan dihentikan."
        exit 0
        ;;
    restart)
        log_info "Merestart layanan Ubuntu Control Panel..."
        if is_system_service_installed; then
            if [ "$EUID" -eq 0 ]; then
                systemctl restart "$SYSTEM_SERVICE_NAME"
            elif command -v pkexec &>/dev/null; then
                pkexec systemctl restart "$SYSTEM_SERVICE_NAME"
            else
                sudo systemctl restart "$SYSTEM_SERVICE_NAME"
            fi
        else
            systemctl --user stop "$USER_SERVICE_NAME" 2>/dev/null || true
            sleep 0.5
            systemctl --user restart "$USER_SERVICE_NAME"
        fi
        log_success "Layanan berhasil direstart."
        sleep 1
        exit 0
        ;;
    test)
        log_info "Menjalankan Pengujian Integrasi API..."
        bash "$BACKEND_DIR/scripts/test_api.sh"
        exit 0
        ;;
    help|--help|-h)
        echo -e "${BOLD}Ubuntu Control Panel Management Script${NC}"
        echo "Penggunaan:"
        echo "  ./start.sh          : Jalankan setup penuh, build, dan tampilkan status"
        echo "  ./start.sh install  : Pasang layanan sistemd tingkat sistem (ubuntu-control-panel.service)"
        echo "  ./start.sh uninstall: Hapus layanan sistemd tingkat sistem"
        echo "  ./start.sh status   : Cek status layanan systemd"
        echo "  ./start.sh logs     : Lihat log real-time daemon"
        echo "  ./start.sh restart  : Restart daemon agent"
        echo "  ./start.sh stop     : Hentikan daemon agent"
        echo "  ./start.sh test     : Jalankan skrip pengujian API"
        exit 0
        ;;
    run|setup)
        ;;
    *)
        log_warn "Argumen tidak dikenal: $COMMAND. Menjalankan mode default (setup & run)..."
        ;;
esac

echo -e "${BOLD}==================================================================${NC}"
echo -e "${BOLD}       🚀 UBUNTU CONTROL PANEL - AUTOMATED SETUP & LAUNCHER       ${NC}"
echo -e "${BOLD}==================================================================${NC}"

# ------------------------------------------------------------------------------
# Dependensi Sistem
# ------------------------------------------------------------------------------
log_info "Memeriksa dependensi sistem..."

MISSING_PKGS=()
if ! command -v go &>/dev/null; then MISSING_PKGS+=("golang-go"); fi
if ! command -v pactl &>/dev/null; then MISSING_PKGS+=("pulseaudio-utils"); fi
if ! command -v jq &>/dev/null; then MISSING_PKGS+=("jq"); fi
if ! command -v curl &>/dev/null; then MISSING_PKGS+=("curl"); fi

if [ ${#MISSING_PKGS[@]} -gt 0 ]; then
    log_warn "Catatan: Perkakas pendukung belum terinstall: ${MISSING_PKGS[*]}"
else
    log_success "Semua perkakas terinstall dengan baik (go, pactl, jq, curl)."
fi

# ------------------------------------------------------------------------------
# UFW Firewall Rule
# ------------------------------------------------------------------------------
log_info "Memeriksa aturan UFW Firewall untuk port 8080/tcp..."
LOCAL_IP=$(hostname -I 2>/dev/null | awk '{print $1}')
if [ -z "$LOCAL_IP" ]; then LOCAL_IP=127.0.0.1; fi
if command -v pkexec &>/dev/null && [ -n "$DISPLAY" -o -n "$WAYLAND_DISPLAY" ]; then
    pkexec ufw allow in on any to "$LOCAL_IP" port 8080 proto tcp comment 'Ubuntu Control Panel Agent' 2>/dev/null || true
elif command -v ufw &>/dev/null && [ "$EUID" -eq 0 ]; then
    ufw allow in on any to "$LOCAL_IP" port 8080 proto tcp comment 'Ubuntu Control Panel Agent' 2>/dev/null || true
fi

# ------------------------------------------------------------------------------
# Kompilasi Backend Go Agent
# ------------------------------------------------------------------------------
log_info "Kompilasi backend Go Agent..."
mkdir -p "$BACKEND_DIR/bin"
cd "$BACKEND_DIR"
if go build -o bin/ubuntu-control-panel cmd/agent/main.go; then
    chmod +x bin/ubuntu-control-panel
    log_success "Binary backend dikompilasi ke: backend/bin/ubuntu-control-panel"
else
    log_error "Gagal kompilasi Go backend agent!"
    exit 1
fi
cd "$PROJECT_ROOT"

# ------------------------------------------------------------------------------
# Konfigurasi Systemd Service (Sistem vs User Mode)
# ------------------------------------------------------------------------------
if is_system_service_installed; then
    log_info "Layanan sistem ($SYSTEM_SERVICE_NAME) terdeteksi."
    if [ "$EUID" -eq 0 ]; then
        cp "$BACKEND_DIR/bin/ubuntu-control-panel" /usr/bin/ubuntu-control-panel
        systemctl daemon-reload
        systemctl restart "$SYSTEM_SERVICE_NAME"
    elif command -v pkexec &>/dev/null; then
        pkexec cp "$BACKEND_DIR/bin/ubuntu-control-panel" /usr/bin/ubuntu-control-panel
        pkexec systemctl restart "$SYSTEM_SERVICE_NAME" 2>/dev/null || true
    fi
    log_success "Layanan sistem systemd ($SYSTEM_SERVICE_NAME) berhasil direstart!"
else
    log_info "Mengatur layanan systemd user daemon ($USER_SERVICE_NAME)..."
    mkdir -p "$SYSTEMD_USER_DIR"

    cat <<EOF > "$SERVICE_FILE"
[Unit]
Description=Ubuntu Control Panel Agent Daemon
After=network.target sound.target

[Service]
Type=simple
ExecStart=$BACKEND_DIR/bin/ubuntu-control-panel
WorkingDirectory=$BACKEND_DIR
Restart=on-failure
RestartSec=3
Environment=PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
Environment=UCP_MODE=user
Environment=UCP_STATE_DIR=%h/.local/state/ubuntu-control-panel
Environment=UCP_CONFIG_DIR=%h/.config/ubuntu-control-panel
Environment=XDG_RUNTIME_DIR=/run/user/%U
Environment=DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/%U/bus

[Install]
WantedBy=default.target
EOF

    systemctl --user daemon-reload
    systemctl --user enable "$USER_SERVICE_NAME"
    systemctl --user restart "$USER_SERVICE_NAME"
    log_success "Layanan systemd user ($USER_SERVICE_NAME) berhasil diaktifkan dan dijalankan!"
fi

# ------------------------------------------------------------------------------
# Launcher Desktop
# ------------------------------------------------------------------------------
DESKTOP_ENTRY_FILE="$PROJECT_ROOT/ubuntu-control-panel.desktop"
cat <<EOF > "$DESKTOP_ENTRY_FILE"
[Desktop Entry]
Version=1.0
Type=Application
Name=Ubuntu Control Panel
Comment=Jalankan & Hubungkan Ubuntu Control Panel ke Tablet
Exec=bash -c '"$PROJECT_ROOT/start.sh"; read -p "Tekan Enter untuk menutup..."'
Icon=preferences-system-network
Terminal=true
Categories=Utility;System;
StartupNotify=true
EOF
chmod +x "$DESKTOP_ENTRY_FILE"

if [ -d "$DESKTOP_DIR" ]; then
    cp "$DESKTOP_ENTRY_FILE" "$DESKTOP_DIR/Ubuntu Control Panel.desktop"
    chmod +x "$DESKTOP_DIR/Ubuntu Control Panel.desktop"
    if command -v gio &>/dev/null; then gio trust "$DESKTOP_DIR/Ubuntu Control Panel.desktop" 2>/dev/null || true; fi
fi

mkdir -p "$DESKTOP_APPS_DIR"
cp "$DESKTOP_ENTRY_FILE" "$DESKTOP_APPS_DIR/ubuntu-control-panel.desktop"
chmod +x "$DESKTOP_APPS_DIR/ubuntu-control-panel.desktop"

# ------------------------------------------------------------------------------
# Informasi Koneksi & PIN
# ------------------------------------------------------------------------------
sleep 1.5

if is_system_service_installed && systemctl is-active --quiet "$SYSTEM_SERVICE_NAME"; then
    SERVICE_MODE="system"
    STATE_FILE="$VAR_LIB_DIR/agent.json"
    SERVICE_ACTIVE="true"
elif systemctl --user is-active --quiet "$USER_SERVICE_NAME" 2>/dev/null; then
    SERVICE_MODE="user"
    STATE_FILE="$USER_STATE_DIR/agent.json"
    SERVICE_ACTIVE="true"
else
    SERVICE_MODE="none"
    STATE_FILE=""
    SERVICE_ACTIVE="false"
fi

LOCAL_IP=$(ip route get 1.1.1.1 2>/dev/null | awk '{for (i=1;i<=NF;i++) if ($i=="src") {print $(i+1); exit}}')
if [ -z "$LOCAL_IP" ] || [ "$LOCAL_IP" = "127.0.0.1" ]; then
    LOCAL_IP=$(hostname -I 2>/dev/null | tr ' ' '\n' | grep -E '^(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)' | head -n1)
fi
[ -n "$LOCAL_IP" ] || LOCAL_IP="Tidak terdeteksi"

SERVER_PORT="8080"
PAIRING_PIN=""
PIN_EXPIRES_AT=""
TLS_FINGERPRINT=""
if [ -n "$STATE_FILE" ] && [ -f "$STATE_FILE" ] && command -v jq &>/dev/null; then
    SERVER_PORT=$(jq -r '.server_port // 8080' "$STATE_FILE")
    PAIRING_PIN=$(jq -r '.pairing_pin // empty' "$STATE_FILE")
    PIN_EXPIRES_AT=$(jq -r '.pin_expires_at // 0' "$STATE_FILE")
    TLS_FINGERPRINT=$(jq -r '.tls_fingerprint // empty' "$STATE_FILE")
fi

NOW=$(date +%s)
PIN_VALID="false"
if [[ "$PAIRING_PIN" =~ ^[0-9]{6}$ ]] && [ "${PIN_EXPIRES_AT:-0}" -gt "$NOW" ] 2>/dev/null; then
    PIN_VALID="true"
else
    PAIRING_PIN=""
fi

HEALTH_STATUS="Tidak dapat diperiksa"
if [ "$SERVICE_ACTIVE" = "true" ] && [ "$LOCAL_IP" != "Tidak terdeteksi" ]; then
    if curl --silent --show-error --insecure --fail --max-time 3 "https://${LOCAL_IP}:${SERVER_PORT}/api/v1/health" >/dev/null 2>&1; then
        HEALTH_STATUS="Aktif (healthy)"
    else
        HEALTH_STATUS="Aktif, tetapi health check gagal"
    fi
fi

if [ "$SERVICE_ACTIVE" != "true" ]; then
    echo ""
    echo -e "${RED}${BOLD}Ubuntu Control Panel tidak aktif.${NC}"
    echo "Jalankan './start.sh restart' atau './start.sh status' untuk pemeriksaan detail."
    exit 1
fi

echo ""
echo -e "${GREEN}${BOLD}==================================================================${NC}"
echo -e "${GREEN}${BOLD}      🚀 UBUNTU CONTROL PANEL AGENT SUDAH BERJALAN AKTIF!         ${NC}"
echo -e "${GREEN}${BOLD}==================================================================${NC}"
echo ""
echo -e "  ${BOLD}Mode layanan          :${NC} ${CYAN}${BOLD}${SERVICE_MODE}${NC}"
echo -e "  ${BOLD}Alamat IP Host Ubuntu :${NC} ${CYAN}${BOLD}${LOCAL_IP}${NC}"
echo -e "  ${BOLD}Port HTTPS Agent      :${NC} ${CYAN}${BOLD}${SERVER_PORT}${NC}"
if [ "$PIN_VALID" = "true" ]; then
    echo -e "  ${BOLD}PIN Pairing (6-digit) :${NC} ${YELLOW}${BOLD}${PAIRING_PIN}${NC}"
else
    echo -e "  ${BOLD}PIN Pairing (6-digit) :${NC} ${RED}${BOLD}Tidak tersedia atau kedaluwarsa${NC}"
fi
echo -e "  ${BOLD}mDNS Service Discovery:${NC} ${GREEN}_ubuntu-control-panel._tcp.local${NC}"
echo -e "  ${BOLD}Status Service        :${NC} ${GREEN}${HEALTH_STATUS}${NC}"
if [ -n "$TLS_FINGERPRINT" ]; then
    echo -e "  ${BOLD}TLS Fingerprint       :${NC} ${CYAN}${TLS_FINGERPRINT}${NC}"
fi
echo ""
echo -e "${BOLD}------------------------------------------------------------------${NC}"
echo -e "  ${BOLD}📱 PETUNJUK KONEKSI TABLET (HUAWEI MATEPAD 11.5):${NC}"
echo "  1. Pastikan Tablet Anda terhubung ke Wi-Fi yang sama."
echo "  2. Buka aplikasi Ubuntu Control Panel di Tablet Anda."
echo "  3. Pilih Scan QR atau gunakan mDNS/pairing manual."
if [ "$PIN_VALID" = "true" ]; then
    echo -e "  4. PIN fallback        : ${YELLOW}${BOLD}${PAIRING_PIN}${NC}"
else
    echo "  4. Jalankan ulang agent untuk membuat PIN baru setelah PIN kedaluwarsa."
fi
echo -e "${GREEN}${BOLD}==================================================================${NC}"
