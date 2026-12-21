#!/usr/bin/env bash
set -euo pipefail

# One-time user-level setup for the AEXDeck Quick Focus GNOME Shell extension.
# Must run as the regular desktop user (NOT root/sudo) so it accesses the user's
# Session D-Bus, gsettings, and ~/.local/share/gnome-shell/extensions/.
if [ "${EUID:-$(id -u)}" -eq 0 ]; then
  echo "Do not run as root; run as your normal Ubuntu desktop user: $0" >&2
  exit 1
fi

EXT_UUID="aexdeck-bridge@aexdeck.dev"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_EXT_DIR="${SCRIPT_DIR}/../packaging/gnome-shell-extension/${EXT_UUID}"
SYS_EXT_DIR="/usr/share/gnome-shell/extensions/${EXT_UUID}"
USER_EXT_BASE="${HOME}/.local/share/gnome-shell/extensions"
USER_EXT_DIR="${USER_EXT_BASE}/${EXT_UUID}"

ACTION="enable"
if [ "${1:-}" = "--disable" ]; then
  ACTION="disable"
elif [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  echo "Usage: $0 [--disable]"
  exit 0
elif [ -n "${1:-}" ]; then
  echo "Unknown argument: $1" >&2
  echo "Usage: $0 [--disable]" >&2
  exit 1
fi

if ! command -v gsettings >/dev/null 2>&1 || ! command -v gnome-shell >/dev/null 2>&1; then
  echo "Warning: GNOME Shell / gsettings not found. Quick Focus requires a GNOME desktop session." >&2
  exit 1
fi
if ! command -v python3 >/dev/null 2>&1; then
  echo "Error: python3 is required to update GNOME Shell extension settings." >&2
  exit 1
fi

update_gsettings_list() {
  local key="$1"
  local mode="$2" # add | remove
  local uuid="$3"
  local current
  if ! current="$(gsettings get org.gnome.shell "$key" 2>/dev/null)"; then
    echo "Error: failed to read org.gnome.shell ${key}." >&2
    return 1
  fi
  local updated
  updated="$(python3 - "$current" "$mode" "$uuid" <<'PY'
import ast
import sys

raw, mode, uuid = sys.argv[1], sys.argv[2], sys.argv[3]
text = raw.strip()
if text.startswith("@as "):
    text = text[4:].strip()
try:
    items = ast.literal_eval(text)
except Exception as exc:
    sys.stderr.write(f"Error: could not parse gsettings list ({raw!r}): {exc}\n")
    sys.exit(1)

if not isinstance(items, list) or not all(isinstance(x, str) for x in items):
    sys.stderr.write(f"Error: unexpected gsettings list type ({raw!r})\n")
    sys.exit(1)

if mode == "add":
    if uuid not in items:
        items.append(uuid)
elif mode == "remove":
    items = [x for x in items if x != uuid]
else:
    sys.stderr.write(f"Error: invalid mode {mode!r}\n")
    sys.exit(1)

print("[" + ", ".join(repr(x) for x in items) + "]")
PY
)"
  gsettings set org.gnome.shell "$key" "$updated"
}

if [ "$ACTION" = "disable" ]; then
  if command -v gnome-extensions >/dev/null 2>&1; then
    gnome-extensions disable "$EXT_UUID" >/dev/null 2>&1 || true
  fi
  update_gsettings_list "enabled-extensions" "remove" "$EXT_UUID"
  update_gsettings_list "disabled-extensions" "add" "$EXT_UUID"
  echo "[OK] Disabled ${EXT_UUID}."
  exit 0
fi

# Install/symlink extension for dev checkout, or rely on system .deb path.
if [ -f "${REPO_EXT_DIR}/metadata.json" ]; then
  mkdir -p "$USER_EXT_BASE"
  if [ -e "$USER_EXT_DIR" ] && [ ! -L "$USER_EXT_DIR" ]; then
    echo "Error: ${USER_EXT_DIR} exists and is not a symlink. Remove or move it first." >&2
    exit 1
  fi
  RESOLVED_REPO_EXT_DIR="$(cd "$REPO_EXT_DIR" && pwd)"
  ln -sfn "$RESOLVED_REPO_EXT_DIR" "$USER_EXT_DIR"
  echo "[OK] Linked dev extension: ${USER_EXT_DIR} -> ${RESOLVED_REPO_EXT_DIR}"
elif [ -f "${SYS_EXT_DIR}/metadata.json" ]; then
  if [ -L "$USER_EXT_DIR" ] && [ ! -e "$USER_EXT_DIR" ]; then
    rm -f "$USER_EXT_DIR"
  fi
  echo "[OK] Using system-installed extension: ${SYS_EXT_DIR}"
else
  echo "Error: Extension files not found in ${REPO_EXT_DIR} or ${SYS_EXT_DIR}." >&2
  exit 1
fi

if [ "$(gsettings get org.gnome.shell disable-user-extensions 2>/dev/null || echo false)" = "true" ]; then
  gsettings set org.gnome.shell disable-user-extensions false
  echo "[OK] Re-enabled GNOME user extensions (disable-user-extensions was true)."
fi

if command -v gnome-extensions >/dev/null 2>&1; then
  gnome-extensions enable "$EXT_UUID" >/dev/null 2>&1 || true
fi

if command -v gdbus >/dev/null 2>&1; then
  if VERSION_OUT="$(gdbus call --session \
    --dest com.aexdeck.WindowBridge \
    --object-path /com/aexdeck/WindowBridge \
    --method com.aexdeck.WindowBridge.GetVersion 2>/dev/null)"; then
    echo "[OK] Quick Focus bridge is active: ${VERSION_OUT}"
    exit 0
  fi
fi

# Pre-register in org.gnome.shell enabled-extensions so Wayland GNOME Shell
# auto-enables it immediately after the user logs out and logs back in.
update_gsettings_list "disabled-extensions" "remove" "$EXT_UUID"
update_gsettings_list "enabled-extensions" "add" "$EXT_UUID"

echo ""
echo "[PENDING] ${EXT_UUID} is pre-registered in GNOME Shell enabled-extensions."
echo "Next steps (required once on Wayland so GNOME Shell discovers the new extension):"
echo "  1. Log out of your Ubuntu session and log back in."
echo "  2. Verify the live bridge with:"
echo "     gdbus call --session --dest com.aexdeck.WindowBridge --object-path /com/aexdeck/WindowBridge --method com.aexdeck.WindowBridge.GetVersion"
