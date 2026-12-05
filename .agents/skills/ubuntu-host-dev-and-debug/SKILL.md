---
name: ubuntu-host-dev-and-debug
description: >-
  Use this skill when building, running, restarting, or troubleshooting the
  Ubuntu Go/GTK3 host daemon locally, or when inspecting Linux desktop backends
  (PipeWire/pactl, Session/System D-Bus, Mutter, DDC/CI, hwmon fan/thermal,
  BlueZ, systemd --user, and application logs).
---

# Ubuntu Host Dev & Debugging Runbook

Read [`docs/architecture.md`](../../../docs/architecture.md) for dev/prod isolation, lifecycle rules, and `systemd --user` details.

## 1. Quick Read-Only Environment Probe

Run the bundled probe script first to check running instances, ports (`8443` prod vs `18443` dev), and `doctor` diagnostics without disturbing a running daemon:

```bash
./.agents/skills/ubuntu-host-dev-and-debug/scripts/probe-host-env.sh
```

## 2. Safe Dev Loop (Isolated From Production `.deb`)

Always run development builds under `UCP_DEV=1` (`TCP 18443` / `UDP 18444`, `~/.local/share/ubuntu-control-panel-dev/`) so they never collide with a system `.deb` installation (`TCP 8443` / `UDP 8444`):

```bash
# Vet, race-test, and build with stamped buildinfo
go vet ./...
go test -race -cover ./...
./scripts/build.sh

# Inspect binary metadata and host prerequisites
./build/ubuntu-control-panel --version
UCP_DEV=1 ./build/ubuntu-control-panel doctor

# Run foreground with debug slog output, or restart background dev daemon
UCP_DEV=1 ./build/ubuntu-control-panel --debug
./scripts/restart.sh
```

## 3. Inspecting Logs & Service State

- **Dev log:** `tail -n 100 ~/.local/share/ubuntu-control-panel-dev/application.log`
- **Prod log:** `tail -n 100 ~/.local/share/ubuntu-control-panel/application.log`
- **Systemd user service (prod `.deb`):**
  ```bash
  systemctl --user status ubuntu-control-panel.service
  journalctl --user -u ubuntu-control-panel.service -n 80 --no-pager
  ```

## 4. Safe Read-Only Backend Probes (When Debugging Hardware Integrations)

- **PipeWire / Audio:** `pactl --format=json info`, `pactl --format=json list sinks`, `pactl --format=json list sources`, `pactl --format=json list sink-inputs`, `pactl --format=json list source-outputs`
- **MPRIS2 Media:** `busctl --user list | grep org.mpris.MediaPlayer2`
- **Mutter Display & Night Light:** `gdbus call --session --dest org.gnome.Mutter.DisplayConfig --object-path /org/gnome/Mutter/DisplayConfig --method org.gnome.Mutter.DisplayConfig.GetCurrentState`
- **External DDC/CI:** `ddcutil detect` and `ls -la /dev/i2c-*`
- **UPower / BlueZ / PowerProfiles:** `upower -e`, `busctl list | grep -E "UPower|bluez|PowerProfiles"`
- **Fan & Thermal (`hwmon`):** `grep -H . /sys/class/hwmon/hwmon*/name` and `ls -la /sys/class/hwmon/hwmon*/pwm1_enable`

## 5. Validation

Before finishing any Go host change:
1. `go vet ./...`
2. `go test -race -cover ./...`
3. `./scripts/build.sh && ./build/ubuntu-control-panel --version`
