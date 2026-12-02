# Android–Ubuntu Server Protocol (ucp-1)

## Transport

- Wi-Fi/LAN: TLS TCP listener on configured HTTPS port.
- Framing: 4-byte big-endian frame length, followed by JSON `Message` bytes.
- Maximum frame size: 10 MiB.
- Discovery service: `_ubuntu-control._tcp.local` via mDNS.
- UDP fallback: port `8444` production or `18444` development.

## Discovery Request

Send JSON to the UDP responder:

```json
{"type":"discover_req"}
```

Response:

```json
{
  "type":"discover_resp",
  "service":"ubuntu-control-panel",
  "host_id":"<sha256-ed25519-public-key>",
  "tcp_port":8443,
  "protocol":"tcp_tls",
  "protocol_version":"ucp-1"
}
```

## Message Envelope

```json
{
  "type":"<message-type>",
  "payload":{"...":"..."}
}
```

Supported types:

- `handshake_req`
- `handshake_resp`
- `challenge_req`
- `challenge_resp`
- `ping`
- `pong`
- `macro_cmd`
- `macro_resp`

## Client Handshake

```json
{
  "protocol_version":"ucp-1",
  "device_id":"<sha256-ed25519-public-key>",
  "device_name":"<name>",
  "public_key":"<base64-ed25519-public-key>",
  "timestamp":<unix-seconds>,
  "signature":"<base64-ed25519-signature>"
}
```

Sign this exact canonical text with the device private key:

```text
ucp-1
<device_id>
<device_name>
<base64-public-key>
<unix-timestamp>
```

The timestamp must be within ±5 minutes of the Ubuntu server clock.

## Handshake Responses

```json
{
  "protocol_version":"ucp-1",
  "status":"pending_approval|approved|rejected|error",
  "host_id":"<sha256-ed25519-public-key>",
  "host_public_key":"<base64-ed25519-public-key>",
  "timestamp":<unix-seconds>,
  "signature":"<base64-ed25519-signature>",
  "error":"<optional>"
}
```

Sign this exact canonical text with the host private key:

```text
ucp-1
<status>
<host_id>
<base64-host-public-key>
<unix-timestamp>
```

## Challenge

Server challenge:

```json
{
  "protocol_version":"ucp-1",
  "challenge_hex":"<32-random-bytes-as-hex>",
  "timestamp":<unix-seconds>,
  "host_signature":"<base64-ed25519-signature>"
}
```

The host signature is over:

```text
ucp-1
<challenge_hex>
<unix-timestamp>
```

Device response:

```json
{
  "protocol_version":"ucp-1",
  "signature_base64":"<ed25519-signature-of-utf8-challenge-hex>"
}
```

