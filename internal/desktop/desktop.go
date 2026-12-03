package desktop

/*
#cgo pkg-config: ayatana-appindicator3-0.1
#include <stdint.h>
#include <glib.h>
#include <gtk/gtk.h>
#include <libayatana-appindicator/app-indicator.h>

static AppIndicator* ucp_indicator;

static void ucp_set_menu(AppIndicator *indicator, uintptr_t menu) {
	app_indicator_set_menu(indicator, GTK_MENU((void*)menu));
}

static void ucp_create(const char *id, uintptr_t menu) {
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
	ucp_indicator = app_indicator_new(id, "applications-system", APP_INDICATOR_CATEGORY_APPLICATION_STATUS);
#pragma GCC diagnostic pop
	app_indicator_set_status(ucp_indicator, APP_INDICATOR_STATUS_ACTIVE);
	ucp_set_menu(ucp_indicator, menu);
}

static void ucp_destroy(void) {
	if (ucp_indicator) {
		app_indicator_set_status(ucp_indicator, APP_INDICATOR_STATUS_PASSIVE);
		ucp_indicator = NULL;
	}
}
*/
import "C"

import (
	"context"
	"fmt"
	"log"
	"sync"
	"time"
	"unsafe"

	"github.com/gotk3/gotk3/glib"
	"github.com/gotk3/gotk3/gtk"

	"ubuntu-control-panel/internal/connmanager"
	"ubuntu-control-panel/internal/identity"
)

type Desktop struct {
	window        *gtk.Window
	statusLabel   *gtk.Label
	feedbackLabel *gtk.Label
	connectBtn    *gtk.Button
	listStore     *gtk.ListStore
	treeView      *gtk.TreeView
	connMgr       *connmanager.Manager
	identityStore *identity.Store
	onQuit        func()
	once          sync.Once
	connectMu     sync.Mutex
	connectingID  string
}

var (
	currentMu   sync.RWMutex
	current     *Desktop
	pendingOpen bool
)

func getCurrent() *Desktop {
	currentMu.RLock()
	defer currentMu.RUnlock()
	return current
}

func OpenCurrent() {
	currentMu.Lock()
	d := current
	if d == nil {
		// Buffer repeat-launch open requests arriving between single-instance
		// lock acquisition and GTK window creation so none are dropped.
		pendingOpen = true
		currentMu.Unlock()
		return
	}
	currentMu.Unlock()
	d.Open()
}

func GetWindow() *gtk.Window {
	if d := getCurrent(); d != nil {
		return d.window
	}
	return nil
}

// QuitCurrent schedules a clean GTK teardown on the main loop.
// Returns false if the desktop loop has not initialized yet.
func QuitCurrent() bool {
	currentMu.Lock()
	d := current
	if d == nil {
		pendingOpen = false
		currentMu.Unlock()
		return false
	}
	currentMu.Unlock()
	glib.IdleAdd(func() bool {
		d.quit()
		return false
	})
	return true
}

func Run(runtimeName string, connMgr *connmanager.Manager, identityStore *identity.Store, onQuit func()) {
	gtk.Init(nil)
	d := &Desktop{connMgr: connMgr, identityStore: identityStore, onQuit: onQuit}

	d.createWindow()
	d.createTray(runtimeName)
	d.RefreshDevices()

	d.window.Connect("delete-event", func() bool {
		d.window.Hide()
		return true
	})

	currentMu.Lock()
	current = d
	shouldOpen := pendingOpen
	pendingOpen = false
	currentMu.Unlock()

	defer func() {
		currentMu.Lock()
		if current == d {
			current = nil
		}
		pendingOpen = false
		currentMu.Unlock()
	}()

	if shouldOpen {
		d.Open()
	}
	gtk.Main()
}

func (d *Desktop) createWindow() {
	window, err := gtk.WindowNew(gtk.WINDOW_TOPLEVEL)
	if err != nil {
		return
	}
	window.SetTitle("Ubuntu Control Panel")
	window.SetDefaultSize(680, 480)
	d.window = window

	mainBox, _ := gtk.BoxNew(gtk.ORIENTATION_VERTICAL, 10)
	mainBox.SetMarginStart(12)
	mainBox.SetMarginEnd(12)
	mainBox.SetMarginTop(12)
	mainBox.SetMarginBottom(12)
	window.Add(mainBox)

	// Status Header
	statusFrame, _ := gtk.FrameNew("Host Status")
	statusBox, _ := gtk.BoxNew(gtk.ORIENTATION_HORIZONTAL, 10)
	statusBox.SetMarginStart(10)
	statusBox.SetMarginEnd(10)
	statusBox.SetMarginTop(8)
	statusBox.SetMarginBottom(8)

	d.statusLabel, _ = gtk.LabelNew("Status: Running | Waiting for Connection")
	statusBox.PackStart(d.statusLabel, false, false, 0)
	statusFrame.Add(statusBox)
	mainBox.PackStart(statusFrame, false, false, 0)

	// Known Devices Section
	devicesFrame, _ := gtk.FrameNew("Known & Trusted Devices")
	devicesBox, _ := gtk.BoxNew(gtk.ORIENTATION_VERTICAL, 8)
	devicesBox.SetMarginStart(10)
	devicesBox.SetMarginEnd(10)
	devicesBox.SetMarginTop(8)
	devicesBox.SetMarginBottom(8)

	// ListStore columns: Name (string), ShortID (string), Status (string), Transport (string), FullID (string)
	store, _ := gtk.ListStoreNew(glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING)
	d.listStore = store

	treeView, _ := gtk.TreeViewNewWithModel(store)
	d.treeView = treeView
	d.setupColumns(treeView)

	scroll, _ := gtk.ScrolledWindowNew(nil, nil)
	scroll.SetPolicy(gtk.POLICY_AUTOMATIC, gtk.POLICY_AUTOMATIC)
	scroll.Add(treeView)
	devicesBox.PackStart(scroll, true, true, 0)

	// Action buttons
	btnBox, _ := gtk.BoxNew(gtk.ORIENTATION_HORIZONTAL, 8)

	refreshBtn, _ := gtk.ButtonNewWithLabel("Refresh")
	refreshBtn.Connect("clicked", d.RefreshDevices)

	connectBtn, _ := gtk.ButtonNewWithLabel("Connect")
	connectBtn.Connect("clicked", d.onConnectSelected)
	d.connectBtn = connectBtn

	disconnectBtn, _ := gtk.ButtonNewWithLabel("Disconnect")
	disconnectBtn.Connect("clicked", d.onDisconnectSelected)

	removeBtn, _ := gtk.ButtonNewWithLabel("Remove Device")
	removeBtn.Connect("clicked", d.onRemoveSelected)

	btnBox.PackStart(refreshBtn, false, false, 0)
	btnBox.PackEnd(removeBtn, false, false, 0)
	btnBox.PackEnd(disconnectBtn, false, false, 0)
	btnBox.PackEnd(connectBtn, false, false, 0)

	devicesBox.PackStart(btnBox, false, false, 0)

	d.feedbackLabel, _ = gtk.LabelNew("")
	d.feedbackLabel.SetXAlign(0)
	d.feedbackLabel.SetLineWrap(true)
	devicesBox.PackStart(d.feedbackLabel, false, false, 0)

	devicesFrame.Add(devicesBox)
	mainBox.PackStart(devicesFrame, true, true, 0)
}

func (d *Desktop) setupColumns(tv *gtk.TreeView) {
	titles := []string{"Device Name", "Device ID", "Status", "Active Transport"}
	for i, title := range titles {
		renderer, _ := gtk.CellRendererTextNew()
		col, _ := gtk.TreeViewColumnNewWithAttribute(title, renderer, "text", i)
		col.SetResizable(true)
		tv.AppendColumn(col)
	}
}

func (d *Desktop) RefreshDevices() {
	if d.listStore == nil {
		return
	}

	glib.IdleAdd(func() bool {
		d.listStore.Clear()

		if d.identityStore == nil {
			return false
		}

		devices := d.identityStore.List()
		activeSessions := make(map[string]*connmanager.Session)
		if d.connMgr != nil {
			for _, s := range d.connMgr.ListActiveSessions() {
				activeSessions[s.DeviceID] = s
			}
		}

		d.connectMu.Lock()
		connectingID := d.connectingID
		d.connectMu.Unlock()

		for _, dev := range devices {
			if !dev.Trusted {
				continue
			}

			status := "Offline"
			transport := "None"
			if sess, ok := activeSessions[dev.ID]; ok {
				status = "Connected"
				transport = string(sess.ActiveTransport)
			} else if dev.ID == connectingID {
				status = "Connecting..."
			} else if dev.ActiveTransport != "" && dev.ActiveTransport != "none" {
				transport = dev.ActiveTransport
			}

			iter := d.listStore.Append()
			_ = d.listStore.SetValue(iter, 0, dev.Name)
			_ = d.listStore.SetValue(iter, 1, truncateID(dev.ID))
			_ = d.listStore.SetValue(iter, 2, status)
			_ = d.listStore.SetValue(iter, 3, transport)
			_ = d.listStore.SetValue(iter, 4, dev.ID)
		}

		connectedCount := len(activeSessions)
		if connectedCount > 0 {
			d.statusLabel.SetText(fmt.Sprintf("Status: Running | Active Connections: %d", connectedCount))
		} else {
			d.statusLabel.SetText("Status: Running | Waiting for Connection")
		}

		return false
	})
}

func (d *Desktop) getSelectedDeviceID() string {
	selection, err := d.treeView.GetSelection()
	if err != nil {
		return ""
	}
	_, iter, ok := selection.GetSelected()
	if !ok {
		return ""
	}
	val, err := d.listStore.GetValue(iter, 4)
	if err != nil {
		return ""
	}
	str, err := val.GetString()
	if err != nil {
		return ""
	}
	return str
}

func (d *Desktop) setFeedback(msg string) {
	if d.feedbackLabel == nil {
		return
	}
	d.feedbackLabel.SetText(msg)
}

func (d *Desktop) onDisconnectSelected() {
	id := d.getSelectedDeviceID()
	if id == "" {
		d.setFeedback("Select a device to disconnect.")
		return
	}
	if d.connMgr != nil {
		_ = d.connMgr.DisconnectSession(id)
		d.setFeedback("Disconnected selected device.")
		d.RefreshDevices()
	}
}

func (d *Desktop) onRemoveSelected() {
	id := d.getSelectedDeviceID()
	if id == "" {
		d.setFeedback("Select a device to remove.")
		return
	}
	if d.connMgr != nil {
		_ = d.connMgr.RemoveDevice(id)
		d.setFeedback("Removed selected device.")
		d.RefreshDevices()
	}
}

func (d *Desktop) onConnectSelected() {
	id := d.getSelectedDeviceID()
	if id == "" {
		d.setFeedback("Select a device to connect.")
		return
	}
	if d.connMgr == nil {
		return
	}

	deviceName := truncateID(id)
	if d.identityStore != nil {
		if dev, ok := d.identityStore.Get(id); ok && dev.Name != "" {
			deviceName = dev.Name
		}
	}

	d.connectMu.Lock()
	if d.connectingID != "" {
		d.connectMu.Unlock()
		return
	}
	d.connectingID = id
	d.connectMu.Unlock()

	if d.connectBtn != nil {
		d.connectBtn.SetSensitive(false)
	}
	d.setFeedback(fmt.Sprintf("Connecting to %s...", deviceName))
	d.RefreshDevices()

	log.Printf("Initiating connect to device %s (%s)", deviceName, truncateID(id))

	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		sess, err := d.connMgr.ConnectDevice(ctx, id, 3*time.Second)

		if err != nil {
			log.Printf("Connect to device %s (%s) failed: %v", deviceName, truncateID(id), err)
		} else if sess != nil {
			log.Printf("Connect to device %s (%s) succeeded via %s", deviceName, truncateID(id), sess.ActiveTransport)
		}

		glib.IdleAdd(func() bool {
			d.connectMu.Lock()
			d.connectingID = ""
			d.connectMu.Unlock()

			if d.connectBtn != nil {
				d.connectBtn.SetSensitive(true)
			}
			if err != nil {
				d.setFeedback(fmt.Sprintf("Connect failed: %v", err))
			} else if sess != nil {
				d.setFeedback(fmt.Sprintf("Connected to %s (%s)", deviceName, sess.ActiveTransport))
			}
			d.RefreshDevices()
			return false
		})
	}()
}

func (d *Desktop) Open() {
	if d.window == nil {
		return
	}
	glib.IdleAdd(func() bool {
		d.window.ShowAll()
		d.window.Present()
		return false
	})
}

func (d *Desktop) createTray(runtimeName string) {
	menu, err := gtk.MenuNew()
	if err != nil {
		return
	}
	openItem, _ := gtk.MenuItemNewWithLabel("Open GUI")
	quitItem, _ := gtk.MenuItemNewWithLabel("Quit")
	openItem.Connect("activate", d.Open)
	quitItem.Connect("activate", d.quit)
	menu.Append(openItem)
	menu.Append(quitItem)
	menu.ShowAll()

	id := C.CString(runtimeName)
	defer C.free(unsafe.Pointer(id))
	C.ucp_create(id, C.uintptr_t(menu.Native()))
}

func (d *Desktop) quit() {
	d.once.Do(func() {
		C.ucp_destroy()
		if d.window != nil {
			d.window.Destroy()
		}
		if d.onQuit != nil {
			d.onQuit()
		}
		gtk.MainQuit()
	})
}

// RefreshCurrent schedules a GTK thread-safe refresh.
func RefreshCurrent() {
	if d := getCurrent(); d != nil {
		d.RefreshDevices()
	}
}
