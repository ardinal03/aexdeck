# Ubuntu Control Panel

A native Android control panel application designed to monitor and control an Ubuntu Desktop host over a local Wi-Fi network.

Primary target client device: **Huawei MatePad 11.5 PaperMatte** (Landscape tablet interface).  
Primary target host device: **HP OMEN 15 Laptop** running **Ubuntu 26.04 LTS (GNOME / Wayland)**.

---

## Architecture Overview

```text
┌──────────────────────────────────────┐       Local Wi-Fi HTTPS (REST + SSE)       ┌─────────────────────────────────────┐
│    Android Client (MatePad 11.5)     │  ─────────────────────────────────►  │    Ubuntu Backend Agent (Go)       │
│                                      │                                      │                                     │
│  • Material 3 + Jetpack Compose UI   │  ◄─────────────────────────────────  │  • REST API (net/http + ServeMux)   │
│  • Kotlin Coroutines & StateFlow     │           Live SSE Metrics           │  • System Metrics (gopsutil, proc)  │
│  • OkHttp & Retrofit Networking      │                                      │  • Chrome CDP Controller (9222)     │
│  • Android Keystore Security         │                                      │  • Audio (pactl) & Media (MPRIS)    │
└──────────────────────────────────────┘                                      └─────────────────────────────────────┘
```

The system comprises two core components:
1. **Android Application (`android/`)**: Native Kotlin application providing touch-friendly controls and real-time system monitoring visualizations.
2. **Ubuntu Backend Agent (`backend/`)**: A lightweight Go service running as a non-root systemd user daemon, interfacing directly with Linux system services (`pactl`, D-Bus MPRIS, Chrome DevTools Protocol, and system metrics).

---

## Quick Start (Ubuntu Host)

Cukup jalankan skrip otomatis dari terminal atau **klik 2x pada launcher Desktop**:

```bash
./start.sh
```

Atau klik 2x icon **`Ubuntu Control Panel`** pada **Desktop Ubuntu** Anda. Skrip akan secara otomatis:
- Memeriksa dependensi (`go`, `pactl`, `jq`, `curl`).
- Mengkompilasi backend agent Go.
- Memasang daemon `systemd` user (`ubuntu-agent.service`).
- Membuat launcher Desktop (`.desktop`) untuk penggunaan berikutnya.
- Menampilkan **Alamat IP Host** dan **PIN Pairing 6-digit** untuk dimasukkan di tablet Anda.

### Sub-command Manajemen:
- `./start.sh status`  : Cek status layanan `ubuntu-agent.service`
- `./start.sh logs`    : Tampilkan log real-time daemon
- `./start.sh restart` : Restart daemon agent
- `./start.sh stop`    : Hentikan daemon agent
- `./start.sh test`    : Jalankan skrip pengujian API otomatis


---

## Documentation Index

The complete specification, technical architecture, and implementation roadmaps are documented in the [`docs/`](./docs/) directory:

1. **[`00_PROJECT_CONTEXT.md`](./docs/00_PROJECT_CONTEXT.md)** — Project overview, hardware targets, MVP module breakdown, non-goals, and acceptance criteria.
2. **[`01_TECH_STACK.md`](./docs/01_TECH_STACK.md)** — Detailed technology choices, system architecture, package organization, and framework justifications.
3. **[`02_API_CONTRACT.md`](./docs/02_API_CONTRACT.md)** — Comprehensive specification of REST endpoints, SSE streams, JSON payloads, error codes, and Kotlin/Go DTO mappings.
4. **[`03_SECURITY_AND_PAIRING.md`](./docs/03_SECURITY_AND_PAIRING.md)** — Security model, PIN-based pairing flow, Bearer token authentication, credential storage, and command allowlisting.
5. **[`04_SETUP_AND_DEPLOYMENT.md`](./docs/04_SETUP_AND_DEPLOYMENT.md)** — Step-by-step setup guide for compiling and running the Go agent (systemd user unit, UFW, Chrome CDP) and building/installing the Android APK.
6. **[`05_TESTING_AND_VERIFICATION.md`](./docs/05_TESTING_AND_VERIFICATION.md)** — Testing strategy, unit test coverage, automated API integration testing script (`test_api.sh`), and manual End-to-End verification checklist.
7. **Implementation Roadmaps:**
   - [`PHASE_1_IMPLEMENTATION.md`](./docs/plan/PHASE_1_IMPLEMENTATION.md) — Core Foundation, Security & Pairing, Live System Dashboard.
   - [`PHASE_2_IMPLEMENTATION.md`](./docs/plan/PHASE_2_IMPLEMENTATION.md) — Chrome Controller, App Launcher, Audio & Media Controls.
   - [`PHASE_3_IMPLEMENTATION.md`](./docs/plan/PHASE_3_IMPLEMENTATION.md) — UI/UX Polishing, End-to-End Verification, Release Packaging & Documentation.

---

## Verification & Build Commands

### 1. Run Automated Unit Tests

```bash
# Backend Go Unit Tests
cd backend && go test -v -cover ./...

# Android Kotlin Unit Tests
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew test
```

### 2. Run API Integration Tests

```bash
cd backend && ./scripts/test_api.sh
```

### 3. Build Executable Binary & Android Release APK

```bash
# Build Go Agent Binary (Output: backend/bin/ubuntu-agent)
cd backend && go build -o bin/ubuntu-agent cmd/agent/main.go

# Build Android Release APK (Output: android/app/build/outputs/apk/release/app-release.apk)
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew assembleRelease
```

---

## MVP Modules Summary

- **Dashboard**: Real-time visualization of CPU, RAM, GPU, storage utilization, CPU/GPU temperatures, uptime, and agent status.
- **Chrome Controller**: Switch tabs (1–5 or by ID/index), next/previous tab, open new tab, close current tab, and refresh current tab.
- **Application Launcher**: Touch controls to launch registered desktop applications (`chrome`, `terminal`, `files`, `system-monitor`).
- **Media Controller**: Master volume slider, mute toggle, and media playback control (Play/Pause, Next, Previous) via MPRIS D-Bus integration.

---

## Security Highlights

- **Local Network Only**: Operates strictly within local Wi-Fi; zero public internet exposure.
- **PIN Pairing & Bearer Tokens**: Authenticated communication using token secret stored in Android Keystore.
- **Strict Allowlist**: No arbitrary shell command execution; only pre-approved system utilities and binaries are invoked.
- **Non-Root Daemon**: Agent executes as a standard user daemon via `systemd --user`.
- **Chrome CDP Isolation**: Port `9222` bound strictly to `127.0.0.1` loopback.
- **PIN Pairing One-Time**: PIN 6-digit acak berlaku selama 24 jam dan dibatalkan setelah pairing berhasil.

---

## Development & Repository Structure

```text
ubuntu-control-panel/
├── android/                 # Kotlin Jetpack Compose Android application
├── backend/                 # Go lightweight backend agent
└── docs/                    # Architecture, API contract, and deployment docs
```
