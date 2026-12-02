# Phase 2 Implementation Specification & Roadmap

# Ubuntu Control Panel — Phase 2: Chrome Controller, Application Launcher, Audio & Media Controls

Dokumen ini menjelaskan ruang lingkup (*scope*), arsitektur komponen, daftar file, serta langkah-langkah detail implementasi **Phase 2** dari sistem **Ubuntu Control Panel**.

---

## 1. Tujuan & Ruang Lingkup Phase 2

Phase 2 berfokus pada pembangunan **fitur kontrol interaktif** utama yang menghubungkan tablet **Huawei MatePad 11.5 PaperMatte** dengan desktop **HP OMEN 15 Ubuntu Desktop**.

### Target Capaian Phase 2:

1. **Modul Chrome Controller (Browser Control):**
   - **Backend Go:**
     - Client HTTP Chrome DevTools Protocol (CDP) pada `127.0.0.1:9222`.
     - Endpoints:
       - `GET /api/v1/browser/tabs` (List tab aktif & tab ID)
       - `POST /api/v1/browser/tabs/{id}/activate` (Switch tab by ID)
       - `POST /api/v1/browser/tabs/index/{index}/activate` (Switch tab by index 1–5)
       - `POST /api/v1/browser/tabs/next` (Tab berikutnya)
       - `POST /api/v1/browser/tabs/previous` (Tab sebelumnya)
       - `POST /api/v1/browser/tabs` (Buka tab baru)
       - `POST /api/v1/browser/tabs/close-active` (Tutup tab aktif)
       - `POST /api/v1/browser/tabs/reload-active` (Refresh tab aktif)
     - Penanganan kondisi `503 CHROME_CDP_UNAVAILABLE` jika port 9222 tidak merespons.
   - **Android Client:**
     - `BrowserViewModel.kt` & `BrowserScreen.kt` (Jetpack Compose UI).
     - Tombol akses cepat Tab 1–5, Next, Prev, New Tab, Close Tab, Refresh, dan daftar tab aktif.

2. **Modul Application Launcher (App Launcher):**
   - **Backend Go:**
     - Modul eksekusi allowlist terisolasi (`internal/applications`).
     - Allowlist aplikasi resmi: Chrome (`chrome`), Terminal (`terminal`), Files (`files`), System Monitor (`system-monitor`).
     - Endpoint: `POST /api/v1/applications/{appID}/launch`.
     - Validasi keamanan: Menolak eksekusi shell arbitrer (`403 APP_NOT_ALLOWED`).
   - **Android Client:**
     - `ApplicationsViewModel.kt` & `ApplicationsScreen.kt`.
     - Layout Grid 2x2 dengan kartu aplikasi industrial cyan/green accent & indikator sukses/gagal launch.

3. **Modul Audio Controller (Master Volume & Mute):**
   - **Backend Go:**
     - Integrasi utility `pactl` untuk PulseAudio / PipeWire.
     - Endpoints:
       - `GET /api/v1/audio/status` (Mendapatkan volume & status mute)
       - `POST /api/v1/audio/volume` (Mengatur master volume 0–100%)
       - `POST /api/v1/audio/mute` (Toggle / set status mute)
     - Validasi rentang nilai persentase (0–100%).
   - **Android Client:**
     - Terintegrasi dalam `MediaScreen.kt`.
     - Slider volume interaktif, tombol Mute/Unmute, serta tombol koreksi cepat (-5%, +5%).

4. **Modul Media Controller (MPRIS over D-Bus):**
   - **Backend Go:**
     - Client D-Bus native (`github.com/godbus/dbus/v5`) berkomunikasi dengan MPRIS2 interfaces (`org.mpris.MediaPlayer2.*`).
     - Endpoints:
       - `GET /api/v1/media/status` (Mendapatkan status pemutar & metadata lagu aktif)
       - `POST /api/v1/media/{action}` (`play-pause`, `next`, `previous`, `stop`)
     - Kompatibel dengan Spotify, Chrome YouTube, VLC, & Rhythmbox.
   - **Android Client:**
     - `MediaViewModel.kt` & `MediaScreen.kt`.
     - Kartu *Now Playing* (Judul Lagu, Artis, Pemutar) & tombol kontrol playback interaktif.

5. **Navigasi & Integrasi Sistem:**
   - Pembaharuan `AppNavHost.kt` Android dengan navigasi lengkap ke 5 layar utama:
     1. Dashboard (Live Metrics)
     2. Browser (Chrome Controller)
     3. Applications (App Launcher)
     4. Media (Audio & MPRIS Media Player)
     5. Settings (IP Host & Pairing Connection)
   - Pembaharuan skrip pengujian integrasi REST API (`backend/scripts/test_api.sh`).

---

## 2. Struktur File & Modul Phase 2

### Backend Go (`backend/`)
```text
backend/
├── cmd/
│   └── agent/
│       └── main.go                 # Registrasi router Phase 2 & daemon entrypoint
├── internal/
│   ├── api/
│   │   ├── handlers/
│   │   │   ├── applications.go     # POST /api/v1/applications/{appID}/launch
│   │   │   ├── audio.go            # Audio status, volume, & mute handlers
│   │   │   ├── browser.go          # Chrome CDP tab navigation handlers
│   │   │   ├── media.go            # MPRIS playback control handlers
│   │   │   ├── health.go           # Phase 1 existing
│   │   │   ├── pair.go             # Phase 1 existing
│   │   │   ├── response.go         # Standard JSON response wrapper
│   │   │   └── system.go           # Phase 1 existing
│   │   └── middleware/
│   │       └── auth.go             # Bearer token validation
│   ├── applications/
│   │   └── launcher.go             # Strict allowlist execution engine
│   ├── audio/
│   │   ├── audio.go                # pactl command wrapper
│   │   └── dto.go                  # Audio DTO structs
│   ├── browser/
│   │   ├── client.go               # CDP HTTP client wrapper (127.0.0.1:9222)
│   │   └── dto.go                  # Chrome tab DTO structs
│   ├── media/
│   │   ├── controller.go           # MPRIS D-Bus client wrapper (godbus)
│   │   └── dto.go                  # Media status & track DTO structs
│   ├── auth/                       # Phase 1 existing
│   ├── config/                     # Phase 1 existing
│   └── metrics/                    # Phase 1 existing
└── scripts/
    └── test_api.sh                 # Pengujian integrasi REST API Phase 1 & 2
```

### Android Application (`android/`)
```text
android/
└── app/src/main/java/com/ubuntucontrolpanel/
    ├── app/
    │   └── navigation/
    │       └── AppNavHost.kt       # Rute navigasi lengkap 5 modul
    ├── core/
    │   ├── model/
    │   │   ├── AudioMediaDto.kt    # DTO AudioStatus, SetVolume, MediaStatus, Track
    │   │   ├── BrowserDto.kt       # DTO BrowserStatus, ChromeTab, NewTabRequest
    │   │   ├── PairingDto.kt       # Phase 1 existing
    │   │   └── SystemMetricsDto.kt # Phase 1 existing
    │   └── network/
    │       └── UcpApiService.kt    # Interface Retrofit lengkap Phase 1 & Phase 2
    └── feature/
        ├── applications/
        │   ├── ApplicationsScreen.kt # UI Grid Application Launcher
        │   └── ApplicationsViewModel.kt # ViewModel App Launcher
        ├── browser/
        │   ├── BrowserScreen.kt     # UI Chrome Controller & Tab Manager
        │   └── BrowserViewModel.kt  # ViewModel Chrome Controller
        ├── media/
        │   ├── MediaScreen.kt       # UI Master Volume & MPRIS Media Player
        │   └── MediaViewModel.kt    # ViewModel Audio & Media Controls
        ├── dashboard/               # Phase 1 existing
        └── settings/                # Phase 1 existing
```

---

## 3. Matriks Alur Data Phase 2

### A. Alur Kontrol Browser (Chrome CDP)
```text
[MatePad App]                              [Ubuntu Agent]                         [Google Chrome]
     │                                           │                                       │
     ├────── 1. POST /api/v1/browser/tabs/next ─>│                                       │
     │       (Header: Authorization Bearer)      ├────── 2. GET http://127.0.0.1:9222/json ──>│
     │                                           │<───── 3. List Tabs JSON ──────────────┤
     │                                           ├────── 4. GET /json/activate/{id} ────>│
     │<───── 5. 200 OK { active_tab_id } ────────┤
```

### B. Alur Eksekusi Application Launcher
```text
[MatePad App]                              [Ubuntu Agent]                         [Ubuntu OS]
     │                                           │                                       │
     ├────── 1. POST /api/v1/applications/terminal/launch ──>│                           │
     │                                           ├─ Check Allowlist ("terminal")         │
     │                                           ├─ Valid? -> exec.Command("/usr/bin/gnome-terminal")
     │                                           ├──────────────────────────────────────>│ (Spawn process)
     │<───── 2. 200 OK { pid: 48291 } ───────────┤
```

### C. Alur Kontrol Audio (`pactl`) & Media (MPRIS D-Bus)
```text
[MatePad App]                              [Ubuntu Agent]                         [Linux Audio / D-Bus]
     │                                           │                                       │
     ├────── 1. POST /api/v1/audio/volume ─────>│ (Validasikan 0 <= vol <= 100)          │
     │       { "volume_percent": 50 }            ├─ exec("pactl set-sink-volume ... 50%")─>│
     │<───── 2. 200 OK { volume_percent: 50 } ──┤                                       │
     │                                           │                                       │
     ├────── 3. POST /api/v1/media/play-pause ──>│                                       │
     │                                           ├─ godbus -> org.mpris.MediaPlayer2 ───>│ (Toggle playback)
     │<───── 4. 200 OK { playback_status } ──────┤
```

---

## 4. Rencana Pengujian & Verifikasi Phase 2

### Backend Automated & Integration Test
- Perintah unit test backend:
  ```bash
  cd backend && go test -v -cover ./...
  ```
- Build executable binary:
  ```bash
  cd backend && go build -o bin/ubuntu-control-panel cmd/agent/main.go
  ```
- Skrip pengujian integrasi REST API:
  ```bash
  cd backend && ./scripts/test_api.sh
  ```

### Android Automated Test & Build
- Unit test suite:
  ```bash
  cd android && ./gradlew test
  ```
- Build APK Debug:
  ```bash
  cd android && ./gradlew assembleDebug
  ```

---

## 5. Ringkasan Modul Phase 2 & Kesiapan Rilis (Checklist Phase 2)

- [x] Chrome Controller Module (Backend CDP client & Android `BrowserScreen`)
- [x] Application Launcher Module (Backend strict allowlist & Android `ApplicationsScreen`)
- [x] Audio Controller Module (Backend `pactl` integration & Volume slider)
- [x] Media Controller Module (Backend MPRIS D-Bus client & Android `MediaScreen`)
- [x] Navigasi 5 Layar Utuh di Android (`AppNavHost.kt`)
- [x] Skrip Tes API & Unit Test Lengkap Passing