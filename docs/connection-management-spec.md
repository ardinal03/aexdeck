# Connection Management Specification

**Design Principle:** *One Device Identity, Network Discovery, One Connection Manager.*

Manages local, transport-agnostic connections between Ubuntu Control Panel and Android (Huawei) clients for executing allowlisted macros. Local network (Wi-Fi/LAN) only — no cloud, internet relay, or Bluetooth.

## Core Architecture

1. **Connection Manager (`internal/connmanager`):** Manages inbound/outbound sessions, transport selection, authentication, reconnect, and failover independently of device identity.
2. **Cryptographic Identity (`internal/identity`):** Permanent Ed25519 keypair per device. `DeviceID = SHA-256(PublicKey)`. Private keys never leave their owner. IP and MAC addresses are ephemeral network metadata — dynamic IP changes and Android MAC randomization must never invalidate trust or trigger re-pairing.
3. **Discovery (`internal/discovery`):** Primary mDNS (`_ubuntu-control._tcp.local`); fallback UDP local discovery (`8444` prod / `18444` dev) when mDNS is unavailable. Normal usage requires no manual IP entry.
4. **Macro Engine (`internal/service/macro.go`):** Transport-independent execution of allowlisted actions strictly from authenticated sessions.

## Transport Priority

1. **Wi-Fi / Local Network** (primary)
2. **LAN** (wired local network, same IP/TLS protocol)

Identities are shared across transports; switching transport must not require re-pairing.

## Connection Flows

- **First Pairing (no PIN, no QR):** Discover → Client sends signed `handshake_req` → Host sends challenge (`challenge_req`) to prove private-key ownership → Host shows approval dialog → User approves → Host stores public key as trusted → Session active.
- **Subsequent Connect (Inbound or Outbound):** Discover / use latest endpoint → Select available transport → Mutual Ed25519 handshake + challenge → Auto-approve trusted device without prompt.
- **Recovery:** Detect drop → Attempt alternate transport / rediscovery → Re-authenticate and reconnect → Mark `Offline` if all paths fail.
- **Remove Device:** Revoke trust in store, terminate active/pending connections, reject old credentials, require fresh pairing.

## Minimal UI Requirements (`internal/desktop`)

- **Host Status:** `Running` | `Waiting for Connection` | `Active Connections: N`.
- **Known Devices table:** `Device Name`, `Device ID`, `Status` (`Connected`/`Offline`), `Active Transport`.
- **Device actions:** `Refresh`, `Connect`, `Disconnect`, `Remove Device`.
- **Incoming Pairing dialog:** Approve / Reject prompt showing device name and ID.

## Security & Scope Exclusions

- **Security:** All connections encrypted (TLS ≥1.2) with mutual cryptographic auth; restrictive file permissions (`0600`) for keys/stores; macros rejected from unauthenticated sessions; removed devices immediately lose access.
- **Excluded:** Android client UI, macro editor/creation UI, system monitoring dashboards, cloud sync, remote internet access, multi-user management, advanced network config, Bluetooth.

## Acceptance Criteria (`[x]` done, `[~]` partial/unverified, `[ ]` todo)

- [x] Cryptographic Ed25519 identity & trusted store (independent of IP/MAC)
- [x] PIN/QR-free first pairing with user approval dialog
- [x] Known Devices UI (`Name`, `ID`, `Status`, `Transport`) + `Refresh`, `Connect`, `Disconnect`, `Remove Device`
- [x] mDNS announcer + browser and UDP fallback responder + requester
- [x] Inbound trusted reconnect + outbound `ConnectDevice` with endpoint persistence & 3-attempt reconnect
- [x] Transport-agnostic macro dispatch restricted to authenticated sessions
- [x] Mutual auth & TLS trust *(TLS ≥1.2 confidentiality + pinned Ed25519 mutual handshake verified over TLS in `TestOutboundConnectOverTLS`)*
- [~] Dynamic IP & MAC randomization *(identity decoupled; real cross-device dynamic-IP reconnect untested)*
- [~] Wi-Fi vs LAN transport priority & failover *(outbound `Wi-Fi > LAN` priority and automatic Wi-Fi → LAN reconnect failover implemented & tested; inbound listener still labels all IP connections `wifi`)*
- [ ] End-to-end Huawei Android ↔ Ubuntu integration verification
