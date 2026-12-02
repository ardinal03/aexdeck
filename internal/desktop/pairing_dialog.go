package desktop

import (
	"github.com/gotk3/gotk3/glib"
	"github.com/gotk3/gotk3/gtk"
)

// ShowPairingDialog displays a GTK modal dialog requesting user consent to pair a new device.
func ShowPairingDialog(parent *gtk.Window, deviceName, deviceID string, onApprove func(), onReject func()) {
	glib.IdleAdd(func() bool {
		dialog := gtk.MessageDialogNew(
			parent,
			gtk.DIALOG_MODAL|gtk.DIALOG_DESTROY_WITH_PARENT,
			gtk.MESSAGE_QUESTION,
			gtk.BUTTONS_NONE,
			"Incoming Connection Request",
		)
		dialog.SetTitle("Device Pairing Request")
		dialog.FormatSecondaryText("Device '%s' (ID: %s...) is requesting connection.\nDo you want to trust and allow this device?", deviceName, truncateID(deviceID))

		dialog.AddButton("Reject", gtk.RESPONSE_REJECT)
		dialog.AddButton("Approve Device", gtk.RESPONSE_ACCEPT)

		dialog.Connect("response", func(d *gtk.MessageDialog, responseId gtk.ResponseType) {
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

		dialog.ShowAll()
		dialog.Present()
		return false
	})
}

func truncateID(id string) string {
	if len(id) > 12 {
		return id[:12]
	}
	return id
}
