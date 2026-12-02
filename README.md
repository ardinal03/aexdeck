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
2. **Ubuntu Backend Agent (`backend/`)**: A lightweight Go service running as an unprivileged systemd service (`ubuntu-control-panel.service`), interfacing directly with Linux system services (`pactl`, D-Bus MPRIS, Chrome DevTools Protocol, and system metrics).

---

## Canonical Documentation Index

All technical specifications, API contracts, deployment guides, and maintenance logs are maintained in four single-source-of-truth documents:

1. 🏛️ **[`docs/ARCHITECTURE.md`](./docs/ARCHITECTURE.md)** — System architecture, hardware targets, technology stack decisions, and project layout.
2. 🔐 **[`docs/API_AND_SECURITY.md`](./docs/API_AND_SECURITY.md)** — REST API specification, real-time SSE stream events, error codes, and PIN pairing security model.
3. 🚀 **[`docs/DEPLOYMENT_AND_TESTING.md`](./docs/DEPLOYMENT_AND_TESTING.md)** — Systemd service management (`./start.sh`), local network/CDP prerequisites, automated test commands, and manual E2E checklist.
4. 📋 **[`docs/PROJECT_LOG.md`](./docs/PROJECT_LOG.md)** — Active technical debt registry, release gates, implemented milestones, and future roadmap.

---

## Quick Start (Ubuntu Host)

Deploy the system service `ubuntu-control-panel.service` using the unified launcher script:

```bash
./start.sh install
./start.sh status
```

- **Service Name**: `ubuntu-control-panel.service`
- **Installed Binary**: `/usr/bin/ubuntu-control-panel` (or `backend/bin/ubuntu-control-panel` in dev)
- **Persistent State**: `/var/lib/ubuntu-control-panel/agent.json` (or `~/.config/ubuntu-control-panel/agent.json`)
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

### 2. Run API Integration Tests

```bash
cd backend && ./scripts/test_api.sh
```

### 3. Build Binaries & APK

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

- **Dashboard**: Real-time visualization of CPU, RAM, GPU, storage utilization, CPU/GPU temperatures, uptime, and agent status.
- **Chrome Controller**: Switch tabs (1–5 or by ID/index), next/previous tab, open new tab, close current tab, and refresh current tab via Chrome DevTools Protocol (`9222`).
- **Application Launcher**: Touch controls to launch registered desktop applications (`chrome`, `terminal`, `files`, `system-monitor`).
- **Media Controller**: Master volume slider, mute toggle (`pactl`), and media playback control (Play/Pause, Next, Previous) via MPRIS D-Bus integration.

---

## Security Highlights

- **Local Network Only**: Operates strictly within local Wi-Fi; zero public internet exposure.
- **PIN Pairing & Bearer Tokens**: Authenticated communication using token secret stored in Android Keystore.
- **Strict Allowlist**: No arbitrary shell command execution; only pre-approved system utilities and binaries are invoked.
- **Non-Root Daemon**: Agent executes as an unprivileged service via systemd.
- **Chrome CDP Isolation**: Port `9222` bound strictly to `127.0.0.1` loopback.
