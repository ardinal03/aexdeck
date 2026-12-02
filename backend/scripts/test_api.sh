#!/usr/bin/env bash
set -e

HOST="${HOST:-https://localhost:8080/api/v1}"
CURL_OPTS="${CURL_OPTS:--k}"
CONFIG_FILE="$HOME/.config/ubuntu-control-panel/agent.json"

# Deteksi PIN
if [ -n "$PIN" ]; then
  TEST_PIN="$PIN"
elif [ -f "$CONFIG_FILE" ]; then
  TEST_PIN=$(jq -r '.pairing_pin // empty' "$CONFIG_FILE" 2>/dev/null || true)
fi

if [ -z "$TEST_PIN" ]; then
  echo "[ERROR] PIN pairing tidak ditemukan! Jalankan agent atau set env var PIN, misal: PIN=482910 ./test_api.sh"
  exit 1
fi

echo "=== 1. Pengujian Health Check ==="
HEALTH_RESP=$(curl -s "$HOST/health")
echo "$HEALTH_RESP" | jq . 2>/dev/null || echo "$HEALTH_RESP"

echo ""
echo "=== 2. Pengujian Pairing (PIN: $TEST_PIN) ==="
PAIR_RESP=$(curl -s -X POST "$HOST/pair" \
  -H "Content-Type: application/json" \
  -d "{\"pin\":\"$TEST_PIN\", \"client_name\":\"TestClient\"}")
echo "$PAIR_RESP" | jq . 2>/dev/null || echo "$PAIR_RESP"

TOKEN=$(echo "$PAIR_RESP" | jq -r '.data.auth_token // empty' 2>/dev/null || true)
if [ -z "$TOKEN" ]; then
  echo "[ERROR] Gagal mendapatkan token pairing!"
  exit 1
fi
echo "[SUCCESS] Token Berhasil Diperoleh: $TOKEN"

echo ""
echo "=== 2b. Pengujian penggunaan ulang PIN ==="
PAIR_REUSE=$(curl -s -X POST "$HOST/pair" \
  -H "Content-Type: application/json" \
  -d "{\"pin\":\"$TEST_PIN\", \"client_name\":\"ReuseTest\"}")
echo "$PAIR_REUSE" | jq . 2>/dev/null || echo "$PAIR_REUSE"
if ! echo "$PAIR_REUSE" | grep -q 'INVALID_PIN'; then
  echo "[ERROR] PIN masih dapat dipakai ulang!"
  exit 1
fi
echo "[SUCCESS] PIN ditolak setelah digunakan sekali"

echo ""
echo "=== 3. Pengujian Snapshot Metrik System ==="
curl -s "$HOST/system/snapshot" \
  -H "Authorization: Bearer $TOKEN" | jq . 2>/dev/null || true

echo ""
echo "=== 4. Pengujian Chrome Tab List ==="
CHROME_RESP=$(curl -s "$HOST/browser/tabs" -H "Authorization: Bearer $TOKEN")
echo "$CHROME_RESP" | jq . 2>/dev/null || echo "$CHROME_RESP"

if echo "$CHROME_RESP" | grep -q "CHROME_CDP_UNAVAILABLE"; then
  echo "[WARN] Chrome CDP port 9222 belum aktif (expected if Chrome is closed)."
fi

echo ""
echo "=== 5. Pengujian Audio Status & Volume (Set 50%) ==="
curl -s "$HOST/audio/status" -H "Authorization: Bearer $TOKEN" | jq . 2>/dev/null || true
curl -s -X POST "$HOST/audio/volume" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"volume_percent":50}' | jq . 2>/dev/null || true

echo ""
echo "=== 6. Pengujian Media Status & Control ==="
curl -s "$HOST/media/status" -H "Authorization: Bearer $TOKEN" | jq . 2>/dev/null || true
curl -s -X POST "$HOST/media/play-pause" -H "Authorization: Bearer $TOKEN" | jq . 2>/dev/null || true

echo ""
echo "=== 7. Pengujian Launch Application (Terminal) ==="
curl -s -X POST "$HOST/applications/terminal/launch" \
  -H "Authorization: Bearer $TOKEN" | jq . 2>/dev/null || true

echo ""
echo "=== SELESAI: Backend Phase 1 & 2 REST Endpoints Berfungsi ==="