# System Architecture & Technical Stack

This document defines the high-level system architecture, hardware targets, module specifications, and technology choices for **Ubuntu Control Panel**.

---

## 1. System Overview

Ubuntu Control Panel turns a native Android tablet into a dedicated, touch-friendly **Macro & Volume Control surface** for an Ubuntu Desktop host over a local Wi-Fi network.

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

The system operates strictly within a local network (LAN) without cloud dependencies, guaranteeing low latency, data privacy, and zero internet overhead.

---

## 2. Target Hardware Specifications

| Component | Target Hardware / Platform | Key Specs / Roles |
| :--- | :--- | :--- |
| **Android Client** | Huawei MatePad 11.5 PaperMatte | Landscape-first tablet (2200x1440), Android environment, single scrollable control view. |
| **Ubuntu Host** | HP OMEN 15 Laptop | Ubuntu 26.04 LTS, GNOME Display Server (Wayland), AMD Ryzen 7 4800H, 64 GB RAM, NVIDIA RTX 2060. |

---

## 3. Technology Stack Decision Matrix

| Layer | Chosen Technology | Rationale & Justification |
| :--- | :--- | :--- |
| **Android Language** | Kotlin | Standard Android language, safe nullability, expressive coroutines. |
| **UI Framework** | Jetpack Compose + Material 3 | Single scrollable screen layout with industrial dark theme. |
| **Android Architecture** | MVVM + Clean Architecture | Clear separation between Presentation, Domain, and Data layers. |
| **Async & State** | Coroutines + StateFlow | Reactive lifecycle-aware state handling. |
| **Dependency Injection**| Hilt | Standardized Android DI container. |
| **Networking** | OkHttp + Retrofit | HTTPS REST client with Bearer auth interceptor. |
| **QR Code Scanner** | ZXing / CameraX QR Barcode Reader | Fast 1-tap QR scanning & auto-pairing. |
| **Secret Storage** | Android Keystore API | Encrypted storage for pairing Bearer tokens. |
| **Ubuntu Agent Runtime**| Go (Golang 1.22+) | Static single binary output, minimal memory consumption. |
| **Ubuntu Desktop GUI** | Go Native Desktop GUI (Fyne / Webview) | Desktop GUI bridge to display QR Code and manage custom macros. |
| **Agent Web Server** | Go `net/http` + `http.ServeMux` | Standard library HTTP server with TLS 1.2+ support. |
| **Audio Control** | `pactl` utility | Native Linux PulseAudio / PipeWire volume control wrapper. |
| **Macro Engine** | JSON-configured macro executor | Allows user-defined Linux macro actions & launcher commands on Ubuntu host. |
| **Daemon Execution** | systemd (`ubuntu-control-panel.service`) | Unprivileged background service starting at boot. |

---

## 4. Core System Modules

### A. Master Volume Control Module
- Compact single-row Master Volume Slider (0–100%).
- Left-side dynamic speaker icon acting as Mute / Unmute toggle.
- Icon dynamically reflects volume state:
  - 🔊 Volume > 50%
  - 🔉 Volume 1%–50%
  - 🔈 Volume 0%
  - 🔇 Muted state
- Real-time sync between slider position and muted state.

### B. Custom Macro & Quick Launcher Module
- Configurable macro cards displayed in a responsive grid.
- Allows executing predefined desktop apps (Chrome, Terminal, Files, System Monitor) as well as custom user-defined macro actions/scripts on Ubuntu.
- Managed directly via Ubuntu Desktop GUI or local macro configuration file (`macros.json`).

### C. QR Code Pairing & Desktop GUI Bridge Module
- **Desktop GUI App**: Displays pairing QR Code visually on host screen, lets user add/edit macros, and shows connection status.
- **Terminal Fallback**: Terminal outputs ASCII QR Code when agent starts up.
- **Android QR Scanner**: Auto-scans QR code, parses `ucp://pair/v1` payload, verifies TLS fingerprint, auto-pairs, and navigates straight to control screen.

---

## 5. Repository & Module Layout

```text
ubuntu-control-panel/
├── android/                             # Kotlin Jetpack Compose Android Application
│   ├── app/                             # Application entry point & Hilt Setup
│   ├── core/
│   │   ├── common/                      # Result wrapper & coroutine dispatchers
│   │   ├── model/                       # Domain models (MacroDto, AudioDto, PairingPayload)
│   │   ├── network/                     # Retrofit API interface
│   │   ├── database/                    # DataStore preferences & Keystore storage
│   │   └── designsystem/                # Material 3 dark theme & UI components
│   └── feature/                         # Single Scrollable Control Screen & QR Pairing Screen
├── backend/                             # Go Backend Agent & Desktop GUI Bridge
│   ├── cmd/
│   │   ├── agent/                       # Agent daemon executable entry point
│   │   └── gui/                         # Desktop GUI app (QR display & Macro manager)
│   ├── internal/
│   │   ├── api/                         # REST handlers & auth middleware
│   │   ├── audio/                       # pactl volume controller
│   │   ├── macro/                       # Configurable macro execution engine
│   │   ├── config/                      # Agent & Macro JSON configuration
│   │   ├── pairing/                     # QR pairing & token management
│   │   └── security/                    # TLS & auth utilities
│   └── scripts/                         # Integration test scripts
├── docs/                                # Canonical System Documentation
└── start.sh                             # Systemd service installer & launcher script
```

---

## 6. Scope Boundaries & Non-Goals

### Active In-Scope Features
- Compact Master Volume Control with dynamic mute/speaker toggle.
- Configurable Macro execution engine (built-in + user-defined custom macros).
- Exclusive QR Code pairing flow (Terminal ASCII QR + Desktop GUI App).
- Single scrollable compact Android layout.

### Non-Goals (Out of Scope)
- System telemetry / live CPU / RAM / GPU SSE stream dashboard (Removed).
- Chrome DevTools Protocol (CDP) tab manager (Removed).
- MPRIS media playback controls (Play/Pause/Next/Prev) (Removed).
- Remote Desktop / VNC / Screen Mirroring.
- WAN / Internet remote access outside local Wi-Fi.
