package desktop

/*
#cgo pkg-config: ayatana-appindicator3-0.1
#include <stdint.h>
#include <libayatana-appindicator/app-indicator.h>
static AppIndicator* ucp_indicator;
static void ucp_set_menu(AppIndicator *indicator, uintptr_t menu) {
	app_indicator_set_menu(indicator, GTK_MENU((void*)menu));
}
static void ucp_create(const char *id, uintptr_t menu) {
	ucp_indicator = app_indicator_new(id, "applications-system", APP_INDICATOR_CATEGORY_APPLICATION_STATUS);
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
	"sync"
	"unsafe"

	"github.com/gotk3/gotk3/glib"
	"github.com/gotk3/gotk3/gtk"
)

type Desktop struct {
	window *gtk.Window
	onQuit func()
	once sync.Once
}

var current *Desktop

func OpenCurrent() {
	if current != nil {
		current.Open()
	}
}

func Run(runtimeName string, onQuit func()) {
	gtk.Init(nil)
	d := &Desktop{onQuit: onQuit}
	current = d

	d.createWindow()
	d.createTray(runtimeName)
	d.window.Connect("delete-event", func() bool {
		d.window.Hide()
		return true
	})
	gtk.Main()
}

func (d *Desktop) createWindow() {
	window, err := gtk.WindowNew(gtk.WINDOW_TOPLEVEL)
	if err != nil { return }
	window.SetTitle("Ubuntu Control Panel")
	window.SetDefaultSize(640, 480)
	d.window = window
}

func (d *Desktop) Open() {
	if d.window == nil { return }
	glib.IdleAdd(func() bool {
		d.window.ShowAll()
		d.window.Present()
		return false
	})
}

func (d *Desktop) createTray(runtimeName string) {
	menu, err := gtk.MenuNew()
	if err != nil { return }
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
		if d.window != nil { d.window.Destroy() }
		d.onQuit()
		glib.IdleAdd(func() bool { gtk.MainQuit(); return false })
	})
}
