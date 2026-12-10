package service

/*
#cgo pkg-config: gdk-pixbuf-2.0
#include <stdlib.h>
#include <gdk-pixbuf/gdk-pixbuf.h>

static int aexdeck_rasterize_icon_png(
	const char *path,
	int max_size,
	char **out_buf,
	size_t *out_len,
	char **out_err
) {
	GError *err = NULL;
	GdkPixbuf *pixbuf = gdk_pixbuf_new_from_file_at_scale(path, max_size, max_size, TRUE, &err);
	if (!pixbuf) {
		if (err) {
			*out_err = g_strdup(err->message);
			g_error_free(err);
		}
		return -1;
	}

	gchar *buf = NULL;
	gsize len = 0;
	const char *option_keys[] = { "compression", NULL };
	const char *option_vals[] = { "6", NULL };

	gboolean ok = gdk_pixbuf_save_to_bufferv(
		pixbuf,
		&buf,
		&len,
		"png",
		(char **)option_keys,
		(char **)option_vals,
		&err
	);
	g_object_unref(pixbuf);

	if (!ok) {
		if (err) {
			*out_err = g_strdup(err->message);
			g_error_free(err);
		}
		if (buf) {
			g_free(buf);
		}
		return -2;
	}

	*out_buf = (char *)buf;
	*out_len = (size_t)len;
	return 0;
}
*/
import "C"

import (
	"fmt"
	"unsafe"
)

func rasterizeIconFileToPNG(path string, maxSize int) ([]byte, error) {
	if err := validateIconInputFile(path); err != nil {
		return nil, fmt.Errorf("invalid icon input: %w", err)
	}
	if maxSize <= 0 {
		maxSize = appIconTargetSize
	}

	cPath := C.CString(path)
	defer C.free(unsafe.Pointer(cPath))

	var outBuf *C.char
	var outLen C.size_t
	var outErr *C.char

	rc := C.aexdeck_rasterize_icon_png(cPath, C.int(maxSize), &outBuf, &outLen, &outErr)
	if outErr != nil {
		defer C.g_free(C.gpointer(outErr))
	}
	if outBuf != nil {
		defer C.g_free(C.gpointer(outBuf))
	}
	if rc != 0 {
		if outErr != nil {
			return nil, fmt.Errorf("gdk-pixbuf failed (%d): %s", int(rc), C.GoString(outErr))
		}
		return nil, fmt.Errorf("gdk-pixbuf failed (%d)", int(rc))
	}
	if outBuf == nil || outLen == 0 {
		return nil, fmt.Errorf("gdk-pixbuf returned empty PNG buffer")
	}
	if outLen > C.size_t(appIconMaxCGOOutBytes) {
		return nil, fmt.Errorf("gdk-pixbuf output exceeds safe bound (%d bytes)", uint64(outLen))
	}

	return C.GoBytes(unsafe.Pointer(outBuf), C.int(outLen)), nil
}
