# Ubuntu Control Panel

A native Android control surface application designed for dedicated **Macro Execution** and **Master Volume Control** of an Ubuntu Desktop host over a local Wi-Fi network.

Primary target client device: **Huawei MatePad 11.5 PaperMatte** (Landscape tablet interface).  
Primary target host device: **HP OMEN 15 Laptop** running **Ubuntu 26.04 LTS (GNOME / Wayland)**.

---

## Architecture Overview

```text
┌──────────────────────────────────────┐       Local Wi-Fi HTTPS (REST)            ┌─────────────────────────────────────┐
│    Android Client (MatePad 11.5)     │  ─────────────────────────────────►  │    Ubuntu Backend Agent & Desktop   │
│                                      │                                      │    GUI Bridge (Go)                       │
│  • Single Scrollable Control Screen  │  ◄─────────────────────────────────  │                                     │
│  • Master Volume Slider + Mute Icon  │         QR Code Authentication       │  • REST API (net/http + ServeMux)   │
│  • Configurable Macro Quick Action   │                                      │  • Audio Controller (pactl)         │
│  • Camera QR Code Auto-Pairing       │                                      │  • Macro Executor (allowlist/custom)│
│  • Material 3 + Jetpack Compose UI   │                                      │  • Desktop GUI Bridge (QR display)  │
└──────────────────────────────────────┘                                      └─────────────────────────────────────┘
```

The system comprises two core components:
1. **Android Application (`android/`)**: Native Kotlin application providing a single, clean scrollable control screen containing a Master Volume slider with dynamic mute icon, configurable macro quick actions, and exclusive QR Code pairing.
2. **Ubuntu Backend Agent & Desktop GUI (`backend/`)**: A Go backend service (`ubuntu-control-panel.service`) and Desktop GUI bridge application interfacing with PulseAudio/PipeWire (`pactl`), configurable macro executor (`macros.json`), and QR code renderer.

---

## Canonical Documentation Index

All technical specifications, API contracts, deployment guides, and maintenance logs are maintained in four single-source-of-truth documents:

1. 🏛️ **[`docs/ARCHITECTURE.md`](./docs/ARCHITECTURE.md)** — System architecture, hardware targets, technology stack decisions, and project layout.
2. 🔐 **[`docs/API_AND_SECURITY.md`](./docs/API_AND_SECURITY.md)** — REST API specification, error codes, and QR Code pairing security model.
3. 🚀 **[`docs/DEPLOYMENT_AND_TESTING.md`](./docs/DEPLOYMENT_AND_TESTING.md)** — Service management (`./start.sh`), prerequisites, automated unit tests, and manual E2E checklist.
4. 📋 **[`docs/PROJECT_LOG.md`](./docs/PROJECT_LOG.md)** — Active technical debt registry, architectural decision log, and roadmap milestones.

---

## Quick Start (Ubuntu Host)

Deploy the system service and desktop launcher using `./start.sh`:

```bash
./start.sh install
./start.sh status
```

- **Installed Binary**: `/usr/bin/ubuntu-control-panel` (or `backend/bin/ubuntu-control-panel` in dev)
- **Persistent State**: `~/.config/ubuntu-control-panel/agent.json` & `~/.config/ubuntu-control-panel/macros.json`
- **Default API**: `https://<lan-ip>:8080`

---

## Build & Test Commands

### 1. Run Automated Unit Tests

```bash
# Backend Go Unit Tests
cd backend && go test -v -cover ./...

# Android Kotlin Unit Tests
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew test
```

### 2. Build Binaries & APK

```bash
# Build Go Agent Binary (Output: backend/bin/ubuntu-control-panel)
cd backend && go build -o bin/ubuntu-control-panel cmd/agent/main.go

# Build Android Release APK (Output: android/app/build/outputs/apk/release/app-release.apk)
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew assembleRelease
```

---

## Core Feature Summary

- **Exclusive QR Code Pairing**: 1-tap camera scanning auto-pairs Android tablet with Ubuntu host.
- **Master Volume Control**: Smooth volume slider (0–100%) paired with a left-side dynamic speaker icon acting as Mute / Unmute toggle (🔊 / 🔉 / 🔈 / 🔇).
- **Configurable Macro Engine**: Launch pre-approved applications (Chrome, Terminal, Files, System Monitor) and user-defined custom macros configured on Ubuntu (`macros.json`).
- **Single Scrollable Interface**: Clean, lightweight, single-screen tablet interface for instant touch access without extra tab clutter.
- **Ubuntu Desktop GUI Bridge**: Desktop app on Ubuntu to visually render pairing QR Code, manage custom macros, and monitor backend service.

---

## Security Highlights

- **Local Network Only**: Operates strictly within local Wi-Fi; zero public internet exposure.
- **QR PIN Pairing & Bearer Tokens**: Cryptographically random Bearer tokens stored in Android Keystore.
- **Validated Macro Allowlist**: Shell execution restricted to validated application entries and custom macro commands registered in `macros.json`.
- **Non-Root Daemon**: Agent executes as an unprivileged service via systemd.
