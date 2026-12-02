# Deployment & Testing Specification

This document provides launcher script instructions, environment prerequisites, systemd service management, automated test execution, and manual verification procedures for **Ubuntu Control Panel**.

---

## 1. System Requirements & Prerequisites

### Ubuntu Host Requirements
- **OS**: Ubuntu 22.04 LTS / 24.04 LTS / 26.04 LTS (GNOME Wayland / X11).
- **Audio Tool**: `pactl` utility (`pulseaudio-utils`).
- **Backend Runtime**: Go 1.22+.

### Android Target Client
- **Device**: Huawei MatePad 11.5 PaperMatte (or any Android 8.0+ tablet).
- **Permissions**: `CAMERA` (for scanning pairing QR Code).

---

## 2. Desktop Launcher Script (`start.sh`)

Deploy and manage the backend agent daemon and GUI bridge using `./start.sh`:

```bash
# General setup & status check (outputs ASCII QR Code)
./start.sh

# Install systemd service
./start.sh install

# View service logs
./start.sh logs

# Restart service
./start.sh restart

# Run automated integration tests
./start.sh test
```

---

## 3. Automated Unit Testing

### Go Backend Unit Tests

```bash
cd backend && go test -v ./...
```

### Android Kotlin Unit Tests

```bash
export JAVA_HOME="/home/ardinal311/.jdks/jbr-17.0.14"
export PATH="$JAVA_HOME/bin:$PATH"
cd android && ./gradlew test
```

---

## 4. Manual End-to-End Verification Flow

1. **Launch Agent & GUI**:
   - Run `./start.sh` on Ubuntu host.
   - Verify ASCII QR Code is rendered in terminal (and in Desktop GUI).

2. **Android QR Pairing**:
   - Open Android app.
   - Tap **"Pindai QR Code untuk Terhubung"**.
   - Scan QR code from Ubuntu screen.
   - App automatically verifies fingerprint and pairs.

3. **Volume Control**:
   - Drag Master Volume slider. Verify Ubuntu host output volume changes smoothly.
   - Tap dynamic speaker icon. Verify mute/unmute toggles host audio.

4. **Macro Execution**:
   - Tap Macro cards (Chrome, Terminal, Lock Screen, custom macros).
   - Verify action executes on Ubuntu host.
