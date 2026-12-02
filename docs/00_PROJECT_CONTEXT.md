# Ubuntu Control Panel — Native Android APK

## 1. Project Overview
Membangun aplikasi Android native untuk mengontrol Ubuntu Desktop dari **Huawei MatePad 11.5 PaperMatte** melalui jaringan Wi-Fi lokal.

Aplikasi berfungsi sebagai:
- Stream Deck / Macro Pad
- System Monitor
- Application Controller
- Browser Controller
- Media Controller

Aplikasi Android menjadi pusat kontrol dengan antarmuka *touch-friendly*, sementara Ubuntu menjalankan *backend service* untuk menerima dan mengeksekusi perintah.

### Dokumentasi Spesifikasi Terkait
1. [`01_TECH_STACK.md`](./01_TECH_STACK.md) — Keputusan stack teknologi & arsitektur modul.
2. [`02_API_CONTRACT.md`](./02_API_CONTRACT.md) — Spesifikasi REST API, SSE, & pemetaan DTO.
3. [`03_SECURITY_AND_PAIRING.md`](./03_SECURITY_AND_PAIRING.md) — Protokol pairing, autentikasi, & keamanan.
4. [`04_SETUP_AND_DEPLOYMENT.md`](./04_SETUP_AND_DEPLOYMENT.md) — Panduan setup Go Agent systemd & APK Android.
5. [`05_TESTING_AND_VERIFICATION.md`](./05_TESTING_AND_VERIFICATION.md) — Strategi pengujian, skrip tes API, & E2E checklist.

---

## 2. Target Devices

### Android Client
- **Device:** Huawei MatePad 11.5 PaperMatte
- **Platform:** Android-compatible environment
- **Output:** Installable APK
- **Interface:** Native Android application
- **Orientation:** Landscape-first

### Ubuntu Host
- **Device:** HP OMEN 15-en0013ax
- **OS:** Ubuntu 26.04.1 LTS
- **Desktop:** GNOME
- **Display Server:** Wayland
- **CPU:** AMD Ryzen 7 4800H
- **RAM:** 64 GB DDR4
- **GPU:** NVIDIA RTX 2060

---

## 3. Technology Stack

### Android Application
- Kotlin
- Jetpack Compose
- Material 3
- Kotlin Coroutines
- StateFlow
- Retrofit / OkHttp
- Kotlinx Serialization
- Hilt

### Ubuntu Backend
- Go (Golang) lightweight local service
- REST API
- Server-Sent Events (SSE) for real-time monitoring
- Linux system integration (`pactl`, `dbus`, `gopsutil`)
- Non-root execution (`systemd --user`)

---

## 4. MVP Modules

### A. Dashboard
Menampilkan:
- Ubuntu connection status & health indicator
- CPU utilization (persentase, jumlah core, suhu)
- RAM utilization (digunakan, total, persentase)
- GPU utilization (nama, persentase, memori digunakan/total, suhu)
- Storage utilization (digunakan, total, persentase)
- System uptime

*Data diperbarui otomatis dengan SSE stream real-time.*

### B. Chrome Controller
Kontrol Google Chrome:
- Switch to Tab 1–5 (atau navigasi berdasarkan ID & Indeks Tab)
- Next Tab
- Previous Tab
- New Tab
- Close Current Tab
- Refresh Current Tab

*Menggunakan Chrome DevTools Protocol (CDP) via loopback 127.0.0.1:9222.*

### C. Application Launcher
Tombol untuk meluncurkan aplikasi terdaftar:
- Launch Chrome (`chrome`)
- Launch Terminal (`terminal`)
- Launch File Manager (`files`)
- Launch System Monitor (`system-monitor`)

*Menggunakan Strict Allowlist tanpa eksekusi shell arbitrer.*

### D. Media Controller
- Volume Up (+5%)
- Volume Down (-5%)
- Mute / Unmute
- Volume Slider (0–100%)
- Play / Pause
- Previous Track
- Next Track

*Menggunakan Linux audio controls (`pactl`) dan MPRIS over D-Bus (`godbus/dbus`).*

---

## 5. Architecture

### Android APK
- Native UI (Jetpack Compose + Material 3)
- Dashboard state management (MVVM + StateFlow)
- Network communication (Retrofit + OkHttp + SSE listener)
- Secure token storage (Android Keystore)

### Ubuntu Backend
- HTTP API (REST & SSE via Go `net/http`)
- Server-Sent Events (SSE event broadcaster)
- System metrics provider (`gopsutil` + `/proc`)
- Chrome integration (CDP HTTP Client)
- Application launcher (Allowlist process executor)
- Audio (`pactl`) and media integration (MPRIS D-Bus)

### Communication Flow
```text
Android APK → Local Wi-Fi (HTTP REST / SSE) → Ubuntu Backend (Go Agent) → Linux System Services
```

---

## 6. Security
- Local network only (Home/Private LAN)
- Authenticated communication (6-digit PIN pairing yang berlaku 24 jam dan sekali pakai & Bearer tokens)
- Strict command allowlist (no arbitrary shell execution)
- No root privileges (`systemd --user`)
- CDP isolation (`127.0.0.1:9222`)
- Validation of all incoming request parameters

---

## 7. UI/UX
**Design Direction:** Dark Industrial Modern
- Dark charcoal background (`#121212`)
- Gray surfaces (`#1E1E1E` / `#2D2D2D`)
- Cyan/Green accents (`#00E5FF` / `#00E676`)
- Material 3 components
- Large touch targets (minimal 48dp)
- Landscape-first layout (optimized for 11.5" 2200x1440 display)
- Persistent connection status bar

### Main Navigation
1. Dashboard
2. Browser
3. Applications
4. Media
5. Connection Settings

---

## 8. Development Principles
- MVP-first
- Native Android application
- Clean Architecture (Presentation, Domain, Data)
- MVVM pattern with state-driven UI
- Separate data, domain, and presentation layers
- Avoid unnecessary abstractions
- Minimize external dependencies
- Document architecture and API contracts before implementation

---

## 9. Non-Goals
*Not included in MVP:*
- Remote Desktop / Screen Mirroring
- Virtual Keyboard / Virtual Mouse
- Cloud Synchronization / Remote Access outside LAN
- Custom Macro Builder / Multi-action Macros
- Plugin System
- Automation Engine / Scheduler

---

## 10. Acceptance Criteria
MVP is complete when:
1. Android APK installs and runs on MatePad 11.5 PaperMatte.
2. Android can pair with Ubuntu backend using 6-digit PIN and store Bearer token.
3. Dashboard displays real-time system metrics (CPU, RAM, GPU, Storage, Uptime) via SSE.
4. Chrome tabs can be controlled individually (Tab 1–5, Next, Prev, New, Close, Reload).
5. Ubuntu applications can be launched via allowlist (`chrome`, `terminal`, `files`, `system-monitor`).
6. Ubuntu master volume and mute state can be controlled via touch.
7. Media playback (Play/Pause, Prev, Next) can be controlled via MPRIS.
8. Connection failures and reconnects are handled gracefully.
9. All primary controls work smoothly through touch in landscape orientation.
10. Core functionality operates without internet access after initial local Wi-Fi setup.

---

## 11. Future Development
- Custom Macro Builder & multi-action macros
- Custom dashboard layouts & draggable widgets
- Process Manager (view & terminate user processes)
- Network Interface Monitor
- Window Management controls
- Clipboard Sharing between MatePad and Ubuntu
