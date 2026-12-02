# Technical Debt & Status Tracker

**Synced to:** `25363f1` (2026-12-02) | **Unit tests:** `go test ./...` passing | **Scope:** Local Wi-Fi/LAN only (Bluetooth removed)

## Recently Resolved

- mDNS browser + UDP broadcast requester (`internal/discovery/discovery.go`)
- Outbound `ConnectDevice`, endpoint persistence, mutual outbound handshake, 3x outbound reconnect, UI `Connect` button (`internal/connmanager/manager.go`, `internal/desktop/desktop.go`, `internal/identity/store.go`)
- Initial allowlisted macro execution (`lock_screen` in `internal/service/macro.go`)
- Debian `prerm`/`postinst` lifecycle hooks (`scripts/package.sh`)
- Outbound TLS self-signed peer dialing + local IPv4 SANs + `TestOutboundConnectOverTLS` (`internal/transport/ip/ip_transport.go`, `internal/service/background.go`, `internal/connmanager/connmanager_test.go`)
- Auth hardening (mandatory outbound `host_signature`, single-use challenge TTL `30s`) & pending pairing timeout (`2m`) with timer cleanup (`internal/connmanager/manager.go`, `internal/connmanager/connmanager_test.go`)
- Outbound `Wi-Fi > LAN` transport priority, LAN dialer registration, and automatic Wi-Fi → LAN reconnect failover with tests (`internal/connmanager/manager.go`, `internal/service/background.go`, `internal/connmanager/connmanager_test.go`)
- Tray label aligned to `Open GUI`, clean GTK main-loop shutdown via `QuitCurrent()` without forced `os.Exit(0)`, safe `postinst` (no root GUI launch), and rebuilt `.deb` (`internal/desktop/desktop.go`, `cmd/ubuntu-control-panel/main.go`, `scripts/package.sh`)
- Inbound IP transport classification (`wifi` vs `lan`) via local interface + Linux sysfs (`internal/transport/ip/ip_transport.go`, `internal/transport/ip/ip_transport_test.go`)

## Active Debt

| Pri | Area | Current Gap | Location |
|---|---|---|---|
| **P0** | Macro engine actions | Only `lock_screen` allowlisted; no broader Ubuntu action set or macro registry. | `internal/service/macro.go` |
| **P1** | `.deb` upgrade test | `prerm`/`postinst` hooks are safe and `.deb` is rebuilt, but real `apt install` upgrade/removal is untested on target Ubuntu. | `scripts/package.sh` |
| **P2** | Single-instance startup race | Repeat launch between `Acquire` and `desktop.Run` can be dropped before `current` is assigned. | `cmd/ubuntu-control-panel/main.go`, `internal/desktop/desktop.go` |
| **P2** | Credential storage | Host key and trusted store use `0600` files instead of OS keyring. | `internal/identity/` |
| **P2** | Verification coverage | Unit tests cover loopback TCP, TLS outbound connect, auth hardening, pairing timeout, and Wi-Fi → LAN reconnect failover; missing `.deb` upgrade, Wayland/X11, AppIndicator, and Android E2E tests. | `internal/*/*_test.go` |

## Recommended Next Sequence

1. Run real Android ↔ Ubuntu E2E verification (`ucp-1` discovery, pairing, macro, reconnect).
2. Expand allowlisted macro actions and tests in `internal/service/macro.go`.
3. Verify `.deb` install/upgrade/removal and GNOME Wayland/X11 autostart on target Ubuntu.
