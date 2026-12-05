<div align="center">

# Ubuntu Control Panel (UCP)

**Turn your Android device into a real-time, Stream Deck–style control surface for your Ubuntu GNOME desktop over local Wi-Fi/LAN.**

[![Go](https://img.shields.io/badge/Host-Go%201.24%20%2B%20GTK3-00ADD8?logo=go&logoColor=white)](https://go.dev/)
[![Android](https://img.shields.io/badge/Client-Kotlin%20%2B%20Jetpack%20Compose-7F52FF?logo=android&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Ubuntu](https://img.shields.io/badge/Desktop-Ubuntu%20GNOME%20(Wayland%20%2F%20X11)-E95420?logo=ubuntu&logoColor=white)](https://ubuntu.com/)
[![Protocol](https://img.shields.io/badge/Protocol-ucp--1%20(TLS%20%2B%20Ed25519)-10B981)](docs/android-server-protocol.md)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B.svg)](LICENSE)

</div>

---

Ubuntu Control Panel pairs a lightweight, single-binary **Go desktop daemon** (with GTK3 AppIndicator tray & native Linux D-Bus/PipeWire integrations) with a sleek dark-themed **Android Jetpack Compose client**. Everything runs **100% locally on your LAN**—no cloud accounts, no background polling storms, and zero arbitrary shell execution.

## ✨ Key Features

- **🔐 Local-First Discovery & Mutual Ed25519 Security**
  - Automatic discovery via **mDNS** (`_ubuntu-control._tcp`) + **UDP LAN fallback** and signed host-initiated wake (`connect_req`).
  - **TLS 1.2+** transport with mutual **Ed25519** key-pinning, single-use challenge nonces, and an interactive Ubuntu GTK3 pairing approval dialog.
  - Persistent trusted device management and seamless automatic reconnect.

- **🎚️ Audio Studio, Mic Control & Per-App Mixer**
  - Real-time **Master Volume** slider & mute toggle synced bidirectionally with PipeWire/PulseAudio (`pactl subscribe`).
  - **1-Tap Mic Mute** directly on the Dashboard (synced with GNOME Quick Settings) with a live **"Mic in use"** recording indicator (e.g., Chrome Meet / Telegram calls).
  - Full **Audio Studio** screen: switch Output devices (Speaker, USB Audio, Bluetooth headset, HDMI—unplugged ports filtered automatically) while moving active streams, switch Microphones + adjust Mic Gain (`0–100%`), and control **Per-App Volume, Mute, and Output Routing** independently.

- **🚀 Hybrid Application Launcher & Drag-Reorderable Macro Deck**
  - Discovers usable GUI `.desktop` apps dynamically across system, `~/.local` (including JetBrains Toolbox), Snap, and Flatpak directories while automatically filtering out hidden, non-GNOME, broken-binary, and CLI/terminal-only entries.
  - Prioritizes **GNOME Dock Favorites**, supports search & category chips (`All`, `Favorites`, `Dev`, `Internet`, `System`, `Utilities`), and renders **native Ubuntu PNG/SVG app icons** rasterized on-demand via `gdk-pixbuf-2.0` with 2-tier Android caching.
  - **Pin / Unpin** any app directly onto your customizable, drag-and-drop Macro Deck with strict `desktop_id` allowlisting and Wayland-safe `gio launch`.

- **🖥️ Multi-Monitor Display & GNOME Night Light**
  - Controls built-in laptop panel brightness natively via **Mutter D-Bus** (`org.gnome.Mutter.DisplayConfig`, with `gsd_power`/`sysfs` fallbacks) and external monitor brightness via **DDC/CI (`ddcutil`)** with automatic **Mutter CRTC gamma software dimming (`mutter_gamma`)** fallback when DDC/CI is unavailable.
  - **Link / Sync All** master slider or per-monitor independent sliders, Quick Brightness Presets (`15%`, `40%`, `75%`, `100%`), and **GNOME Night Light** toggle (with immediate daytime activation/schedule restore) + Color Temperature slider (`1700K–6500K`).

- **🌐 Web Links & Chrome Profile Launcher**
  - Manage a persistent, drag-reorderable grid of favorite web links (pre-seeded with 8 presets in Room DB, searchable, with `All`, `Social`, `Video`, `Work`, `AI`, and `Other` category chips).
  - Auto-discovers Google Chrome profiles from `~/.config/google-chrome/Local State` and opens strict `http://`/`https://` URLs directly in a chosen profile as **New Tab**, **New Window**, **Incognito**, or **App Window** (with `xdg-open` / `gio open` default-browser fallback).

- **🎵 Native MPRIS Media Control**
  - Instant Play/Pause, Next/Previous, and **±10s Seek** (with rapid tap pooling, `SetPosition` preference, and transition grace holding) across Spotify, Chrome, Firefox, VLC, and any MPRIS2 player over Session D-Bus.
  - Multi-player switcher and live album artwork streaming (`media_get_artwork`).

- **🔋 Power, Thermal, Fan Control & Peripheral Battery Monitor (+ Galaxy Buds L/R/Case)**
  - Real-time **UPower + BlueZ** System D-Bus monitoring for laptop battery (`BAT0`), Bluetooth headsets, and wireless HID peripherals with zero background polling, plus native **Samsung Galaxy Buds RFCOMM SPP** (`Left`, `Right`, `Case`).
  - Dedicated **Power & Thermal** screen: switch Ubuntu **Power Profiles** (`Power Saver`, `Balanced`, `Performance`) bidirectionally with GNOME, toggle laptop **Fan Auto ↔ Max Boost** (also 1-tap from the Dashboard Quick Actions row) with live **Fan RPM** & **CPU/GPU temperature** telemetry (polled gently only while `PowerScreen` is visible), and execute confirmed **Suspend**, **Restart**, and **Shutdown** via `systemd-logind`.

---

## 🏗️ Architecture

```mermaid
flowchart LR
    subgraph Android["Android Client (Kotlin + Compose)"]
        UI["Pairing · Dashboard · Audio · Display · Apps · Web"]
        VM["Hilt ViewModels + Room + Icon Cache"]
        TLS["UcpTlsClient (TLS 1.2+ + Ed25519)"]
        UI --> VM --> TLS
    end

    subgraph Ubuntu["Ubuntu Host Daemon (Go + GTK3 Tray)"]
        CM["ConnManager + mDNS/UDP Discovery"]
        MAC["Allowlisted Macro & State Engine"]
        DBUS["D-Bus (Mutter · MPRIS · UPower · BlueZ)"]
        PW["PipeWire / pactl + DDC/CI + XDG/gio + Chrome"]
        BT["Galaxy Buds RFCOMM SPP"]
        CM --> MAC
        MAC --> DBUS
        MAC --> PW
        MAC --> BT
    end

    TLS <-->|"ucp-1 (4-byte framed JSON over TLS)"| CM
```

---

## 🚀 Quick Start

### 1. Ubuntu Host Prerequisites
Install the build/runtime dependencies on Ubuntu (22.04 / 24.04 / 26.04+):

```bash
sudo apt update
sudo apt install -y golang-go pkg-config libgtk-3-dev libayatana-appindicator3-dev \
  libgdk-pixbuf-2.0-dev librsvg2-common libglib2.0-bin avahi-daemon pulseaudio-utils
```

> **Note:** Building from source requires **Go 1.24+** (`go.mod`). If your Ubuntu release's `golang-go` package is older than 1.24, install Go 1.24+ directly from [go.dev](https://go.dev/dl/).

Optional hardware enhancements:
- **External Monitor Brightness (DDC/CI):**
  ```bash
  sudo ./scripts/setup-ddcutil.sh
  ```
- **Bluetooth Peripheral Battery (BlueZ Experimental):**
  ```bash
  sudo ./scripts/setup-bluez-battery.sh
  ```
- **Laptop Fan Auto/Max Control (`hwmon` `pwm1_enable`):**
  ```bash
  sudo ./scripts/setup-fan-control.sh
  ```

### 2. Build & Run the Ubuntu Host

```bash
# Run unit tests
go test ./...

# Build single binary -> build/ubuntu-control-panel
./scripts/build.sh

# Run in isolated dev mode (ports 18443/18444, foreground)
./scripts/run.sh

# Or restart background dev instance
./scripts/restart.sh

# Build Debian package -> dist/ubuntu-control-panel_<ver>_<arch>.deb
./scripts/package.sh
```

### 3. Build the Android Client

Requires Android SDK (API 35, configured via `sdk.dir` in `android/local.properties`) + JDK 21:

```bash
cd android
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

Install the generated APK on your phone:
`android/app/build/outputs/apk/debug/app-debug.apk`

> **Tip:** Both the dev host (`./scripts/run.sh` / `./scripts/restart.sh`) and the Android debug build default to **Dev Mode** (`TCP 18443` / `UDP 18444`) so development never collides with a production `.deb` installation (`TCP 8443` / `UDP 8444`).

---

## 📁 Project Structure

```text
ubuntu-control-panel/
├── cmd/ubuntu-control-panel/   # Entrypoint, single-instance lock, GTK3 tray bootstrap
├── internal/
│   ├── config/                 # Dev/prod runtime isolation, XDG paths, ports
│   ├── connmanager/            # Mutual Ed25519 handshake, challenge auth, reconnect
│   ├── desktop/                # GTK3 Known Devices UI, pairing dialog, AppIndicator tray
│   ├── discovery/              # mDNS (_ubuntu-control._tcp) + UDP fallback & wake
│   ├── identity/               # Ed25519 host keypair & trusted device store
│   ├── service/                # Volume, Audio Studio, Media, Display, Battery, Galaxy Buds, Apps, Web Links
│   ├── singleinstance/         # Per-session Unix socket lock
│   └── transport/              # ucp-1 4-byte length-prefixed JSON over TLS
├── android/                    # Kotlin + Jetpack Compose + Hilt + Room Android client
├── packaging/ & scripts/       # .desktop autostart, udev rules, .deb & dev helper scripts
└── docs/                       # Architecture, wire protocol, and feature specifications
```

---

## 📚 Documentation

| Document | Description |
|---|---|
| [docs/android-server-protocol.md](docs/android-server-protocol.md) | `ucp-1` wire protocol, TLS/Ed25519 framing, signing strings, and payload schemas |
| [docs/connection-management-spec.md](docs/connection-management-spec.md) | Discovery, pairing trust lifecycle, transport priority, and wake-connect flow |
| [docs/startup-spec.md](docs/startup-spec.md) | App lifecycle, GTK3/AppIndicator tray rules, dev vs prod isolation, `.deb` packaging |
| [docs/volume-control-spec.md](docs/volume-control-spec.md) | Master system volume & mute state synchronization |
| [docs/audio-studio-spec.md](docs/audio-studio-spec.md) | Output/Input device switcher, Mic Mute/Gain, live mic indicator, and Per-App Mixer |
| [docs/media-control-spec.md](docs/media-control-spec.md) | Native MPRIS2 media playback, multi-player switcher, and album artwork streaming |
| [docs/display-control-spec.md](docs/display-control-spec.md) | Multi-monitor brightness (Mutter + DDC/CI), presets, and GNOME Night Light |
| [docs/battery-monitor-spec.md](docs/battery-monitor-spec.md) | Host & Bluetooth peripheral battery monitor (UPower, BlueZ, Galaxy Buds RFCOMM) |
| [docs/power-and-fan-spec.md](docs/power-and-fan-spec.md) | Power Profiles, Fan Auto/Max & live thermal telemetry, confirmed Suspend/Restart/Shutdown, `PowerScreen` |
| [docs/app-launcher-spec.md](docs/app-launcher-spec.md) | Hybrid Application Launcher, XDG `.desktop` discovery, native SVG/PNG icons, Macro Deck pinning |
| [docs/web-links-spec.md](docs/web-links-spec.md) | Web Links & Chrome Profile Launcher (`web_profiles_get`, `web_open_url`, `WebLinksScreen`) |
| [docs/dashboard-redesign-spec.md](docs/dashboard-redesign-spec.md) | Bento Dashboard architecture, glass visual system, tactile pill sliders, and unified scrollbars |
| [docs/pairing-redesign-spec.md](docs/pairing-redesign-spec.md) | Pairing screen Horizon Signal Stage, inline host discovery cards, and saved host management |
| [docs/autodismiss-notification-spec.md](docs/autodismiss-notification-spec.md) | Floating auto-dismiss in-app banner notification system (`InAppBannerController` & swipe-to-dismiss) |
| [docs/debt.md](docs/debt.md) | Technical debt tracker, security hardening status, and remaining manual verification items |

---

## 📄 License

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.
