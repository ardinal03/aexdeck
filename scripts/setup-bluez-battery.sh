#!/usr/bin/env bash
set -euo pipefail

# One-time Ubuntu setup to enable BlueZ Experimental battery reporting (org.bluez.Battery1)
# for Bluetooth headsets, earbuds, mice, keyboards, and controllers.
if [ "${EUID:-$(id -u)}" -ne 0 ]; then
  echo "Please run with sudo: sudo $0" >&2
  exit 1
fi

CONF_FILE="/etc/bluetooth/main.conf"
BACKUP_FILE="/etc/bluetooth/main.conf.ucp.bak"

if [ ! -f "$CONF_FILE" ]; then
  echo "BlueZ configuration not found at $CONF_FILE. Is bluez installed?" >&2
  exit 1
fi

if [ ! -f "$BACKUP_FILE" ]; then
  cp -p "$CONF_FILE" "$BACKUP_FILE"
  echo "Backed up original config to $BACKUP_FILE"
fi

# Idempotently set Experimental = true under [General].
TMP_FILE="$(mktemp)"
trap 'rm -f "$TMP_FILE"' EXIT

awk '
BEGIN {
  in_general = 0
  seen_general = 0
  updated = 0
}
/^[[:space:]]*\[[^]]+\][[:space:]]*$/ {
  if (in_general && !updated) {
    print "Experimental = true"
    updated = 1
  }
  section = $0
  gsub(/^[[:space:]]*\[|\][[:space:]]*$/, "", section)
  in_general = (tolower(section) == "general")
  if (in_general) {
    seen_general = 1
  }
  print $0
  next
}
{
  if (in_general && $0 ~ /^[[:space:]]*#?[[:space:]]*[Ee][Xx][Pp][Ee][Rr][Ii][Mm][Ee][Nn][Tt][Aa][Ll][[:space:]]*=/) {
    if (!updated) {
      print "Experimental = true"
      updated = 1
    }
    next
  }
  print $0
}
END {
  if (!seen_general) {
    print ""
    print "[General]"
    print "Experimental = true"
  } else if (in_general && !updated) {
    print "Experimental = true"
  }
}
' "$CONF_FILE" > "$TMP_FILE"

chmod 0644 "$TMP_FILE"
mv "$TMP_FILE" "$CONF_FILE"

echo "Restarting bluetooth.service..."
systemctl restart bluetooth.service

echo "BlueZ Experimental setup complete:"
grep -nE '^[[:space:]]*\[General\]|^[[:space:]]*Experimental[[:space:]]*=' "$CONF_FILE" || true
echo "Service status: $(systemctl is-active bluetooth.service || true)"
echo "Tip: If a Bluetooth peripheral is already connected, disconnect and reconnect it, then tap Refresh in Ubuntu Control Panel."
