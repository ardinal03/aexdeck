# System Architecture & Technical Stack

This document defines the high-level system architecture, hardware targets, module specifications, and technology choices for **Ubuntu Control Panel**.

---

## 1. System Overview

Ubuntu Control Panel turns a native Android tablet into a touch-friendly control surface and real-time monitoring dashboard for an Ubuntu Desktop host over a local Wi-Fi network.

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

The system operates strictly within a local network (LAN) without cloud dependencies, guaranteeing low latency, data privacy, and full offline operation after initial local pairing.

---

## 2. Target Hardware Specifications

| Component | Target Hardware / Platform | Key Specs / Roles |
| :--- | :--- | :--- |
| **Android Client** | Huawei MatePad 11.5 PaperMatte | Landscape-first tablet (2200x1440), Android environment, APK deployment. |
| **Ubuntu Host** | HP OMEN 15-en0013ax | Ubuntu 26.04 LTS, GNOME Display Server (Wayland), AMD Ryzen 7 4800H, 64 GB RAM, NVIDIA RTX 2060. |

---

## 3. Technology Stack Decision Matrix

| Layer | Chosen Technology | Rationale & Justification |
| :--- | :--- | :--- |
| **Android Language** | Kotlin | Standard Android language, safe nullability, expressive coroutines. |
| **UI Framework** | Jetpack Compose + Material 3 | Declarative, adaptive tablet UI components, custom industrial dark theme. |
| **Android Architecture** | MVVM + Clean Architecture | Clear separation between Presentation, Domain, and Data layers. |
| **Async & State** | Coroutines + StateFlow | Reactive lifecycle-aware state handling for UI bindings. |
| **Dependency Injection**| Hilt | Standardized Android DI container. |
| **Networking** | OkHttp + Retrofit | HTTPS REST client with custom auth interceptor and event source listener. |
| **Real-time Monitoring**| Server-Sent Events (SSE) | One-way low-overhead event stream from Go agent to Android. |
| **Secret Storage** | Android Keystore API | Encrypted storage for pairing Bearer tokens. |
| **Ubuntu Agent Runtime**| Go (Golang 1.22+) | Static single binary output, zero runtime overhead, minimal memory consumption. |
| **Agent Web Server** | Go `net/http` + `http.ServeMux` | Standard library HTTP server with TLS 1.2+ support. |
| **System Telemetry** | `gopsutil/v3`, `/proc`, `nvidia-smi` | CPU, Memory, Disk, Uptime, and NVIDIA GPU status monitoring. |
| **Audio Control** | `pactl` utility | Native Linux PulseAudio / PipeWire audio control wrapper. |
| **Media Playback** | MPRIS over D-Bus (`godbus/dbus/v5`) | Direct control of MPRIS-compatible Linux media players (Spotify, VLC, Rhythmbox). |
| **Chrome Control** | Chrome DevTools Protocol (CDP) | Direct tab management via loopback interface `127.0.0.1:9222`. |
| **Daemon Execution** | systemd (`ubuntu-control-panel.service`) | Unprivileged background service starting at boot. |

---

## 4. Core System Modules

### A. System Monitoring Dashboard
- Real-time stream of host CPU (percent, cores, temp), RAM, GPU (utilization, VRAM, temp), Storage, and System Uptime.
- Visual connection status indicator (`CONNECTED`, `CONNECTING`, `RECONNECTING`, `DISCONNECTED`).

### B. Chrome Controller
- Chrome tab management via CDP: Switch to Tab 1–5, Next Tab, Prev Tab, New Tab, Close Tab, Reload Tab.
- Bound strictly to `127.0.0.1:9222`.

### C. Application Launcher
- Pre-approved desktop app trigger: Chrome (`chrome`), Terminal (`terminal`), File Manager (`files`), System Monitor (`system-monitor`).
- Uses strict server-side allowlist; execution of arbitrary shell commands is forbidden.

### D. Media & Audio Controller
- Master volume controls: Volume Up (+5%), Volume Down (-5%), Set Volume Slider (0–100%), Mute toggle via `pactl`.
- Media playback controls: Play/Pause, Next Track, Previous Track via D-Bus MPRIS.

---

## 5. Repository & Module Layout

```text
ubuntu-control-panel/
├── android/                             # Kotlin Jetpack Compose Android Application
│   ├── app/                             # Application entry point & Hilt Setup
│   ├── core/
│   │   ├── common/                      # Result wrapper & coroutine dispatchers
│   │   ├── model/                       # Domain models
│   │   ├── network/                     # Retrofit API interface & SSE Client
│   │   ├── database/                    # DataStore preferences & Keystore storage
│   │   └── designsystem/                # Material 3 dark theme & UI components
│   └── feature/                         # UI screens: dashboard, browser, applications, media, settings
├── backend/                             # Go Backend Agent
│   ├── cmd/agent/                       # Main executable entry point
│   ├── internal/
│   │   ├── api/                         # REST & SSE handlers, auth middleware
│   │   ├── audio/                       # pactl audio controller
│   │   ├── browser/                     # Chrome CDP HTTP controller
│   │   ├── launcher/                    # Allowlisted app execution
│   │   ├── media/                       # D-Bus MPRIS client
│   │   ├── metrics/                     # System telemetry collectors
│   │   ├── pairing/                     # PIN pairing & token management
│   │   └── security/                    # TLS & auth utilities
│   └── scripts/                         # Integration test scripts
├── docs/                                # Canonical System Documentation
└── start.sh                             # Systemd service installer & development launcher
```

---

## 6. Architecture & Non-Goals

### Design Principles
1. **MVP-First & Clean Architecture**: Concise data flow, zero unnecessary abstractions.
2. **Local-First & Secure**: No cloud dependencies, strict input validation, non-root systemd service execution.
3. **Resilient Network Handling**: Exponential backoff reconnects for SSE streams and automatic discovery recovery.

### Non-Goals (Out of Scope)
- Remote Desktop / VNC / Screen Mirroring.
- Virtual Mouse / Virtual Trackpad / Keyboard Emulation.
- WAN / Internet remote access outside local Wi-Fi.
- Arbitrary terminal execution or custom scripting engine.
