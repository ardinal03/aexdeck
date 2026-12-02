# Phase 3 Implementation Specification & Roadmap

# Ubuntu Control Panel — Phase 3: UI/UX Polishing, End-to-End Verification, Release Packaging, and Documentation

Dokumen ini menjelaskan ruang lingkup (*scope*), arsitektur komponen, daftar file, serta langkah-langkah detail implementasi **Phase 3** dari sistem **Ubuntu Control Panel**.

---

## 1. Tujuan & Ruang Lingkup Phase 3

Phase 3 berfokus pada **penyempurnaan akhir (polishing UI/UX)**, **verifikasi integrasi End-to-End (E2E)**, **pembuatan artifact rilis (Executable Binary & APK)**, dan **penyusunan dokumentasi proyek yang komprehensif**.

### Target Capaian Phase 3:

1. **Penyempurnaan UI/UX Android Tablet (Huawei MatePad 11.5 PaperMatte):**
   - **Tema Industrial Modern:** Konsistensi palette warna Material 3 Dark Industrial (Dark Background `#121212`, Dark Surface `#1E1E1E`, Accent Cyan `#00E5FF`, Accent Green `#00E676`).
   - **Optimasi Touch Targets:** Seluruh elemen interaktif (tombol, slider, tab chip, launcher card) memiliki ukuran target sentuh minimal **48dp** yang aman dan nyaman digunakan pada tablet landscape.
   - **Indikator Status & Resiliensi:** Indikator visual real-time status koneksi SSE (`CONNECTED`, `CONNECTING`, `DISCONNECTED`) pada seluruh modul UI.
   - **Penanganan State Error & Kosong:** Umpan balik visual yang jelas jika Chrome CDP belum aktif (`503 CHROME_CDP_UNAVAILABLE`), audio error (`AUDIO_SERVICE_ERROR`), atau media player offline.

2. **Verifikasi Automasi & Pengujian Unit Backend & Android:**
   - Eksekusi unit test Go backend (`go test -v -cover ./...`).
   - Eksekusi unit test Kotlin Android (`./gradlew test`).
   - Eksekusi skrip pengujian integrasi REST API & SSE stream (`backend/scripts/test_api.sh`).

3. **Build & Release Packaging:**
   - Kompilasi binary tunggal Go Agent ke `backend/bin/ubuntu-control-panel`.
   - Kompilasi paket Android APK Release ke `android/app/build/outputs/apk/release/app-release.apk`.
   - Verifikasi skrip launcher otomatis `start.sh` untuk desktop Ubuntu.

4. **Dokumentasi Proyek & Spesifikasi Rilis:**
   - Pembuatan spesifikasi resmi `docs/plan/PHASE_3_IMPLEMENTATION.md`.
   - Pembaruan dokumen utama `README.md` dengan panduan instalasi, penggunaan, dan arsitektur lengkap.

---

## 2. Matriks Modul & Komponen Phase 3

| Modul | Komponen Backend (Go) | Komponen Android (Kotlin) | Target Verifikasi |
| :--- | :--- | :--- | :--- |
| **System Dashboard** | Metrics Collector & SSE Broadcaster (`internal/metrics`, `internal/api/sse`) | `DashboardScreen.kt` & `DashboardViewModel.kt` | Data metrik CPU, RAM, GPU, Disk, Uptime ter-update tiap 1-2 detik via SSE. |
| **Chrome Controller** | Chrome CDP Client (`127.0.0.1:9222`) & Browser Handlers | `BrowserScreen.kt` & `BrowserViewModel.kt` | Navigasi Tab 1–5, Next/Prev, New, Close, Reload Tab dengan touch target min 48dp. |
| **App Launcher** | Strict Allowlist Exec Engine (`internal/applications`) | `ApplicationsScreen.kt` & `ApplicationsViewModel.kt` | Peluncuran `chrome`, `terminal`, `files`, `system-monitor` dengan feedback visual. |
| **Audio & Media** | `pactl` Audio Wrapper & MPRIS D-Bus (`internal/audio`, `internal/media`) | `MediaScreen.kt` & `MediaViewModel.kt` | Control Volume 0-100%, Mute/Unmute toggle, & MPRIS Playback (Play/Pause/Next/Prev/Stop). |
| **Settings & Pairing** | Auth PIN Generator & SHA-256 Token Store | `PairingScreen.kt` & `PairingViewModel.kt` | Handshake PIN 6-digit & penyimpanan token aman Android Keystore. |

---

## 3. Rencana Pengujian & Checklist Verifikasi E2E

### A. Pengujian Unit & Integrasi Automasi

```bash
# 1. Unit Test Go Backend
cd backend && go test -v -cover ./...

# 2. Unit Test Android Client
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew test

# 3. Integration API Test Script
cd backend && ./scripts/test_api.sh
```

### B. Build Executable & APK Rilis

```bash
# Build Go Agent Binary
cd backend && go build -o bin/ubuntu-control-panel cmd/agent/main.go

# Build Release APK Android
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew assembleRelease
```

---

## 4. Checklist Kesiapan Rilis Phase 3

- [x] Spesifikasi `docs/plan/PHASE_3_IMPLEMENTATION.md` dibuat.
- [ ] Optimasi UI/UX & Touch Targets Android Client selesai.
- [x] Unit Test Go Agent passing 100%.
- [x] Unit Test Android Client passing 100%.
- [x] Unit/API integration tersedia; hardware/SSE manual masih wajib dijalankan.
- [x] Build executable `backend/bin/ubuntu-control-panel` tervalidasi.
- [ ] APK release belum dibangun pada audit ini.
- [x] Dokumentasi utama dan naming deployment diperbarui.
