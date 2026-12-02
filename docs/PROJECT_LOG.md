# Project Maintenance & Development Log

This document records architectural decisions, milestone progress, technical debt, and active roadmap items for **Ubuntu Control Panel**.

---

## 1. Architectural Pivot: Focused Scope (Macro & Volume Control)

- **Pivot Decision**: Downsize project to focus strictly on **Configurable Macro Execution** and **Master Volume Control**.
- **Feature Removal**: Removed System Metrics SSE Stream (CPU/RAM/GPU), Chrome DevTools Protocol (CDP) tab controller, and MPRIS media playback controls.
- **UI Simplification**: Android application converted into a single scrollable control screen.
- **Exclusive Pairing**: Replaced manual IP/PIN input with camera-driven QR Code pairing (`ucp://pair/v1`).
- **Ubuntu Desktop GUI**: Added desktop GUI bridge on Ubuntu for displaying pairing QR code and managing custom user macros.

---

## 2. Active Roadmap & Milestones

- [x] Scope refinement and documentation update.
- [ ] Remove unused Chrome CDP, SSE system telemetry, and MPRIS code from `backend/` and `android/`.
- [ ] Implement Go configurable macro engine (`internal/macro`) supporting custom `macros.json`.
- [ ] Implement Go terminal ASCII QR renderer and Ubuntu Desktop GUI bridge app.
- [ ] Refactor Android UI to single scrollable screen containing Master Volume Slider + Dynamic Mute icon, Macro quick action grid, and QR Code pairing header.
- [ ] Run backend and Android unit tests to guarantee build stability.
