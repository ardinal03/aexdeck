package service

import (
	"context"
	"errors"
	"reflect"
	"strings"
	"testing"
)

const sampleDDCUtilDetectOutput = `Invalid display
   I2C bus:  /dev/i2c-2
   DRM connector:           card2-eDP-1
   EDID synopsis:
      Mfg id:               BOE - BOE
      Model:                0x0900
      Serial number:        
   DDC communication failed

Display 1
   I2C bus:  /dev/i2c-5
   DRM connector:           card1-DP-1
   EDID synopsis:
      Mfg id:               MSI - Microstep
      Model:                MSI MD241P
      Product code:         15688  (0x3d48)
      Serial number:        PA5H011600346
   VCP version:         2.2

Display 2
   I2C bus:  /dev/i2c-7
   DRM connector:           card1-HDMI-A-1
   EDID synopsis:
      Mfg id:               DEL - Dell Inc.
      Model:                DELL U2720Q
      Serial number:        ABC12345
   VCP version:         2.1
`

func TestParseDDCUtilDetect(t *testing.T) {
	parsed := parseDDCUtilDetect(sampleDDCUtilDetectOutput)
	if len(parsed) != 3 {
		t.Fatalf("expected 3 entries (1 invalid + 2 valid), got %d: %+v", len(parsed), parsed)
	}
	if !parsed[0].Invalid {
		t.Fatalf("expected entry 0 to be Invalid, got %+v", parsed[0])
	}
	if parsed[1].DisplayNumber != 1 || parsed[1].I2CBus != 5 || parsed[1].DRMConnector != "DP-1" || parsed[1].Model != "MSI MD241P" || parsed[1].Serial != "PA5H011600346" {
		t.Fatalf("unexpected entry 1: %+v", parsed[1])
	}
	if parsed[2].DisplayNumber != 2 || parsed[2].I2CBus != 7 || parsed[2].DRMConnector != "HDMI-A-1" || parsed[2].Model != "DELL U2720Q" || parsed[2].Serial != "ABC12345" {
		t.Fatalf("unexpected entry 2: %+v", parsed[2])
	}
}

func TestParseDDCUtilGetVCP10(t *testing.T) {
	cur, maxVal, ok := parseDDCUtilGetVCP10("VCP 10 C 60 100\n")
	if !ok || cur != 60 || maxVal != 100 {
		t.Fatalf("expected brief 60/100, got cur=%d max=%d ok=%v", cur, maxVal, ok)
	}

	cur, maxVal, ok = parseDDCUtilGetVCP10("VCP 10 C 128 255")
	if !ok || cur != 128 || maxVal != 255 {
		t.Fatalf("expected brief 128/255, got cur=%d max=%d ok=%v", cur, maxVal, ok)
	}

	cur, maxVal, ok = parseDDCUtilGetVCP10("VCP code 0x10 (Brightness): current value = 45, max value = 100")
	if !ok || cur != 45 || maxVal != 100 {
		t.Fatalf("expected verbose 45/100, got cur=%d max=%d ok=%v", cur, maxVal, ok)
	}

	if _, _, ok = parseDDCUtilGetVCP10("Unsupported feature code: 0x10"); ok {
		t.Fatalf("expected unsupported feature output to fail parse")
	}
}

func TestCorrelateExternalMonitorsPriority(t *testing.T) {
	// Two identical monitor models differentiated by connector and serial.
	monitors := []MonitorDescriptor{
		{Connector: "DP-1", Product: "MSI MD241P", Serial: "SER-A", Active: true},
		{Connector: "DP-2", Product: "MSI MD241P", Serial: "SER-B", Active: true},
	}
	detected := []ddcDetectedDisplay{
		{DisplayNumber: 1, I2CBus: 8, HasBus: true, DRMConnector: "DP-2", Model: "MSI MD241P", Serial: "SER-B"},
		{DisplayNumber: 2, I2CBus: 5, HasBus: true, DRMConnector: "DP-1", Model: "MSI MD241P", Serial: "SER-A"},
	}

	matched := correlateExternalMonitors(monitors, detected)
	if matched[0].I2CBus != 5 || matched[1].I2CBus != 8 {
		t.Fatalf("expected connector-exact correlation (DP-1->bus5, DP-2->bus8), got %+v", matched)
	}

	// Without DRM connectors, serial matching must still disambiguate identical models.
	detectedNoConn := []ddcDetectedDisplay{
		{DisplayNumber: 1, I2CBus: 8, HasBus: true, Model: "MSI MD241P", Serial: "SER-B"},
		{DisplayNumber: 2, I2CBus: 5, HasBus: true, Model: "MSI MD241P", Serial: "SER-A"},
	}
	matchedSerial := correlateExternalMonitors(monitors, detectedNoConn)
	if matchedSerial[0].I2CBus != 5 || matchedSerial[1].I2CBus != 8 {
		t.Fatalf("expected serial correlation (SER-A->bus5, SER-B->bus8), got %+v", matchedSerial)
	}
}

func TestDDCUtilBackendDiagnostics(t *testing.T) {
	monitors := []MonitorDescriptor{
		{Connector: "DP-1", Product: "MSI MD241P", Serial: "PA5H011600346", Active: true},
	}

	t.Run("ddcutil missing", func(t *testing.T) {
		b := NewDDCUtilBackend()
		b.lookPath = func(string) (string, error) { return "", errors.New("not found") }
		res, err := b.DetectExternal(context.Background(), monitors)
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if len(res) != 1 || res[0].Available || res[0].UnavailableReason != DisplayUnavailableDDCUtilMissing {
			t.Fatalf("expected ddcutil_missing, got %+v", res)
		}
	})

	t.Run("i2c permission denied", func(t *testing.T) {
		b := NewDDCUtilBackend()
		b.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
		b.checkI2CAccess = func() (bool, bool) { return true, false }
		res, err := b.DetectExternal(context.Background(), monitors)
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if len(res) != 1 || res[0].Available || res[0].UnavailableReason != DisplayUnavailableI2CPermission {
			t.Fatalf("expected i2c_permission_denied, got %+v", res)
		}
	})

	t.Run("ddc unsupported", func(t *testing.T) {
		b := NewDDCUtilBackend()
		b.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
		b.checkI2CAccess = func() (bool, bool) { return true, true }
		b.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return []byte("No displays found\n"), nil
		}
		res, err := b.DetectExternal(context.Background(), monitors)
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if len(res) != 1 || res[0].Available || res[0].UnavailableReason != DisplayUnavailableDDCUnsupported {
			t.Fatalf("expected ddc_unsupported, got %+v", res)
		}
	})
}

func TestDDCUtilBackendDetectAndSetBrightness(t *testing.T) {
	var recordedCalls [][]string
	b := NewDDCUtilBackend()
	b.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
	b.checkI2CAccess = func() (bool, bool) { return true, true }
	b.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		call := append([]string{name}, args...)
		recordedCalls = append(recordedCalls, call)
		joined := strings.Join(args, " ")
		switch {
		case joined == "detect":
			return []byte(sampleDDCUtilDetectOutput), nil
		case strings.Contains(joined, "--bus 5 getvcp 10 --brief"):
			return []byte("VCP 10 C 100 200\n"), nil
		case strings.Contains(joined, "--bus 5 setvcp 10"):
			return []byte(""), nil
		default:
			return nil, errors.New("unexpected command: " + joined)
		}
	}

	monitors := []MonitorDescriptor{
		{Connector: "DP-1", Product: "MSI MD241P", Serial: "PA5H011600346", Active: true},
	}

	res, err := b.DetectExternal(context.Background(), monitors)
	if err != nil {
		t.Fatalf("DetectExternal failed: %v", err)
	}
	if len(res) != 1 || !res[0].Available || res[0].Brightness != 50 || res[0].ID != "ext:DP-1" || res[0].Name != "MSI MD241P" {
		t.Fatalf("unexpected detected external display: %+v", res)
	}

	// Set 75% on max=200 monitor -> raw value 150 with --bus 5 and --noverify.
	if err := b.SetExternalBrightness(context.Background(), "ext:DP-1", 75); err != nil {
		t.Fatalf("SetExternalBrightness failed: %v", err)
	}

	wantSet := []string{"ddcutil", "--bus", "5", "setvcp", "10", "150", "--noverify"}
	lastCall := recordedCalls[len(recordedCalls)-1]
	if !reflect.DeepEqual(lastCall, wantSet) {
		t.Fatalf("expected setvcp args %v, got %v", wantSet, lastCall)
	}
}

func TestDisplayControllerWithDDCUtilIntegration(t *testing.T) {
	sys := newFakeDisplaySystemBackend()
	ddc := NewDDCUtilBackend()
	ddc.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
	ddc.checkI2CAccess = func() (bool, bool) { return true, true }
	ddc.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		joined := strings.Join(args, " ")
		switch {
		case joined == "detect":
			return []byte(sampleDDCUtilDetectOutput), nil
		case strings.Contains(joined, "getvcp 10"):
			return []byte("VCP 10 C 60 100\n"), nil
		default:
			return []byte(""), nil
		}
	}

	ctrl := NewDisplayController(sys, ddc, t.TempDir(), nil)
	ctx := context.Background()

	state := ctrl.Refresh(ctx)
	if len(state.Displays) != 2 || !state.Displays[0].Available || !state.Displays[1].Available {
		t.Fatalf("expected both built-in and external displays available, got %+v", state.Displays)
	}
	if state.Displays[1].Brightness != 60 {
		t.Fatalf("expected external brightness 60, got %d", state.Displays[1].Brightness)
	}

	updated, err := ctrl.SetBrightness(ctx, "", "all", 40)
	if err != nil {
		t.Fatalf("SetBrightness all failed: %v", err)
	}
	if updated.Displays[0].Brightness != 40 || updated.Displays[1].Brightness != 40 {
		t.Fatalf("expected both displays at 40%%, got %+v", updated.Displays)
	}
}
