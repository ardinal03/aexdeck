<div align="center">

<p align="center">
  <img src="site/assets/readme-banner.png" alt="AEXDeck - Local-First Control Deck for Ubuntu GNOME" width="100%" />
</p>

**Turn that spare Android phone in your drawer into a real-time control deck for Ubuntu GNOME. Local Wi-Fi only, no cloud accounts.**

[![Website](https://img.shields.io/badge/Showcase-v2.2.0-4F8CFF?style=flat)](https://ardinal03.github.io/aexdeck/)
[![Obtainium](https://img.shields.io/badge/Android-Obtainium-8B5CF6?style=flat)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ardinal03/aexdeck)
[![Stack](https://img.shields.io/badge/Stack-Go%201.26%20%2B%20Kotlin%20Compose-00ADD8?style=flat)](https://go.dev/)
[![Platform](https://img.shields.io/badge/Platform-Ubuntu%2024.04%2B%20%C2%B7%20Android%207.0%2B-E95420?style=flat)](https://ubuntu.com/)
[![CI](https://github.com/ardinal03/aexdeck/actions/workflows/ci.yml/badge.svg)](https://github.com/ardinal03/aexdeck/actions/workflows/ci.yml)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-F59E0B?style=flat)](LICENSE)

</div>

---

AEXDeck pairs a single-binary **Go desktop host** (GTK3 tray + native Linux D-Bus and PipeWire hooks) with a **Kotlin Jetpack Compose Android client**. Everything stays on your home LAN: no cloud relays, no Google Play Services, no background polling storms, and zero arbitrary shell execution.

## Interface Preview (`v2.2.0`)

<p align="center">
  <a href="https://ardinal03.github.io/aexdeck/">
    <img src="site/assets/screenshots/01-dashboard.webp" alt="AEXDeck v2.2.0 2-Pane Dashboard and Macro Deck" width="100%" />
  </a>
</p>

> Explore all 8 interactive screens in Landscape and Portrait on the live showcase: [https://ardinal03.github.io/aexdeck/](https://ardinal03.github.io/aexdeck/)

<details>
  <summary><strong>More landscape screens</strong> (Quick Focus, Audio Studio, Display &amp; Night Light, Power &amp; Thermal, Apps, Web Links, Host Bridge)</summary>
  <br />
  <table>
    <tr>
      <th align="center">Audio Studio &amp; Per-App Mixer</th>
      <th align="center">Multi-Monitor &amp; Night Light</th>
      <th align="center">Power, Thermal &amp; Fan Control</th>
    </tr>
    <tr>
      <td align="center"><img src="site/assets/screenshots/02-audio-studio.webp" alt="Audio Studio" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/03-display-nightlight.webp" alt="Display and Night Light" loading="lazy" /></td>
      <td align="center"><img src="site/assets/screenshots/04-power-thermal.webp" alt="Power and Thermal" loading="lazy" /></td>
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
  <summary><strong>Adaptive portrait layouts</strong> (Dashboard, Quick Focus, Audio Studio, Power &amp; Thermal, Web Links)</summary>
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

## Why AEXDeck?

If you already run GSConnect or KDE Connect, keep it for SMS and clipboard sync. AEXDeck solves a different itch: turning a phone or tablet on your desk into an instant hardware-free control surface for Ubuntu GNOME.

| Capability | AEXDeck | GSConnect / KDE Connect | Deckboard / Touch Portal | Elgato Stream Deck |
|---|---|---|---|---|
| **Primary UX** | Dedicated landscape & portrait control deck | General phone/PC notifications & files | Generic macro grid | Dedicated USB hardware |
| **Native Ubuntu GNOME** | PipeWire per-app mixer, Mutter/DDC/CI + gamma, Night Light, GNOME mic sync, `hwmon` fan, Quick Focus, XDG app icons | Basic media & volume | Custom scripts / hotkeys | Limited Linux support (3rd-party) |
| **Extensibility** | Extension v2 host + 6 official `.deb` extensions + Python/Node SDKs (`.aexext`) | Built-in plugins | Plugin marketplace | Proprietary store |
| **Security & Privacy** | 100% local LAN, mutual Ed25519 TLS, strict allowlist (zero arbitrary shell exec) | Local LAN (KDE Connect TLS) | Proprietary / cloud-optional | Proprietary desktop app |
| **Hardware & License** | GPL-3.0 Open Source · Any Android 7.0+ (API 24+) · Zero Play Services | GPL Open Source | Freemium / Closed Source | ~$150+ hardware |

---

## Key Features

- **Local Discovery & Mutual Ed25519 Trust**
  - Finds your Ubuntu host automatically via mDNS (`_aexdeck._tcp`) with UDP LAN fallback and signed wake requests (`connect_req`).
  - Uses TLS 1.2+ with mutual Ed25519 key-pinning, single-use challenge nonces, and an Ubuntu GTK3 pairing prompt so unknown devices cannot connect.

- **Audio Studio, Mic Control & Per-App Mixer**
  - Bidirectional PipeWire/PulseAudio sync (`pactl subscribe`) for master volume, mute, output/input switching (unplugged ports hidden automatically), mic gain (`0-100%`), and per-app volume/routing.
  - One-tap Mic Mute right on the Dashboard, synced with GNOME Quick Settings and showing a live "Mic in use" indicator during calls.

- **App Launcher & Drag-Reorderable Macro Deck**
  - Scans `.desktop` entries across system, `~/.local` (including JetBrains Toolbox), Snap, and Flatpak while filtering hidden, broken, and terminal-only entries.
  - Renders real Ubuntu PNG/SVG icons via `gdk-pixbuf-2.0` with 2-tier Android caching, and launches pinned apps safely with `desktop_id` allowlisting and `gio launch`.

- **Extension v2 Platform & 6 Official Extensions (`v2.2.0`)**
  - Modular out-of-process extension supervisor with signed `.aexext` packaging, dynamic Android tiles, and Python/Node SDKs (`sdk/python/`, `sdk/node/`).
  - Ships 6 official extensions as split `.deb` packages: `quickfocus`, `notifications`, `display`, `power`, `battery`, and `web`.

- **Multi-Monitor Display & GNOME Night Light**
  - Controls built-in panel brightness over Mutter D-Bus (`org.gnome.Mutter.DisplayConfig`, with `gsd_power`/`sysfs` fallbacks) and external monitors via DDC/CI (`ddcutil`) or automatic Mutter gamma fallback.
  - Supports linked or per-monitor sliders, quick presets (`15%`, `40%`, `75%`, `100%`), and GNOME Night Light toggle + temperature (`1700K-6500K`).

- **Quick Focus, Web Links, Media & Power/Battery**
  - **Quick Focus**: Jump straight to any open Wayland/X11 window over the `aexdeck-bridge@aexdeck.dev` GNOME Shell extension.
  - **Web Links**: Launch `http://`/`https://` bookmarks into specific Google Chrome profiles (Tab, Window, Incognito, or App Window).
  - **MPRIS Media**: Play/Pause, Next/Prev, +/-10s seek, multi-player switching, and live album artwork over Session D-Bus.
  - **Power, Fan & Battery**: UPower/BlueZ/Samsung Galaxy Buds RFCOMM SPP battery readout, GNOME Power Profiles, Fan Auto/Max toggle, and confirmed Suspend/Restart/Shutdown.

---

## Architecture

```mermaid
flowchart LR
    subgraph Android["Android Client (Kotlin + Compose)"]
        UI["Pairing · Dashboard · Audio · Display · Apps · Web · Extensions"]
        VM["Hilt ViewModels + Room + Icon Cache"]
        TLS["AexDeckTlsClient (TLS 1.2+ + Ed25519)"]
        UI --> VM --> TLS
    end

    subgraph Ubuntu["Ubuntu Host Daemon (Go + GTK3 Tray)"]
        CM["ConnManager + mDNS/UDP Discovery"]
        MAC["Allowlisted Core Engine + Extension v2 Supervisor"]
        DBUS["D-Bus (Mutter · MPRIS · UPower · BlueZ)"]
        PW["PipeWire / pactl + DDC/CI + XDG/gio + Chrome"]
        EXT["Official Extensions (quickfocus · display · power · battery · web · notifications)"]
        CM --> MAC
        MAC --> DBUS
        MAC --> PW
        MAC --> EXT
    end

    TLS <-->|"aexdeck-1 (4-byte framed JSON over TLS)"| CM
```

---

## Installation (GitHub Releases)

Pre-built Ubuntu 24.04 LTS+ (`.deb`, `amd64`) packages and Android (`.apk`) binaries are published on [GitHub Releases](https://github.com/ardinal03/aexdeck/releases/latest) with `SHA256SUMS.txt`.

### 1. Ubuntu Host (`.deb`)
```bash
# Option A: Install or upgrade Core + all 6 official extensions together (recommended)
sudo apt install ./aexdeck_<version>_amd64.deb \
                 ./aexdeck-ext-*_<version>_amd64.deb \
                 ./aexdeck-extensions_<version>_all.deb

# Option B: Install Core only (App Launcher, Audio Studio, Media Player, Lock Screen + Extension Host)
# sudo apt install ./aexdeck_<version>_amd64.deb

# Launch manually (opens GTK3 window + system tray)
aexdeck

# List or manage installed extensions
aexdeck ext list

# Optional: enable background autostart with your GNOME session
systemctl --user daemon-reload
systemctl --user enable --now aexdeck.service

# Check prerequisites, permissions, and LAN ports
aexdeck doctor
```

Optional hardware helper scripts (bundled inside the `.deb`):
```bash
# External monitor brightness via DDC/CI
sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh

# Bluetooth headset battery reporting (BlueZ Experimental)
sudo /usr/share/aexdeck/scripts/setup-bluez-battery.sh

# Laptop fan Auto <-> Max Boost control (adds user to aexdeck-fan group)
sudo /usr/share/aexdeck/scripts/setup-fan-control.sh
```

### 2. Android Client (Android 7.0+ / API 24+, Zero Play Services)

- **Obtainium (recommended for automatic updates):** Add `https://github.com/ardinal03/aexdeck` or use the [Obtainium redirect link](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ardinal03/aexdeck). Standard `fastlane/metadata/android/en-US/` metadata is also included for IzzyOnDroid / F-Droid packaging.
- **Direct APK:** Download `aexdeck-android-v<version>.apk` from [GitHub Releases](https://github.com/ardinal03/aexdeck/releases/latest), verify with `SHA256SUMS.txt`, install, and approve pairing on Ubuntu.

---

## Building from Source

### 1. Ubuntu Host Prerequisites (Ubuntu 24.04 LTS+ / Go 1.26+)

```bash
sudo apt update
sudo apt install -y golang-go pkg-config libgtk-3-dev libayatana-appindicator3-dev \
  libgdk-pixbuf-2.0-dev librsvg2-common libglib2.0-bin avahi-daemon pulseaudio-utils
```

> If your distro's `golang-go` package is older than Go 1.26 (`go.mod`), grab Go 1.26+ directly from [go.dev/dl](https://go.dev/dl/).

### 2. Build & Run the Host

```bash
# Run unit, contract, and E2E tests
go test -race ./...

# Build single binary -> build/aexdeck
./scripts/build.sh

# Run in isolated dev mode (TCP 18443 / UDP 18444, foreground)
./scripts/run.sh

# Build Core + 6 official extension .deb packages -> dist/
./scripts/package.sh
```

### 3. Build the Android Client

Requires Android SDK (API 35 via `android/local.properties`) and JDK 21:

```bash
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon
```

> Dev host (`./scripts/run.sh`) and Android debug builds default to Dev Mode (`TCP 18443` / `UDP 18444`) so development never collides with an installed `.deb` (`TCP 8443` / `UDP 8444`).

---

## Project Structure

```text
aexdeck/
├── cmd/aexdeck/          # Entrypoint, single-instance lock, GTK3 tray bootstrap
├── internal/
│   ├── config/           # Dev/prod runtime isolation, XDG paths, ports
│   ├── connmanager/      # Mutual Ed25519 handshake, challenge auth, reconnect
│   ├── desktop/          # GTK3 Known Devices UI, pairing dialog, AppIndicator tray
│   ├── discovery/        # mDNS (_aexdeck._tcp) + UDP fallback & wake
│   ├── identity/         # Ed25519 host keypair & trusted device store
│   ├── service/          # Audio, Media, Display, Battery, Galaxy Buds, Apps, Web Links
│   ├── singleinstance/   # Per-session Unix socket lock
│   └── transport/        # aexdeck-1 4-byte length-prefixed JSON over TLS
├── extensions/           # 6 official split-package extensions (quickfocus, display, power, battery, web, notifications)
├── sdk/ & examples/      # Python & Node Extension v2 SDKs + example plugins
├── android/              # Kotlin + Jetpack Compose + Hilt + Room Android client
├── packaging/ & scripts/ # systemd user unit, .desktop, udev rules, .deb & helper scripts
├── site/                 # Static GitHub Pages showcase (https://ardinal03.github.io/aexdeck/)
├── testdata/             # Shared Go <-> Android aexdeck-1 golden contract fixtures
├── AGENTS.md             # Agent context router, invariants & build commands
└── docs/                 # Architecture, wire protocol & domain specs
```

---

## Troubleshooting

Start with the built-in doctor check:
```bash
aexdeck doctor
journalctl --user -u aexdeck.service -n 50 --no-pager
```

- **Phone cannot discover Ubuntu host:** Check that both devices share the same Wi-Fi/LAN (no AP client isolation). If UFW is active:
  ```bash
  sudo ufw allow 8443/tcp
  sudo ufw allow 8444/udp
  ```
- **External monitor brightness unavailable:** Run `sudo /usr/share/aexdeck/scripts/setup-ddcutil.sh` (or `sudo apt install ddcutil`). Mutter gamma dimming kicks in automatically if the monitor lacks DDC/CI.
- **Fan Boost shows "Setup required":** Run `sudo /usr/share/aexdeck/scripts/setup-fan-control.sh`, then log out and back in for the `aexdeck-fan` group.
- **Quick Focus shows "Setup required":** Run `/usr/share/aexdeck/scripts/setup-quick-focus.sh`, then log out and back in once on Wayland so GNOME Shell loads `aexdeck-bridge@aexdeck.dev`.
- **Connection drops when phone locks:** Set Android Battery optimization for AEXDeck to Unrestricted.
- **Filing a bug report:** Paste `aexdeck doctor` output and Android **About & Diagnostics -> Copy Report** into a GitHub Issue.

---

## Roadmap

- **Shipped:** Quick Focus (`v2.1.0`), Extension v2 supervisor + 6 official split `.deb` extensions + Python/Node SDKs (`v2.2.0`).
- **Next up:** Multi-monitor window management (snap, tile, resize, workspace moves), IzzyOnDroid/F-Droid listing, signed APT repo, `arm64` `.deb` builds, and Fedora/Arch GNOME packaging.

Questions or ideas? Open a thread in [GitHub Discussions](https://github.com/ardinal03/aexdeck/discussions).

---

## Documentation

See also [CHANGELOG.md](CHANGELOG.md), [SECURITY.md](SECURITY.md), and [CONTRIBUTING.md](CONTRIBUTING.md).

| Document | Description |
|---|---|
| [AGENTS.md](AGENTS.md) | Agent context router, build/test commands, and core repo invariants |
| [docs/architecture.md](docs/architecture.md) | Host runtime (`systemd --user`, CLI `doctor`, `log/slog`), discovery, pairing trust, security hardening, and CI/packaging |
| [docs/android-server-protocol.md](docs/android-server-protocol.md) | Canonical `aexdeck-1` wire protocol, TLS/Ed25519 framing, signing strings, payload schemas, and golden contract fixtures |
| [docs/audio-and-media.md](docs/audio-and-media.md) | PipeWire Master Volume, Audio Studio, Mic Mute/Gain, Per-App Mixer, and native MPRIS2 Media Control |
| [docs/display-power-battery.md](docs/display-power-battery.md) | Multi-monitor Display (Mutter/DDC/CI/gamma) & Night Light, UPower/BlueZ/Galaxy Buds Battery, and Power/Thermal/Fan Control |
| [docs/apps-and-web-links.md](docs/apps-and-web-links.md) | Hybrid XDG Application Launcher, native icon rasterization/caching, Macro Deck pinning, and Web Links / Chrome Profiles |
| [docs/android-ui-system.md](docs/android-ui-system.md) | Android architecture (Hilt, Room v3, Keystore AES-GCM, Android 14/15 FGS, Diagnostics) and Compose UI Design System |
| [docs/audit-workflow.md](docs/audit-workflow.md) | Repeatable 5-phase full-stack security & reliability audit playbook and verification gates |

---

## Part of the AEX Ecosystem

Small, local-first tools built for daily Android and Ubuntu GNOME workflows under [ardinal03.github.io](https://ardinal03.github.io/) — headlined by **Gekka**. No accounts, no cloud relays, no subscription nags.

| Project | What it does | Stack | Showcase |
|---|---|---|---|
| **[Gekka](https://github.com/ardinal03/gekka)** *(featured)* | **100% offline film & digicam camera studio with 17 bundled 3D LUTs and 4K 60fps Live-LUT video for Galaxy flagships** | Kotlin · Camera2 · OpenGL ES | [ardinal03.github.io/gekka](https://ardinal03.github.io/gekka/) |
| **AEXDeck** *(this repo)* | Turn an Android phone/tablet into a LAN control deck for Ubuntu GNOME | Go · Kotlin · GTK3 | [ardinal03.github.io/aexdeck](https://ardinal03.github.io/aexdeck/) |
| **[AEXFan](https://github.com/ardinal03/aexfan)** | Linear ACPI EC fan curves, thermal guard, and native GTK4 dashboard for HP OMEN on Linux | Python · GTK4 · systemd | [ardinal03.github.io/aexfan](https://ardinal03.github.io/aexfan/) |
| **[AEXPack](https://github.com/ardinal03/aexpack)** | Find and safely clean Snap, APT, and Flatpak storage bloat on Ubuntu GNOME | Python · GTK4 · Polkit | [ardinal03.github.io/aexpack](https://ardinal03.github.io/aexpack/) |
| **[AEXTube](https://github.com/ardinal03/aextube)** | 6 MB client-only IPTV player for Android TV and 1 GB RAM STBs with LAN QR playlist upload | Kotlin · Compose TV · Media3 | [ardinal03.github.io/aextube](https://ardinal03.github.io/aextube/) |
| **[AEX TV OS](https://github.com/ardinal03/aextv)** | Fast, ad-free custom Android TV OS for legacy 1 GB RAM STBs (ZTE B860H v1.1) | Kotlin · C · AOSP 6 | [ardinal03.github.io/aextv](https://ardinal03.github.io/aextv/) |

---

## License

Released under the [GNU General Public License v3.0](LICENSE). Copyright (c) 2026 **ardinal03** (AEX Ecosystem).
