"""Reference Python 3 AEXDeck extension: Pomodoro Focus Timer.

Bundle with:
    cp sdk/python/aexdeck_ext.py examples/ext-pomodoro-python/
    ./scripts/pack-ext.sh examples/ext-pomodoro-python
    aexdeck ext install dist/pomodoro-sample-1.0.0.aexext
    aexdeck ext enable pomodoro-sample
"""

from __future__ import annotations

import os
import sys
import threading

# Load bundled aexdeck_ext.py from the extension directory (or repo sdk/python in dev).
EXT_DIR = os.path.dirname(os.path.abspath(__file__))
if EXT_DIR not in sys.path:
    sys.path.insert(0, EXT_DIR)

from aexdeck_ext import ExtensionApp, HostClient  # noqa: E402

app = ExtensionApp("pomodoro-sample", "1.0.0")

state_lock = threading.Lock()
state = {
    "running": False,
    "remaining_sec": 25 * 60,
    "phase": "Idle",
}
host_ref: dict[str, HostClient | None] = {"host": None}


def format_mmss(seconds: int) -> str:
    sec = max(0, int(seconds))
    return f"{sec // 60:02d}:{sec % 60:02d}"


def push_vars(host: HostClient | None, device_id: str = "") -> None:
    if host is None:
        return
    with state_lock:
        running = bool(state["running"])
        rem = format_mmss(int(state["remaining_sec"]))
        phase = str(state["phase"])
    host.set_variables(
        {
            "running": running,
            "remaining": rem if running else f"{rem} (Paused)" if phase != "Idle" else "Ready",
            "phase": phase,
        },
        device_id=device_id,
    )


def ticker_loop() -> None:
    while not app.stop_event.wait(1.0):
        should_push = False
        with state_lock:
            if state["running"]:
                if int(state["remaining_sec"]) > 0:
                    state["remaining_sec"] = int(state["remaining_sec"]) - 1
                    should_push = True
                if int(state["remaining_sec"]) <= 0:
                    state["running"] = False
                    state["phase"] = "Done!"
                    should_push = True
        if should_push:
            try:
                push_vars(host_ref["host"])
            except OSError:
                return


@app.on_start
def on_start(host: HostClient, _info: dict) -> None:
    host_ref["host"] = host
    threading.Thread(target=ticker_loop, daemon=True).start()
    push_vars(host)


@app.on_sync
def on_sync(host: HostClient, device_id: str) -> None:
    push_vars(host, device_id=device_id)


@app.action("pomodoro_toggle")
def pomodoro_toggle(params: dict, host: HostClient) -> str:
    minutes = int(params.get("minutes", 25))
    label = str(params.get("label", "")).strip() or "Focus"
    mode = str(params.get("mode", "focus"))
    with state_lock:
        if state["running"]:
            state["running"] = False
            msg = f"Paused at {format_mmss(int(state['remaining_sec']))}"
        else:
            if state["phase"] in ("Idle", "Done!") or int(state["remaining_sec"]) <= 0:
                state["remaining_sec"] = minutes * 60
            state["running"] = True
            state["phase"] = f"{label} ({mode})"
            msg = f"Started {label} ({minutes}m)"
    push_vars(host)
    return msg


@app.action("pomodoro_reset")
def pomodoro_reset(_params: dict, host: HostClient) -> str:
    with state_lock:
        state["running"] = False
        state["remaining_sec"] = 25 * 60
        state["phase"] = "Idle"
    push_vars(host)
    return "Pomodoro timer reset"


if __name__ == "__main__":
    raise SystemExit(app.run())
