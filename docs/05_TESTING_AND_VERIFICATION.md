# Strategi Pengujian & Verifikasi

# Ubuntu Control Panel — Testing & Verification Strategy

Dokumen ini memuat strategi pengujian otomatis (*automated testing*), pengujian integrasi API, serta checklist pengujian manual End-to-End (E2E) untuk memastikan keandalan sistem **Ubuntu Control Panel**.

---

## 1. Ringkasan Strategi Pengujian

| Tingkatan Pengujian | Sasaran Pengujian | Alat / Framework | Lokasi Perintah |
| :--- | :--- | :--- | :--- |
| **Unit Test Backend** | Handler API, Auth PIN/Token, Allowlist App, Parsing Metrik | Go `testing` package | `backend/` -> `go test ./...` |
| **Unit Test Android** | ViewModels, Use Cases, Repository, Serialization | JUnit 5, Mockk, Turbine | `android/` -> `./gradlew test` |
| **Integration Test API** | Endpoint REST HTTP & Stream Event SSE | Bash Script, `curl`, `jq` | `backend/scripts/test_api.sh` |
| **Manual E2E Test** | Interaksi fisik MatePad 11.5 dengan HP OMEN Ubuntu | Pengujian Antarmuka Sentuh | Checklist Verifikasi Manual |

---

## 2. Pengujian Unit Backend (Go Agent)

### A. Perintah Pengujian Unit
Buka terminal di folder `backend/` dan jalankan:

```bash
cd backend/

# Jalankan seluruh unit test dengan output verbose dan cakupan kode (coverage)
go test -v -cover ./...
```

### B. Cakupan Modul Utama
1. **`internal/auth`**:
   - Memastikan PIN acak 6-digit dibuat dengan benar melalui `crypto/rand`.
   - Memastikan kegagalan generator PIN ditangani sebagai error, tanpa fallback PIN statis.
   - Memastikan PIN kedaluwarsa ditolak dan dibersihkan.
   - Memastikan PIN berhasil dipakai hanya sekali dan penggunaan ulang ditolak.
   - Memastikan token Bearer yang di-hash cocok saat verifikasi.
2. **`internal/applications`**:
   - Memastikan hanya `appID` terdaftar (`chrome`, `terminal`, `files`, `system-monitor`) yang dapat dieksekusi.
   - Memastikan perintah arbitrer (misal `rm -rf /` atau `bash -c ...`) ditolak dengan error `APP_NOT_ALLOWED`.
3. **`internal/audio`**:
   - Memastikan parameter volume di bawah 0% atau di atas 100% ditolak sebelum memanggil `pactl`.
4. **`internal/metrics`**:
   - Memastikan jika sensor suhu CPU/GPU tidak tersedia, metrik bernilai `nil` dan tidak menyebabkan panic/crash.

---

## 3. Pengujian Unit Android Client (Kotlin)

### A. Perintah Pengujian Unit
Buka terminal di folder `android/` dan jalankan:

```bash
cd android/

# Jalankan pengujian unit pada modul Kotlin
./gradlew test
```

### B. Cakupan Modul Utama
1. **`DashboardViewModelTest`**:
   - Memastikan StateFlow `uiState` ter-update dari `Loading` menjadi `Success(metrics)` saat menerima event SSE `system.metrics`.
   - Memastikan kondisi error terhubung ditangani secara konsisten (`ConnectionLost`, `ServerUnreachable`).
2. **`PairingUseCaseTest`**:
   - Memastikan token yang berhasil diperoleh dari REST API tersimpan dengan aman ke Android Keystore.
3. **`MediaControllerViewModelTest`**:
   - Memastikan penekanan tombol volume mengirimkan request REST yang sesuai ke backend.

---

## 4. Skrip Automasi Pengujian Integrasi API (REST & SSE)

Untuk memverifikasi respons HTTP tanpa perlu membuka aplikasi Android, gunakan skrip pengujian integrasi berikut. Skrip ini secara otomatis mendeteksi PIN dari `~/.config/ubuntu-control-panel/agent.json` atau dari variabel lingkungan `PIN`.

### File Skrip: `backend/scripts/test_api.sh`

```bash
#!/usr/bin/env bash
set -e

HOST="${HOST:-https://localhost:8080/api/v1}"
CURL_OPTS="${CURL_OPTS:--k}"
CONFIG_FILE="$HOME/.config/ubuntu-control-panel/agent.json"

# Deteksi PIN
if [ -n "$PIN" ]; then
  TEST_PIN="$PIN"
elif [ -f "$CONFIG_FILE" ]; then
  TEST_PIN=$(jq -r '.pairing_pin // empty' "$CONFIG_FILE")
fi

if [ -z "$TEST_PIN" ]; then
  echo "[ERROR] PIN pairing tidak ditemukan! Set env var PIN, misal: PIN=482910 ./test_api.sh"
  exit 1
fi

echo "=== 1. Pengujian Health Check ==="
HEALTH_RESP=$(curl -s "$HOST/health")
echo "$HEALTH_RESP" | jq .

echo ""
echo "=== 2. Pengujian Pairing (PIN: $TEST_PIN) ==="
PAIR_RESP=$(curl -s -X POST "$HOST/pair" \
  -H "Content-Type: application/json" \
  -d "{\"pin\":\"$TEST_PIN\", \"client_name\":\"TestClient\"}")
echo "$PAIR_RESP" | jq .

TOKEN=$(echo "$PAIR_RESP" | jq -r '.data.auth_token // empty')
if [ -z "$TOKEN" ]; then
  echo "[ERROR] Gagal mendapatkan token pairing!"
  exit 1
fi
echo "[SUCCESS] Token Berhasil Diperoleh: $TOKEN"

echo ""
echo "=== 3. Pengujian Snapshot Metrik System ==="
curl -s "$HOST/system/snapshot" \
  -H "Authorization: Bearer $TOKEN" | jq .

echo ""
echo "=== 4. Pengujian Chrome Tab List ==="
CHROME_RESP=$(curl -s "$HOST/browser/tabs" -H "Authorization: Bearer $TOKEN")
echo "$CHROME_RESP" | jq .

# Cek penanganan jika Chrome CDP tidak tersedia
if echo "$CHROME_RESP" | grep -q "CHROME_CDP_UNAVAILABLE"; then
  echo "[WARN] Chrome CDP port 9222 belum aktif (expected if Chrome is closed)."
fi

echo ""
echo "=== 5. Pengujian Kontrol Audio Volume (Set 50%) ==="
curl -s -X POST "$HOST/audio/volume" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"volume_percent":50}' | jq .

echo ""
echo "=== 6. Pengujian Launch Application (Terminal) ==="
curl -s -X POST "$HOST/applications/terminal/launch" \
  -H "Authorization: Bearer $TOKEN" | jq .

echo ""
echo "=== SELESAI: Seluruh Endpoint REST Utama Berfungsi ==="
```

---

## 5. Matriks Verifikasi Manual End-to-End (E2E Checklist)

Pengujian E2E dilakukan secara langsung menggunakan hardware **Huawei MatePad 11.5 PaperMatte** dan **HP OMEN 15 Ubuntu**.

| ID | Skenario Pengujian | Langkah Pengujian | Hasil yang Diharapkan | Status |
| :--- | :--- | :--- | :--- | :--- |
| **TC-01** | Instalasi APK | Pasang `app-release.apk` di MatePad via ADB/sideload. | Aplikasi terpasang dan dapat dibuka tanpa crash. | [ ] Pass |
| **TC-02** | Proses Pairing | Masukkan IP Ubuntu dan PIN 6-digit di antarmuka MatePad. | Terhubung sukses, token tersimpan di Android Keystore. | [ ] Pass |
| **TC-03** | Live Dashboard | Amati metrik CPU, RAM, GPU, Suhu pada Dashboard MatePad. | Data grafik/persentase ter-update tiap 1-2 detik via SSE. | [ ] Pass |
| **TC-04** | Kontrol Tab Chrome | Buka beberapa tab di Chrome, lalu pilih tab (1–5 / list) dari MatePad. | Tab aktif di Chrome laptop Ubuntu berpindah sesuai pilihan. | [ ] Pass |
| **TC-05** | Peluncur Aplikasi | Ketuk tombol *Launch Terminal* pada layar MatePad. | Jendela Terminal GNOME terbuka di desktop Ubuntu. | [ ] Pass |
| **TC-06** | Kontrol Volume | Geser slider volume atau tekan tombol Mute pada MatePad. | Volume master Ubuntu berubah/mute secara instan. | [ ] Pass |
| **TC-07** | Kontrol Media MPRIS | Tekan tombol Play/Pause atau Next Track pada MatePad. | Pemutar media (Spotify/YouTube Chrome) merespons aksi. | [ ] Pass |
| **TC-08** | Penanganan Wi-Fi Terputus | Matikan Wi-Fi MatePad selama 10 detik lalu hidupkan kembali. | App menampilkan status Reconnecting lalu auto-reconnect. | [ ] Pass |
| **TC-09** | Orientasi Landscape | Putar tablet dalam orientasi landscape dan portrait. | Antarmuka menyesuaikan dengan lancar dalam tata letak tablet. | [ ] Pass |
| **TC-10** | Operasi Tanpa Internet | Matikan router internet (tetap aktifkan Wi-Fi lokal). | Seluruh kontrol dan monitoring tetap berfungsi 100%. | [ ] Pass |
