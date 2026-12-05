# Security Policy

## Security Model

Ubuntu Control Panel is designed for **local Wi-Fi/LAN control only** with no cloud relay and zero arbitrary shell execution:

- **Transport:** TLS 1.2+ with framed `ucp-1` JSON messages and strict 10 MiB frame bounds.
- **Authentication:** Mutual Ed25519 public-key pinning, single-use 32-byte challenge nonces (`30s` TTL), timestamp replay window (`±5m`), and explicit host-side GTK3 pairing approval.
- **Command Execution:** Strict action allowlist in [`internal/service/macro.go`](internal/service/macro.go) — no raw shell command pass-through.
- **Credential Storage:**
  - Ubuntu Host: `0600` private files inside `0700` XDG data directory with strict permission rejection on load.
  - Android Client: Native Android Keystore AES-256-GCM encrypted key storage (`allowBackup="false"`).

### Threat Model & Known Limitations

- **TLS Channel Binding (`ucp-1`):** `ucp-1` provides mutual Ed25519 authentication and public-key pinning inside a self-signed TLS 1.2+ transport, without cryptographic TLS channel binding (e.g., binding the Ed25519 handshake signature to the TLS session/certificate). Consequently, while passive LAN eavesdroppers and unauthorized peers cannot impersonate a paired host or client, an active on-path LAN attacker capable of intercepting and terminating TLS during the handshake could relay authenticated frames between endpoints. Cryptographic TLS channel binding is planned for a future protocol revision (`ucp-2`).

## Supported Versions

| Version | Supported |
|---|---|
| `1.2.x` | Yes |
| `< 1.2.0` | No — please upgrade to the latest GitHub Release |

## Reporting a Vulnerability

Please **do not** open a public GitHub Issue for security vulnerabilities.

Instead, report vulnerabilities privately via **GitHub Security Advisories** ("Report a vulnerability" in the repository's **Security** tab), or contact the maintainer at the email listed in `packaging/debian/control`.

Please include:
- A clear description of the issue and potential impact.
- Reproduction steps or proof-of-concept.
- Host version (`ubuntu-control-panel --version`) and Android client version.

We aim to acknowledge reports within 72 hours and coordinate a fix before public disclosure.
