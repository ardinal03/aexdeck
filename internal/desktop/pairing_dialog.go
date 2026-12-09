package desktop

import (
	"strings"
	"sync"
	"unicode"

	"github.com/gotk3/gotk3/glib"
	"github.com/gotk3/gotk3/gtk"
)

const maxDisplayDeviceNameRunes = 128

type activePairingDialog struct {
	dialog    *gtk.MessageDialog
	dismissed bool
}

var (
	pairingDialogsMu   sync.Mutex
	openPairingDialogs = make(map[string]*activePairingDialog)
)

// ShowPairingDialog displays a GTK modal dialog requesting user consent to pair a new device.
func ShowPairingDialog(parent *gtk.Window, deviceName, deviceID string, onApprove func(), onReject func()) {
	safeName := sanitizeDisplayName(deviceName)
	safeID := sanitizeDisplayName(truncateID(deviceID))

	glib.IdleAdd(func() bool {
		// Resolve the parent window on the GTK main thread and abort if shutting down.
		d := getCurrent()
		if d != nil && d.quitting.Load() {
			return false
		}
		effectiveParent := parent
		if d != nil && d.window != nil {
			effectiveParent = d.window
		}
		// If the main window is hidden in the tray, attaching a modal dialog to it
		// can hide or bury the pairing prompt on GNOME/Wayland.
		var dialogFlags gtk.DialogFlags
		if effectiveParent != nil && !effectiveParent.IsVisible() {
			effectiveParent = nil
		}
		if effectiveParent != nil {
			dialogFlags = gtk.DIALOG_MODAL | gtk.DIALOG_DESTROY_WITH_PARENT
		}

		// Close any superseded pairing dialog for this deviceID without firing stale callbacks.
		dismissPairingDialogOnGTKThread(deviceID)

		dialog := gtk.MessageDialogNew(
			effectiveParent,
			dialogFlags,
			gtk.MESSAGE_QUESTION,
			gtk.BUTTONS_NONE,
			"Incoming Connection Request",
		)
		if dialog == nil {
			return false
		}
		dialog.SetTitle("Device Pairing Request")
		dialog.FormatSecondaryText("Device '%s' (ID: %s...) is requesting connection.\nDo you want to trust and allow this device?", safeName, safeID)

		_, _ = dialog.AddButton("Reject", gtk.RESPONSE_REJECT)
		_, _ = dialog.AddButton("Approve Device", gtk.RESPONSE_ACCEPT)

		entry := &activePairingDialog{dialog: dialog}
		pairingDialogsMu.Lock()
		openPairingDialogs[deviceID] = entry
		pairingDialogsMu.Unlock()

		dialog.Connect("response", func(_ *gtk.MessageDialog, responseId gtk.ResponseType) {
			pairingDialogsMu.Lock()
			if entry.dismissed {
				pairingDialogsMu.Unlock()
				return
			}
			entry.dismissed = true
			if openPairingDialogs[deviceID] == entry {
				delete(openPairingDialogs, deviceID)
			}
			pairingDialogsMu.Unlock()

			dialog.Destroy()
			if responseId == gtk.RESPONSE_ACCEPT {
				if onApprove != nil {
					onApprove()
				}
			} else {
				if onReject != nil {
					onReject()
				}
			}
		})

		dialog.SetKeepAbove(true)
		dialog.SetUrgencyHint(true)
		dialog.ShowAll()
		dialog.Present()
		return false
	})
}

// DismissPairingDialog closes an open pairing dialog for deviceID (if any) on the GTK main thread.
func DismissPairingDialog(deviceID string) {
	if deviceID == "" {
		return
	}
	glib.IdleAdd(func() bool {
		dismissPairingDialogOnGTKThread(deviceID)
		return false
	})
}

func dismissPairingDialogOnGTKThread(deviceID string) {
	pairingDialogsMu.Lock()
	entry, ok := openPairingDialogs[deviceID]
	if ok {
		entry.dismissed = true
		delete(openPairingDialogs, deviceID)
	}
	pairingDialogsMu.Unlock()
	if ok && entry != nil && entry.dialog != nil {
		entry.dialog.Destroy()
	}
}

func dismissAllPairingDialogsOnGTKThread() {
	pairingDialogsMu.Lock()
	entries := make([]*activePairingDialog, 0, len(openPairingDialogs))
	for id, entry := range openPairingDialogs {
		entry.dismissed = true
		entries = append(entries, entry)
		delete(openPairingDialogs, id)
	}
	pairingDialogsMu.Unlock()

	for _, entry := range entries {
		if entry != nil && entry.dialog != nil {
			entry.dialog.Destroy()
		}
	}
}

func sanitizeDisplayName(name string) string {
	var b strings.Builder
	b.Grow(len(name))
	count := 0
	for _, r := range name {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			continue
		}
		if count >= maxDisplayDeviceNameRunes {
			break
		}
		b.WriteRune(r)
		count++
	}
	cleaned := strings.TrimSpace(b.String())
	if cleaned == "" {
		return "Unknown Device"
	}
	return cleaned
}

func truncateID(id string) string {
	if len(id) > 12 {
		return id[:12]
	}
	return id
}
