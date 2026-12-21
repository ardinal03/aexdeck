"""Zero-dependency Python 3 SDK for AEXDeck out-of-process extensions.

Communicates with AEXDeck Core over a private 0600 Unix domain socket using
4-byte big-endian length-prefixed JSON envelopes.

Security note:
    AEXDECK_EXT_SOCKET and AEXDECK_EXT_TOKEN are immediately removed from
    os.environ on startup so any child process spawned by an extension never
    inherits the 256-bit IPC authentication token.
"""

from __future__ import annotations

import json
import os
import signal
import socket
import struct
import sys
import threading
from typing import Any, Callable, Dict, Optional, Tuple

API_VERSION = 1
MAX_FRAME_BYTES = 10 * 1024 * 1024
MAX_CONCURRENT_CMDS = 16
MAX_CONCURRENT_SYNCS = 4

ENV_SOCKET_PATH = "AEXDECK_EXT_SOCKET"
ENV_AUTH_TOKEN = "AEXDECK_EXT_TOKEN"

MSG_HELLO = "hello"
MSG_HELLO_ACK = "hello_ack"
MSG_CMD_REQ = "cmd_req"
MSG_CMD_RESP = "cmd_resp"
MSG_STATE_PUSH = "state_push"
MSG_VAR_UPDATE = "var_update"
MSG_SYNC_STATE = "sync_state"
MSG_HOST_CALL = "host_call"
MSG_HOST_RESP = "host_resp"
MSG_SHUTDOWN = "shutdown"


class ExtensionError(Exception):
    """Raised when an extension action fails with a user-facing error message."""


class HostClient:
    """Thread-safe IPC client for pushing state/variables and calling Core host services."""

    def __init__(self, sock: socket.socket) -> None:
        self._sock = sock
        self._write_lock = threading.Lock()
        self._pend_lock = threading.Lock()
        self._pending: Dict[str, Tuple[threading.Event, Dict[str, Any]]] = {}
        self._seq = 0
        self._closed = threading.Event()

    def write_envelope(self, msg_type: str, payload: Any = None) -> None:
        env: Dict[str, Any] = {"type": msg_type}
        if payload is not None:
            env["payload"] = payload
        encoded = json.dumps(env, separators=(",", ":")).encode("utf-8")
        if not encoded or len(encoded) > MAX_FRAME_BYTES:
            raise ValueError(f"IPC frame size out of range: {len(encoded)}")
        frame = struct.pack(">I", len(encoded)) + encoded
        with self._write_lock:
            if self._closed.is_set():
                raise ConnectionError("host IPC closed")
            try:
                self._sock.sendall(frame)
            except OSError:
                self.close()
                raise

    def push_state(self, state_type: str, payload: Any, device_id: str = "") -> None:
        self.write_envelope(
            MSG_STATE_PUSH,
            {
                "state_type": state_type,
                "device_id": device_id,
                "payload": payload,
            },
        )

    def set_variables(
        self,
        variables: Dict[str, Any],
        device_id: str = "",
        clear: Optional[list[str]] = None,
    ) -> None:
        body: Dict[str, Any] = {"variables": variables}
        if device_id:
            body["device_id"] = device_id
        if clear:
            body["clear"] = clear
        self.write_envelope(MSG_VAR_UPDATE, body)

    def call_host(self, method: str, params: Any = None, timeout: float = 5.0) -> Any:
        with self._pend_lock:
            self._seq += 1
            req_id = f"py-hc-{self._seq}"
            evt = threading.Event()
            box: Dict[str, Any] = {}
            self._pending[req_id] = (evt, box)
        try:
            payload: Dict[str, Any] = {"req_id": req_id, "method": method}
            if params is not None:
                payload["params"] = params
            self.write_envelope(MSG_HOST_CALL, payload)
            if not evt.wait(timeout):
                raise TimeoutError(f"host call {method} timed out")
            if self._closed.is_set() and "resp" not in box:
                raise ConnectionError("host IPC closed")
            resp = box["resp"]
            if not resp.get("success", False):
                raise ExtensionError(resp.get("error") or f"host call {method} failed")
            return resp.get("result")
        finally:
            with self._pend_lock:
                self._pending.pop(req_id, None)

    def deliver_host_resp(self, resp: Dict[str, Any]) -> None:
        req_id = str(resp.get("req_id", ""))
        with self._pend_lock:
            entry = self._pending.get(req_id)
        if entry is not None:
            evt, box = entry
            box["resp"] = resp
            evt.set()

    def close(self) -> None:
        self._closed.set()
        with self._pend_lock:
            for evt, _ in self._pending.values():
                evt.set()
        try:
            self._sock.close()
        except OSError:
            pass


def _read_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise EOFError("IPC connection closed")
        buf.extend(chunk)
    return bytes(buf)


def _read_envelope(sock: socket.socket) -> Dict[str, Any]:
    hdr = _read_exact(sock, 4)
    length = struct.unpack(">I", hdr)[0]
    if length == 0 or length > MAX_FRAME_BYTES:
        raise ValueError(f"Invalid IPC frame length: {length}")
    raw = _read_exact(sock, length)
    return json.loads(raw.decode("utf-8"))


class ExtensionApp:
    """High-level runner for Python 3 AEXDeck extensions."""

    def __init__(self, ext_id: str, version: str) -> None:
        self.ext_id = ext_id
        self.version = version
        self._actions: Dict[str, Callable[[Dict[str, Any], HostClient], Any]] = {}
        self._on_start: Optional[Callable[[HostClient, Dict[str, Any]], None]] = None
        self._on_sync: Optional[Callable[[HostClient, str], None]] = None
        self._on_close: Optional[Callable[[], None]] = None
        self._cmd_sem = threading.BoundedSemaphore(MAX_CONCURRENT_CMDS)
        self._sync_sem = threading.BoundedSemaphore(MAX_CONCURRENT_SYNCS)
        self.stop_event = threading.Event()

    def action(self, name: str) -> Callable:
        def decorator(fn: Callable[[Dict[str, Any], HostClient], Any]) -> Callable:
            self._actions[name] = fn
            return fn

        return decorator

    def on_start(self, fn: Callable[[HostClient, Dict[str, Any]], None]) -> Callable:
        self._on_start = fn
        return fn

    def on_sync(self, fn: Callable[[HostClient, str], None]) -> Callable:
        self._on_sync = fn
        return fn

    def on_close(self, fn: Callable[[], None]) -> Callable:
        self._on_close = fn
        return fn

    def run(self) -> int:
        sock_path = os.environ.pop(ENV_SOCKET_PATH, "")
        token = os.environ.pop(ENV_AUTH_TOKEN, "")
        if not sock_path or not token:
            sys.stderr.write(f"{ENV_SOCKET_PATH} and {ENV_AUTH_TOKEN} are required\n")
            return 1

        sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        sock.settimeout(5.0)
        sock.connect(sock_path)
        host = HostClient(sock)

        def _handle_sig(_signum: int, _frame: Any) -> None:
            self.stop_event.set()
            host.close()

        signal.signal(signal.SIGTERM, _handle_sig)
        signal.signal(signal.SIGINT, _handle_sig)

        try:
            host.write_envelope(
                MSG_HELLO,
                {
                    "api_version": API_VERSION,
                    "id": self.ext_id,
                    "version": self.version,
                    "token": token,
                },
            )
            ack_env = _read_envelope(sock)
            if ack_env.get("type") != MSG_HELLO_ACK:
                raise RuntimeError(f"Unexpected handshake reply: {ack_env.get('type')}")
            ack = ack_env.get("payload") or {}
            if not ack.get("ok", False):
                raise RuntimeError(f"Host rejected hello: {ack.get('error')}")
            sock.settimeout(None)

            ready = threading.Event()
            read_err: list[Optional[BaseException]] = [None]

            def _reader() -> None:
                try:
                    while not self.stop_event.is_set():
                        env = _read_envelope(sock)
                        mtype = env.get("type")
                        payload = env.get("payload") or {}
                        if mtype == MSG_SHUTDOWN:
                            self.stop_event.set()
                            return
                        if mtype == MSG_HOST_RESP:
                            host.deliver_host_resp(payload)
                        elif mtype == MSG_SYNC_STATE:
                            device_id = str(payload.get("device_id", ""))
                            if self._sync_sem.acquire(blocking=False):
                                threading.Thread(
                                    target=self._dispatch_sync,
                                    args=(ready, host, device_id),
                                    daemon=True,
                                ).start()
                        elif mtype == MSG_CMD_REQ:
                            if self._cmd_sem.acquire(blocking=False):
                                threading.Thread(
                                    target=self._dispatch_cmd,
                                    args=(ready, host, payload),
                                    daemon=True,
                                ).start()
                            else:
                                try:
                                    host.write_envelope(
                                        MSG_CMD_RESP,
                                        {
                                            "req_id": str(payload.get("req_id", "")),
                                            "success": False,
                                            "error": "extension command concurrency limit reached",
                                        },
                                    )
                                except OSError:
                                    pass
                except BaseException as exc:  # noqa: BLE001
                    if not self.stop_event.is_set():
                        read_err[0] = exc
                    self.stop_event.set()

            reader_thread = threading.Thread(target=_reader, daemon=True)
            reader_thread.start()

            if self._on_start is not None:
                self._on_start(host, ack)
            ready.set()

            reader_thread.join()
            return 0 if read_err[0] is None else 1
        finally:
            self.stop_event.set()
            host.close()
            if self._on_close is not None:
                try:
                    self._on_close()
                except Exception:  # noqa: BLE001
                    pass

    def _dispatch_sync(self, ready: threading.Event, host: HostClient, device_id: str) -> None:
        try:
            ready.wait(5.0)
            if self.stop_event.is_set() or self._on_sync is None:
                return
            self._on_sync(host, device_id)
        except Exception as exc:  # noqa: BLE001
            sys.stderr.write(f"[{self.ext_id}] sync error: {exc}\n")
        finally:
            self._sync_sem.release()

    def _dispatch_cmd(self, ready: threading.Event, host: HostClient, req: Dict[str, Any]) -> None:
        try:
            ready.wait(5.0)
            req_id = str(req.get("req_id", ""))
            action = str(req.get("action", "")).strip()
            params = req.get("params")
            if not isinstance(params, dict):
                params = {}
            handler = self._actions.get(action)
            if handler is None:
                try:
                    host.write_envelope(
                        MSG_CMD_RESP,
                        {"req_id": req_id, "success": False, "error": f"unsupported action {action!r}"},
                    )
                except OSError:
                    pass
                return
            try:
                result = handler(params, host)
                output = "" if result is None else (result if isinstance(result, str) else json.dumps(result))
                host.write_envelope(
                    MSG_CMD_RESP,
                    {"req_id": req_id, "success": True, "output": output},
                )
            except Exception as exc:  # noqa: BLE001
                try:
                    host.write_envelope(
                        MSG_CMD_RESP,
                        {"req_id": req_id, "success": False, "error": str(exc)},
                    )
                except OSError:
                    pass
        finally:
            self._cmd_sem.release()
