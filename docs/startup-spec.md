# Phase 1: Starter Engine Architecture Specification

**Project:** Ubuntu Control Panel  
**Binary:** `ubuntu-control-panel`  
**Platform:** Ubuntu Desktop (GNOME / Wayland / X11)  
**Language:** Go  
**Release Format:** Debian Package (`.deb`)

---

## 1. Overview

This specification defines the foundational Starter Engine for Ubuntu Control Panel.

The objective is to establish a silent, seamless, lightweight, and professional desktop application lifecycle before implementing the main system control features.

The application must operate as a background-first desktop application with an accessible System Tray interface.

The architecture must support two operational environments:

1. **Development Mode:** Optimized for rapid development, testing, building, and restarting.
2. **Production Mode:** A standalone compiled Go application distributed through a standard Debian package.

Development tooling must never become a runtime dependency of the production application.

---

## 2. Core Architecture Objectives

### 2.1 Single Standalone Executable

- The entire application architecture must operate through a single compiled Go ELF binary named `ubuntu-control-panel`.
- The binary must contain all application-level components:
    - Background daemon.
    - HTTPS server.
    - mDNS service.
    - System Tray / AppIndicator.
    - Native GTK3 GUI.
    - Application lifecycle manager.
- No external shell scripts may be required to start, operate, or manage the production application.
- System libraries required by GTK3 and desktop integration are permitted dependencies.

### 2.2 Silent Background Operation

On application startup or user login:

- The application starts silently in the background.
- No terminal window is displayed.
- No GUI window opens automatically.
- The application initializes its background services.
- The application registers its System Tray indicator.
- The application remains active until explicitly terminated.

### 2.3 System Tray Primary Interface

The System Tray serves as the primary entry point for user interaction.

The tray menu must contain exactly two options:

1. **Open GUI** — Displays the native GTK3 application window.
2. **Quit** — Gracefully terminates the entire application.

No additional menu items are permitted during Phase 1.

### 2.4 Native GTK3 Window

When the user selects `Open GUI`:

- Display a native GTK3 window.
- Window title: `Ubuntu Control Panel`.
- Initial content: Empty.
- Window must support standard desktop window controls.
- GUI must remain within the same application process.

### 2.5 Hide-on-Close Behavior

Clicking the window close button (`X`) must:

- Hide the GTK3 window.
- Keep the System Tray indicator active.
- Keep the background daemon running.
- Preserve active network services.
- Allow the GUI to be reopened through the System Tray.

Closing the GUI must never terminate the application.

---

## 3. Application Process Architecture

The application must operate as a single process with multiple coordinated internal components.

### 3.1 Internal Components

| Component | Responsibility |
|---|---|
| Application Manager | Coordinates initialization and shutdown |
| Background Daemon | Manages background operations |
| HTTPS Server | Provides secure communication endpoints |
| mDNS Service | Handles local network discovery |
| System Tray | Provides desktop-level application access |
| GTK3 GUI | Displays the native application window |
| Lifecycle Manager | Handles application state and signals |

### 3.2 Execution Flow

```text
[Ubuntu User Login / Manual Launch]
                  |
                  v
       [ubuntu-control-panel]
                  |
                  v
          [Application Manager]
                  |
          +-------+-------+
          |               |
          v               v
   [Background       [System Tray]
      Services]            |
          |                |
     +----+----+       +----+----+
     |         |       |         |
     v         v       v         v
  [HTTPS]   [mDNS]  [Open GUI] [Quit]
                        |         |
                        v         v
                  [GTK3 Window] [Shutdown]
                        |
                        v
                   [Close X]
                        |
                        v
                   [Hide Window]
                        |
                        v
                 [Return to Tray]
```

### 3.3 Single-Instance Protection

- Only one application instance may operate per user session.
- A second launch must not create duplicate background services or tray indicators.
- The application must handle repeated launch requests gracefully.
- Where possible, a repeated launch should bring the existing application GUI to the foreground.

### 3.4 Graceful Shutdown

Selecting `Quit` must trigger a coordinated shutdown:

1. Stop accepting new HTTPS requests.
2. Gracefully shut down the HTTPS server.
3. Stop the mDNS service.
4. Release network resources.
5. Destroy the GTK3 window and System Tray indicator.
6. Terminate the application process.

No background goroutines or application-owned services may remain active after shutdown.

---

## 4. Development Mode

Development Mode is designed for rapid implementation and testing without requiring repeated Debian package installation.

### 4.1 Development Workflow

The developer must be able to:

1. Modify Go source code.
2. Build the application.
3. Stop the previous development instance.
4. Launch the newly compiled binary.
5. Test application behavior.

The workflow must not require reinstalling the Debian package after every code modification.

### 4.2 Development Directory Structure

Recommended project structure:

```text
ubuntu-control-panel/
├── cmd/
├── internal/
├── assets/
├── packaging/
│   ├── ubuntu-control-panel.desktop
│   └── debian/
├── build/
│   └── ubuntu-control-panel
├── scripts/
│   ├── build.sh
│   ├── run.sh
│   ├── restart.sh
│   └── package.sh
├── go.mod
└── go.sum
```

### 4.3 Development Scripts

Shell scripts are permitted exclusively for development and packaging automation.

| Script | Responsibility |
|---|---|
| `build.sh` | Compile Go source code |
| `run.sh` | Launch the development binary |
| `restart.sh` | Stop the previous development instance and launch the latest build |
| `package.sh` | Generate the Debian installation package |

These scripts are development tools, not application runtime components.

### 4.4 Development Configuration

Development Mode must support:

- Detailed application logging.
- Development-specific configuration.
- Development-specific runtime identification.
- Independent configuration and data directories.
- Easier inspection of application startup and shutdown behavior.

Development and production instances must not accidentally conflict.

---

## 5. Production Mode

### 5.1 Zero Shell Script Runtime

Production must operate independently of all development shell scripts.

The following are strictly prohibited as production runtime dependencies:

- `build.sh`
- `run.sh`
- `restart.sh`
- `start.sh`
- `stop.sh`
- Bash launchers.
- External shell execution.
- Runtime shell-based service orchestration.

All application operations must be implemented directly in Go.

### 5.2 Production Independence

The compiled Go binary must independently handle:

- Application initialization.
- Background service startup.
- HTTPS server lifecycle.
- mDNS lifecycle.
- System Tray initialization.
- GTK3 window management.
- Hide-on-close behavior.
- Single-instance protection.
- Graceful shutdown.
- Signal handling.

The production application must not depend on development tooling.

### 5.3 Production Logging

- Provide appropriate operational logs.
- Support inspection through the user's desktop session and system journal where applicable.
- Avoid displaying terminal windows.
- Avoid exposing sensitive information in logs.

---

## 6. System Autostart

### 6.1 Startup Requirements

Ubuntu Control Panel must automatically start when the user logs into Ubuntu Desktop.

The application must:

- Start without displaying a GUI.
- Initialize background services.
- Register its System Tray indicator.
- Remain active in the background.

### 6.2 Autostart Mechanism

Use the standard XDG Autostart mechanism.

Production desktop entry:

```ini
[Desktop Entry]
Type=Application
Name=Ubuntu Control Panel
Comment=Ubuntu System Control Panel
Exec=/usr/bin/ubuntu-control-panel
Terminal=false
X-GNOME-Autostart-enabled=true
StartupNotify=false
```

Installation target:

`/etc/xdg/autostart/ubuntu-control-panel.desktop`

The installer must ensure the application starts only once per user session.

### 6.3 Desktop Launcher

Install a separate desktop launcher:

`/usr/share/applications/ubuntu-control-panel.desktop`

The launcher must allow users to start the application manually.

Both manual launch and autostart must use the same application binary.

---

## 7. Package & Installation Standard

### 7.1 Distribution Format

The application must be distributed as a standard Debian package.

Example:

`ubuntu-control-panel_1.0.0_amd64.deb`

### 7.2 Installation Structure

Expected production installation:

```text
/usr/bin/
└── ubuntu-control-panel

/usr/share/applications/
└── ubuntu-control-panel.desktop

/etc/xdg/autostart/
└── ubuntu-control-panel.desktop
```

### 7.3 Package Requirements

- Install the compiled Go binary.
- Install the desktop launcher.
- Install the XDG Autostart entry.
- Declare required system package dependencies.
- Support package upgrades.
- Support package removal.
- Preserve user configuration and data during ordinary upgrades.
- Avoid installing development scripts or development source code.

### 7.4 Upgrade Mechanism

The application must support standard Debian package upgrades.

Example:

```bash
sudo apt install ./ubuntu-control-panel_1.0.1_amd64.deb
```

When a newer package version is installed:

- Replace the previous application binary.
- Update package-managed desktop files.
- Preserve user configuration.
- Allow the new version to start normally.

The upgrade mechanism must not depend on development shell scripts.

The package installation process must also handle an already-running application safely, using appropriate package lifecycle integration or requiring a controlled restart.

---

## 8. Development vs Production Rules

| Feature | Development | Production |
|---|---|---|
| Compiled Go binary | Required | Required |
| Shell scripts | Allowed | Prohibited |
| GTK3 | Required | Required |
| System Tray | Required | Required |
| HTTPS server | Required | Required |
| mDNS | Required | Required |
| Autostart | Optional | Required |
| Detailed logging | Enabled | Controlled |
| Development tools | Allowed | Prohibited |
| DEB packaging | Supported | Distribution format |
| APT/DPKG upgrade | Optional | Supported |

---

## 9. Technical Constraints

1. The application must remain compatible with Ubuntu GNOME on Wayland and X11.
2. System Tray integration must use AppIndicator / StatusNotifierItem.
3. GTK3 must be used for the native application window.
4. Background services must not depend on GUI visibility.
5. GUI closure must not terminate background services.
6. Application shutdown must be coordinated.
7. Only one application instance may operate per user session.
8. Production must not execute external shell commands for normal application operations.
9. Production installation must not include development scripts.
10. Required desktop integration dependencies must be documented.

---

## 10. Phase 1 Acceptance Criteria

Phase 1 is considered complete only when all the following tests pass.

### Application Startup

- [ ] Application launches successfully.
- [ ] No terminal window appears.
- [ ] No GUI window opens automatically.
- [ ] System Tray indicator appears.
- [ ] Background services initialize successfully.

### System Tray

- [ ] Tray indicator is visible.
- [ ] Tray menu contains exactly two options.
- [ ] Open GUI displays the GTK3 window.
- [ ] Quit initiates graceful shutdown.

### GUI

- [ ] Window title is `Ubuntu Control Panel`.
- [ ] Window opens successfully.
- [ ] Window close button hides the window.
- [ ] Tray remains active after GUI closure.
- [ ] GUI can be reopened.

### Background Services

- [ ] HTTPS server starts.
- [ ] mDNS service starts.
- [ ] Services remain active when GUI is hidden.
- [ ] Quit terminates all application-owned services.

### Development Workflow

- [ ] Binary can be rebuilt without package reinstallation.
- [ ] Development instance can be restarted.
- [ ] Latest binary can be tested immediately.
- [ ] Development and production configurations remain isolated.

### Production Packaging

- [ ] Debian package installs successfully.
- [ ] Application appears in the desktop application launcher.
- [ ] Autostart works after user login.
- [ ] Package upgrade works.
- [ ] Package removal works.
- [ ] No development shell scripts are included in the package.
- [ ] Production binary operates independently of shell scripts.

### Desktop Compatibility

- [ ] Test on Ubuntu GNOME Wayland.
- [ ] Test on Ubuntu GNOME X11.
- [ ] Verify AppIndicator availability.
- [ ] Verify tray behavior after GUI closure.
- [ ] Verify application behavior after logout and login.

---

## 11. Scope Exclusions

The following features are explicitly excluded from Phase 1:

- Advanced Control Panel dashboard.
- Android device pairing.
- Bluetooth pairing (excluded; project scope is Wi-Fi/LAN only).
- Device discovery UI.
- System monitoring widgets.
- Hardware controls.
- Volume and brightness sliders.
- Network configuration UI.
- User authentication interface.
- Advanced application settings.

These features will be implemented in subsequent phases after the Starter Engine is stable.

---

## 12. Final Architectural Principle

Ubuntu Control Panel must behave as a professional native Ubuntu desktop application.

Its runtime must be:

- Silent.
- Background-first.
- Single-process.
- Self-contained at the application level.
- Independent of development tooling.
- Compatible with Ubuntu GNOME Wayland and X11.
- Easy to install, upgrade, and remove.

**Development scripts are permitted exclusively as development conveniences. They must never become part of the production runtime or distributed application package.**

**Phase 1 priority: Establish a stable application lifecycle before implementing any user-facing control features.**