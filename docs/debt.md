# Technical Debt Audit

Audit date: 2026-12-02

## Scope

This report audits the implementation against:

- `docs/startup-spec.md`
- `docs/connection-management-spec.md`
- Repository tests and actual source code

Validation performed:

- `go test ./...` — passes all existing package tests.
- Source review of application lifecycle, desktop UI, discovery, transports, authentication, identity, and Debian packaging.

## Executive Summary

The repository has a solid implementation foundation: host/device Ed25519 identity, trusted-device storage, challenge-based pairing, loopback/TCP incoming connections, GTK/AppIndicator lifecycle, single-instance protection, mDNS announcement, and UDP fallback responder.

The major debt is in the parts required for a complete connection system: no real discovery client or outbound dialer, no real Bluetooth, no LAN-specific selection, no transport failover/recovery, no real macro execution, and incomplete package upgrade lifecycle. Consequently, most startup acceptance criteria are partially implemented, while the central connection-management acceptance criteria are mostly not implemented end to end.

## Priority Findings

### P0 — Blocks acceptance criteria

#### 1. Real Bluetooth transport is missing

- `internal/transport/bluetooth/bluetooth.go` is a loopback TCP listener on `127.0.0.1:19001` (or another local port).
- It has no RFCOMM, BlueZ integration, Bluetooth discovery, pairing, or cross-device connection.
- `internal/transport/bluetooth/bluetooth_test.go` only verifies TCP framing over loopback and does not test Bluetooth hardware.
- `internal/service/background.go` starts this fake listener and labels it as Bluetooth.

Impact: Bluetooth discovery and alternative transport acceptance criteria fail.

#### 2. No discovery client or outbound connection implementation

- The discovery package only announces/responds:
  - `internal/discovery/mdns.go` announces `_ubuntu-control._tcp.local`.
  - `internal/discovery/fallback.go` provides a UDP responder only.
- There is no mDNS browser or UDP discovery requester.
- `internal/connmanager/manager.go` starts accept loops but has no dial, outbound session, or endpoint update logic.
- No transport switching or host discovery API is exposed to the UI.

Impact: Users/Android clients cannot discover Ubuntu through a repository-hosted discovery client, and the Ubuntu UI cannot initiate connections.

#### 3. Connection recovery and transport failover are missing

- `sessionLoop` detects read failures and closes only the current session in `internal/connmanager/manager.go`.
- It does not rediscover the host/device, dial an alternate endpoint, retry, or migrate the session.
- No persistent device endpoint or transport preference list exists.
- `DisconnectSession` closes a session but does not reconnect.

Impact: Connection Recovery and Offline/return-to-Connected behavior are not implemented.

#### 4. Wi-Fi, LAN, and Bluetooth priority are not implemented

- Only `TransportWiFi` is registered for the IP listener in `internal/service/background.go`.
- `TransportLAN` exists as an enum in `internal/transport/transport.go` but has no separate listener or transport selection policy.
- There is no Wi-Fi > LAN > Bluetooth selector.

Impact: LAN and transport priority acceptance criteria cannot pass.

#### 5. Macro engine is a stub

- `OnMacroCommand` in `internal/service/background.go` only logs the command and reports success text.
- No macro lookup, execution, process/job runner, or real Ubuntu action implementation exists.

Impact: The macro-engine boundary is connected to authenticated sessions, but no real command execution exists.

#### 6. Package lifecycle does not safely handle upgrades/removal

- `packaging/root/DEBIAN/prerm` is a generated no-op (`scripts/package.sh`).
- `postinst` only changes permissions and refreshes desktop database state.
- No package hook stops the running application or coordinates restart after upgrade.
- No package rollback, maintainer, or running-instance test exists.

Impact: Package upgrade/removal safety is not demonstrated.

### P1 — High-risk incomplete areas

#### 7. Single tray label differs from spec

- Spec requires `Open GUI`.
- Implementation shows `Open Control Panel` in `internal/desktop/desktop.go`.
- This is the only tray menu item label mismatch found; the menu itself has exactly two items.

#### 8. `Connect` action is missing from Known Devices UI

- Known Devices shows name, short ID, status, and transport.
- It provides Refresh, Disconnect, and Remove Device in `internal/desktop/desktop.go`.
- No outbound `Connect` button or dial/discovery operation exists.

#### 9. Mutual host authentication is incomplete

- Host/private identity is persistent and the host signs challenge/handshake payloads.
- The inbound test client does not cryptographically verify the handshake response or challenge host signature.
- No repository implementation supplies a complete Android-style host-verification flow or host public-key trust pinning.

Impact: Device-to-host key proof exists, but mutual authentication is not fully implemented by a complete client path.

#### 10. Challenge timestamps are not fully validated

- Handshake request timestamps are checked against a ±5-minute window in `internal/connmanager/manager.go`.
- Challenge `Timestamp` is signed in the host’s challenge payload but is not validated by `authenticateChallenge`.
- Challenge replay protection relies on random 32-byte challenge values but lacks explicit nonce lifetime bookkeeping.

#### 11. TLS certificate identity is weak

- A persistent self-signed RSA certificate is created in `internal/service/background.go`.
- Certificate SANs contain only `127.0.0.1`, `0.0.0.0`, and `localhost`.
- No certificate pinning or automatic trust exchange against the host Ed25519 identity exists.
- IP transport clients receive no reusable host trust procedure in this repository.

Impact: TLS encryption is enabled, but transport trust is not tied consistently to cryptographic device identity.

#### 12. Pending pairing lifecycle is not hardened

- Pending pairings have no timeout or stale-entry cleanup.
- A duplicate request closes the previous pending connection.
- There is no explicit pending-request queue beyond one pending record per device ID.
- Pairing dialog behavior should be tested with multiple simultaneous requests.

### P2 — Quality and verification debt

#### 13. Shutdown uses `os.Exit` from the shutdown callback

- `main.go` calls `background.Shutdown()`, closes the instance, and immediately calls `os.Exit(0)`.
- This prevents normal Go deferred cleanup and a fully ordinary GTK unwind.
- Coordinated service and listener shutdown exists, but shutdown behavior is not directly unit-tested.

#### 14. Single-instance startup race remains

- The Unix socket server is created before `desktop.Run`, but `ReceiveOpen` can be started after the second-launch check.
- `OpenCurrent` safely does nothing before `current` is assigned, but an early repeated launch may therefore be lost.

#### 15. Desktop startup is not environment-tested

- No repository test verifies Wayland, X11, AppIndicator availability, logout/login autostart, or tray behavior in a real desktop session.
- GTK initialization and AppIndicator CGo integration are compile/runtime concerns in these environments.

#### 16. Discovery fallback is only a responder

- UDP fallback on port `8444` production / `18444` development exists.
- There is no requester, broadcast/multicast policy, endpoint de-duplication, or transport switching consumer.
- mDNS has announcement support but no browser/lookup implementation in this repository.

#### 17. Credential storage is file-based

- Private host key and stores use `0600` files where implemented.
- Device public keys and trust records are JSON/file-based and are not protected by the OS keyring or hardware-backed storage.

#### 18. Test coverage overstates transport coverage

- Existing Bluetooth tests only test loopback TCP framing.
- Discovery tests only test UDP request/response to `127.0.0.1`.
- Connection tests use loopback TCP, not TLS, dynamic IP, alternate transports, or real reconnect.
- Desktop, packaging, GTK, Wayland, X11, and AppIndicator behavior have no automated tests.

## Spec Acceptance Matrix

### Phase 1: Startup and Desktop

| Acceptance area | Status | Evidence/debt |
|---|---|---|
| Single standalone binary | Implemented | Go binary in `cmd/ubuntu-control-panel`, packaged at `/usr/bin/ubuntu-control-panel`. |
| Silent background startup | Partial | Starts services before GTK/tray, but desktop runtime behavior is untested. |
| System tray with two options | Partial | Exactly two items exist; label is `Open Control Panel` instead of `Open GUI`. |
| Native GTK3 window | Implemented | `internal/desktop/desktop.go`. |
| Window title | Implemented | Title is `Ubuntu Control Panel`. |
| Hide-on-close | Implemented | Delete event hides window and returns true. |
| Tray remains active after close | Implemented in code | Tray is not destroyed by the hide/delete path. |
| Single-instance protection | Implemented | Unix socket/lock in `internal/singleinstance/singleinstance.go`; startup race remains. |
| Graceful coordinated shutdown | Partial | Services close, but shutdown uses `os.Exit` and lacks a normal GTK unwind test. |
| HTTPS server | Partial | Self-signed TLS listener exists; certificate trust/mutual pinning is incomplete. |
| mDNS announcement | Partial | `_ubuntu-control._tcp` service is registered, but no browser exists. |
| UDP discovery fallback | Partial | Responder exists, requester/consumer does not. |
| Development isolation | Implemented | Separate runtime names, config/data directories, and ports. |
| Debian package install | Partial | Package/development desktop files exist, but hooks and upgrades are weak. |
| Autostart and launcher | Partial | Correct desktop entry locations/commands are generated, real login behavior is untested. |
| Package upgrade/removal | Missing | `prerm` no-op; no controlled shutdown or restart. |
| Wayland/X11 compatibility | Not evidenced | No desktop-session tests or runtime matrix. |

### Connection Management

| Acceptance area | Status | Evidence/debt |
|---|---|---|
| Wi-Fi/LAN local connection | Partial | IP listener exists and is labeled Wi-Fi; LAN is not distinguished. |
| mDNS discovery | Partial | Announcement exists; discovery lookup is missing. |
| Discovery fallback | Partial | UDP responder exists; requester is missing. |
| Bluetooth discovery/transport | Missing | Loopback TCP fake is not Bluetooth. |
| PIN/QR-free first pairing | Implemented | User approves device through GTK dialog. |
| First pairing requires approval | Implemented | Unknown devices become pending before approval. |
| Cryptographic identity | Implemented | Persistent Ed25519 host identity and public-key-derived device IDs. |
| Dynamic IP | Partial | IP is not used as device identity, but discovery/endpoints do not update dynamically. |
| MAC randomization | Partial | MAC is not used in source identity; no MAC handling or Android integration required here. |
| One identity across transports | Not evidenced | Protocol state is common, but cross-transport dialing/migration is absent. |
| Trusted reconnect | Partial | Inbound challenge and trusted store work in tests. No discovery/outbound recovery path. |
| Remove device | Implemented | Store removal and active/pending connection closure. |
| Known Devices status/transport | Implemented | UI lists trusted devices and active sessions. |
| Connect | Missing | No button or outbound connection operation. |
| Disconnect | Implemented | Existing active session closure. |
| Incoming pairing approval | Implemented | GTK pairing dialog invokes approve/reject. |
| Macro authenticated dispatch | Partial | Only authenticated sessions can call the callback; no real macro execution. |
| Transport priority Wi-Fi/LAN/Bluetooth | Missing | No selector or alternate endpoints. |
| Connection recovery | Missing | Session disconnect closes/clears state only. |
| Mutual authentication | Partial | Device challenge proof is strong; host-side verification is incomplete end to end. |

## Existing Strengths

- Persistent host Ed25519 identity and SHA-256-derived host/device IDs.
- Private-key and identity-store file permissions are restrictive where implemented.
- Handshake protocol includes protocol version, identity binding, timestamp, and signature.
- Trusted and untrusted device flows are separated.
- Known Devices/Remove/Disconnect state is integrated with the connection manager.
- Startup and development/production port/data isolation is explicit.
- Existing unit tests pass.

## Recommended Implementation Sequence

1. Replace the Bluetooth loopback implementation with a real RFCOMM/BlueZ transport and discovery boundary.
2. Implement mDNS browsing and UDP discovery requester, returning host ID, address, and port.
3. Implement connection manager dialing, active transport selection, redial, and Wi-Fi/LAN/Bluetooth priority.
4. Implement host public-key trust and complete mutual handshake validation in both host and Android client protocols.
5. Add a real `Connect` UI action and dynamic Known Devices transport/status refresh.
6. Implement real macro dispatch and explicit process/action allowlisting.
7. Add pairing timeout, stale pending cleanup, and reconnect/session migration tests.
8. Repair Debian `prerm/postinst` lifecycle, including controlled stop/restart and upgrade verification.
9. Add Wayland/X11/AppIndicator integration tests and an Ubuntu desktop test matrix.
10. Replace fake Bluetooth and loopback discovery tests with hardware/integration coverage.

## Debt Metrics

- P0 blocking findings: 6
- P1 high-risk findings: 6
- P2 quality/verification findings: 6
- Existing unit test suite: passing
- Real cross-device/end-to-end acceptance coverage: insufficient

