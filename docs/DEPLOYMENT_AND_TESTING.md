# Deployment, Operations & Testing Guide

This document provides complete instructions for installing, configuring, deploying, and testing **Ubuntu Control Panel** on both the Ubuntu Host and the Android Client.

---

## 1. Ubuntu Host Deployment (Systemd Service)

### Service Management via `./start.sh`
The repository provides a single automated manager script `./start.sh` at the root directory:

```bash
# Install and enable system-level systemd service
./start.sh install

# Check service status and live logs
./start.sh status

# Restart the backend daemon
./start.sh restart

# Stop the backend daemon
./start.sh stop

# Uninstall systemd service
./start.sh uninstall
```

### File & Directory Layout
- **System Service**: `ubuntu-control-panel.service`
- **Installed Executable**: `/usr/bin/ubuntu-control-panel` (Release) or `backend/bin/ubuntu-control-panel` (Development)
- **Configuration Directory**: `/etc/ubuntu-control-panel/`
- **Persistent State**: `/var/lib/ubuntu-control-panel/agent.json` (System mode) or `~/.config/ubuntu-control-panel/agent.json` (User mode)
- **TLS Certificates**: `/var/lib/ubuntu-control-panel/tls/`
- **Default Port**: `HTTPS 8080`

---

## 2. Environment Prerequisites & Local Network Setup

### A. Chrome DevTools Protocol (CDP) Setup
To enable Chrome tab control, Google Chrome must run with remote debugging enabled on port `9222`:

```bash
google-chrome --remote-debugging-port=9222
```
*Note: CDP is strictly isolated to loopback (`127.0.0.1:9222`) and is never exposed to the network.*

### B. Audio Utility (`pactl`)
Ensure `pactl` is available for PulseAudio / PipeWire audio master volume management:
```bash
sudo apt update && sudo apt install -y pulseaudio-utils
```

### C. Firewall Configuration (UFW)
Allow incoming HTTPS traffic on port 8080 strictly from your local network subnet:
```bash
sudo ufw allow from 192.168.1.0/24 to any port 8080 proto tcp comment 'Ubuntu Control Panel'
```

---

## 3. Android Client Build & Installation

### A. Environment Setup
- Target JDK: **Java 17** (`/home/ardinal311/.jdks/jbr-17.0.14`)
- Target Android SDK: Android 14 / API 34 (Minimum API 26)

### B. Build Commands

```bash
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"

# Run Android Unit Tests
cd android && ./gradlew test

# Assemble Debug APK (Output: android/app/build/outputs/apk/debug/app-debug.apk)
cd android && ./gradlew assembleDebug

# Assemble Release APK (Output: android/app/build/outputs/apk/release/app-release.apk)
cd android && ./gradlew assembleRelease
```

### C. Installation via ADB
```bash
adb install -r android/app/build/outputs/apk/release/app-release.apk
```

---

## 4. Automated Testing Suite

### 1. Backend Go Unit Tests
Runs unit tests for REST handlers, auth middleware, metric collectors, and pairing manager:
```bash
cd backend && go test -v -cover ./...
```

### 2. Android Kotlin Unit Tests
Runs unit tests for ViewModels, Retrofit network interfaces, and DataStore state handling:
```bash
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew test
```

### 3. API & SSE Integration Test Script
Automated bash script that tests `/health`, PIN pairing, Bearer token verification, metric snapshots, and SSE stream delivery:
```bash
cd backend && ./scripts/test_api.sh
```

---

## 5. End-to-End (E2E) Verification Checklist

- [ ] **Daemon Service**: `systemctl status ubuntu-control-panel.service` shows `active (running)`.
- [ ] **PIN Pairing**: Agent logs output initial 6-digit PIN; Android app successfully pairs and saves Bearer token.
- [ ] **Live Telemetry**: Dashboard on Android displays real-time CPU, RAM, GPU, and Storage metrics updated via SSE every 1–2 seconds.
- [ ] **Chrome Controller**: Android browser screen lists open Chrome tabs and successfully switches/closes tabs.
- [ ] **Application Launcher**: Tapping "Chrome", "Terminal", "Files", or "System Monitor" on Android launches the respective desktop app on Ubuntu.
- [ ] **Audio & Media**: Volume slider updates host volume via `pactl`; Play/Pause controls active media player via D-Bus MPRIS.
- [ ] **Reconnection**: Restarting Wi-Fi or backend daemon allows Android client to automatically reconnect via exponential backoff.
