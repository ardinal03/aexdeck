package service

import (
	"context"
	"errors"
	"math"
	"sync"
	"testing"
	"time"
)

type fakeSoftwareBrightnessBackend struct {
	mu           sync.Mutex
	supported    map[string]int
	setCalls     []struct{ conn string; pct int }
	reapplyCalls int
}

func (f *fakeSoftwareBrightnessBackend) ProbeSoftwareBrightness(ctx context.Context, connector string) (int, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if pct, ok := f.supported[connector]; ok {
		return pct, nil
	}
	return 0, errors.New("crtc gamma unsupported")
}

func (f *fakeSoftwareBrightnessBackend) SetSoftwareBrightness(ctx context.Context, connector string, percent int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if _, ok := f.supported[connector]; !ok {
		return errors.New("crtc gamma unsupported")
	}
	f.supported[connector] = percent
	f.setCalls = append(f.setCalls, struct{ conn string; pct int }{conn: connector, pct: percent})
	return nil
}

func (f *fakeSoftwareBrightnessBackend) ReapplySoftwareBrightness(ctx context.Context) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.reapplyCalls++
	return nil
}

func TestGammaScaleAndLUTMath(t *testing.T) {
	// 0% must preserve safe readable minimum floor (never pitch-black 0.0).
	if got := percentToGammaScale(0); math.Abs(got-minSoftwareGammaScale) > 1e-6 {
		t.Fatalf("expected 0%% -> %.2f scale, got %.4f", minSoftwareGammaScale, got)
	}
	if got := percentToGammaScale(100); math.Abs(got-1.0) > 1e-6 {
		t.Fatalf("expected 100%% -> 1.0 scale, got %.4f", got)
	}

	// Round-trip over an identity LUT.
	base := identityGammaLUT(256)
	for _, pct := range []int{0, 15, 40, 50, 75, 100} {
		dimmed := scaleGammaLUT(base, pct)
		got := estimateBrightnessFromGammaLUT(dimmed)
		if got != pct {
			t.Fatalf("expected round-trip %d%%, got %d%% (peak=%d)", pct, got, gammaLUTPeak(dimmed))
		}
	}

	// Warm Night Light LUT (R=100%, G=65%, B=35%) should still read 100% before dimming
	// and preserve relative RGB warmth after dimming & normalization.
	warm := identityGammaLUT(256)
	for i := range warm.G {
		warm.G[i] = uint16(math.Round(float64(warm.G[i]) * 0.65))
		warm.B[i] = uint16(math.Round(float64(warm.B[i]) * 0.35))
	}
	if got := estimateBrightnessFromGammaLUT(warm); got != 100 {
		t.Fatalf("expected unscaled Night Light LUT to read 100%%, got %d%%", got)
	}
	dimmedWarm := scaleGammaLUT(warm, 50)
	if got := estimateBrightnessFromGammaLUT(dimmedWarm); got != 50 {
		t.Fatalf("expected 50%% dimmed Night Light LUT to read 50%%, got %d%%", got)
	}
	recovered := normalizeBaseGammaLUT(dimmedWarm)
	if recovered.R[255] != 65535 {
		t.Fatalf("expected normalized red peak 65535, got %d", recovered.R[255])
	}
	gRatio := float64(recovered.G[255]) / float64(recovered.R[255])
	bRatio := float64(recovered.B[255]) / float64(recovered.R[255])
	if math.Abs(gRatio-0.65) > 0.01 || math.Abs(bRatio-0.35) > 0.01 {
		t.Fatalf("expected normalized warm ratios (0.65, 0.35), got (%.3f, %.3f)", gRatio, bRatio)
	}
}

func TestHybridExternalDisplayBackendFallbackAndRouting(t *testing.T) {
	// Primary DDC/CI succeeds only for HDMI-A-1; DP-1 does not respond to DDC/CI (e.g. USB-C dock).
	ddc := NewDDCUtilBackend()
	ddc.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
	ddc.checkI2CAccess = func() (bool, bool) { return true, true }
	var ddcSetCalled bool
	ddc.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		if len(args) == 1 && args[0] == "detect" {
			return []byte(`Invalid display
   I2C bus:  /dev/i2c-6
   DRM_connector:           card1-DP-1
   EDID synopsis:
      Model:                MSI MD241P
   This monitor does not support DDC/CI. (I2C slave address x37 is unresponsive.)

Display 1
   I2C bus:  /dev/i2c-7
   DRM_connector:           card1-HDMI-A-1
   EDID synopsis:
      Model:                DELL U2720Q
      Serial number:        ABC12345
   VCP version:         2.1
`), nil
		}
		if len(args) >= 4 && args[1] == "7" && args[2] == "getvcp" {
			return []byte("VCP 10 C 80 100\n"), nil
		}
		if len(args) >= 4 && args[1] == "7" && args[2] == "setvcp" {
			ddcSetCalled = true
			return []byte(""), nil
		}
		return nil, errors.New("unexpected ddcutil call")
	}

	sw := &fakeSoftwareBrightnessBackend{
		supported: map[string]int{
			"DP-1": 100,
		},
	}

	hybrid := NewHybridExternalDisplayBackend(ddc, sw)
	monitors := []MonitorDescriptor{
		{Connector: "DP-1", Product: "MSI MD241P", Serial: "PA5H011600346", Active: true},
		{Connector: "HDMI-A-1", Product: "DELL U2720Q", Serial: "ABC12345", Active: true},
	}

	res, err := hybrid.DetectExternal(context.Background(), monitors)
	if err != nil {
		t.Fatalf("DetectExternal failed: %v", err)
	}
	if len(res) != 2 {
		t.Fatalf("expected 2 results, got %d", len(res))
	}

	// DP-1 should seamlessly fall back to mutter_gamma.
	if !res[0].Available || res[0].Backend != DisplayBackendMutterGamma || res[0].Brightness != 100 || res[0].UnavailableReason != "" {
		t.Fatalf("expected DP-1 mutter_gamma fallback, got %+v", res[0])
	}
	// HDMI-A-1 should remain on hardware ddcutil.
	if !res[1].Available || res[1].Backend != "ddcutil" || res[1].Brightness != 80 {
		t.Fatalf("expected HDMI-A-1 ddcutil hardware control, got %+v", res[1])
	}

	// Brightness writes must route to each display's respective backend.
	if err := hybrid.SetExternalBrightness(context.Background(), "ext:DP-1", 45); err != nil {
		t.Fatalf("SetExternalBrightness software failed: %v", err)
	}
	if err := hybrid.SetExternalBrightness(context.Background(), "ext:HDMI-A-1", 60); err != nil {
		t.Fatalf("SetExternalBrightness hardware failed: %v", err)
	}

	if len(sw.setCalls) != 1 || sw.setCalls[0].conn != "DP-1" || sw.setCalls[0].pct != 45 {
		t.Fatalf("expected software set call for DP-1 -> 45%%, got %+v", sw.setCalls)
	}
	if !ddcSetCalled {
		t.Fatalf("expected hardware ddcutil setvcp call for HDMI-A-1")
	}

	if err := hybrid.ReapplySoftwareBrightness(context.Background()); err != nil {
		t.Fatalf("ReapplySoftwareBrightness failed: %v", err)
	}
	if sw.reapplyCalls != 1 {
		t.Fatalf("expected 1 software reapply call, got %d", sw.reapplyCalls)
	}
}

func TestHybridExternalDisplayPreservesReasonWhenSoftwareUnavailable(t *testing.T) {
	ddc := NewDDCUtilBackend()
	ddc.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
	ddc.checkI2CAccess = func() (bool, bool) { return true, true }
	ddc.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		return []byte("No displays found\n"), nil
	}

	sw := &fakeSoftwareBrightnessBackend{supported: map[string]int{}}
	hybrid := NewHybridExternalDisplayBackend(ddc, sw)

	res, err := hybrid.DetectExternal(context.Background(), []MonitorDescriptor{
		{Connector: "DP-1", Product: "MSI MD241P", Active: true},
	})
	if err != nil {
		t.Fatalf("DetectExternal failed: %v", err)
	}
	if len(res) != 1 || res[0].Available || res[0].UnavailableReason != DisplayUnavailableDDCUnsupported {
		t.Fatalf("expected preserved ddc_unsupported reason, got %+v", res)
	}
}

func TestHybridExternalDisplayCachesNoDDCAndSurvivesExpiredContext(t *testing.T) {
	ddcCalls := 0
	ddc := NewDDCUtilBackend()
	ddc.lookPath = func(string) (string, error) { return "/usr/bin/ddcutil", nil }
	ddc.checkI2CAccess = func() (bool, bool) { return true, true }
	ddc.runCmd = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		ddcCalls++
		return []byte("Invalid display\n   I2C bus: /dev/i2c-6\n   DRM_connector: card1-DP-1\n   This monitor does not support DDC/CI.\n"), nil
	}

	sw := &fakeSoftwareBrightnessBackend{supported: map[string]int{"DP-1": 85}}
	hybrid := NewHybridExternalDisplayBackend(ddc, sw)
	monitors := []MonitorDescriptor{
		{Connector: "DP-1", Vendor: "MSI", Product: "MSI MD241P", Serial: "PA5H011600346", Active: true},
	}

	// 1. First probe runs ddcutil once and falls back to mutter_gamma.
	r1, err := hybrid.DetectExternal(context.Background(), monitors)
	if err != nil || len(r1) != 1 || !r1[0].Available || r1[0].Backend != DisplayBackendMutterGamma {
		t.Fatalf("expected initial mutter_gamma fallback, got %+v err=%v", r1, err)
	}
	if ddcCalls != 1 {
		t.Fatalf("expected 1 ddcutil call on initial detect, got %d", ddcCalls)
	}

	// 2. Second probe for the exact same monitor skips slow ddcutil detect completely.
	r2, err := hybrid.DetectExternal(context.Background(), monitors)
	if err != nil || len(r2) != 1 || !r2[0].Available || r2[0].Backend != DisplayBackendMutterGamma {
		t.Fatalf("expected cached mutter_gamma fast-path, got %+v err=%v", r2, err)
	}
	if ddcCalls != 1 {
		t.Fatalf("expected ddcutil to be skipped for known no-DDC monitor, got %d calls", ddcCalls)
	}

	// 3. Even if caller context deadline already expired, software fallback still gets a bounded fresh context.
	expiredCtx, cancel := context.WithDeadline(context.Background(), time.Now().Add(-time.Second))
	defer cancel()
	hybridFresh := NewHybridExternalDisplayBackend(ddc, sw)
	r3, err := hybridFresh.DetectExternal(expiredCtx, monitors)
	if err != nil || len(r3) != 1 || !r3[0].Available || r3[0].Backend != DisplayBackendMutterGamma {
		t.Fatalf("expected mutter_gamma fallback despite expired caller ctx, got %+v err=%v", r3, err)
	}
}
