package main

import (
	"fmt"
	"log"
	"net/url"
	"os/exec"
	"path/filepath"
	"ubuntu-control-panel/backend/internal/auth"
	"ubuntu-control-panel/backend/internal/config"
	"ubuntu-control-panel/backend/internal/macro"
	"ubuntu-control-panel/backend/internal/tlsconfig"
)

func main() {
	cfg, err := config.LoadConfig()
	if err != nil {
		log.Fatalf("Failed to load config: %v", err)
	}

	cfgDir, err := config.GetStateDir()
	if err != nil {
		log.Fatalf("Failed to get state dir: %v", err)
	}

	tlsDir := filepath.Join(cfgDir, "tls")
	_, _, fingerprint, err := tlsconfig.EnsureCertificate(tlsDir)
	if err != nil {
		log.Fatalf("Failed to resolve TLS certificate: %v", err)
	}

	port := cfg.ServerPort
	if port == 0 {
		port = 8080
	}

	nonce, _ := auth.GenerateNonce()
	escapedFp := url.QueryEscape(fingerprint)
	qrURI := fmt.Sprintf("ucp://pair/v1?host=127.0.0.1&port=%d&pin=%s&fp=%s&expires=%d&nonce=%s",
		port, cfg.PairingPIN, escapedFp, cfg.PinExpiresAt, nonce)

	mm := macro.NewMacroManager()
	macros := mm.ListMacros()

	msg := fmt.Sprintf("=== Ubuntu Control Panel Desktop Bridge ===\n\n"+
		"Agent HTTPS Port: %d\n"+
		"Pairing PIN: %s\n"+
		"TLS Fingerprint: %s\n\n"+
		"QR Code Pairing URI:\n%s\n\n"+
		"Active Macros (%d registered):\n", port, cfg.PairingPIN, fingerprint, qrURI, len(macros))

	for _, m := range macros {
		msg += fmt.Sprintf("  • %s %s (%s)\n", m.Icon, m.Name, m.Description)
	}

	if commandExists("zenity") {
		_ = exec.Command("zenity", "--info", "--title=Ubuntu Control Panel Bridge", "--text="+msg).Run()
	} else if commandExists("kdialog") {
		_ = exec.Command("kdialog", "--msgbox", msg, "--title", "Ubuntu Control Panel Bridge").Run()
	} else {
		fmt.Println(msg)
	}
}

func commandExists(cmd string) bool {
	_, err := exec.LookPath(cmd)
	return err == nil
}
