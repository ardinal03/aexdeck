package desktop

import (
	_ "embed"
	"os"
	"path/filepath"
	"strings"
)

const (
	// AppIconName is the unified freedesktop / AppIndicator icon identifier.
	AppIconName          = "ubuntu-control-panel"
	systemHicolorSVGPath = "/usr/share/icons/hicolor/scalable/apps/ubuntu-control-panel.svg"
)

var (
	//go:embed assets/ubuntu-control-panel.svg
	embeddedIconSVG []byte

	//go:embed assets/ubuntu-control-panel-128.png
	embeddedIconPNG []byte
)

// resolveTrayIconThemePath returns an empty string when the system hicolor icon
// is already installed (e.g. via .deb), or materializes embedded icons into a
// user-private 0700 cache directory for uninstalled dev builds.
func resolveTrayIconThemePath(runtimeName string) string {
	if info, err := os.Stat(systemHicolorSVGPath); err == nil && !info.IsDir() {
		return ""
	}
	cacheBase, err := os.UserCacheDir()
	if err != nil || strings.TrimSpace(cacheBase) == "" {
		return ""
	}
	dir, err := prepareFallbackTrayIconDir(cacheBase, runtimeName)
	if err != nil {
		return ""
	}
	return dir
}

func prepareFallbackTrayIconDir(cacheBase, runtimeName string) (string, error) {
	safeName := sanitizeRuntimeDirName(runtimeName)
	appDir := filepath.Join(cacheBase, safeName)
	iconDir := filepath.Join(appDir, "icons")
	if err := os.MkdirAll(iconDir, 0o700); err != nil {
		return "", err
	}
	if err := os.Chmod(appDir, 0o700); err != nil {
		return "", err
	}
	if err := os.Chmod(iconDir, 0o700); err != nil {
		return "", err
	}

	svgPath := filepath.Join(iconDir, AppIconName+".svg")
	if err := os.WriteFile(svgPath, embeddedIconSVG, 0o600); err != nil {
		return "", err
	}
	pngPath := filepath.Join(iconDir, AppIconName+".png")
	if err := os.WriteFile(pngPath, embeddedIconPNG, 0o600); err != nil {
		return "", err
	}
	return iconDir, nil
}

func sanitizeRuntimeDirName(runtimeName string) string {
	trimmed := strings.TrimSpace(runtimeName)
	if trimmed == "" {
		return AppIconName
	}
	var b strings.Builder
	for _, r := range trimmed {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '-' || r == '_' {
			b.WriteRune(r)
		}
	}
	if b.Len() == 0 {
		return AppIconName
	}
	return b.String()
}
