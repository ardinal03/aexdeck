package main

import (
	"fmt"
	"io"
	"strings"

	"aexdeck/internal/config"
	"aexdeck/internal/extmanager"
	"aexdeck/internal/extsdk"
	"aexdeck/internal/singleinstance"
	"aexdeck/internal/transport"
)

func runExtCommand(w io.Writer, cfg config.Config, args []string) int {
	if len(args) == 0 {
		printExtUsage(w)
		return 1
	}

	sysDir := extmanager.DefaultSystemDir(cfg.Development)
	userDir := extmanager.DefaultUserDir(cfg.DataDir)
	prefs, err := extmanager.NewPrefStore(cfg.ConfigDir)
	if err != nil {
		fmt.Fprintf(w, "Error loading extensions config: %v\n", err)
		return 1
	}
	discovered, scanWarnings := extmanager.ScanDirsWithWarnings(sysDir, userDir, cfg.Development)
	byID := make(map[string]extmanager.DiscoveredExtension, len(discovered))
	for _, d := range discovered {
		byID[d.Manifest.ID] = d
	}

	sub := args[0]
	switch sub {
	case "list", "ls":
		if len(discovered) == 0 {
			fmt.Fprintln(w, "No extensions installed.")
			fmt.Fprintf(w, "System dir: %s\nUser dir:   %s\n", sysDir, userDir)
		} else {
			fmt.Fprintf(w, "%-16s %-22s %-10s %-8s %s\n", "ID", "NAME", "VERSION", "SOURCE", "STATE")
			for _, d := range discovered {
				state := computeStaticExtState(d, prefs)
				fmt.Fprintf(w, "%-16s %-22s %-10s %-8s %s\n",
					extsdk.SanitizeText(d.Manifest.ID, 64),
					extsdk.SanitizeText(d.Manifest.Name, 80),
					extsdk.SanitizeText(d.Manifest.Version, 32),
					extsdk.SanitizeText(d.Source, 16),
					extsdk.SanitizeText(state, 200),
				)
			}
		}
		for _, warn := range scanWarnings {
			fmt.Fprintf(w, "Warning: %s\n", extsdk.SanitizeText(warn, 240))
		}
		return 0

	case "enable":
		if len(args) < 2 {
			fmt.Fprintln(w, "Usage: aexdeck ext enable <id>")
			return 1
		}
		id := strings.TrimSpace(args[1])
		d, ok := byID[id]
		if !ok {
			fmt.Fprintf(w, "Extension %q not found.\n", id)
			return 1
		}
		if d.ValidationErr != "" {
			fmt.Fprintf(w, "Extension %q failed validation: %s\n", id, extsdk.SanitizeText(d.ValidationErr, 200))
			return 1
		}
		approvedDigest := ""
		if d.Source == extmanager.SourceUser {
			approvedDigest = d.ApprovalDigest
		}
		if err := prefs.Set(id, true, approvedDigest); err != nil {
			fmt.Fprintf(w, "Failed to save preference: %v\n", err)
			return 1
		}
		if singleinstance.TryReloadExtensions(cfg.ConfigDir, cfg.RuntimeName) {
			fmt.Fprintf(w, "Enabled extension %q (running daemon notified).\n", id)
		} else {
			fmt.Fprintf(w, "Enabled extension %q.\n", id)
		}
		return 0

	case "disable":
		if len(args) < 2 {
			fmt.Fprintln(w, "Usage: aexdeck ext disable <id>")
			return 1
		}
		id := strings.TrimSpace(args[1])
		if _, ok := byID[id]; !ok {
			fmt.Fprintf(w, "Extension %q not found.\n", id)
			return 1
		}
		if err := prefs.Set(id, false, ""); err != nil {
			fmt.Fprintf(w, "Failed to save preference: %v\n", err)
			return 1
		}
		if singleinstance.TryReloadExtensions(cfg.ConfigDir, cfg.RuntimeName) {
			fmt.Fprintf(w, "Disabled extension %q (running daemon notified).\n", id)
		} else {
			fmt.Fprintf(w, "Disabled extension %q.\n", id)
		}
		return 0

	case "info":
		if len(args) < 2 {
			fmt.Fprintln(w, "Usage: aexdeck ext info <id>")
			return 1
		}
		id := strings.TrimSpace(args[1])
		d, ok := byID[id]
		if !ok {
			fmt.Fprintf(w, "Extension %q not found.\n", id)
			return 1
		}
		fmt.Fprintf(w, "ID:          %s\n", extsdk.SanitizeText(d.Manifest.ID, 64))
		fmt.Fprintf(w, "Name:        %s\n", extsdk.SanitizeText(d.Manifest.Name, 80))
		fmt.Fprintf(w, "Version:     %s\n", extsdk.SanitizeText(d.Manifest.Version, 32))
		fmt.Fprintf(w, "Source:      %s\n", extsdk.SanitizeText(d.Source, 16))
		fmt.Fprintf(w, "State:       %s\n", extsdk.SanitizeText(computeStaticExtState(d, prefs), 200))
		fmt.Fprintf(w, "Directory:   %s\n", extsdk.SanitizeText(d.Dir, 256))
		fmt.Fprintf(w, "Binary:      %s\n", extsdk.SanitizeText(d.BinaryPath, 256))
		fmt.Fprintf(w, "SHA-256:     %s\n", extsdk.SanitizeText(d.BinarySHA256, 128))
		if len(d.Manifest.Actions) > 0 {
			fmt.Fprintf(w, "Actions:     %s\n", extsdk.SanitizeText(strings.Join(d.Manifest.Actions, ", "), 512))
		}
		if len(d.Manifest.StateTypes) > 0 {
			fmt.Fprintf(w, "State Types: %s\n", extsdk.SanitizeText(strings.Join(d.Manifest.StateTypes, ", "), 512))
		}
		if d.Manifest.DoctorHint != "" {
			fmt.Fprintf(w, "Hint:        %s\n", extsdk.SanitizeText(d.Manifest.DoctorHint, 256))
		}
		if d.ValidationErr != "" {
			fmt.Fprintf(w, "Error:       %s\n", extsdk.SanitizeText(d.ValidationErr, 200))
		}
		return 0

	default:
		printExtUsage(w)
		return 1
	}
}

func computeStaticExtState(d extmanager.DiscoveredExtension, prefs *extmanager.PrefStore) string {
	if d.ValidationErr != "" {
		return transport.ExtensionStatusError + " (" + d.ValidationErr + ")"
	}
	pref, hasPref := prefs.Get(d.Manifest.ID)
	if d.Source == extmanager.SourceUser {
		if hasPref && pref.Enabled != nil && !*pref.Enabled {
			return transport.ExtensionStatusDisabled
		}
		if !hasPref || pref.Enabled == nil || !*pref.Enabled || pref.ApprovedSHA256 != d.ApprovalDigest {
			return transport.ExtensionStatusPendingApproval
		}
		return "enabled"
	}
	if hasPref && pref.Enabled != nil && !*pref.Enabled {
		return transport.ExtensionStatusDisabled
	}
	return "enabled"
}

func printExtUsage(w io.Writer) {
	fmt.Fprintln(w, "Usage:")
	fmt.Fprintln(w, "  aexdeck ext list             List installed extensions")
	fmt.Fprintln(w, "  aexdeck ext enable <id>      Enable (and approve user) extension")
	fmt.Fprintln(w, "  aexdeck ext disable <id>     Disable extension")
	fmt.Fprintln(w, "  aexdeck ext info <id>        Show extension manifest and status")
}
