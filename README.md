<div align="center">

<p align="center">
  <img src="site/assets/readme-banner.png" alt="AEXDeck — Local-First Control Deck for Ubuntu GNOME" width="100%" />
</p>

**Repurpose any Android 7.0+ phone or tablet into a real-time, local-first Stream Deck–style control surface for Ubuntu 24.04+ GNOME over local Wi-Fi/LAN.**

[![Website](https://img.shields.io/badge/Website-Live%20Showcase%20v2.1.0-4F8CFF?logo=googlechrome&logoColor=white)](https://ardinal03.github.io/aexdeck/)
[![Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-8B5CF6?logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ardinal03/aexdeck)
[![Go](https://img.shields.io/badge/Host-Go%201.26%20%2B%20GTK3-00ADD8?logo=go&logoColor=white)](https://go.dev/)
[![Android](https://img.shields.io/badge/Client-Kotlin%20%2B%20Jetpack%20Compose-7F52FF?logo=android&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Ubuntu](https://img.shields.io/badge/Desktop-Ubuntu%2024.04%2B%20GNOME%20(Wayland%20%2F%20X11)-E95420?logo=ubuntu&logoColor=white)](https://ubuntu.com/)
[![Protocol](https://img.shields.io/badge/Protocol-aexdeck--1%20(TLS%20%2B%20Ed25519)-10B981)](docs/android-server-protocol.md)
[![CI](https://github.com/ardinal03/aexdeck/actions/workflows/ci.yml/badge.svg)](https://github.com/ardinal03/aexdeck/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B.svg)](LICENSE)

</div>

---

AEXDeck pairs a lightweight, single-binary **Go desktop daemon** (with GTK3 AppIndicator tray & native Linux D-Bus/PipeWire integrations) with a sleek dark-themed **Android Jetpack Compose client**. Everything runs **100% locally on your LAN**—no cloud accounts, no Google Play Services, no background polling storms, and zero arbitrary shell execution.

## 📸 Interface Preview (`v2.1.0`)

<p align="center">
  <a href="https://ardinal03.github.io/aexdeck/">
    <img src="site/assets/screenshots/01-dashboard.webp" alt="AEXDeck v2.1.0 2-Pane Dashboard & Macro Deck" width="100%" />
  </a>
</p>

> 🌐 **Explore the full interactive `v2.1.0` multi-orientation showcase (all 8 screens in Landscape & Portrait):** [https://ardinal03.github.io/aexdeck/](https://ardinal03.github.io/aexdeck/)

<details>
  <summary><strong>Explore all 7 additional landscape screens</strong> (Quick Focus, Audio Studio, Display &amp; Night Light, Power &amp; Thermal, Apps, Web Links, Host Bridge)</summary>
  <br />
  <table>
    <tr>
      <th align="center">Audio Studio &amp; Per-App Mixer</th>
      <th align="center">Multi-Monitor &amp; Night Light</th>
      <th align="center">Power, Thermal &amp; Fan Control</th>
    </tr>
    <tr>
      <td align="center"><img src="site/assets/screenshots/02-audio-studio.webp" alt="Audio Studio" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/03-display-nightlight.webp" alt="Display &amp; Night Light" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/04-power-thermal.webp" alt="Power &amp; Thermal" loading="lazy" /></td>
    </tr>
    <tr>
      <th align="center">Hybrid XDG App Launcher</th>
      <th align="center">Web Links &amp; Chrome Profiles</th>
      <th align="center">Trusted Host Bridge (<code>aexdeck-1</code>)</th>
    </tr>
    <tr>
      <td align="center"><img src="site/assets/screenshots/05-apps-launcher.webp" alt="Apps Launcher" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/06-web-links.webp" alt="Web Links" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/07-connected-bridge.webp" alt="Host Bridge" loading="lazy" /></td>
    </tr>
    <tr>
      <th align="center">Quick Focus Window Switcher</th>
      <th align="center"></th>
      <th align="center"></th>
    </tr>
    <tr>
      <td align="center"><img src="site/assets/screenshots/08-quick-focus.webp" alt="Quick Focus" loading="lazy" /></td>
      <td></td>
      <td></td>
    </tr>
  </table>
</details>

<details>
  <summary><strong>Explore adaptive portrait layouts</strong> (Dashboard, Quick Focus, Audio Studio, Power &amp; Thermal, Web Links)</summary>
  <br />
  <table>
    <tr>
      <th align="center">Dashboard (Portrait)</th>
      <th align="center">Quick Focus (Portrait)</th>
      <th align="center">Audio Studio (Portrait)</th>
      <th align="center">Power &amp; Thermal (Portrait)</th>
      <th align="center">Web Links (Portrait)</th>
    </tr>
    <tr>
      <td align="center"><img src="site/assets/screenshots/01-dashboard-portrait.webp" alt="Dashboard Portrait" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/08-quick-focus-portrait.webp" alt="Quick Focus Portrait" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/02-audio-studio-portrait.webp" alt="Audio Portrait" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/04-power-thermal-portrait.webp" alt="Power Portrait" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/06-web-links-portrait.webp" alt="Web Links Portrait" loading="lazy" /></td>
    </tr>
  </table>
</details>

## ⚡ Why AEXDeck?

Already using **GSConnect / KDE Connect**? It is great for SMS, clipboard sync, and file sharing—while **AEXDeck** is purpose-built as a dedicated, real-time **desktop control deck** for Ubuntu GNOME:

| Capability | AEXDeck | GSConnect / KDE Connect | Deckboard / Touch Portal | Elgato Stream Deck |
|---|---|---|---|---|
| **Primary UX** | Dedicated landscape & portrait control deck | General phone ↔ PC notifications & files | Generic macro grid | Dedicated USB hardware |
| **Native Ubuntu GNOME** | PipeWire per-app mixer, Mutter/DDC/CI + gamma, Night Light, GNOME Quick Settings mic sync, `hwmon` fan, XDG app icons | Basic media & volume | Custom scripts / hotkeys | Limited Linux support (3rd-party) |
| **Security & Privacy** | 100% local LAN, mutual Ed25519 TLS, strict action allowlist (zero arbitrary shell exec) | Local LAN (KDE Connect TLS) | Proprietary / cloud-optional | Proprietary desktop app |
| **Hardware & License** | MIT Open Source · Any Android 7.0+ phone/tablet · Zero Google Play Services | GPL Open Source | Freemium / Closed Source | ~$150+ hardware |

---

## ✨ Key Features

- **🔐 Local-First Discovery & Mutual Ed25519 Security**
  - Automatic discovery via **mDNS** (`_aexdeck._tcp`) + **UDP LAN fallback** and signed host-initiated wake (`connect_req`).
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
        TLS["AexDeckTlsClient (TLS 1.2+ + Ed25519)"]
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

    TLS <-->|"aexdeck-1 (4-byte framed JSON over TLS)"| CM
```

---

## 📦 Installation (GitHub Releases — Recommended)

Pre-built **Ubuntu 24.04 LTS+ (`.deb`, `amd64`)** packages and **Android (`.apk`)** binaries are published on [GitHub Releases](https://github.com/ardinal03/aexdeck/releases/latest) with `SHA256SUMS.txt`. Compatible with **Ubuntu 24.04+ GNOME** and Debian-based GNOME desktops.

### 1. Install the Ubuntu Host (`.deb`)
```bash
# Install Core (App Launcher, Audio Studio, Media Player, Lock Screen + Extension Host):
sudo apt install ./aexdeck_<version>_amd64.deb

# Install any optional pluggable extensions you want (or install all 6 via aexdeck-extensions):
sudo apt install ./aexdeck-ext-quickfocus_<version>_amd64.deb \
                 ./aexdeck-ext-display_<version>_amd64.deb \
                 ./aexdeck-ext-power_<version>_amd64.deb \
                 ./aexdeck-ext-battery_<version>_amd64.deb \
                 ./aexdeck-ext-notifications_<version>_amd64.deb \
                 ./aexdeck-ext-web_<version>_amd64.deb

# Launch manually (opens GTK3 window + system tray) from your Applications menu or CLI:
aexdeck

# Manage extensions via CLI (or in the GTK3 "Extensions" tab):
aexdeck ext list

# Optional: enable automatic background startup with your GNOME session (systemd --user)
systemctl --user daemon-reload
systemctl --user enable --now aexdeck.service

# Verify prerequisites, permissions, and LAN ports
aexdeck doctor
```

Optional hardware enhancements (bundled inside the `.deb`):
```bash
# External monitor brightness via DDC/CI (most monitors work out-of-the-box via uaccess)
sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh

# Bluetooth headset battery reporting (BlueZ Experimental)
sudo /usr/share/aexdeck/scripts/setup-bluez-battery.sh

# Laptop fan Auto <-> Max Boost control (adds user to aexdeck-fan group)
sudo /usr/share/aexdeck/scripts/setup-fan-control.sh
```

### 2. Install the Android Client (FOSS · Zero Google Play Services)
Requires **Android 7.0+ (API 24+)** on the same Wi-Fi/LAN as your Ubuntu desktop:

- **Option A — Obtainium (Recommended for automatic updates):**  
  [![Get it on Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-8B5CF6?logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ardinal03/aexdeck)  
  *(Standard `fastlane/metadata/android/en-US/` store metadata is also included for IzzyOnDroid / F-Droid packaging.)*
- **Option B — Direct APK:**  
  Download `aexdeck-android-v<version>.apk` from [GitHub Releases](https://github.com/ardinal03/aexdeck/releases/latest) (optionally verify with `SHA256SUMS.txt`), install it, and approve the pairing dialog on Ubuntu.

---

## 🛠️ Building from Source

### 1. Ubuntu Host Prerequisites
Official target: **Ubuntu 24.04 LTS+** (`noble` / `26.04+`):

```bash
sudo apt update
sudo apt install -y golang-go pkg-config libgtk-3-dev libayatana-appindicator3-dev \
  libgdk-pixbuf-2.0-dev librsvg2-common libglib2.0-bin avahi-daemon pulseaudio-utils
```

> **Note:** Building from source requires **Go 1.26+** (`go.mod`). If your Ubuntu release's `golang-go` package is older than 1.26, install Go 1.26+ directly from [go.dev](https://go.dev/dl/).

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

# Build single binary -> build/aexdeck
./scripts/build.sh

# Run in isolated dev mode (ports 18443/18444, foreground)
./scripts/run.sh

# Or restart background dev instance
./scripts/restart.sh

# Build Debian package -> dist/aexdeck_<ver>_<arch>.deb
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
aexdeck/
├── cmd/aexdeck/   # Entrypoint, single-instance lock, GTK3 tray bootstrap
├── internal/
│   ├── config/                 # Dev/prod runtime isolation, XDG paths, ports
│   ├── connmanager/            # Mutual Ed25519 handshake, challenge auth, reconnect
│   ├── desktop/                # GTK3 Known Devices UI, pairing dialog, AppIndicator tray
│   ├── discovery/              # mDNS (_aexdeck._tcp) + UDP fallback & wake
│   ├── identity/               # Ed25519 host keypair & trusted device store
│   ├── service/                # Volume, Audio Studio, Media, Display, Battery, Galaxy Buds, Apps, Web Links
│   ├── singleinstance/         # Per-session Unix socket lock
│   └── transport/              # aexdeck-1 4-byte length-prefixed JSON over TLS
├── android/                    # Kotlin + Jetpack Compose + Hilt + Room Android client
├── packaging/ & scripts/       # systemd user unit, .desktop, udev rules, .deb & helper scripts
├── testdata/                   # Shared Go <-> Android aexdeck-1 golden contract fixtures
├── AGENTS.md                   # AI-agent context router, invariants & build commands
└── docs/                       # Living architecture, protocol & domain context docs
```

---

## 🩺 Troubleshooting

Run the built-in host diagnostic tool first:
```bash
aexdeck doctor
journalctl --user -u aexdeck.service -n 50 --no-pager
```

- **Phone cannot discover or reach Ubuntu host:** Ensure both devices are on the same Wi-Fi/LAN (AP/client isolation disabled). If UFW is enabled, allow LAN ports:
  ```bash
  sudo ufw allow 8443/tcp
  sudo ufw allow 8444/udp
  ```
- **External monitor brightness says unavailable:** Run `sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh` (or install `ddcutil` with `sudo apt install ddcutil`). Software Mutter gamma dimming is used automatically if the monitor lacks DDC/CI.
- **Fan Boost shows "Setup required":** Run `sudo /usr/share/aexdeck/scripts/setup-fan-control.sh`, then log out and back in so the `aexdeck-fan` group takes effect.
- **Quick Focus shows "Setup required":** Run `/usr/share/aexdeck/scripts/setup-quick-focus.sh`, then log out and back in once on Wayland so GNOME Shell loads `aexdeck-bridge@aexdeck.dev`.
- **Connection drops when phone screen locks:** Disable aggressive OEM battery optimization for **AEXDeck** in Android Settings → Apps → Battery → Unrestricted.
- **Filing a bug report:** Paste both `aexdeck doctor` output and the Android **About & Diagnostics → Copy Report** snippet into a GitHub Issue.

---

## 🗺️ Compatibility & Roadmap

- **Supported Today:** Ubuntu 24.04 LTS+ GNOME (Wayland & X11) and compatible Debian-based GNOME desktops (`amd64`), paired with any Android 7.0+ phone or tablet.
- **On the Roadmap:**
  - **Window Management** (snap, tile, resize, and move windows across multiple monitors — building on **Quick Focus** shipped in `v2.1.0`)
  - **Modular Local Extensions** for developer & desktop workflows
  - **Distribution & Packaging:** IzzyOnDroid / F-Droid repository listing, signed APT repository, `arm64` `.deb` builds, and Fedora / Arch GNOME packaging

Have a feature request or want support for another Linux desktop? Join [GitHub Discussions](https://github.com/ardinal03/aexdeck/discussions).

---

## 📚 Documentation

See also [CHANGELOG.md](CHANGELOG.md), [SECURITY.md](SECURITY.md), and [CONTRIBUTING.md](CONTRIBUTING.md).

| Document | Description |
|---|---|
| [AGENTS.md](AGENTS.md) | Concise AI-agent context router, build/test commands, and core repo invariants |
| [docs/architecture.md](docs/architecture.md) | Host runtime (`systemd --user`, CLI `doctor`, `log/slog`), discovery, pairing trust, security hardening, and CI/packaging |
| [docs/android-server-protocol.md](docs/android-server-protocol.md) | Canonical `aexdeck-1` wire protocol, TLS/Ed25519 framing, signing strings, payload schemas, and golden contract fixtures |
| [docs/audio-and-media.md](docs/audio-and-media.md) | PipeWire Master Volume, Audio Studio, Mic Mute/Gain, Per-App Mixer, and native MPRIS2 Media Control |
| [docs/display-power-battery.md](docs/display-power-battery.md) | Multi-monitor Display (Mutter/DDC/CI/gamma) & Night Light, UPower/BlueZ/Galaxy Buds Battery, and Power/Thermal/Fan Control |
| [docs/apps-and-web-links.md](docs/apps-and-web-links.md) | Hybrid XDG Application Launcher, native icon rasterization/caching, Macro Deck pinning, and Web Links / Chrome Profiles |
| [docs/android-ui-system.md](docs/android-ui-system.md) | Android architecture (Hilt, Room v3, Keystore AES-GCM, Android 14/15 FGS, Diagnostics) and Compose UI Design System |
| [docs/audit-workflow.md](docs/audit-workflow.md) | Repeatable 5-phase full-stack security & reliability audit playbook, grep patterns, and verification gates |

---

## 📄 License

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.
