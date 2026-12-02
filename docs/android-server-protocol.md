# Android–Ubuntu Wire Protocol (`ucp-1`)

## Transport & Discovery

- **Channel:** TLS ≥1.2 over TCP on configured HTTPS port (`8443` prod / `18443` dev).
- **Trust model:** Self-signed TLS provides transport confidentiality; peer identity is pinned and cryptographically enforced via mutual `ucp-1` Ed25519 handshake + challenge (clients/dialers may skip X.509 CA verification only when enforcing `ucp-1` Ed25519 verification).
- **Framing:** 4-byte big-endian uint32 length prefix + UTF-8 JSON `Message` bytes (max 10 MiB).
- **mDNS service:** `_ubuntu-control._tcp.local` (TXT includes `host_id=<sha256-ed25519-pub>`).
- **UDP fallback & host-initiated wake:** Port `8444` (prod) / `18444` (dev).
  - Discovery request (Client → Host): `{"type":"discover_req"}`
  - Discovery response (Host → Client): `{"type":"discover_resp","service":"ubuntu-control-panel","host_id":"<hex>","tcp_port":8443,"protocol":"tcp_tls","protocol_version":"ucp-1"}`
  - Signed connect wake (Host → Client, unicast to `last_ip` + LAN broadcast):
    `{"type":"connect_req","protocol_version":"ucp-1","host_id":"<hex>","host_name":"Ubuntu Control Panel","target_device_id":"<hex>","tcp_port":8443,"timestamp":0,"signature":"<b64>"}`
    - Canonical string signed by host Ed25519 private key (`\n`-separated): `ucp-1\nconnect_req\n<host_id>\n<target_device_id>\n<tcp_port>\n<timestamp>`.
    - Clients verify `target_device_id`, `±5m` timestamp window, and `signature` against their pinned host public key before opening a standard outbound TLS `ucp-1` connection to the UDP packet's source IP and `tcp_port`.

## Envelope

`{"type":"<type>","payload":{...}}`

Types: `handshake_req`, `handshake_resp`, `challenge_req`, `challenge_resp`, `ping`, `pong`, `macro_cmd`, `macro_resp`.

## Handshake & Mutual Authentication

Timestamps are Unix seconds and must be within **±5 minutes** of peer clock. `device_id` / `host_id` = hex SHA-256 of raw Ed25519 public key.

### 1. `handshake_req` (Client → Host)
```json
{"protocol_version":"ucp-1","device_id":"<hex>","device_name":"<name>","public_key":"<b64>","timestamp":0,"signature":"<b64>"}
```
Canonical string signed by client private key (`\n`-separated):
```text
ucp-1
<device_id>
<device_name>
<public_key>
<timestamp>
```

### 2. `challenge_req` (Host → Client)
```json
{"protocol_version":"ucp-1","challenge_hex":"<32-random-bytes-hex>","timestamp":0,"host_signature":"<b64>"}
```
`host_signature` (**required**) signs: `ucp-1\n<challenge_hex>\n<timestamp>`. Challenge nonces are single-use and expire after **30s**.

### 3. `challenge_resp` (Client → Host)
```json
{"protocol_version":"ucp-1","signature_base64":"<b64-ed25519-sig-of-utf8-challenge_hex>"}
```

### 4. `handshake_resp` (Host → Client)
```json
{"protocol_version":"ucp-1","status":"pending_approval|approved|rejected|error","host_id":"<hex>","host_public_key":"<b64>","timestamp":0,"signature":"<b64>","error":"<optional>"}
```
Canonical string signed by host private key:
```text
ucp-1
<status>
<host_id>
<host_public_key>
<timestamp>
```
Unanswered `pending_approval` requests expire after **2m** (host sends `status: "error"` and closes the connection).

## Session Messages (Authenticated Only)

- **Heartbeat:** `ping` ↔ `pong` (empty or `{}` payload).
- **`macro_cmd` (Client → Host):**
  `{"macro_id":"<id>","action":"<allowlisted_action>","params":{...}}` (`params` optional; currently allowlisted: `lock_screen`).
- **`macro_resp` (Host → Client):**
  `{"success":true,"output":"<optional>","error":"<optional>"}`
