# SPEC.md — Startup & Service Lifecycle

**Project:** `ubuntu-control-panel`  
**Status:** MVP specification  
**Target OS:** Ubuntu 26.04 LTS  
**Backend:** Go  
**Client:** Native Android APK (Kotlin)  
**Service manager:** systemd

---

## 1. Objective

Run the `ubuntu-control-panel` backend as a persistent Ubuntu system service.

The backend must start automatically during boot and remain available independently of the GNOME user session. It must continue running when:

- No user has logged in to GNOME.
- The active GNOME session is locked.
- The user logs out.
- The Android application is closed or disconnected.

The Android application connects to the backend over the local network using authenticated communication.

## 2. Product Principles

1. **Always available:** backend lifecycle is managed by systemd, not by a terminal or desktop application.
2. **Session independent:** backend must not depend on GNOME Shell, a logged-in desktop session, or a graphical display.
3. **Secure by default:** only paired and authorized devices may access protected APIs.
4. **Least privilege:** backend runs as a dedicated unprivileged service account.
5. **Recoverable:** systemd restarts the backend after an unexpected failure.
6. **Observable:** service status and logs can be inspected using standard system tools.
7. **Local-first:** MVP accepts connections only from explicitly configured local network interfaces; no cloud relay or internet exposure.

## 3. Scope

### 3.1 Included in MVP

- System-level systemd unit.
- Automatic startup at boot.
- Operation before GNOME login.
- Continued operation during lock screen and GNOME logout.
- Automatic restart after backend failure.
- Graceful shutdown.
- Dedicated service user and restricted filesystem permissions.
- Persistent configuration and device registry.
- Local network discovery.
- Authenticated Android connections.
- Basic service health endpoint.
- Installation, removal, start, stop, restart, and status instructions.

### 3.2 Excluded from MVP

- GNOME Shell extension.
- GNOME top-bar indicator or tray UI.
- Desktop GUI for server administration.
- Remote access over the public internet.
- Cloud account or cloud relay.
- USB-C or Bluetooth pairing.
- Running arbitrary shell commands from the Android application.
- Power-management changes intended to prevent suspend.

## 4. Runtime Architecture

```text
Ubuntu boots
    |
    v
systemd (system scope)
    |
    v
ubuntu-control-panel.service
    |
    v
Dedicated Go backend process
    |
    +-- REST API
    +-- Device authentication
    +-- Pairing and device registry
    +-- mDNS/DNS-SD discovery
    +-- System status provider
    +-- Event stream (SSE, if retained by the API design)
    |
    v
Paired Android APK on the local network
```

The backend must not be launched by the Android application, GNOME extension, shell profile, or user-level autostart entry.

## 5. systemd Service Requirements

### 5.1 Unit identity

- Unit name: `ubuntu-control-panel.service`
- Unit type: system service.
- Enablement: enabled during installation.
- Startup target: `multi-user.target`.
- Service account: dedicated system user, e.g. `ubuntu-control-panel`.
- Service process: one Go backend executable.

### 5.2 Lifecycle behavior

| Event | Required behavior |
|---|---|
| Ubuntu boot | systemd starts the backend automatically |
| GNOME login | no lifecycle change |
| GNOME lock screen | backend remains active |
| GNOME logout | backend remains active |
| Android app closes | backend remains active |
| Android disconnects | backend remains active |
| Backend crashes | systemd restarts it |
| Ubuntu shutdown/reboot | backend receives graceful termination |
| Manual service stop | backend stops and remains stopped until started again or reboot policy starts it |

### 5.3 Restart policy

- Use `Restart=on-failure`.
- Apply a short restart delay to avoid a tight crash loop.
- Configure systemd start-rate limiting.
- Do not restart after a deliberate clean stop.
- Log startup failures clearly.

### 5.4 Process and shutdown

- Handle `SIGTERM` and `SIGINT`.
- Stop accepting new connections during shutdown.
- Allow active requests and streams a bounded grace period to finish.
- Close discovery advertisements and network listeners.
- Flush required persistent state.
- Exit within the configured systemd stop timeout.

## 6. Service Account and Permissions

The backend must not run as root.

Create a dedicated system account with:

- No interactive login.
- No home directory unless explicitly required.
- No membership in `sudo`, `adm`, or other privileged groups by default.
- Read/execute access to the installed binary.
- Write access only to its designated state and runtime directories.

Suggested paths:

| Purpose | Path | Ownership |
|---|---|---|
| Executable | `/usr/bin/ubuntu-control-panel` | root:root |
| Configuration | `/etc/ubuntu-control-panel/` | root:ubuntu-control-panel |
| Persistent state | `/var/lib/ubuntu-control-panel/` | ubuntu-control-panel:ubuntu-control-panel |
| Runtime files | `/run/ubuntu-control-panel/` | managed by systemd |
| Logs | system journal | managed by journald |

Do not store permanent device credentials in world-readable files.

## 7. systemd Hardening

Use systemd sandboxing where compatible with required Ubuntu system-information APIs.

Baseline requirements:

- `NoNewPrivileges=true`.
- `PrivateTmp=true`.
- `ProtectSystem=strict`.
- `ProtectHome=true`, unless a documented feature requires otherwise.
- `ProtectKernelTunables=true`.
- `ProtectKernelModules=true`.
- `ProtectControlGroups=true`.
- Restrict writable paths to the service state/runtime directories.
- Restrict address families to those required for IPv4, IPv6, and Unix sockets.
- Do not grant Linux capabilities unless a specific requirement is documented and reviewed.

The service must not receive broad root privileges merely to read system status. Use narrowly scoped interfaces and permissions. Any privileged operation must be designed as a separate, explicitly authorized capability and is outside the default MVP.

## 8. Network and Discovery

### 8.1 Listener

- Bind only to an explicit local IP (`UCP_LISTEN_HOST`/`listen_host`) or loopback; the default development binding is `127.0.0.1`. Wildcard listening is not implicit.
- Do not expose the API on public interfaces by default.
- Use a configurable port with a documented default.
- Reject unauthenticated access to protected endpoints.

### 8.2 Discovery

- Advertise the service using mDNS/DNS-SD.
- Service type: `_ubuntu-control-panel._tcp`.
- Publish only the minimum discovery metadata required by the Android client.
- Start advertising only after the API listener is ready.
- Withdraw the advertisement on graceful shutdown.
- Re-advertise after network interface changes.
- Discovery is not authentication: every API request still requires authorization.

### 8.3 Network changes

- Handle Wi-Fi/Ethernet address changes without requiring a backend restart where possible.
- Rebind or refresh discovery records when interfaces change.
- Android client must rediscover/re-resolve the server after connection loss.
- Do not assume the server IP address remains constant.

## 9. Authentication and Lock-Screen Policy

The backend remains available while the desktop is locked, but availability does not mean unrestricted control.

Requirements:

- Every paired device has an individual identity and revocable credential.
- All protected API requests require authentication.
- Device revocation takes effect promptly.
- Pairing secrets are short-lived and single-use.
- Permanent credentials are never included in discovery records.
- Credentials and secrets must not be written to logs.
- Use encrypted transport and validate server identity.
- Do not provide arbitrary terminal or shell execution in MVP.

### 9.1 Operation classes

Classify API operations before implementation:

1. **Read-only status:** CPU, memory, storage, battery/power state, and service health, subject to privacy review.
2. **Non-privileged controls:** only explicitly approved controls that can be safely performed by the service account.
3. **Privileged operations:** excluded from MVP unless separately designed with explicit authorization, narrow allowlists, and an auditable privilege boundary.

The lock screen must not be treated as proof that a remote Android user is authorized. Authorization is based on device credentials and operation policy.

## 10. Power and Suspend Behavior

The service must not prevent Ubuntu from suspending or sleeping in MVP.

Expected behavior:

- Before suspend, allow normal system service shutdown/sleep handling.
- During suspend, network connectivity may be unavailable.
- After resume, restore listeners and mDNS advertisement as needed.
- Android detects the interrupted connection and retries with backoff.
- Do not inhibit sleep, lid-close actions, or power-button policy.

## 11. Android Client Expectations

The Android application is responsible for connecting; the Ubuntu backend does not depend on the APK being active.

- On app launch, attempt discovery and connection automatically if a paired server exists.
- Re-resolve the server hostname after network changes.
- Reconnect after Ubuntu reboot, resume, or network interruption.
- Use bounded exponential backoff.
- Show clear states: discovering, connecting, connected, unavailable, and authentication required.
- Do not repeat pairing for ordinary disconnects.
- If credentials are revoked or invalidated, explain that the device must be paired again.

Android background execution is subject to Android OS restrictions. MVP does not promise a permanent Android background connection when the app is closed or force-stopped.

## 12. Health, Logging, and Diagnostics

Provide:

- A local health endpoint that does not disclose sensitive information.
- Structured logs to stdout/stderr for journald.
- Clear startup and shutdown log events.
- Clear errors for configuration, port binding, permissions, discovery, and state storage.
- No tokens, pairing secrets, or private keys in logs.

Useful administrator commands:

```bash
systemctl status ubuntu-control-panel
sudo systemctl start ubuntu-control-panel
sudo systemctl stop ubuntu-control-panel
sudo systemctl restart ubuntu-control-panel
sudo journalctl -u ubuntu-control-panel -b
```

## 13. Installation and Removal

### Installation

Installer/package must:

1. Install the backend executable with root ownership.
2. Create the dedicated service account.
3. Create configuration and state directories with restrictive permissions.
4. Install the systemd unit.
5. Reload systemd.
6. Enable and start the service.
7. Report whether the service became healthy.

Installation must be repeatable and must not overwrite existing device registry or secrets without explicit migration logic.

### Removal

Uninstallation must:

1. Stop and disable the service.
2. Remove the systemd unit and executable.
3. Remove the service account if no longer needed.
4. Preserve persistent device state by default, or clearly offer an explicit purge operation.
5. Never silently delete credentials or user configuration during an ordinary upgrade.

## 14. Acceptance Criteria

### Startup and lifecycle

- [ ] Service starts automatically after a normal Ubuntu boot.
- [ ] Service is available before GNOME login.
- [ ] Service remains active while GNOME is locked.
- [ ] Service remains active after GNOME logout.
- [ ] Service does not require a terminal or desktop application.
- [ ] Service restarts after an unexpected backend crash.
- [ ] Service shuts down gracefully.

### Security and permissions

- [ ] Backend runs as a dedicated non-root account.
- [ ] Service has no unnecessary sudo access or Linux capabilities.
- [ ] State and credential files have restrictive permissions.
- [ ] Protected endpoints reject unauthenticated clients.
- [ ] Device revocation prevents further authenticated access.
- [ ] No permanent secrets appear in logs or discovery metadata.
- [ ] No arbitrary shell execution is exposed.

### Networking and recovery

- [ ] Android can discover the service on the same local network.
- [ ] Service handles network interface/address changes.
- [ ] Service resumes availability after Ubuntu wakes from suspend.
- [ ] Android reconnects after backend restart or network interruption.
- [ ] Backend does not prevent normal system suspend.

### Operations

- [ ] Service status is inspectable through systemd.
- [ ] Logs are available through journald.
- [ ] Installation enables and starts the service.
- [ ] Upgrade preserves existing configuration and device registry.
- [ ] Uninstallation has a documented state-retention policy.

## 15. Implementation Order

1. Define backend configuration, state paths, and service account.
2. Make the Go backend run without a graphical session.
3. Implement signal handling and graceful shutdown.
4. Add the system-level systemd unit and hardening.
5. Implement installation, upgrade, and removal behavior.
6. Add local health checks and journald diagnostics.
7. Implement mDNS advertisement and network-change handling.
8. Validate boot-before-login, lock-screen, logout, crash-restart, and resume scenarios.
9. Integrate Android discovery and automatic reconnection.
10. Run the acceptance checklist on the target Ubuntu installation.

## 16. Definition of Done

The enhancement is complete when `ubuntu-control-panel` starts as a hardened system-level systemd service, is available before GNOME login, remains available through lock screen and logout, recovers from backend failures and network changes, and can be reached only by authenticated paired devices.

The backend must remain independent of GNOME and must not require root execution for its normal operation.
