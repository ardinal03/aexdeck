# Project Log & Tech Debt Registry

This document serves as the historical record of implemented milestones, active technical debt registry, and future feature roadmap for **Ubuntu Control Panel**.

---

## 1. Implemented Milestones & Status

| Milestone | Status | Key Deliverables Completed |
| :--- | :--- | :--- |
| **Phase 1: Core Foundation & Dashboard** | **Completed** | Go backend structure, systemd service unit, 6-digit PIN pairing, Bearer token auth middleware, Android Keystore & DataStore, real-time SSE metrics broadcaster, Jetpack Compose industrial dark theme dashboard. |
| **Phase 2: Controllers & Integrations** | **Completed** | Chrome DevTools Protocol (CDP 9222) tab management, strict allowlist app launcher (`chrome`, `terminal`, `files`, `system-monitor`), `pactl` audio master volume slider & mute toggle, D-Bus MPRIS media controller. |
| **Phase 3: Service Packaging & E2E Verification** | **Completed** | `./start.sh` unified lifecycle management script, systemd system/user daemon setup, API integration test script (`test_api.sh`), android unit tests, release APK build configuration. |

---

## 2. Active Technical Debt & Maintenance Registry

### Release Gates & Pre-Flight Checks
- **`TD-P3-01` — TLS Certificate Pinning & Host Identity Verification**: Ensure persistent self-signed TLS identity in `/var/lib/ubuntu-control-panel/tls/` matches Android SPKI fingerprint check.
- **`TD-P3-09` — Firewall & Local Network Binding**: Verify UFW rules strictly restrict incoming port 8080 traffic to the trusted LAN subnet.

### Dependency & Codebase Health
- Keep Go dependencies updated (`gopsutil/v3`, `godbus/dbus/v5`).
- Ensure Jetpack Compose BOM and Version Catalog (`gradle/libs.versions.toml`) remain aligned with Android Gradle Plugin updates.

---

## 3. Future Feature Roadmap

### A. Advanced Automation & Customization
- **Custom Macro Builder**: Multi-action macros (e.g., single tap to launch Chrome + Spotify + set volume to 50%).
- **Custom Dashboard Layouts**: Draggable and resizable widgets for CPU, GPU, memory, and custom metrics.

### B. Host Management Tools
- **User Process Manager**: Interface to view top CPU/memory consuming processes on host and selectively terminate user processes.
- **Network Interface Monitor**: Live network throughput graphs (upload/download speeds, active interfaces).
- **Clipboard Sharing**: Seamless bi-directional text clipboard sync between MatePad tablet and Ubuntu desktop.
