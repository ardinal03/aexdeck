import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import Meta from 'gi://Meta';
import Shell from 'gi://Shell';

import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

const BUS_NAME = 'com.aexdeck.WindowBridge';
const OBJECT_PATH = '/com/aexdeck/WindowBridge';
const BRIDGE_VERSION = '1';

const STRUCTURAL_DEBOUNCE_MS = 80;
const TITLE_THROTTLE_MS = 400;
const MAX_WINDOWS = 64;
const MAX_TITLE_CHARS = 160;
const MAX_META_FIELD_CHARS = 256;

const WINDOW_BRIDGE_IFACE_XML = `
<node>
  <interface name="com.aexdeck.WindowBridge">
    <method name="GetVersion">
      <arg type="s" direction="out" name="version"/>
    </method>
    <method name="ListWindows">
      <arg type="s" direction="out" name="payload"/>
    </method>
    <method name="FocusWindow">
      <arg type="s" direction="in" name="windowId"/>
      <arg type="b" direction="out" name="ok"/>
      <arg type="s" direction="out" name="error"/>
    </method>
    <signal name="WindowsChanged"/>
  </interface>
</node>`;

/**
 * Strips ASCII control characters, collapses whitespace, and caps length by code points.
 *
 * @param {string | null | undefined} raw
 * @param {number} [maxChars=MAX_TITLE_CHARS]
 * @returns {string}
 */
function sanitizeTitle(raw, maxChars = MAX_TITLE_CHARS) {
    if (typeof raw !== 'string' || raw.length === 0)
        return '';
    const maxCodeUnits = maxChars * 4;
    let bounded = raw;
    if (bounded.length > maxCodeUnits) {
        const lastCode = bounded.charCodeAt(maxCodeUnits - 1);
        const cut = (lastCode >= 0xD800 && lastCode <= 0xDBFF) ? maxCodeUnits - 1 : maxCodeUnits;
        bounded = bounded.slice(0, cut);
    }
    // eslint-disable-next-line no-control-regex
    const cleaned = bounded.replace(/[\u0000-\u001F\u007F]+/g, ' ').replace(/\s+/g, ' ').trim();
    if (cleaned.length === 0)
        return '';
    const chars = [...cleaned];
    if (chars.length <= maxChars)
        return cleaned;
    return chars.slice(0, maxChars).join('');
}

/**
 * Compares two decimal window ID strings numerically without precision loss.
 *
 * @param {string} a
 * @param {string} b
 * @returns {number}
 */
function compareWindowIds(a, b) {
    try {
        const bigA = BigInt(a);
        const bigB = BigInt(b);
        if (bigA < bigB)
            return -1;
        if (bigA > bigB)
            return 1;
        return 0;
    } catch {
        return a.localeCompare(b);
    }
}

export default class AexDeckWindowBridgeExtension extends Extension {
    enable() {
        this._windowTracker = null;
        this._windowSignals = new Map();
        this._globalSignals = [];
        this._structuralTimerId = 0;
        this._titleTimerId = 0;
        this._lastEmitMs = 0;
        this._busNameId = 0;
        this._dbusImpl = null;

        try {
            this._windowTracker = Shell.WindowTracker.get_default();
            this._dbusImpl = Gio.DBusExportedObject.wrapJSObject(WINDOW_BRIDGE_IFACE_XML, this);
            this._dbusImpl.export(Gio.DBus.session, OBJECT_PATH);
            this._busNameId = Gio.bus_own_name_on_connection(
                Gio.DBus.session,
                BUS_NAME,
                Gio.BusNameOwnerFlags.REPLACE,
                null,
                null
            );

            this._connectGlobalSignals();
            for (const actor of global.get_window_actors()) {
                try {
                    const win = actor?.meta_window;
                    if (win)
                        this._attachWindowSignals(win);
                } catch {
                    // Ignore transiently disposed window actors during enable.
                }
            }
        } catch (err) {
            this.disable();
            throw err;
        }
    }

    disable() {
        this._clearTimers();
        this._disconnectGlobalSignals();
        this._disconnectAllWindowSignals();

        if (this._dbusImpl) {
            try {
                this._dbusImpl.unexport();
            } catch {
                // Ignore unexport errors during shell teardown.
            }
            this._dbusImpl = null;
        }

        if (this._busNameId > 0) {
            try {
                Gio.bus_unown_name(this._busNameId);
            } catch {
                // Ignore unown errors during shell teardown.
            }
            this._busNameId = 0;
        }

        this._windowTracker = null;
    }

    GetVersion() {
        return BRIDGE_VERSION;
    }

    ListWindows() {
        try {
            const focusWin = global.display.get_focus_window?.() ?? null;
            const serialized = [];

            for (const actor of global.get_window_actors()) {
                try {
                    const win = actor?.meta_window;
                    if (!this._isTrackableWindow(win))
                        continue;
                    serialized.push(this._serializeWindow(win, focusWin));
                } catch {
                    // Isolate disposed/invalid window actor errors so one bad window cannot abort snapshot.
                }
            }

            serialized.sort((a, b) => {
                if (a.focused !== b.focused)
                    return a.focused ? -1 : 1;
                if (a.minimized !== b.minimized)
                    return a.minimized ? 1 : -1;
                if (!a.minimized && a.demands_attention !== b.demands_attention)
                    return a.demands_attention ? -1 : 1;
                if (a.user_time !== b.user_time)
                    return b.user_time - a.user_time;
                return compareWindowIds(a.id, b.id);
            });

            const windows = serialized.slice(0, MAX_WINDOWS);
            const focusedWindow = windows.find(w => w.focused);
            const workspaceMgr = global.workspace_manager;

            return JSON.stringify({
                bridge_version: BRIDGE_VERSION,
                active_workspace: workspaceMgr?.get_active_workspace_index?.() ?? 0,
                workspace_count: workspaceMgr?.get_n_workspaces?.() ?? 1,
                focused_window_id: focusedWindow ? focusedWindow.id : '',
                windows,
            });
        } catch (err) {
            return JSON.stringify({
                bridge_version: BRIDGE_VERSION,
                active_workspace: 0,
                workspace_count: 1,
                focused_window_id: '',
                windows: [],
                error: String(err?.message ?? err),
            });
        }
    }

    FocusWindow(windowId) {
        if (typeof windowId !== 'string' || !/^[1-9][0-9]{0,19}$/.test(windowId))
            return [false, 'invalid window_id'];

        try {
            let target = null;
            for (const actor of global.get_window_actors()) {
                try {
                    const win = actor?.meta_window;
                    if (!this._isTrackableWindow(win))
                        continue;
                    if (String(win.get_id()) === windowId) {
                        target = win;
                        break;
                    }
                } catch {
                    // Skip transiently disposed window actors while locating target.
                }
            }

            if (!target)
                return [false, 'window not found'];

            const now = global.get_current_time();
            if (target.minimized)
                target.unminimize();

            const ws = target.get_workspace?.() ?? null;
            const activeWs = global.workspace_manager?.get_active_workspace?.() ?? null;
            if (ws && activeWs && ws !== activeWs)
                ws.activate(now);

            if (Main.overview?.visible)
                Main.overview.hide();

            Main.activateWindow(target, now);
            return [true, ''];
        } catch (err) {
            return [false, String(err?.message ?? err)];
        }
    }

    _isTrackableWindow(win) {
        if (!win)
            return false;
        if (win.get_window_type() !== Meta.WindowType.NORMAL)
            return false;
        if (win.is_skip_taskbar?.())
            return false;

        const app = this._windowTracker?.get_window_app?.(win) ?? null;
        const appId = (app?.get_id?.() ?? '').toLowerCase();
        const wmClass = (win.get_wm_class?.() ?? '').toLowerCase();
        if (appId === 'aexdeck.desktop' || wmClass === 'aexdeck')
            return false;

        return true;
    }

    _serializeWindow(win, focusWin) {
        const app = this._windowTracker?.get_window_app?.(win) ?? null;
        const wmClass = sanitizeTitle(win.get_wm_class?.() ?? '', MAX_META_FIELD_CHARS);
        const wmClassInstance = sanitizeTitle(win.get_wm_class_instance?.() ?? '', MAX_META_FIELD_CHARS);
        const appId = sanitizeTitle(app?.get_id?.() ?? '', MAX_META_FIELD_CHARS);
        const appName = app?.get_name?.() ?? wmClass;
        const monitorIndex = win.get_monitor?.() ?? 0;

        let monitorX = 0;
        let monitorY = 0;
        let monitorPrimary = false;
        const monitors = Main.layoutManager?.monitors;
        if (Array.isArray(monitors) && monitorIndex >= 0 && monitorIndex < monitors.length) {
            const mon = monitors[monitorIndex];
            monitorX = Number(mon?.x ?? 0);
            monitorY = Number(mon?.y ?? 0);
            monitorPrimary = monitorIndex === Main.layoutManager.primaryIndex;
        }

        const wsIndex = win.get_workspace?.()?.index?.() ?? -1;

        return {
            id: String(win.get_id()),
            title: sanitizeTitle(win.get_title?.() ?? ''),
            wm_class: wmClass,
            wm_class_instance: wmClassInstance,
            app_id: appId,
            app_name: sanitizeTitle(appName),
            pid: Number(win.get_pid?.() ?? 0),
            workspace_index: Number(wsIndex),
            monitor_index: Number(monitorIndex),
            monitor_x: monitorX,
            monitor_y: monitorY,
            monitor_primary: monitorPrimary,
            focused: Boolean(focusWin && win === focusWin),
            minimized: Boolean(win.minimized),
            demands_attention: Boolean(win.urgent || win.demandsAttention),
            user_time: Number(win.get_user_time?.() ?? 0),
        };
    }

    _safeSignalCallback(handler) {
        return (...args) => {
            try {
                handler(...args);
            } catch {
                // Never propagate signal errors to GNOME Shell.
            }
        };
    }

    _connectGlobalSignal(obj, signalName, handler) {
        if (!obj)
            return;
        try {
            const id = obj.connect(signalName, this._safeSignalCallback(handler));
            if (id > 0)
                this._globalSignals.push({obj, id});
        } catch {
            // Ignore unsupported signals across GNOME Shell versions.
        }
    }

    _connectGlobalSignals() {
        const display = global.display;
        if (display) {
            this._connectGlobalSignal(display, 'window-created', (_d, win) => {
                if (win) {
                    this._attachWindowSignals(win);
                    this._scheduleStructuralEmit();
                }
            });
            this._connectGlobalSignal(display, 'notify::focus-window', () => this._scheduleStructuralEmit());
            this._connectGlobalSignal(display, 'window-entered-monitor', () => this._scheduleStructuralEmit());
        }

        const wsManager = global.workspace_manager;
        if (wsManager) {
            this._connectGlobalSignal(wsManager, 'active-workspace-changed', () => this._scheduleStructuralEmit());
            this._connectGlobalSignal(wsManager, 'notify::n-workspaces', () => this._scheduleStructuralEmit());
        }
    }

    _disconnectGlobalSignals() {
        if (!Array.isArray(this._globalSignals)) {
            this._globalSignals = [];
            return;
        }
        for (const entry of this._globalSignals) {
            try {
                entry.obj.disconnect(entry.id);
            } catch {
                // Ignore disconnect errors during teardown.
            }
        }
        this._globalSignals = [];
    }

    _attachWindowSignals(win) {
        if (!win || !this._windowSignals || this._windowSignals.has(win))
            return;
        try {
            if (win.get_window_type() !== Meta.WindowType.NORMAL)
                return;
        } catch {
            return;
        }

        const specs = [
            ['unmanaged', () => {
                this._detachWindowSignals(win);
                this._scheduleStructuralEmit();
            }],
            ['notify::minimized', () => this._scheduleStructuralEmit()],
            ['notify::urgent', () => this._scheduleStructuralEmit()],
            ['notify::demands-attention', () => this._scheduleStructuralEmit()],
            ['workspace-changed', () => this._scheduleStructuralEmit()],
            ['notify::title', () => this._scheduleTitleEmit()],
        ];

        const ids = [];
        for (const [signalName, handler] of specs) {
            try {
                const id = win.connect(signalName, this._safeSignalCallback(handler));
                if (id > 0)
                    ids.push(id);
            } catch {
                // Ignore unsupported or disposed window signal connection errors.
            }
        }
        if (ids.length > 0)
            this._windowSignals.set(win, ids);
    }

    _detachWindowSignals(win) {
        const ids = this._windowSignals?.get(win);
        if (!ids)
            return;
        for (const id of ids) {
            try {
                win.disconnect(id);
            } catch {
                // Window may already be finalized.
            }
        }
        this._windowSignals.delete(win);
    }

    _disconnectAllWindowSignals() {
        if (!this._windowSignals)
            return;
        for (const [win, ids] of this._windowSignals.entries()) {
            for (const id of ids) {
                try {
                    win.disconnect(id);
                } catch {
                    // Window may already be finalized.
                }
            }
        }
        this._windowSignals.clear();
    }

    _clearTimers() {
        if (this._structuralTimerId > 0) {
            GLib.source_remove(this._structuralTimerId);
            this._structuralTimerId = 0;
        }
        if (this._titleTimerId > 0) {
            GLib.source_remove(this._titleTimerId);
            this._titleTimerId = 0;
        }
    }

    _emitWindowsChanged() {
        this._lastEmitMs = Math.floor(GLib.get_monotonic_time() / 1000);
        if (!this._dbusImpl)
            return;
        try {
            this._dbusImpl.emit_signal('WindowsChanged', null);
        } catch {
            // Ignore D-Bus emit errors if session bus is tearing down.
        }
    }

    _scheduleStructuralEmit() {
        if (!this._dbusImpl)
            return;
        if (this._titleTimerId > 0) {
            GLib.source_remove(this._titleTimerId);
            this._titleTimerId = 0;
        }
        if (this._structuralTimerId > 0) {
            GLib.source_remove(this._structuralTimerId);
            this._structuralTimerId = 0;
        }
        this._structuralTimerId = GLib.timeout_add(GLib.PRIORITY_DEFAULT, STRUCTURAL_DEBOUNCE_MS, () => {
            this._structuralTimerId = 0;
            this._emitWindowsChanged();
            return GLib.SOURCE_REMOVE;
        });
    }

    _scheduleTitleEmit() {
        if (!this._dbusImpl)
            return;
        if (this._structuralTimerId > 0 || this._titleTimerId > 0)
            return;

        const nowMs = Math.floor(GLib.get_monotonic_time() / 1000);
        const elapsed = nowMs - this._lastEmitMs;
        if (elapsed >= TITLE_THROTTLE_MS) {
            this._emitWindowsChanged();
            return;
        }

        const waitMs = Math.max(1, TITLE_THROTTLE_MS - elapsed);
        this._titleTimerId = GLib.timeout_add(GLib.PRIORITY_DEFAULT, waitMs, () => {
            this._titleTimerId = 0;
            this._emitWindowsChanged();
            return GLib.SOURCE_REMOVE;
        });
    }
}
