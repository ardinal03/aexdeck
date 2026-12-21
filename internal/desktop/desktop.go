package desktop

/*
#cgo pkg-config: ayatana-appindicator3-0.1
#include <stdint.h>
#include <glib.h>
#include <gtk/gtk.h>
#include <libayatana-appindicator/app-indicator.h>

static AppIndicator* aexdeck_indicator;

static void aexdeck_set_menu(AppIndicator *indicator, uintptr_t menu) {
	app_indicator_set_menu(indicator, GTK_MENU((void*)menu));
}

static void aexdeck_set_default_window_icon(const unsigned char *png_bytes, size_t png_len) {
	gtk_window_set_default_icon_name("aexdeck");
	if (!png_bytes || png_len == 0) {
		return;
	}
	GdkPixbufLoader *loader = gdk_pixbuf_loader_new();
	if (!loader) {
		return;
	}
	GError *err = NULL;
	if (gdk_pixbuf_loader_write(loader, (const guchar *)png_bytes, (gsize)png_len, &err)) {
		gdk_pixbuf_loader_close(loader, NULL);
		GdkPixbuf *pixbuf = gdk_pixbuf_loader_get_pixbuf(loader);
		if (pixbuf) {
			gtk_window_set_default_icon(pixbuf);
		}
	} else {
		if (err) {
			g_error_free(err);
		}
		gdk_pixbuf_loader_close(loader, NULL);
	}
	g_object_unref(loader);
}

static void aexdeck_create(const char *id, uintptr_t menu, const char *theme_path) {
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"
	if (theme_path && theme_path[0] != '\0') {
		aexdeck_indicator = app_indicator_new_with_path(id, "aexdeck", APP_INDICATOR_CATEGORY_APPLICATION_STATUS, theme_path);
	} else {
		aexdeck_indicator = app_indicator_new(id, "aexdeck", APP_INDICATOR_CATEGORY_APPLICATION_STATUS);
	}
#pragma GCC diagnostic pop
	if (aexdeck_indicator) {
		app_indicator_set_status(aexdeck_indicator, APP_INDICATOR_STATUS_ACTIVE);
		aexdeck_set_menu(aexdeck_indicator, menu);
	}
}

static void aexdeck_destroy(void) {
	if (aexdeck_indicator) {
		app_indicator_set_status(aexdeck_indicator, APP_INDICATOR_STATUS_PASSIVE);
		g_object_unref(aexdeck_indicator);
		aexdeck_indicator = NULL;
	}
}
*/
import "C"

import (
	"context"
	"fmt"
	"log"
	"os"
	"os/exec"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unsafe"

	"github.com/gotk3/gotk3/glib"
	"github.com/gotk3/gotk3/gtk"

	"aexdeck/internal/connmanager"
	"aexdeck/internal/extmanager"
	"aexdeck/internal/extsdk"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
)

type Desktop struct {
	window           *gtk.Window
	statusLabel      *gtk.Label
	feedbackLabel    *gtk.Label
	connectBtn       *gtk.Button
	listStore        *gtk.ListStore
	treeView         *gtk.TreeView
	extListStore     *gtk.ListStore
	extTreeView      *gtk.TreeView
	extFeedbackLabel *gtk.Label
	extRescanBtn     *gtk.Button
	extInstallBtn    *gtk.Button
	extCatalogBtn    *gtk.Button
	extRemoveBtn     *gtk.Button
	extEnableBtn     *gtk.Button
	extDisableBtn    *gtk.Button
	extActionBusy    atomic.Bool
	trayMenu         *gtk.Menu
	connMgr          *connmanager.Manager
	identityStore    *identity.Store
	extMgr           *extmanager.Manager
	onQuit           func()
	once             sync.Once
	quitting         atomic.Bool
	ctx              context.Context
	cancel           context.CancelFunc
	connectMu        sync.Mutex
	connectingID     string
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
	currentMu.RLock()
	defer currentMu.RUnlock()
	if current != nil && !current.quitting.Load() {
		return current.window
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

func Run(runtimeName string, connMgr *connmanager.Manager, identityStore *identity.Store, extMgr *extmanager.Manager, onQuit func(), openOnStart bool) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()

	gtk.Init(nil)
	if len(embeddedIconPNG) > 0 {
		C.aexdeck_set_default_window_icon((*C.uchar)(unsafe.Pointer(&embeddedIconPNG[0])), C.size_t(len(embeddedIconPNG)))
	}
	ctx, cancel := context.WithCancel(context.Background())
	d := &Desktop{
		connMgr:       connMgr,
		identityStore: identityStore,
		extMgr:        extMgr,
		onQuit:        onQuit,
		ctx:           ctx,
		cancel:        cancel,
	}

	if err := d.createWindow(); err != nil {
		log.Printf("Failed to create desktop window: %v", err)
		d.quitting.Store(true)
		cancel()
		if onQuit != nil {
			onQuit()
		}
		return
	}
	d.createTray(runtimeName)
	d.RefreshDevices()
	d.RefreshExtensions()

	d.window.Connect("delete-event", func() bool {
		if !d.quitting.Load() && d.window != nil {
			d.window.Hide()
		}
		return true
	})

	currentMu.Lock()
	current = d
	shouldOpen := pendingOpen || openOnStart
	pendingOpen = false
	currentMu.Unlock()

	defer func() {
		d.quitting.Store(true)
		cancel()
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

func (d *Desktop) createWindow() error {
	window, err := gtk.WindowNew(gtk.WINDOW_TOPLEVEL)
	if err != nil {
		return fmt.Errorf("window init: %w", err)
	}
	window.SetTitle("AEXDeck")
	window.SetDefaultSize(680, 480)
	d.window = window

	mainBox, err := gtk.BoxNew(gtk.ORIENTATION_VERTICAL, 10)
	if err != nil {
		return fmt.Errorf("main box init: %w", err)
	}
	mainBox.SetMarginStart(12)
	mainBox.SetMarginEnd(12)
	mainBox.SetMarginTop(12)
	mainBox.SetMarginBottom(12)
	window.Add(mainBox)

	// Status Header
	statusFrame, err := gtk.FrameNew("Host Status")
	if err != nil {
		return fmt.Errorf("status frame init: %w", err)
	}
	statusBox, err := gtk.BoxNew(gtk.ORIENTATION_HORIZONTAL, 10)
	if err != nil {
		return fmt.Errorf("status box init: %w", err)
	}
	statusBox.SetMarginStart(10)
	statusBox.SetMarginEnd(10)
	statusBox.SetMarginTop(8)
	statusBox.SetMarginBottom(8)

	statusLabel, err := gtk.LabelNew("Status: Running | Waiting for Connection")
	if err != nil {
		return fmt.Errorf("status label init: %w", err)
	}
	d.statusLabel = statusLabel
	statusBox.PackStart(d.statusLabel, false, false, 0)
	statusFrame.Add(statusBox)
	mainBox.PackStart(statusFrame, false, false, 0)

	notebook, err := gtk.NotebookNew()
	if err != nil {
		return fmt.Errorf("notebook init: %w", err)
	}

	// Tab 1: Known & Trusted Devices
	devicesBox, err := gtk.BoxNew(gtk.ORIENTATION_VERTICAL, 8)
	if err != nil {
		return fmt.Errorf("devices box init: %w", err)
	}
	devicesBox.SetMarginStart(10)
	devicesBox.SetMarginEnd(10)
	devicesBox.SetMarginTop(10)
	devicesBox.SetMarginBottom(10)

	// ListStore columns: Name (string), ShortID (string), Status (string), Transport (string), FullID (string)
	store, err := gtk.ListStoreNew(glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING)
	if err != nil {
		return fmt.Errorf("list store init: %w", err)
	}
	d.listStore = store

	treeView, err := gtk.TreeViewNewWithModel(store)
	if err != nil {
		return fmt.Errorf("tree view init: %w", err)
	}
	d.treeView = treeView
	if err := d.setupColumns(treeView); err != nil {
		return err
	}

	scroll, err := gtk.ScrolledWindowNew(nil, nil)
	if err != nil {
		return fmt.Errorf("scrolled window init: %w", err)
	}
	scroll.SetPolicy(gtk.POLICY_AUTOMATIC, gtk.POLICY_AUTOMATIC)
	scroll.Add(treeView)
	devicesBox.PackStart(scroll, true, true, 0)

	// Action buttons
	btnBox, err := gtk.BoxNew(gtk.ORIENTATION_HORIZONTAL, 8)
	if err != nil {
		return fmt.Errorf("button box init: %w", err)
	}

	refreshBtn, err := gtk.ButtonNewWithLabel("Refresh")
	if err != nil {
		return fmt.Errorf("refresh button init: %w", err)
	}
	refreshBtn.Connect("clicked", d.RefreshDevices)

	connectBtn, err := gtk.ButtonNewWithLabel("Connect")
	if err != nil {
		return fmt.Errorf("connect button init: %w", err)
	}
	connectBtn.Connect("clicked", d.onConnectSelected)
	d.connectBtn = connectBtn

	disconnectBtn, err := gtk.ButtonNewWithLabel("Disconnect")
	if err != nil {
		return fmt.Errorf("disconnect button init: %w", err)
	}
	disconnectBtn.Connect("clicked", d.onDisconnectSelected)

	removeBtn, err := gtk.ButtonNewWithLabel("Remove Device")
	if err != nil {
		return fmt.Errorf("remove button init: %w", err)
	}
	removeBtn.Connect("clicked", d.onRemoveSelected)

	btnBox.PackStart(refreshBtn, false, false, 0)
	btnBox.PackEnd(removeBtn, false, false, 0)
	btnBox.PackEnd(disconnectBtn, false, false, 0)
	btnBox.PackEnd(connectBtn, false, false, 0)

	devicesBox.PackStart(btnBox, false, false, 0)

	feedbackLabel, err := gtk.LabelNew("")
	if err != nil {
		return fmt.Errorf("feedback label init: %w", err)
	}
	d.feedbackLabel = feedbackLabel
	d.feedbackLabel.SetXAlign(0)
	d.feedbackLabel.SetLineWrap(true)
	devicesBox.PackStart(d.feedbackLabel, false, false, 0)

	devTabLabel, err := gtk.LabelNew("Devices")
	if err != nil {
		return fmt.Errorf("devices tab label init: %w", err)
	}
	notebook.AppendPage(devicesBox, devTabLabel)

	// Tab 2: Pluggable Extensions
	extBox, err := d.createExtensionsTab()
	if err != nil {
		return err
	}
	extTabLabel, err := gtk.LabelNew("Extensions")
	if err != nil {
		return fmt.Errorf("extensions tab label init: %w", err)
	}
	notebook.AppendPage(extBox, extTabLabel)

	mainBox.PackStart(notebook, true, true, 0)
	return nil
}

func (d *Desktop) createExtensionsTab() (*gtk.Box, error) {
	extBox, err := gtk.BoxNew(gtk.ORIENTATION_VERTICAL, 8)
	if err != nil {
		return nil, fmt.Errorf("extensions box init: %w", err)
	}
	extBox.SetMarginStart(10)
	extBox.SetMarginEnd(10)
	extBox.SetMarginTop(10)
	extBox.SetMarginBottom(10)

	// ListStore columns: Name, ID, Version, Source, Status, Error
	store, err := gtk.ListStoreNew(glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING)
	if err != nil {
		return nil, fmt.Errorf("ext list store init: %w", err)
	}
	d.extListStore = store

	tv, err := gtk.TreeViewNewWithModel(store)
	if err != nil {
		return nil, fmt.Errorf("ext tree view init: %w", err)
	}
	d.extTreeView = tv
	titles := []string{"Extension", "ID", "Version", "Source", "Status"}
	for i, title := range titles {
		renderer, rErr := gtk.CellRendererTextNew()
		if rErr != nil {
			return nil, fmt.Errorf("ext cell renderer init: %w", rErr)
		}
		col, cErr := gtk.TreeViewColumnNewWithAttribute(title, renderer, "text", i)
		if cErr != nil {
			return nil, fmt.Errorf("ext column %q init: %w", title, cErr)
		}
		col.SetResizable(true)
		tv.AppendColumn(col)
	}

	scroll, err := gtk.ScrolledWindowNew(nil, nil)
	if err != nil {
		return nil, fmt.Errorf("ext scroll init: %w", err)
	}
	scroll.SetPolicy(gtk.POLICY_AUTOMATIC, gtk.POLICY_AUTOMATIC)
	scroll.Add(tv)
	extBox.PackStart(scroll, true, true, 0)

	btnBox, err := gtk.BoxNew(gtk.ORIENTATION_HORIZONTAL, 8)
	if err != nil {
		return nil, fmt.Errorf("ext button box init: %w", err)
	}
	rescanBtn, err := gtk.ButtonNewWithLabel("Rescan")
	if err != nil {
		return nil, fmt.Errorf("rescan button init: %w", err)
	}
	rescanBtn.Connect("clicked", d.onRescanExtensions)
	d.extRescanBtn = rescanBtn

	openFolderBtn, err := gtk.ButtonNewWithLabel("Open Folder")
	if err != nil {
		return nil, fmt.Errorf("open folder button init: %w", err)
	}
	openFolderBtn.Connect("clicked", d.onOpenExtensionsFolder)

	installBtn, err := gtk.ButtonNewWithLabel("Install .aexext...")
	if err != nil {
		return nil, fmt.Errorf("install ext button init: %w", err)
	}
	installBtn.Connect("clicked", d.onInstallBundleClicked)
	d.extInstallBtn = installBtn

	catalogBtn, err := gtk.ButtonNewWithLabel("Store Catalog")
	if err != nil {
		return nil, fmt.Errorf("catalog ext button init: %w", err)
	}
	catalogBtn.Connect("clicked", d.onOpenCatalogClicked)
	d.extCatalogBtn = catalogBtn

	removeBtn, err := gtk.ButtonNewWithLabel("Remove")
	if err != nil {
		return nil, fmt.Errorf("remove ext button init: %w", err)
	}
	removeBtn.Connect("clicked", d.onRemoveExtensionSelected)
	d.extRemoveBtn = removeBtn

	enableBtn, err := gtk.ButtonNewWithLabel("Enable")
	if err != nil {
		return nil, fmt.Errorf("enable ext button init: %w", err)
	}
	enableBtn.Connect("clicked", d.onEnableExtensionSelected)
	d.extEnableBtn = enableBtn

	disableBtn, err := gtk.ButtonNewWithLabel("Disable")
	if err != nil {
		return nil, fmt.Errorf("disable ext button init: %w", err)
	}
	disableBtn.Connect("clicked", d.onDisableExtensionSelected)
	d.extDisableBtn = disableBtn

	btnBox.PackStart(rescanBtn, false, false, 0)
	btnBox.PackStart(installBtn, false, false, 0)
	btnBox.PackStart(catalogBtn, false, false, 0)
	btnBox.PackStart(openFolderBtn, false, false, 0)
	btnBox.PackEnd(disableBtn, false, false, 0)
	btnBox.PackEnd(enableBtn, false, false, 0)
	btnBox.PackEnd(removeBtn, false, false, 0)
	extBox.PackStart(btnBox, false, false, 0)

	fb, err := gtk.LabelNew("")
	if err != nil {
		return nil, fmt.Errorf("ext feedback label init: %w", err)
	}
	fb.SetXAlign(0)
	fb.SetLineWrap(true)
	d.extFeedbackLabel = fb
	extBox.PackStart(fb, false, false, 0)

	return extBox, nil
}

func (d *Desktop) setupColumns(tv *gtk.TreeView) error {
	titles := []string{"Device Name", "Device ID", "Status", "Active Transport"}
	for i, title := range titles {
		renderer, err := gtk.CellRendererTextNew()
		if err != nil {
			return fmt.Errorf("cell renderer init: %w", err)
		}
		col, err := gtk.TreeViewColumnNewWithAttribute(title, renderer, "text", i)
		if err != nil {
			return fmt.Errorf("tree column %q init: %w", title, err)
		}
		col.SetResizable(true)
		tv.AppendColumn(col)
	}
	return nil
}

func (d *Desktop) RefreshDevices() {
	if d.quitting.Load() || d.listStore == nil {
		return
	}

	glib.IdleAdd(func() bool {
		if d.quitting.Load() || d.listStore == nil {
			return false
		}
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
			_ = d.listStore.SetValue(iter, 0, sanitizeDisplayName(dev.Name))
			_ = d.listStore.SetValue(iter, 1, truncateID(dev.ID))
			_ = d.listStore.SetValue(iter, 2, status)
			_ = d.listStore.SetValue(iter, 3, transport)
			_ = d.listStore.SetValue(iter, 4, dev.ID)
		}

		if d.statusLabel != nil {
			connectedCount := len(activeSessions)
			if connectedCount > 0 {
				d.statusLabel.SetText(fmt.Sprintf("Status: Running | Active Connections: %d", connectedCount))
			} else {
				d.statusLabel.SetText("Status: Running | Waiting for Connection")
			}
		}

		return false
	})
}

func (d *Desktop) getSelectedDeviceID() string {
	if d.quitting.Load() || d.treeView == nil || d.listStore == nil {
		return ""
	}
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
	if d.quitting.Load() || d.feedbackLabel == nil {
		return
	}
	d.feedbackLabel.SetText(msg)
}

func (d *Desktop) onDisconnectSelected() {
	if d.quitting.Load() {
		return
	}
	id := d.getSelectedDeviceID()
	if id == "" {
		d.setFeedback("Select a device to disconnect.")
		return
	}
	if d.connMgr != nil {
		if err := d.connMgr.DisconnectSession(id); err != nil {
			d.setFeedback(fmt.Sprintf("Disconnect failed: %v", err))
		} else {
			d.setFeedback("Disconnected selected device.")
		}
		d.RefreshDevices()
	}
}

func (d *Desktop) onRemoveSelected() {
	if d.quitting.Load() {
		return
	}
	id := d.getSelectedDeviceID()
	if id == "" {
		d.setFeedback("Select a device to remove.")
		return
	}
	if d.connMgr != nil {
		if err := d.connMgr.RemoveDevice(id); err != nil {
			d.setFeedback(fmt.Sprintf("Remove failed: %v", err))
		} else {
			DismissPairingDialog(id)
			d.setFeedback("Removed selected device.")
		}
		d.RefreshDevices()
	}
}

func (d *Desktop) onConnectSelected() {
	if d.quitting.Load() {
		return
	}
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
			deviceName = sanitizeDisplayName(dev.Name)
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

	parentCtx := d.ctx
	if parentCtx == nil {
		parentCtx = context.Background()
	}

	go func() {
		ctx, cancel := context.WithTimeout(parentCtx, 10*time.Second)
		defer cancel()
		sess, err := d.connMgr.ConnectDevice(ctx, id, 3*time.Second)

		if err != nil {
			log.Printf("Connect to device %s (%s) failed: %v", deviceName, truncateID(id), err)
		} else if sess != nil {
			log.Printf("Connect to device %s (%s) succeeded via %s", deviceName, truncateID(id), sess.ActiveTransport)
		}

		if d.quitting.Load() {
			return
		}

		glib.IdleAdd(func() bool {
			d.connectMu.Lock()
			d.connectingID = ""
			d.connectMu.Unlock()

			if d.quitting.Load() {
				return false
			}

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
	if d.quitting.Load() {
		return
	}
	glib.IdleAdd(func() bool {
		if d.quitting.Load() || d.window == nil {
			return false
		}
		d.window.ShowAll()
		d.window.Present()
		return false
	})
}

func (d *Desktop) createTray(runtimeName string) {
	menu, err := gtk.MenuNew()
	if err != nil {
		log.Printf("Failed to create tray menu: %v", err)
		return
	}
	openItem, err := gtk.MenuItemNewWithLabel("Open GUI")
	if err != nil {
		log.Printf("Failed to create tray open item: %v", err)
		return
	}
	quitItem, err := gtk.MenuItemNewWithLabel("Quit")
	if err != nil {
		log.Printf("Failed to create tray quit item: %v", err)
		return
	}
	openItem.Connect("activate", d.Open)
	quitItem.Connect("activate", d.quit)
	menu.Append(openItem)
	menu.Append(quitItem)
	menu.ShowAll()
	// Retain trayMenu on Desktop so Go's GC cannot finalize the menu while AppIndicator holds its pointer.
	d.trayMenu = menu

	id := C.CString(runtimeName)
	defer C.free(unsafe.Pointer(id))
	var cThemePath *C.char
	if themePath := resolveTrayIconThemePath(runtimeName); themePath != "" {
		cThemePath = C.CString(themePath)
		defer C.free(unsafe.Pointer(cThemePath))
	}
	C.aexdeck_create(id, C.uintptr_t(menu.Native()), cThemePath)
}

func (d *Desktop) quit() {
	d.once.Do(func() {
		d.quitting.Store(true)
		if d.cancel != nil {
			d.cancel()
		}
		dismissAllPairingDialogsOnGTKThread()
		C.aexdeck_destroy()
		d.trayMenu = nil
		currentMu.Lock()
		win := d.window
		d.window = nil
		currentMu.Unlock()
		if win != nil {
			win.Destroy()
		}
		if d.onQuit != nil {
			d.onQuit()
		}
		gtk.MainQuit()
	})
}

// RefreshCurrent schedules a GTK thread-safe refresh.
func RefreshCurrent() {
	if d := getCurrent(); d != nil && !d.quitting.Load() {
		d.RefreshDevices()
	}
}

// RefreshExtensionsCurrent schedules a GTK thread-safe refresh of the Extensions tab.
func RefreshExtensionsCurrent() {
	if d := getCurrent(); d != nil && !d.quitting.Load() {
		d.RefreshExtensions()
	}
}

func formatExtStatus(status, errMsg string) string {
	switch status {
	case transport.ExtensionStatusRunning:
		return "Running"
	case transport.ExtensionStatusDisabled:
		return "Disabled"
	case transport.ExtensionStatusPendingApproval:
		return "Pending Approval"
	case transport.ExtensionStatusError:
		if cleanErr := extsdk.SanitizeText(errMsg, 120); cleanErr != "" {
			return "Error: " + cleanErr
		}
		return "Error"
	default:
		return extsdk.SanitizeText(status, 32)
	}
}

func (d *Desktop) RefreshExtensions() {
	if d.quitting.Load() || d.extListStore == nil {
		return
	}
	glib.IdleAdd(func() bool {
		if d.quitting.Load() || d.extListStore == nil {
			return false
		}
		prevID := d.getSelectedExtensionID()
		d.extListStore.Clear()
		if d.extMgr == nil {
			return false
		}
		var reselectIter *gtk.TreeIter
		for _, ext := range d.extMgr.List() {
			iter := d.extListStore.Append()
			cleanID := extsdk.SanitizeText(ext.ID, 64)
			cleanName := extsdk.SanitizeText(ext.Name, 80)
			if cleanName == "" {
				cleanName = cleanID
			}
			_ = d.extListStore.SetValue(iter, 0, cleanName)
			_ = d.extListStore.SetValue(iter, 1, cleanID)
			_ = d.extListStore.SetValue(iter, 2, extsdk.SanitizeText(ext.Version, 32))
			_ = d.extListStore.SetValue(iter, 3, extsdk.SanitizeText(ext.Source, 16))
			_ = d.extListStore.SetValue(iter, 4, formatExtStatus(ext.Status, ext.Error))
			_ = d.extListStore.SetValue(iter, 5, extsdk.SanitizeText(ext.Error, 200))
			if prevID != "" && cleanID == prevID {
				iterCopy := *iter
				reselectIter = &iterCopy
			}
		}
		if reselectIter != nil && d.extTreeView != nil {
			if sel, err := d.extTreeView.GetSelection(); err == nil && sel != nil {
				sel.SelectIter(reselectIter)
			}
		}
		return false
	})
}

func (d *Desktop) setExtButtonsSensitive(sensitive bool) {
	if d.quitting.Load() {
		return
	}
	glib.IdleAdd(func() bool {
		if d.quitting.Load() {
			return false
		}
		if d.extRescanBtn != nil {
			d.extRescanBtn.SetSensitive(sensitive)
		}
		if d.extInstallBtn != nil {
			d.extInstallBtn.SetSensitive(sensitive)
		}
		if d.extCatalogBtn != nil {
			d.extCatalogBtn.SetSensitive(sensitive)
		}
		if d.extRemoveBtn != nil {
			d.extRemoveBtn.SetSensitive(sensitive)
		}
		if d.extEnableBtn != nil {
			d.extEnableBtn.SetSensitive(sensitive)
		}
		if d.extDisableBtn != nil {
			d.extDisableBtn.SetSensitive(sensitive)
		}
		return false
	})
}

func (d *Desktop) runExtActionAsync(startMsg string, fn func() string) {
	if d.quitting.Load() || d.extMgr == nil {
		return
	}
	if !d.extActionBusy.CompareAndSwap(false, true) {
		return
	}
	d.setExtButtonsSensitive(false)
	d.setExtFeedback(startMsg)
	go func() {
		defer func() {
			d.extActionBusy.Store(false)
			d.setExtButtonsSensitive(true)
			d.RefreshExtensions()
		}()
		msg := fn()
		if msg != "" {
			d.setExtFeedback(msg)
		}
	}()
}

func (d *Desktop) getSelectedExtensionID() string {
	if d.quitting.Load() || d.extTreeView == nil || d.extListStore == nil {
		return ""
	}
	sel, err := d.extTreeView.GetSelection()
	if err != nil {
		return ""
	}
	_, iter, ok := sel.GetSelected()
	if !ok {
		return ""
	}
	val, err := d.extListStore.GetValue(iter, 1)
	if err != nil {
		return ""
	}
	id, err := val.GetString()
	if err != nil {
		return ""
	}
	return id
}

func (d *Desktop) setExtFeedback(msg string) {
	if d.quitting.Load() || d.extFeedbackLabel == nil {
		return
	}
	glib.IdleAdd(func() bool {
		if d.quitting.Load() || d.extFeedbackLabel == nil {
			return false
		}
		d.extFeedbackLabel.SetText(msg)
		return false
	})
}

func (d *Desktop) onRescanExtensions() {
	d.runExtActionAsync("Rescanning extensions...", func() string {
		d.extMgr.Rescan()
		if warnings := d.extMgr.ScanWarnings(); len(warnings) > 0 {
			return extsdk.SanitizeText("Rescanned with warning: "+warnings[0], 180)
		}
		return "Extensions rescanned."
	})
}

func (d *Desktop) onEnableExtensionSelected() {
	if d.quitting.Load() || d.extMgr == nil {
		return
	}
	id := d.getSelectedExtensionID()
	if id == "" {
		d.setExtFeedback("Select an extension to enable.")
		return
	}

	var target *extmanager.ExtensionRecord
	for _, rec := range d.extMgr.List() {
		if rec.ID == id {
			r := rec
			target = &r
			break
		}
	}

	enableNow := func() {
		d.runExtActionAsync(fmt.Sprintf("Enabling %s...", id), func() string {
			if err := d.extMgr.Enable(id); err != nil {
				return fmt.Sprintf("Enable failed: %v", err)
			}
			return fmt.Sprintf("Enabled %s.", id)
		})
	}

	if target != nil && target.Source == extmanager.SourceUser && target.Status == transport.ExtensionStatusPendingApproval {
		var flags gtk.DialogFlags
		if d.window != nil && d.window.IsVisible() {
			flags = gtk.DIALOG_MODAL | gtk.DIALOG_DESTROY_WITH_PARENT
		}
		dialog := gtk.MessageDialogNew(
			d.window,
			flags,
			gtk.MESSAGE_WARNING,
			gtk.BUTTONS_NONE,
			"Approve User Extension?",
		)
		if dialog == nil {
			return
		}
		actionsSummary := "none"
		if len(target.Actions) > 0 {
			actionsSummary = extsdk.SanitizeText(strings.Join(target.Actions, ", "), 200)
		}
		servicesSummary := "none"
		if len(target.HostServices) > 0 {
			servicesSummary = extsdk.SanitizeText(strings.Join(target.HostServices, ", "), 200)
		}
		shaShort := extsdk.SanitizeText(target.DirSHA256, 64)
		if shaShort == "" {
			shaShort = extsdk.SanitizeText(target.BinarySHA256, 64)
		}
		if len(shaShort) > 16 {
			shaShort = shaShort[:16] + "..."
		}
		dialog.FormatSecondaryText(
			"Extension: %s (%s) v%s\nRuntime: %s\nEntrypoint: %s\nTree SHA-256: %s\nActions: %s\nHost Services: %s\n\nOnly approve user extensions you trust.",
			extsdk.SanitizeText(target.Name, 80),
			extsdk.SanitizeText(target.ID, 64),
			extsdk.SanitizeText(target.Version, 32),
			extsdk.SanitizeText(target.Runtime, 16),
			extsdk.SanitizeText(target.BinaryPath, 200),
			shaShort,
			actionsSummary,
			servicesSummary,
		)
		_, _ = dialog.AddButton("Cancel", gtk.RESPONSE_CANCEL)
		_, _ = dialog.AddButton("Approve & Enable", gtk.RESPONSE_ACCEPT)
		dialog.Connect("response", func(_ *gtk.MessageDialog, response gtk.ResponseType) {
			dialog.Destroy()
			if response == gtk.RESPONSE_ACCEPT {
				enableNow()
			}
		})
		dialog.ShowAll()
		return
	}

	enableNow()
}

func (d *Desktop) onDisableExtensionSelected() {
	if d.quitting.Load() || d.extMgr == nil {
		return
	}
	id := d.getSelectedExtensionID()
	if id == "" {
		d.setExtFeedback("Select an extension to disable.")
		return
	}
	d.runExtActionAsync(fmt.Sprintf("Disabling %s...", id), func() string {
		if err := d.extMgr.Disable(id); err != nil {
			return fmt.Sprintf("Disable failed: %v", err)
		}
		return fmt.Sprintf("Disabled %s.", id)
	})
}

func (d *Desktop) onInstallBundleClicked() {
	if d.quitting.Load() || d.extMgr == nil || d.extActionBusy.Load() {
		return
	}
	dlg, err := gtk.FileChooserDialogNewWith2Buttons(
		"Install AEXDeck Extension Bundle (.aexext)",
		d.window,
		gtk.FILE_CHOOSER_ACTION_OPEN,
		"Cancel", gtk.RESPONSE_CANCEL,
		"Install", gtk.RESPONSE_ACCEPT,
	)
	if err != nil {
		d.setExtFeedback(fmt.Sprintf("File picker failed: %v", err))
		return
	}
	if filter, fErr := gtk.FileFilterNew(); fErr == nil {
		filter.SetName("AEXDeck Extension Bundles (*.aexext)")
		filter.AddPattern("*.aexext")
		dlg.AddFilter(filter)
	}
	dlg.Connect("response", func(_ *gtk.FileChooserDialog, resp gtk.ResponseType) {
		path := ""
		if resp == gtk.RESPONSE_ACCEPT {
			path = dlg.GetFilename()
		}
		dlg.Destroy()
		if path == "" {
			return
		}
		d.runExtActionAsync("Installing extension bundle...", func() string {
			res, err := d.extMgr.InstallBundle(path)
			if err != nil {
				return extsdk.SanitizeText(fmt.Sprintf("Install failed: %v", err), 180)
			}
			if res.Upgraded {
				return fmt.Sprintf("Upgraded %s to v%s (Pending Approval — select & click Enable).", res.ID, res.Version)
			}
			return fmt.Sprintf("Installed %s v%s (Pending Approval — select & click Enable).", res.ID, res.Version)
		})
	})
	dlg.ShowAll()
}

func (d *Desktop) onOpenCatalogClicked() {
	if d.quitting.Load() || d.extMgr == nil || !d.extActionBusy.CompareAndSwap(false, true) {
		return
	}
	d.setExtButtonsSensitive(false)
	d.setExtFeedback("Fetching official extension catalog...")
	parentCtx := d.ctx
	if parentCtx == nil {
		parentCtx = context.Background()
	}
	go func() {
		client := extmanager.NewOfficialRegistryClient()
		ctx, cancel := context.WithTimeout(parentCtx, 15*time.Second)
		defer cancel()
		idx, err := client.FetchCatalog(ctx)
		if err != nil {
			d.extActionBusy.Store(false)
			d.setExtButtonsSensitive(true)
			d.setExtFeedback(extsdk.SanitizeText(fmt.Sprintf("Catalog fetch failed: %v", err), 180))
			return
		}
		glib.IdleAdd(func() bool {
			d.extActionBusy.Store(false)
			d.setExtButtonsSensitive(true)
			if d.quitting.Load() {
				return false
			}
			if len(idx.Extensions) == 0 {
				d.setExtFeedback("Official catalog has no downloadable bundles yet. Use 'Install .aexext...' for local bundles.")
				return false
			}
			d.setExtFeedback("")
			d.showCatalogDialogOnGTKThread(client, idx.Extensions)
			return false
		})
	}()
}

func (d *Desktop) showCatalogDialogOnGTKThread(client *extmanager.RegistryClient, entries []extmanager.RegistryEntry) {
	dlg, err := gtk.DialogNew()
	if err != nil {
		return
	}
	dlg.SetTitle("Official AEXDeck Extension Catalog")
	if d.window != nil && d.window.IsVisible() {
		dlg.SetTransientFor(d.window)
		dlg.SetModal(true)
	}
	dlg.SetDefaultSize(580, 320)
	_, _ = dlg.AddButton("Close", gtk.RESPONSE_CANCEL)
	_, _ = dlg.AddButton("Install Selected", gtk.RESPONSE_ACCEPT)

	content, err := dlg.GetContentArea()
	if err != nil {
		dlg.Destroy()
		return
	}
	store, err := gtk.ListStoreNew(glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING, glib.TYPE_STRING)
	if err != nil {
		dlg.Destroy()
		return
	}
	for _, e := range entries {
		iter := store.Append()
		_ = store.SetValue(iter, 0, e.Name)
		_ = store.SetValue(iter, 1, e.ID)
		_ = store.SetValue(iter, 2, e.Version)
		_ = store.SetValue(iter, 3, e.Description)
	}
	tv, err := gtk.TreeViewNewWithModel(store)
	if err != nil {
		dlg.Destroy()
		return
	}
	for i, title := range []string{"Name", "ID", "Version", "Description"} {
		r, rErr := gtk.CellRendererTextNew()
		if rErr != nil {
			continue
		}
		if col, cErr := gtk.TreeViewColumnNewWithAttribute(title, r, "text", i); cErr == nil {
			col.SetResizable(true)
			tv.AppendColumn(col)
		}
	}
	sw, err := gtk.ScrolledWindowNew(nil, nil)
	if err == nil {
		sw.SetPolicy(gtk.POLICY_AUTOMATIC, gtk.POLICY_AUTOMATIC)
		sw.Add(tv)
		content.PackStart(sw, true, true, 6)
	}
	dlg.Connect("response", func(_ *gtk.Dialog, resp gtk.ResponseType) {
		var selected *extmanager.RegistryEntry
		if resp == gtk.RESPONSE_ACCEPT {
			if sel, sErr := tv.GetSelection(); sErr == nil && sel != nil {
				if _, iter, ok := sel.GetSelected(); ok {
					if val, vErr := store.GetValue(iter, 1); vErr == nil {
						if id, gErr := val.GetString(); gErr == nil {
							for i := range entries {
								if entries[i].ID == id {
									e := entries[i]
									selected = &e
									break
								}
							}
						}
					}
				}
			}
		}
		dlg.Destroy()
		if selected == nil {
			return
		}
		parentCtx := d.ctx
		if parentCtx == nil {
			parentCtx = context.Background()
		}
		d.runExtActionAsync(fmt.Sprintf("Downloading %s v%s...", selected.ID, selected.Version), func() string {
			ctx, cancel := context.WithTimeout(parentCtx, 30*time.Second)
			defer cancel()
			res, err := d.extMgr.InstallFromRegistry(ctx, client, *selected)
			if err != nil {
				return extsdk.SanitizeText(fmt.Sprintf("Install failed: %v", err), 180)
			}
			return fmt.Sprintf("Installed %s v%s (Pending Approval — select & click Enable).", res.ID, res.Version)
		})
	})
	dlg.ShowAll()
}

func (d *Desktop) onRemoveExtensionSelected() {
	if d.quitting.Load() || d.extMgr == nil || d.extActionBusy.Load() {
		return
	}
	id := d.getSelectedExtensionID()
	if id == "" {
		d.setExtFeedback("Select a user extension to remove.")
		return
	}
	var isUser bool
	for _, rec := range d.extMgr.List() {
		if rec.ID == id {
			isUser = rec.Source == extmanager.SourceUser
			break
		}
	}
	if !isUser {
		d.setExtFeedback("System extensions are managed via apt (sudo apt remove aexdeck-ext-" + id + ").")
		return
	}
	var flags gtk.DialogFlags
	if d.window != nil && d.window.IsVisible() {
		flags = gtk.DIALOG_MODAL | gtk.DIALOG_DESTROY_WITH_PARENT
	}
	dlg := gtk.MessageDialogNew(d.window, flags, gtk.MESSAGE_QUESTION, gtk.BUTTONS_NONE, "Remove User Extension?")
	if dlg == nil {
		return
	}
	dlg.FormatSecondaryText("Stop and remove user extension %q from your local extensions folder?", extsdk.SanitizeText(id, 64))
	_, _ = dlg.AddButton("Cancel", gtk.RESPONSE_CANCEL)
	_, _ = dlg.AddButton("Remove", gtk.RESPONSE_ACCEPT)
	dlg.Connect("response", func(_ *gtk.MessageDialog, resp gtk.ResponseType) {
		dlg.Destroy()
		if resp != gtk.RESPONSE_ACCEPT {
			return
		}
		d.runExtActionAsync(fmt.Sprintf("Removing %s...", id), func() string {
			if err := d.extMgr.UninstallUser(id); err != nil {
				return extsdk.SanitizeText(fmt.Sprintf("Remove failed: %v", err), 180)
			}
			return fmt.Sprintf("Removed %s.", id)
		})
	})
	dlg.ShowAll()
}

func (d *Desktop) onOpenExtensionsFolder() {
	if d.quitting.Load() || d.extMgr == nil {
		return
	}
	userDir := d.extMgr.UserDir()
	if userDir == "" {
		return
	}
	parentCtx := d.ctx
	if parentCtx == nil {
		parentCtx = context.Background()
	}
	go func() {
		if err := os.MkdirAll(userDir, 0700); err != nil {
			d.setExtFeedback(fmt.Sprintf("Create folder failed: %v", err))
			return
		}
		_ = os.Chmod(userDir, 0700)
		ctx, cancel := context.WithTimeout(parentCtx, 5*time.Second)
		defer cancel()
		if err := exec.CommandContext(ctx, "gio", "open", "--", userDir).Run(); err != nil { //nolint:gosec // G204: local user extensions directory, discrete argv with --
			d.setExtFeedback(fmt.Sprintf("Open folder failed: %v", err))
		}
	}()
}
