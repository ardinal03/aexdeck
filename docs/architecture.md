# System Architecture, Lifecycle & Security (`v1.0.0`)

**Design Principle:** *One Device Identity, Local Network Discovery, One Connection Manager, Zero Cloud.*

AEXDeck runs a single self-contained Go daemon (`aexdeck`, Ubuntu 24.04 LTS+ GNOME on Wayland/X11) paired with an Android Jetpack Compose client over local Wi-Fi/LAN.

---

## 1. Host Runtime Lifecycle & Packaging

### Process & GTK3 Tray Model
- **Single binary (`cmd/aexdeck/`):** Hosts TLS listener, loopback HTTPS status server, mDNS/UDP discovery, D-Bus/PipeWire/hwmon watchers, GTK3 AppIndicator tray, and Known Devices window in one Go process. Production never invokes shell scripts at runtime.
- **CLI surface (`main.go`, `doctor.go`, `internal/buildinfo/`):**
  - `aexdeck [--background] [--debug]` — starts the desktop daemon, registers the AppIndicator tray, and opens the GTK3 window on manual launch (pass `--background` to start silently in the tray without opening the window).
  - `aexdeck ext <list|enable|disable|info>` — manages pluggable out-of-process extensions (`internal/extmanager/`, `internal/extsdk/`) and hot-reloads a running daemon via the single-instance socket.
  - `aexdeck --version` — prints SemVer, git commit, and build timestamp injected via `-ldflags` (`scripts/build.sh`).
  - `aexdeck doctor` — verifies Desktop Session D-Bus, PipeWire (`pactl`), Avahi, `ddcutil`/`/dev/i2c-*`, `hwmon` `pwm1_enable`, BlueZ `Experimental=true`, UFW firewall rules, and extension prerequisites (e.g., Quick Focus bridge when `quickfocus` is installed).
- **Structured logging (`log/slog`):** Writes to `<dataDir>/application.log` (`0600`, rotates to `.1` at `5 MiB` on startup); mirrors to `stderr` when `--debug`, `AEXDECK_DEV=1`, `AEXDECK_DEBUG=1`, or `JOURNAL_STREAM` (`systemd --user`) is active.
- **Single-instance per session (`internal/singleinstance/`):** Unix socket lock per runtime name. Repeat launches signal the existing process to foreground its GTK3 window (`pendingOpen` buffers early open calls before GTK window creation).
- **Minimal GTK3 UI (`internal/desktop/`):**
  - Tray menu has exact 2 items: `Open GUI` and `Quit`.
  - Window title `AEXDeck`; closing (`X`) hides only—never stops services.
  - Shows Host Status (`Running` / `Waiting for Connection` / `Active Connections: N`) above a 2-tab `GtkNotebook`:
    - **Devices tab:** Known Devices table (`Name`, 12-char `Device ID`, `Status`, `Transport`), actions (`Refresh`, `Connect`, `Disconnect`, `Remove Device`), and modal `Approve Device` / `Reject` pairing dialog.
    - **Extensions tab:** Discovered pluggable extensions (`Extension`, `ID`, `Version`, `Source`, `Status`), actions (`Rescan`, `Open Folder`, `Enable`, `Disable`).
- **Graceful shutdown:** `Quit` or `SIGINT`/`SIGTERM`/`SIGHUP` invokes `desktop.QuitCurrent()`, cancels background watchers, stops mDNS/UDP discovery, closes TLS/HTTP servers, releases socket lock, and exits cleanly.

### Dev vs. Production Isolation (`internal/config/config.go`)

| Aspect | Development (`AEXDECK_DEV=1`) | Production (`.deb`) |
|---|---|---|
| Runtime ID & XDG dirs | `aexdeck-dev` (`~/.config/`, `~/.local/share/`) | `aexdeck` (`~/.config/`, `~/.local/share/`) |
| TLS / mDNS TCP port | `18443` (override: `AEXDECK_HTTPS_PORT`) | `8443` (override: `AEXDECK_HTTPS_PORT`) |
| Loopback HTTPS status | `https://127.0.0.1:19443` (`httpsPort + 1000`) | `https://127.0.0.1:9443` (`httpsPort + 1000`) |
| UDP discovery / wake | `18444` | `8444` |

### Debian Packaging (`packaging/`, `scripts/package.sh`)
- **Official target:** Ubuntu 24.04 LTS+ (`noble` & `26.04+`, `libc6 (>= 2.38)`, `libgtk-3-0t64 | libgtk-3-0`, `libayatana-appindicator3-1`, `libgdk-pixbuf-2.0-0`, `librsvg2-common`, `libglib2.0-bin`, `pulseaudio-utils`, `avahi-daemon`).
- **Opt-in autostart (`systemd --user`):** Installs `/usr/lib/systemd/user/aexdeck.service` (`ExecStart=/usr/bin/aexdeck --background`, `PartOf=graphical-session.target`, `Restart=on-failure`, `RestartSec=3`) **without** a `graphical-session.target.wants` symlink, so auto-start on Ubuntu login is disabled by default (users may opt in via `systemctl --user enable --now aexdeck.service`). `postinst` removes legacy pre-1.0.0 `/etc/xdg/autostart/aexdeck.desktop` and never spawns a GTK daemon as root. `prerm` gracefully stops running instances (`SIGTERM`).
- **Pluggable extensions & hardware rules:** Core `.deb` ships zero hardware udev rules or GNOME Shell bridges. Each optional extension (`aexdeck-ext-{quickfocus,notifications,display,power,battery,web}`) installs into `/usr/lib/aexdeck/extensions/<id>/` and bundles its own hardware rules/helpers (`60-aexdeck-i2c.rules`, `aexdeck-i2c.conf`, `60-aexdeck-fan.rules`, `aexdeck-bridge@aexdeck.dev`, `/usr/share/aexdeck/scripts/setup-*.sh`); optional metapackage `aexdeck-extensions` installs all six together.

---

## 2. Connection Management, Discovery & Trust

### Module Map (`internal/connmanager/`, `internal/discovery/`, `internal/identity/`, `internal/transport/`)
- `internal/connmanager/`:
  - `manager.go` — `Manager` struct, listener accept loop, configuration setters, `Close()`, session/pairing listing.
  - `handshake.go` — inbound mutual Ed25519 handshake, single-use challenge nonces (`30s` TTL), `ApprovePairing` / `RejectPairing`, `2m` pending expiration.
  - `session.go` — session registry, `ping`/`pong` & `macro_cmd` read loop, `SendMessage`/`BroadcastMessage`, `RemoveDevice`/`DisconnectSession`, outbound 3-attempt reconnect.
  - `outbound.go` — `ConnectDevice`, `Wi-Fi > LAN` dial priority & failover, signed UDP `connect_req` wake loop (`1500ms` retry with `/24` unicast sweep), outbound mutual auth.
- `internal/discovery/`: mDNS (`_aexdeck._tcp.local`) announcer/browser + UDP fallback (`8444`/`18444`) + signed `connect_req` wake (unicast `last_ip` + Linux ARP neighbors + broadcast + `/24` sweep).
- `internal/identity/`: Permanent Ed25519 keypair (`DeviceID = hex(SHA-256(pubKey))`) and trusted device store (`known_devices.json`). IP and MAC addresses are ephemeral metadata—DHCP changes and Android MAC randomization never invalidate trust.
- `internal/transport/` & `internal/transport/ip/`: 4-byte length-prefixed JSON `FrameConn` (max `10 MiB`), TLS 1.2+ listener/dialer, Linux `/sys/class/net` interface classification (`wifi` vs `lan`).

### Connection Flows
- **First pairing (no PIN/QR):** Client discovers host → sends signed `handshake_req` → host challenges key ownership (`challenge_req`/`challenge_resp`) → sends `pending_approval` → GTK3 approval dialog → user clicks Approve → host persists trusted pubkey & promotes session.
- **Subsequent connect & coordinated auto-reconnect:** Inbound or host-initiated (`ConnectDevice` via outbound dial or signed UDP wake) → mutual Ed25519 handshake + challenge → immediate auto-approve. On unexpected drops (or `host_shutdown`), trusted sessions trigger bounded exponential-backoff reconnection (`2s → 4s → 8s → 15s → 30s`) on both sides (Host via `ConnectDevice` / signed UDP wake; Android via direct-IP dial with mDNS/UDP `hostId` discovery fallback), while explicit `Disconnect` (`manual_disconnect`) or `RemoveDevice` (`trust_revoked`) sends a `disconnect` notice and suppresses auto-reconnect.
- **Revoke (`RemoveDevice`):** Deletes trust entry, terminates active/pending connections, requires fresh pairing.

---

## 3. Security & Hardening Invariants

- **DoS & deadline bounds:** `10s` handshake/challenge deadline via `DeadlineConn` (cleared before `pending_approval` wait or session promotion); max `16` concurrent unauthenticated handshakes; max `16` pending pairing requests; `15s` macro execution timeout.
- **TLS cert lifecycle (`internal/service/background.go`):** Self-signed TLS cert auto-renews within 30 days of expiry or on corruption via atomic `fsync` (`0600`). Loopback HTTPS status server enforces `ReadHeaderTimeout=5s`, `ReadTimeout=10s`, `WriteTimeout=10s`, `IdleTimeout=30s`.
- **Host credential storage decision:** Keeps `0600` atomic `fsync` files (`host_key.pem`, `known_devices.json`) inside `0700` XDG data dir so unattended `systemd --user` startup never blocks on a locked GNOME Keyring; rejects `host_key.pem` load if `mode & 0077 != 0` and zeroes keygen PEM buffers.
- **Allowlisted macro engine (`internal/service/macro.go`):** Strictly dispatches allowlisted actions (`lock_screen`, `volume_*`, `audio_*`, `media_*`, `display_*`, `battery_*`, `apps_*`/`app_*`, `web_*`, `power_*`/`fan_*`) from authenticated sessions only.

---

## 4. CI/CD & Remaining Manual Release Checks

- **CI (`.github/workflows/ci.yml`):** `golangci-lint`, `govulncheck`, `go vet`, `go test -race -cover`, `.deb` packaging smoke check; Android `testDebugUnitTest`, `lintDebug`, R8 `assembleRelease`, Detekt; weekly Dependabot.
- **Release (`.github/workflows/release.yml`):** Pushing tag `vX.Y.Z` stamps unified SemVer into Go binary, `.deb`, and Android `versionName`/`versionCode`, signs APK via GitHub Secrets (`AEXDeck_KEYSTORE_*`), generates `SHA256SUMS.txt`, and publishes GitHub Release.
- **Manual verification items before tagging a public release:**
  1. Configure the 4 `AEXDeck_KEYSTORE_*` GitHub Actions Secrets (see `CONTRIBUTING.md`).
  2. Run a live `sudo apt install ./dist/aexdeck_<ver>_amd64.deb` + `systemctl --user enable --now aexdeck.service` cycle on Ubuntu 24.04+.
  3. Smoke-test physical Android ↔ Ubuntu pairing, media, display, fan boost, and lockscreen foreground service.
