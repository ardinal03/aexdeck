# Stack Teknologi (TECH_STACK.md)

# Ubuntu Control Panel — Technical Stack & Architecture

Dokumen ini menjelaskan keputusan stack teknologi, arsitektur modul, dan pertimbangan teknis untuk pengembangan **Ubuntu Control Panel**.

---

## 1. Ringkasan Proyek

Ubuntu Control Panel adalah aplikasi Android native yang mengubah tablet **Huawei MatePad 11.5 PaperMatte** menjadi permukaan kontrol berbasis sentuh (*control surface*) untuk desktop Ubuntu.

Sistem terdiri dari dua komponen utama:

1. **Android Client:** Aplikasi APK native untuk pemantauan sistem dan kontrol jarak jauh.
2. **Ubuntu Agent:** Layanan lokal ringan (*lightweight local service*) yang mengekspos API terbatas dan terintegrasi dengan layanan Linux, Chrome DevTools Protocol, audio, dan media.

MVP berkomunikasi melalui jaringan Wi-Fi lokal (REST/SSE over HTTPS TLS 1.2+). Sistem tetap berfungsi 100% tanpa koneksi internet setelah proses pairing selesai.

---

## 2. Keputusan Teknologi Akhir

| Area | Teknologi Terpilih | Alasan Keputusan |
| :--- | :--- | :--- |
| **Bahasa Android** | Kotlin | Bahasa standar native Android dengan penanganan tipe data yang aman dan ekspresif. |
| **UI Framework** | Jetpack Compose + Material 3 | Antarmuka tablet yang native, adaptif, deklaratif, dan responsif sentuhan. |
| **Arsitektur Android** | MVVM + Clean Architecture | Pemisahan yang jelas antara antarmuka (Presentation), logika bisnis (Domain), dan data (Data). |
| **Async / State Android** | Coroutines + StateFlow | Penanganan tugas asinkron yang *lifecycle-aware* dan state UI yang dapat diobservasi. |
| **Dependency Injection** | Hilt | Manajemen dependensi yang terstandarisasi untuk Android. |
| **Networking Android** | OkHttp + Retrofit | Client REST HTTPS dengan TLS identity pinning dan interceptor autentikasi. |
| **Live Monitoring** | Server-Sent Events (SSE) | Stream event satu arah (Ubuntu ke Android) via OkHttp EventSource; lebih sederhana dibanding WebSocket untuk metrik. |
| **Serialisasi Data** | Kotlinx Serialization | Serialisasi JSON native Kotlin yang cepat dan *type-safe*. |
| **Penyimpanan Lokal** | DataStore Preferences | Menyimpan preferensi aplikasi (IP host, port) secara terstruktur. |
| **Penyimpanan Rahasia** | Android Keystore | Melindungi token autentikasi pairing agar tidak dapat diekstrak. |
| **Bahasa Backend Ubuntu** | Go (Golang) | Executable tunggal tanpa runtime eksternal, sangat cepat, dan hemat memori. |
| **HTTPS Server Ubuntu** | Go `net/http` + `crypto/tls` | Listener HTTPS TLS 1.2+ dengan sertifikat identity lokal persisten. |
| **Routing API** | Go standard library `http.ServeMux` | Cukup powerful dan bawaan stdlib Go 1.22+. |
| **Metrik Linux** | `github.com/shirou/gopsutil/v3` & `/proc` | Pengambilan metrik CPU, RAM, Disk, dan Uptime. |
| **Metrik GPU NVIDIA** | Execution `nvidia-smi` | Akses data telemetri GPU NVIDIA RTX 2060. |
| **Kontrol Audio** | Utility `pactl` | Kompatibel dengan PulseAudio dan PipeWire audio server. |
| **Kontrol Media** | MPRIS over D-Bus (`github.com/godbus/dbus/v5`) | Kontrol pemutar media Linux secara native tanpa CLI wrapper. |
| **Kontrol Browser** | Chrome DevTools Protocol (CDP) | Manajemen tab Google Chrome via port debug 9222. |
| **Layanan Daemon** | systemd system/user | Pemasangan sistem memakai service level sistem dan mode development memakai `systemd --user`; keduanya tanpa menjalankan proses sebagai root. |
| **Build System** | Gradle Kotlin DSL + Version Catalog | Build terstruktur dengan manajemen dependensi terpusat (`libs.versions.toml`). |

---

## 3. Stack & Arsitektur Aplikasi Android

### Platform dan Build
- **Bahasa:** Kotlin (Target Java 17 compatibility).
- **UI Framework:** Jetpack Compose + Material 3.
- **Sistem Build:** Gradle Kotlin DSL.
- **Manajemen Versi:** Gradle Version Catalog (`gradle/libs.versions.toml`).

### Struktur Modul
Sistem menggunakan struktur modular berbasis fitur (*feature-based modularization*):

```text
android/
├── app/                        # Main entry point & Hilt Application class
├── core/
│   ├── common/                 # Dispatchers, Result wrapper, utilities
│   ├── model/                  # Data models & domain entities
│   ├── network/                # Retrofit API interface, OkHttp client, SSE EventSource
│   ├── database/               # DataStore & Keystore security wrapper
│   └── designsystem/           # Color palette, Typography, Base Components
└── feature/
    ├── dashboard/              # UI & ViewModel untuk System Monitoring
    ├── browser/                # UI & ViewModel untuk Chrome Tab Control
    ├── applications/           # UI & ViewModel untuk App Launcher
    ├── media/                  # UI & ViewModel untuk Audio & Media Controls
    └── settings/               # UI & ViewModel untuk IP/PIN Pairing
```

### Pustaka Android Utama
- **Jetpack Compose BOM** (Material 3, UI Tooling, Foundation).
- **Navigation Compose** (Navigasi antar layar).
- **Lifecycle ViewModel Compose** (`viewModel()` integration).
- **Kotlin Coroutines & Flow** (Asynchronous stream management).
- **Hilt** (`com.google.dagger:hilt-android`).
- **Retrofit & OkHttp** (`com.squareup.retrofit2:retrofit`, `com.squareup.okhttp3:okhttp`, `okhttp3-eventsource`).
- **Kotlinx Serialization** (`org.jetbrains.kotlinx:kotlinx-serialization-json`).
- **Android Security Crypto** (`androidx.security:security-crypto`).

### Resiliensi Koneksi (Network Resiliency)
- **SSE Auto-Reconnect:** Listener SSE di Android dilengkapi mekanisme *exponential backoff* jika Wi-Fi terputus sementara.
- **Connection State Machine:** UI menampilkan state `DISCONNECTED`, `CONNECTING`, `CONNECTED`, dan `RECONNECTING` secara visual.

---

## 4. Stack & Arsitektur Ubuntu Agent

### Runtime dan Struktur Proyek
- **Bahasa:** Go (Golang 1.22+).
- **Build Output:** Binary tunggal `ubuntu-control-panel`.
- **Logging:** Structured logging bawaan `log/slog`.
- **Process Manager:** `systemd --user` unit service.

Struktur Direktori Backend:
```text
backend/
├── cmd/
│   └── agent/
│       └── main.go              # Entry point Go Agent
├── internal/
│   ├── api/
│   │   ├── handlers/            # REST API handler functions
│   │   ├── middleware/          # Auth, CORS, & Logging middleware
│   │   └── sse/                 # SSE broadcaster manager
│   ├── auth/                    # PIN generation & token verification
│   ├── config/                  # Reading/writing agent.json
│   ├── metrics/                 # System, CPU, RAM, GPU, Disk collectors
│   ├── browser/                 # Chrome CDP HTTP client wrapper
│   ├── applications/            # Process launcher & allowlist check
│   ├── audio/                   # pactl CLI executor
│   └── media/                   # MPRIS D-Bus client controller
├── scripts/
│   └── test_api.sh              # Integration testing script
├── deploy/
│   └── systemd/                 # ubuntu-control-panel.service unit file
├── go.mod
├── go.sum
└── README.md
```

### Modul Pengumpul Metrik System (Metrics Collector)
- Menggunakan `github.com/shirou/gopsutil/v3/cpu`, `ram`, `disk`, `host`.
- Untuk GPU NVIDIA RTX 2060: Mengeksekusi `nvidia-smi --query-gpu=utilization.gpu,memory.used,memory.total,temperature.gpu --format=csv,noheader,nounits` secara periodik.
- **Sampling Manager:** Interval pengambilan sampel 1-2 detik yang didistribusikan ke seluruh client terkoneksi via kanal SSE (*fan-out pattern*).

---

## 5. Desain Komunikasi

### REST API (Command & Control)
Menggunakan standar HTTP REST dengan format payload JSON:
- `POST /api/v1/pair`
- `POST /api/v1/unpair`
- `GET /api/v1/health`
- `GET /api/v1/system/snapshot`
- `GET /api/v1/browser/tabs`
- `POST /api/v1/browser/tabs/{id}/activate`
- `POST /api/v1/browser/tabs/index/{index}/activate`
- `POST /api/v1/browser/tabs/next`
- `POST /api/v1/browser/tabs/previous`
- `POST /api/v1/browser/tabs`
- `POST /api/v1/browser/tabs/close-active`
- `POST /api/v1/browser/tabs/reload-active`
- `POST /api/v1/applications/{appID}/launch`
- `GET /api/v1/audio/status`
- `POST /api/v1/audio/volume`
- `POST /api/v1/audio/mute`
- `GET /api/v1/media/status`
- `POST /api/v1/media/{action}` (`play-pause`, `next`, `previous`, `stop`)

### Server-Sent Events / SSE (Live Monitoring Stream)
- Endpoint: `GET /api/v1/events`
- Tipe event stream:
  - `system.metrics`: Transmisi metrik CPU, RAM, GPU, Disk, Uptime.
  - `agent.status`: Informational status heartbeat.
  - `browser.status`: Perubahan struktur tab aktif.

---

## 6. Urutan Implementasi Modul

1. **Setup Repository & Base Skeleton:**
   - Inisialisasi modul Android (Gradle Version Catalog, Hilt, Navigation).
   - Inisialisasi Go Agent (`go mod init`, `cmd/agent/main.go`).
2. **Keamanan & Pairing:**
   - Middleware autentikasi di Go (`internal/auth`).
   - Penyimpanan rahasia di Android Keystore & DataStore (`core/database`).
3. **Live Monitoring & Dashboard:**
   - Poller metrik Go & handler SSE broadcaster.
   - Screen Dashboard & SSE listener di Android (Coroutines Flow).
4. **Chrome Tab Controller:**
   - Go CDP HTTP client wrapper ke `127.0.0.1:9222`.
   - UI & ViewModel Browser Controller di Android.
5. **Application Launcher:**
   - Modul allowlist execution di Go.
   - UI Grid launcher di Android.
6. **Audio & Media Controller:**
   - `pactl` wrapper & MPRIS D-Bus client di Go.
   - Master volume slider & media player UI di Android.
7. **Testing & End-to-End Polish:**
   - Skrip tes API (`test_api.sh`).
   - Pengujian fisik pada MatePad 11.5 dan HP OMEN Ubuntu.
