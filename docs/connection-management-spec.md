# Connection Management Specification

**Design Principle:** *One Device Identity, Network Discovery, One Connection Manager.*

Manages local, transport-agnostic connections between Ubuntu Control Panel and Android (including Huawei) clients for executing allowlisted macros. Local network (Wi-Fi/LAN) only — no cloud, internet relay, or Bluetooth control transport.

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
- **Subsequent Connect (Inbound or Outbound):** Discover / use latest endpoint (or host-initiated signed UDP `connect_req` wake to `last_ip` + ARP neighbors + LAN broadcast + `/24` sweep so Android opens an inbound TLS session) → Select available transport → Mutual Ed25519 handshake + challenge → Auto-approve trusted device without prompt.
- **Recovery:** Detect drop → Attempt alternate transport / rediscovery → Re-authenticate and reconnect → Mark `Offline` if all paths fail.
- **Remove Device:** Revoke trust in store, terminate active/pending connections, reject old credentials, require fresh pairing.

## Minimal UI Requirements (`internal/desktop`)

- **Host Status:** `Running` | `Waiting for Connection` | `Active Connections: N`.
- **Known Devices table:** `Device Name`, `Device ID` (12-char truncated hex), `Status` (`Connected`/`Connecting...`/`Offline`), `Active Transport`.
- **Device actions:** `Refresh`, `Connect`, `Disconnect`, `Remove Device`.
- **Incoming Pairing dialog:** `Approve Device` / `Reject` prompt showing device name and ID.

## Security & Scope Exclusions

- **Security:** All connections encrypted (TLS ≥1.2) with mutual cryptographic auth; restrictive file permissions (`0600`) for keys/stores; macros rejected from unauthenticated sessions; removed devices immediately lose access.
- **Excluded (from this transport/connection spec):** Android UI design details (covered in separate specs), macro editor/creation UI, cloud sync, remote internet access, multi-user management, advanced network config, Bluetooth control transport *(Bluetooth peripheral battery telemetry via BlueZ/RFCOMM is separate from host↔client control transport)*.

## Acceptance Criteria (`[x]` done, `[~]` partial/unverified, `[ ]` todo)

- [x] Cryptographic Ed25519 identity & trusted store (independent of IP/MAC)
- [x] PIN/QR-free first pairing with user approval dialog
- [x] Known Devices UI (`Name`, `ID`, `Status`, `Transport`) + `Refresh`, `Connect`, `Disconnect`, `Remove Device`
- [x] mDNS announcer + browser and UDP fallback responder + requester
- [x] Inbound trusted reconnect + outbound `ConnectDevice` with endpoint persistence, signed UDP wake (`TestConnectDeviceViaUDPWake`), & 3-attempt reconnect
- [x] Transport-agnostic macro dispatch restricted to authenticated sessions
- [x] Mutual auth & TLS trust *(TLS ≥1.2 confidentiality + pinned Ed25519 mutual handshake verified over TLS in `TestOutboundConnectOverTLS` and `TestLoopbackTLSMutualAuthAndMacroE2E`)*
- [~] Dynamic IP & MAC randomization *(identity decoupled; real cross-device dynamic-IP reconnect untested)*
- [x] Wi-Fi vs LAN transport priority & failover *(outbound `Wi-Fi > LAN` priority + automatic Wi-Fi → LAN reconnect failover; inbound listener classifies `wifi` vs `lan` via Linux network interface)*
- [ ] End-to-end Android (including Huawei) ↔ Ubuntu integration verification
