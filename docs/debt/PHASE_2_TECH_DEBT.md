# Phase 2 — Produk, Browser, Audio, Media, dan Android UX

Fase ini mencakup endpoint fitur utama, Chrome CDP, launcher, audio, MPRIS, mDNS runtime, dan integrasi lima layar Android.

## P0

### TD-P2-01 — Media mengembalikan status sintetis sebagai status nyata
- **Status:** Belum dieksekusi
- **Dampak:** UI tidak dapat membedakan player asli dengan fallback buatan dan dapat menampilkan kontrol yang menyesatkan.
- **Evidence:** `backend/internal/media/controller.go:124-188`
- **Tindakan:** Hapus synthetic status; kembalikan unavailable/error dari D-Bus/MPRIS dan representasikan secara eksplisit di Android.

## P1

### TD-P2-02 — SSE reconnect tidak andal
- **Status:** Sebagian—SSE dapat terhubung, tetapi tidak ada recovery penuh
- **Dampak:** Dashboard tidak memperbarui saat koneksi putus atau kembali, tanpa retry/backoff yang deterministik.
- **Evidence:** `android/app/src/main/java/com/ubuntucontrolpanel/core/network/SseClient.kt:34-89`
- **Tindakan:** Tambahkan exponential backoff dengan jitter, max retry, reconnect state, dan pembatalan lifecycle.

### TD-P2-03 — Gagal pactl disembunyikan sebagai sukses
- **Status:** Belum dieksekusi
- **Dampak:** Volume/mute tidak benar-benar berubah tetapi UI dianggap berhasil.
- **Evidence:** `backend/internal/audio/audio.go:82-137`
- **Tindakan:** Kembalikan error jika proses gagal, cache hanya keadaan berhasil, dan sinkronkan status setelah command.

### TD-P2-04 — Browser reload tidak melakukan reload
- **Status:** Belum dieksekusi
- **Dampak:** Endpoint tidak memenuhi kontrak reload dan hanya mengaktifkan tab yang ada.
- **Evidence:** `backend/internal/browser/client.go:246-258`
- **Tindakan:** Kirim CDP `Page.reload` atau endpoint yang setara dengan navigasi reload nyata.

### TD-P2-05 — Active tab Chrome tidak sinkron dengan state internal
- **Status:** Belum dieksekusi
- **Dampak:** `activeTab`, next/previous, reload, dan close dapat menargetkan tab yang berbeda dari Chrome UI.
- **Evidence:** `backend/internal/browser/client.go:182-259`
- **Tindakan:** Sinkronkan tab dari Chrome dan gunakan target/aktivasi tab CDP yang valid.

### TD-P2-06 — Chrome CDP tidak dikunci ke loopback
- **Status:** Belum dieksekusi
- **Dampak:** Remote debugging dapat diekspos melebihi kebutuhan backend lokal.
- **Evidence:** `backend/internal/applications/launcher.go:37-42`
- **Tindakan:** Tambahkan `--remote-debugging-address=127.0.0.1` dan batasi interface yang dapat mengakses port CDP.

### TD-P2-07 — Media error contract tidak konsisten
- **Status:** Belum dieksekusi
- **Dampak:** Backend mengembalikan cache/default atau status sintetis alih-alih unavailable/error.
- **Evidence:**
  - `backend/internal/media/controller.go:50-63`
  - `backend/internal/media/controller.go:124-188`
- **Tindakan:** Definisikan model unavailable/no-player/service-unavailable dan map ke Android secara eksplisit.

### TD-P2-08 — Health model Android tidak sesuai tipe backend
- **Status:** Belum dieksekusi
- **Dampak:** Parsing/serialisasi health dapat gagal karena uptime backend bertipe integer dan Android memakai string map.
- **Evidence:**
  - `backend/internal/api/handlers/health.go:10-28`
  - `android/app/src/main/java/com/ubuntucontrolpanel/core/network/UcpApiService.kt:22-27`
- **Tindakan:** Buat DTO typed untuk uptime, temperature, disk, dan GPU; sinkronkan dengan kontrak Go.

### TD-P2-09 — API response envelope tidak selalu konsisten
- **Status:** Belum dieksekusi
- **Dampak:** Client tidak mendapatkan struktur sukses/error yang seragam.
- **Evidence:** `backend/internal/api/handlers/response.go:8-41`
- **Tindakan:** Hapus implicit `omitempty` untuk `data`/`error`, atau update contract dan seluruh client menjadi satu bentuk yang eksplisit.

## P2

### TD-P2-10 — Tab index Android/backend belum sinkron dengan contract
- **Status:** Belum dieksekusi
- **Dampak:** `new tab` dapat mengembalikan index yang berbeda dari indeks 1–5 dalam dokumentasi.
- **Evidence:**
  - `backend/internal/browser/client.go:182-215`
  - `android/app/src/main/java/com/ubuntucontrolpanel/core/model/BrowserDto.kt:39-43`
- **Tindakan:** Normalisasi index tab, urutan sort, dan model `ChromeTab`.

### TD-P2-11 — Pair request Android tidak selalu mengirim nama client eksplisit
- **Status:** Belum dieksekusi
- **Dampak:** Nama perangkat bisa bergantung pada default serialization daripada identity UI.
- **Evidence:**
  - `android/app/src/main/java/com/ubuntucontrolpanel/feature/settings/PairingViewModel.kt:85-96`
  - `android/app/src/main/java/com/ubuntucontrolpanel/core/model/PairingDto.kt:7-10`
- **Tindakan:** Kirim nama client yang terdefinisi dan dukung rename/identifikasi ulang perangkat.

### TD-P2-12 — Allowlist launcher terlalu luas dari MVP
- **Status:** Belum dieksekusi
- **Dampak:** Daftar executable tambahan lebih banyak dari daftar MVP eksplisit, walaupun shell arbitrary tetap diblok.
- **Evidence:** `backend/internal/applications/launcher.go:14-17`
- **Tindakan:** Sahkan satu allowlist final, centralize ke config, dan validasi executable path biner aktual.

### TD-P2-13 — Media type assertion rentan panic
- **Status:** Belum dieksekusi
- **Dampak:** Property D-Bus bertipe tidak sesuai dapat menyebabkan panic process.
- **Evidence:** `backend/internal/media/controller.go:70-73`
- **Tindakan:** Gunakan safe type assertion/type conversion dan dukung beberapa representasi metadata D-Bus.

