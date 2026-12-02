# Phase 1 Implementation Specification & Roadmap

# Ubuntu Control Panel — Phase 1: Core Foundation, Security & Pairing, and Live System Dashboard

Dokumen ini menjelaskan ruang lingkup (*scope*), arsitektur komponen, daftar file, serta langkah-langkah detail implementasi **Phase 1** dari sistem **Ubuntu Control Panel**.

---

## 1. Tujuan & Ruang Lingkup Phase 1

Phase 1 berfokus pada pembangunan **fondasi utama** sistem komunikasi dua arah antara tablet **Huawei MatePad 11.5 PaperMatte** dan laptop **HP OMEN 15 Ubuntu Desktop**.

### Target Capaian Phase 1:
1. **Backend Daemon (Go Agent):**
   - Struktur proyek Go modular menggunakan Go 1.22+ (`http.ServeMux`).
   - Manajemen konfigurasi & penyimpanan hash token terenkripsi lokal (`~/.config/ubuntu-control-panel/agent.json` dengan izin `0600`).
   - Alur pembuatan 6-digit PIN acak pada saat agent pertama kali dijalankan, berlaku 24 jam dan hanya sekali pakai.
   - Autentikasi HTTP Bearer Token dengan SHA-256 hash validation middleware.
   - Pengumpul metrik sistem terpadu (`gopsutil` untuk CPU, RAM, Disk, Uptime, serta `nvidia-smi` untuk GPU NVIDIA RTX 2060).
   - Engine **Server-Sent Events (SSE)** Broadcaster dengan fan-out pattern untuk stream metrik real-time setiap 1-2 detik.
   - REST API Endpoints:
     - `GET /api/v1/health` (Unauthenticated)
     - `POST /api/v1/pair` (PIN Authentication & Token Generation)
     - `POST /api/v1/unpair` (Token Revocation)
     - `GET /api/v1/system/snapshot` (Point-in-time metrics)
     - `GET /api/v1/events` (SSE real-time event stream)
   - Unit service `systemd --user` (`ubuntu-control-panel.service`).
   - Skrip pengujian otomatis REST API & SSE (`backend/scripts/test_api.sh`).

2. **Android Client (Kotlin App):**
   - Struktur proyek Android Clean Architecture (Presentation, Domain, Data) dengan Jetpack Compose & Material 3.
   - Depedency Injection terpusat dengan Hilt (`@HiltAndroidApp`).
   - Penyimpanan token aman menggunakan **Android Keystore API** (`KeystoreStorage.kt`).
   - Depedensi DataStore Preferences untuk konfigurasi koneksi IP & Port host.
   - Network layer menggunakan Retrofit, OkHttp, `AuthInterceptor`, dan `SseClient` dengan mekanisme *exponential backoff auto-reconnect*.
   - Antarmuka Dark Industrial Modern (Cyan `#00E5FF` & Green `#00E676` accents):
     - **Pairing Screen:** Halaman konfigurasi IP Host, Port, input PIN 6-digit, dan indikator koneksi.
     - **Dashboard Screen:** Halaman pemantauan metrik CPU, RAM, GPU, Disk, & System Uptime secara real-time via SSE stream.
   - Layout landscape-first yang dioptimalkan untuk layar tablet 11.5 inci (2200x1440).

---

## 2. Struktur File & Modul Phase 1

### Backend Go (`backend/`)
```text
backend/
├── cmd/
│   └── agent/
│       └── main.go                 # Entry point daemon
├── internal/
│   ├── api/
│   │   ├── handlers/
│   │   │   ├── health.go           # GET /api/v1/health
│   │   │   ├── pair.go             # POST /api/v1/pair & POST /api/v1/unpair
│   │   │   ├── response.go         # Standard JSON envelope
│   │   │   └── system.go           # GET /api/v1/system/snapshot
│   │   ├── middleware/
│   │   │   └── auth.go             # Bearer token validation middleware
│   │   └── sse/
│   │       └── broadcaster.go      # SSE event stream fan-out manager
│   ├── auth/
│   │   └── pin.go                  # 6-digit PIN generator & SHA-256 token hasher
│   ├── config/
│   │   └── config.go               # Reading/writing agent.json
│   └── metrics/
│       ├── collector.go            # gopsutil & nvidia-smi telemetry collector
│       └── dto.go                  # System metrics DTO structs
├── deploy/
│   └── systemd/
│       └── ubuntu-control-panel.service    # User systemd service unit
├── scripts/
│   └── test_api.sh                 # Integration API test script
├── go.mod
└── go.sum
```

### Android Application (`android/`)
```text
android/
├── gradle/
│   └── libs.versions.toml          # Gradle Version Catalog
├── build.gradle.kts
├── settings.gradle.kts
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        └── java/com/ubuntucontrolpanel/
            ├── app/
            │   ├── UcpApplication.kt
            │   ├── MainActivity.kt
            │   └── navigation/
            │       └── AppNavHost.kt
            ├── core/
            │   ├── common/
            │   │   ├── Dispatchers.kt
            │   │   └── Result.kt
            │   ├── database/
            │   │   ├── KeystoreStorage.kt
            │   │   └── UserPreferencesRepository.kt
            │   ├── designsystem/
            │   │   ├── component/
            │   │   │   └── MetricCard.kt
            │   │   └── theme/
            │   │       ├── Color.kt
            │   │       └── Theme.kt
            │   ├── model/
            │   │   ├── ApiResponse.kt
            │   │   ├── PairingDto.kt
            │   │   └── SystemMetricsDto.kt
            │   └── network/
            │       ├── AuthInterceptor.kt
            │       ├── SseClient.kt
            │       ├── UcpApiService.kt
            │       └── di/
            │           └── NetworkModule.kt
            └── feature/
                ├── dashboard/
                │   ├── DashboardScreen.kt
                │   └── DashboardViewModel.kt
                └── settings/
                    ├── PairingScreen.kt
                    └── PairingViewModel.kt
```

---

## 3. Matriks Alur Data Phase 1

### A. Alur Pairing Kredensial
```text
[MatePad App]                              [Ubuntu Agent]
     │                                           │
     ├────── 1. POST /api/v1/pair ──────────────>│ (Verifikasi PIN 6-digit)
     │       { "pin": "482910" }                 │
     │                                           ├─ Generasi token 'ucp_tok_...'
     │                                           ├─ Simpan Hash SHA-256 ke agent.json
     │<───── 2. 200 OK { auth_token } ───────────┤
     │                                           │
  (Enkripsi token via Keystore)
```

### B. Alur Monitoring Real-time SSE
```text
[MatePad App]                              [Ubuntu Agent]
     │                                           │
     ├────── 1. GET /api/v1/events?token=... ───>│
     │       (Accept: text/event-stream)         │
     │                                           ├─ Broadcaster melukiskan data tiap 1s
     │<───── 2. event: system.metrics ───────────┤
     │       data: { cpu, ram, gpu, disk }       │
  (Update StateFlow -> Render Compose Meter)
```

---

## 4. Rencana Pengujian & Verifikasi Phase 1

### Backend Automated & Integration Test
- Perintah pengujian unit backend:
  ```bash
  cd backend && go test -v -cover ./...
  ```
- Executable build:
  ```bash
  cd backend && go build -o bin/ubuntu-control-panel cmd/agent/main.go
  ```
- Perintah pengujian integrasi REST API & SSE:
  ```bash
  cd backend && ./scripts/test_api.sh
  ```

### Android Automated Test & Build
- Unit test suite:
  ```bash
  cd android && ./gradlew test
  ```
- Build APK Debug & Release:
  ```bash
  cd android && ./gradlew assembleDebug
  ```

---

## 5. Rencana Phase Berikutnya (Preview)

- **Phase 2:** Modul Chrome Controller (CDP Port 9222 Integration), Application Launcher (Strict Allowlist Execution), Audio Master Volume Controller (`pactl`), dan Media Player Controller (MPRIS D-Bus integration).
- **Phase 3:** Polishing UI/UX, End-to-End Testing di MatePad 11.5 asli & HP OMEN Ubuntu, serta pembuatan dokumentasi lisensi & rilis.
