/**
 * Zero-dependency Node.js (ESM) SDK for AEXDeck out-of-process extensions.
 *
 * Communicates with AEXDeck Core over a private 0600 Unix domain socket using
 * 4-byte big-endian length-prefixed JSON envelopes.
 *
 * Security note:
 *   AEXDECK_EXT_SOCKET and AEXDECK_EXT_TOKEN are deleted from process.env
 *   immediately on startup so child processes never inherit IPC credentials.
 */

import net from "node:net";

export const API_VERSION = 1;
const MAX_FRAME_BYTES = 10 * 1024 * 1024;
const MAX_CONCURRENT_CMDS = 16;
const MAX_CONCURRENT_SYNCS = 4;

const ENV_SOCKET_PATH = "AEXDECK_EXT_SOCKET";
const ENV_AUTH_TOKEN = "AEXDECK_EXT_TOKEN";

const MSG_HELLO = "hello";
const MSG_HELLO_ACK = "hello_ack";
const MSG_CMD_REQ = "cmd_req";
const MSG_CMD_RESP = "cmd_resp";
const MSG_STATE_PUSH = "state_push";
const MSG_VAR_UPDATE = "var_update";
const MSG_SYNC_STATE = "sync_state";
const MSG_HOST_CALL = "host_call";
const MSG_HOST_RESP = "host_resp";
const MSG_SHUTDOWN = "shutdown";

export class HostClient {
  constructor(socket) {
    this._socket = socket;
    this._pending = new Map();
    this._seq = 0;
    this._closed = false;
  }

  writeEnvelope(type, payload = undefined) {
    if (this._closed) {
      throw new Error("host IPC closed");
    }
    const env = payload === undefined ? { type } : { type, payload };
    const body = Buffer.from(JSON.stringify(env), "utf8");
    if (body.length === 0 || body.length > MAX_FRAME_BYTES) {
      throw new Error(`IPC frame size out of range: ${body.length}`);
    }
    const frame = Buffer.allocUnsafe(4 + body.length);
    frame.writeUInt32BE(body.length, 0);
    body.copy(frame, 4);
    this._socket.write(frame);
  }

  pushState(stateType, payload, deviceId = "") {
    this.writeEnvelope(MSG_STATE_PUSH, {
      state_type: stateType,
      device_id: deviceId,
      payload,
    });
  }

  setVariables(variables, deviceId = "", clear = []) {
    const body = { variables };
    if (deviceId) body.device_id = deviceId;
    if (Array.isArray(clear) && clear.length > 0) body.clear = clear;
    this.writeEnvelope(MSG_VAR_UPDATE, body);
  }

  callHost(method, params = undefined, timeoutMs = 5000) {
    const reqId = `js-hc-${++this._seq}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this._pending.delete(reqId);
        reject(new Error(`host call ${method} timed out`));
      }, timeoutMs);
      this._pending.set(reqId, { resolve, reject, timer });
      try {
        const payload = { req_id: reqId, method };
        if (params !== undefined) payload.params = params;
        this.writeEnvelope(MSG_HOST_CALL, payload);
      } catch (err) {
        clearTimeout(timer);
        this._pending.delete(reqId);
        reject(err);
      }
    });
  }

  _deliverHostResp(resp) {
    const entry = this._pending.get(resp.req_id);
    if (!entry) return;
    clearTimeout(entry.timer);
    this._pending.delete(resp.req_id);
    if (resp.success) {
      entry.resolve(resp.result);
    } else {
      entry.reject(new Error(resp.error || "host call failed"));
    }
  }

  close() {
    this._closed = true;
    for (const { reject, timer } of this._pending.values()) {
      clearTimeout(timer);
      reject(new Error("host IPC closed"));
    }
    this._pending.clear();
    this._socket.destroy();
  }
}

export class ExtensionApp {
  constructor(id, version) {
    this.id = id;
    this.version = version;
    this._actions = new Map();
    this._onStart = null;
    this._onSync = null;
    this._onClose = null;
  }

  action(name, handler) {
    this._actions.set(name, handler);
    return this;
  }

  onStart(handler) {
    this._onStart = handler;
    return this;
  }

  onSync(handler) {
    this._onSync = handler;
    return this;
  }

  onClose(handler) {
    this._onClose = handler;
    return this;
  }

  run() {
    const sockPath = process.env[ENV_SOCKET_PATH] || "";
    const token = process.env[ENV_AUTH_TOKEN] || "";
    delete process.env[ENV_SOCKET_PATH];
    delete process.env[ENV_AUTH_TOKEN];

    if (!sockPath || !token) {
      process.stderr.write(`${ENV_SOCKET_PATH} and ${ENV_AUTH_TOKEN} are required\n`);
      process.exit(1);
    }

    const socket = net.createConnection({ path: sockPath });
    const host = new HostClient(socket);
    let buffer = Buffer.alloc(0);
    let authenticated = false;
    let started = false;
    let shuttingDown = false;
    let activeCmds = 0;
    let activeSyncs = 0;
    const queued = [];

    const shutdown = (code = 0) => {
      if (shuttingDown) return;
      shuttingDown = true;
      if (this._onClose) {
        try {
          this._onClose();
        } catch {
          // ignore close errors
        }
      }
      host.close();
      process.exit(code);
    };

    process.on("SIGTERM", () => shutdown(0));
    process.on("SIGINT", () => shutdown(0));

    const handleEnvelope = async (env) => {
      const { type, payload = {} } = env;
      if (!authenticated) {
        if (type !== MSG_HELLO_ACK || !payload.ok) {
          process.stderr.write(`Handshake failed: ${payload.error || type}\n`);
          shutdown(1);
          return;
        }
        authenticated = true;
        if (this._onStart) {
          await this._onStart(host, payload);
        }
        started = true;
        while (queued.length > 0) {
          await handleEnvelope(queued.shift());
        }
        return;
      }

      if (type === MSG_SHUTDOWN) {
        shutdown(0);
        return;
      }
      if (type === MSG_HOST_RESP) {
        host._deliverHostResp(payload);
        return;
      }
      if (!started) {
        queued.push(env);
        return;
      }
      if (type === MSG_SYNC_STATE) {
        if (this._onSync && activeSyncs < MAX_CONCURRENT_SYNCS) {
          activeSyncs++;
          try {
            await this._onSync(host, payload.device_id || "");
          } catch (err) {
            process.stderr.write(`[${this.id}] sync error: ${err.message}\n`);
          } finally {
            activeSyncs--;
          }
        }
        return;
      }
      if (type === MSG_CMD_REQ) {
        const reqId = payload.req_id || "";
        const action = (payload.action || "").trim();
        const params = payload.params && typeof payload.params === "object" ? payload.params : {};
        const safeReply = (reply) => {
          try {
            host.writeEnvelope(MSG_CMD_RESP, reply);
          } catch {
            // socket closed concurrently
          }
        };
        if (activeCmds >= MAX_CONCURRENT_CMDS) {
          safeReply({
            req_id: reqId,
            success: false,
            error: "extension command concurrency limit reached",
          });
          return;
        }
        const handler = this._actions.get(action);
        if (!handler) {
          safeReply({
            req_id: reqId,
            success: false,
            error: `unsupported action "${action}"`,
          });
          return;
        }
        activeCmds++;
        try {
          const res = await handler(params, host);
          const output = res == null ? "" : typeof res === "string" ? res : JSON.stringify(res);
          safeReply({ req_id: reqId, success: true, output });
        } catch (err) {
          safeReply({
            req_id: reqId,
            success: false,
            error: err?.message || String(err),
          });
        } finally {
          activeCmds--;
        }
      }
    };

    socket.on("connect", () => {
      host.writeEnvelope(MSG_HELLO, {
        api_version: API_VERSION,
        id: this.id,
        version: this.version,
        token,
      });
    });

    socket.on("data", (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      while (buffer.length >= 4) {
        const len = buffer.readUInt32BE(0);
        if (len === 0 || len > MAX_FRAME_BYTES) {
          process.stderr.write(`Invalid IPC frame length: ${len}\n`);
          shutdown(1);
          return;
        }
        if (buffer.length < 4 + len) break;
        const raw = buffer.subarray(4, 4 + len).toString("utf8");
        buffer = buffer.subarray(4 + len);
        try {
          const env = JSON.parse(raw);
          void handleEnvelope(env);
        } catch (err) {
          process.stderr.write(`Invalid IPC JSON: ${err.message}\n`);
          shutdown(1);
          return;
        }
      }
    });

    socket.on("close", () => shutdown(0));
    socket.on("error", () => shutdown(1));
  }
}
