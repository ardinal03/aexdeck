# Technical Debt & Status Tracker

**Synced to:** `25363f1` (2026-12-02) | **Unit tests:** `go test ./...` passing | **Scope:** Local Wi-Fi/LAN only (Bluetooth removed)

## Recently Resolved

- mDNS browser + UDP broadcast requester (`internal/discovery/discovery.go`)
- Outbound `ConnectDevice`, endpoint persistence, mutual outbound handshake, 3x outbound reconnect, UI `Connect` button (`internal/connmanager/manager.go`, `internal/desktop/desktop.go`, `internal/identity/store.go`)
- Initial allowlisted macro execution (`lock_screen` in `internal/service/macro.go`)
- Debian `prerm`/`postinst` lifecycle hooks (`scripts/package.sh`)
- Outbound TLS self-signed peer dialing + local IPv4 SANs + `TestOutboundConnectOverTLS` (`internal/transport/ip/ip_transport.go`, `internal/service/background.go`, `internal/connmanager/connmanager_test.go`)
- Auth hardening (mandatory outbound `host_signature`, single-use challenge TTL `30s`) & pending pairing timeout (`2m`) with timer cleanup (`internal/connmanager/manager.go`, `internal/connmanager/connmanager_test.go`)

## Active Debt

| Pri | Area | Current Gap | Location |
|---|---|---|---|
| **P0** | Wi-Fi / LAN priority & failover | Only `TransportWiFi` listener/dialer registered; `TransportLAN` unused; no `Wi-Fi > LAN` selector or cross-transport failover. | `internal/service/background.go`, `internal/connmanager/manager.go` |
| **P0** | Macro engine actions | Only `lock_screen` allowlisted; no broader Ubuntu action set or macro registry. | `internal/service/macro.go` |
| **P0** | Connection recovery | `reconnectSession` retries 3x for outbound sessions only; no alternate-transport retry or reconnect tests. | `internal/connmanager/manager.go` |
| **P1** | Tray menu label | Label is `Open Control Panel`; spec requires `Open GUI`. | `internal/desktop/desktop.go` |
| **P1** | `.deb` upgrade runtime | `dist/*.deb` predates `25363f1`; `postinst` runs `nohup` as root (no user desktop/Wayland env); upgrade/removal untested. | `scripts/package.sh`, `dist/` |
| **P2** | Shutdown unwind | `shutdown()` calls `os.Exit(0)` directly, bypassing Go defers and normal GTK teardown. | `cmd/ubuntu-control-panel/main.go` |
| **P2** | Single-instance startup race | Repeat launch between `Acquire` and `desktop.Run` can be dropped before `current` is assigned. | `cmd/ubuntu-control-panel/main.go`, `internal/desktop/desktop.go` |
| **P2** | Credential storage | Host key and trusted store use `0600` files instead of OS keyring. | `internal/identity/` |
| **P2** | Verification coverage | Unit tests cover loopback TCP & TLS outbound connect; missing reconnect, `.deb` upgrade, Wayland/X11, AppIndicator, and Android E2E tests. | `internal/*/*_test.go` |

## Recommended Next Sequence

1. Add `TransportLAN` support, `Wi-Fi > LAN` selection, and failover/reconnect tests.
2. Expand allowlisted macro actions and tests in `internal/service/macro.go`.
3. Fix tray label (`Open GUI`), clean GTK shutdown (remove forced `os.Exit(0)`), and fix `postinst` user-session restart before rebuilding `.deb`.
4. Run real Ubuntu GNOME (Wayland + X11) and Android ↔ Ubuntu E2E verification.
