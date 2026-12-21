package service

import (
	"context"
	"errors"
	"fmt"
	"math"
	"strings"
	"sync"
	"time"

	"github.com/godbus/dbus/v5"
	"aexdeck/internal/transport"
)

const (
	// DisplayBackendMutterGamma identifies software dimming via GNOME Mutter CRTC gamma LUTs.
	DisplayBackendMutterGamma = "mutter_gamma"

	// minSoftwareGammaScale keeps 0% readable in a dark room instead of turning the monitor pitch black.
	minSoftwareGammaScale = 0.15

	// gammaFullPeakThreshold treats LUT peaks at or above this 16-bit value as unscaled (100% brightness).
	gammaFullPeakThreshold = 65400

	// gammaOverwriteTolerance detects when GNOME Night Light or another client replaced the CRTC gamma ramp.
	gammaOverwriteTolerance = 600
)

type gammaLUT struct {
	R []uint16
	G []uint16
	B []uint16
}

type mutterCrtc struct {
	ID               uint32
	WinsysID         int64
	X                int32
	Y                int32
	Width            int32
	Height           int32
	CurrentMode      int32
	CurrentTransform uint32
	Transforms       []uint32
	Props            map[string]dbus.Variant
}

type mutterOutput struct {
	ID            uint32
	WinsysID      int64
	CurrentCrtc   int32
	PossibleCrtcs []uint32
	Name          string
	Modes         []uint32
	Clones        []uint32
	Props         map[string]dbus.Variant
}

type mutterResourceMode struct {
	ID          uint32
	WinsysID    int64
	Width       uint32
	Height      uint32
	RefreshRate float64
	Flags       uint32
}

// SoftwareBrightnessBackend provides compositor-level software dimming (e.g. Mutter CRTC gamma)
// as a fallback when an external monitor cannot respond to hardware DDC/CI (such as through a USB-C dock).
type SoftwareBrightnessBackend interface {
	ProbeSoftwareBrightness(ctx context.Context, connector string) (int, error)
	SetSoftwareBrightness(ctx context.Context, connector string, percent int) error
	ReapplySoftwareBrightness(ctx context.Context) error
}

// SoftwareBrightnessReapplier is an optional extension on ExternalDisplayBackend used by
// DisplayController to re-layer software dimming after GNOME Night Light updates CRTC gamma tables.
type SoftwareBrightnessReapplier interface {
	ReapplySoftwareBrightness(ctx context.Context) error
}

func (b *DBusDisplayBackend) ensureGammaMapsLocked() {
	if b.gammaBaseLUT == nil {
		b.gammaBaseLUT = make(map[string]gammaLUT)
	}
	if b.gammaPercent == nil {
		b.gammaPercent = make(map[string]int)
	}
}

func (b *DBusDisplayBackend) findOutputCrtc(ctx context.Context, connector string) (uint32, uint32, error) {
	conn, err := b.getConn()
	if err != nil {
		return 0, 0, err
	}
	obj := conn.Object(mutterDisplayBus, mutterDisplayPath)

	var serial uint32
	var crtcs []mutterCrtc
	var outputs []mutterOutput
	var modes []mutterResourceMode
	var maxW, maxH int32

	call := obj.CallWithContext(ctx, mutterDisplayIface+".GetResources", 0)
	if err := call.Store(&serial, &crtcs, &outputs, &modes, &maxW, &maxH); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return 0, 0, fmt.Errorf("mutter GetResources: %w", err)
	}

	target := normalizeDRMConnector(connector)
	for _, out := range outputs {
		if out.CurrentCrtc < 0 {
			continue
		}
		if strings.EqualFold(normalizeDRMConnector(out.Name), target) {
			return serial, uint32(out.CurrentCrtc), nil
		}
	}
	return 0, 0, fmt.Errorf("active CRTC not found for connector %q", connector)
}

func (b *DBusDisplayBackend) getCrtcGamma(ctx context.Context, serial uint32, crtcID uint32) (gammaLUT, error) {
	conn, err := b.getConn()
	if err != nil {
		return gammaLUT{}, err
	}
	obj := conn.Object(mutterDisplayBus, mutterDisplayPath)

	var r, g, bl []uint16
	call := obj.CallWithContext(ctx, mutterDisplayIface+".GetCrtcGamma", 0, serial, crtcID)
	if err := call.Store(&r, &g, &bl); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return gammaLUT{}, fmt.Errorf("mutter GetCrtcGamma(%d): %w", crtcID, err)
	}
	if len(r) < 2 || len(g) != len(r) || len(bl) != len(r) {
		return gammaLUT{}, fmt.Errorf("mutter GetCrtcGamma(%d) returned invalid LUT lengths (%d,%d,%d)", crtcID, len(r), len(g), len(bl))
	}
	return gammaLUT{R: r, G: g, B: bl}, nil
}

func (b *DBusDisplayBackend) setCrtcGamma(ctx context.Context, serial uint32, crtcID uint32, lut gammaLUT) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}
	obj := conn.Object(mutterDisplayBus, mutterDisplayPath)
	call := obj.CallWithContext(ctx, mutterDisplayIface+".SetCrtcGamma", 0, serial, crtcID, lut.R, lut.G, lut.B)
	if call.Err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return fmt.Errorf("mutter SetCrtcGamma(%d): %w", crtcID, call.Err)
	}
	return nil
}

// ProbeSoftwareBrightness verifies that Mutter exposes CRTC gamma control for the given connector
// and returns its current effective brightness percentage (0..100).
func (b *DBusDisplayBackend) ProbeSoftwareBrightness(ctx context.Context, connector string) (int, error) {
	b.gammaOpMu.Lock()
	defer b.gammaOpMu.Unlock()

	var serial, crtcID uint32
	var curLUT gammaLUT
	var lastErr error

	for attempt := 0; attempt < 2; attempt++ {
		serial, crtcID, lastErr = b.findOutputCrtc(ctx, connector)
		if lastErr != nil {
			continue
		}
		curLUT, lastErr = b.getCrtcGamma(ctx, serial, crtcID)
		if lastErr == nil {
			break
		}
	}
	if lastErr != nil {
		return 0, lastErr
	}

	key := normalizeDRMConnector(connector)
	curPeak := gammaLUTPeak(curLUT)

	b.gammaMu.Lock()
	b.ensureGammaMapsLocked()
	trackedPct, hasTracked := b.gammaPercent[key]
	if hasTracked {
		expectedPeak := expectedGammaPeak(trackedPct)
		if absInt(int(curPeak)-int(expectedPeak)) <= gammaOverwriteTolerance {
			b.gammaMu.Unlock()
			return trackedPct, nil
		}
		// GNOME Night Light (or another color manager) replaced the CRTC LUT with a full-scale curve.
		// Capture the fresh base LUT and re-layer our active dimming level if dimmed.
		newBase := normalizeBaseGammaLUT(curLUT)
		b.gammaBaseLUT[key] = newBase
		b.gammaMu.Unlock()

		if trackedPct < 100 {
			if err := b.setCrtcGamma(ctx, serial, crtcID, scaleGammaLUT(newBase, trackedPct)); err == nil {
				return trackedPct, nil
			}
		}
		return estimateBrightnessFromGammaLUT(curLUT), nil
	}

	base := normalizeBaseGammaLUT(curLUT)
	pct := estimateBrightnessFromGammaLUT(curLUT)
	b.gammaBaseLUT[key] = base
	b.gammaPercent[key] = pct
	b.gammaMu.Unlock()
	return pct, nil
}

// SetSoftwareBrightness applies software dimming (0..100%) to a connector via Mutter CRTC gamma.
func (b *DBusDisplayBackend) SetSoftwareBrightness(ctx context.Context, connector string, percent int) error {
	b.gammaOpMu.Lock()
	defer b.gammaOpMu.Unlock()

	clamped := clampInt(percent, 0, 100)
	key := normalizeDRMConnector(connector)

	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		serial, crtcID, err := b.findOutputCrtc(ctx, connector)
		if err != nil {
			lastErr = err
			continue
		}
		curLUT, err := b.getCrtcGamma(ctx, serial, crtcID)
		if err != nil {
			lastErr = err
			continue
		}

		b.gammaMu.Lock()
		b.ensureGammaMapsLocked()
		base, hasBase := b.gammaBaseLUT[key]
		lastPct, hasLast := b.gammaPercent[key]
		curPeak := gammaLUTPeak(curLUT)

		// Refresh cached base LUT whenever:
		// 1) we have no cached base yet (or LUT size changed), OR
		// 2) current LUT is back at full peak while we were previously dimmed (Night Light updated gamma), OR
		// 3) we were previously at 100% (so current LUT reflects the latest Night Light / ICC profile).
		if !hasBase || len(base.R) != len(curLUT.R) || curPeak >= gammaFullPeakThreshold || (hasLast && lastPct >= 100) {
			base = normalizeBaseGammaLUT(curLUT)
		}
		targetLUT := scaleGammaLUT(base, clamped)
		b.gammaMu.Unlock()

		if err := b.setCrtcGamma(ctx, serial, crtcID, targetLUT); err != nil {
			lastErr = err
			continue
		}

		b.gammaMu.Lock()
		b.ensureGammaMapsLocked()
		b.gammaBaseLUT[key] = base
		b.gammaPercent[key] = clamped
		b.gammaMu.Unlock()
		return nil
	}
	return lastErr
}

// ReapplySoftwareBrightness re-applies active software dimming (<100%) on connectors whose
// CRTC gamma LUT was overwritten (for example, when GNOME Night Light toggles or changes temperature).
func (b *DBusDisplayBackend) ReapplySoftwareBrightness(ctx context.Context) error {
	b.gammaOpMu.Lock()
	defer b.gammaOpMu.Unlock()

	b.gammaMu.Lock()
	connectors := make([]string, 0, len(b.gammaPercent))
	for conn, pct := range b.gammaPercent {
		if pct < 100 {
			connectors = append(connectors, conn)
		}
	}
	b.gammaMu.Unlock()

	if len(connectors) == 0 {
		return nil
	}

	var firstErr error
	for _, conn := range connectors {
		b.gammaMu.Lock()
		pct, ok := b.gammaPercent[conn]
		b.gammaMu.Unlock()
		if !ok || pct >= 100 {
			continue
		}

		serial, crtcID, err := b.findOutputCrtc(ctx, conn)
		if err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		curLUT, err := b.getCrtcGamma(ctx, serial, crtcID)
		if err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		curPeak := gammaLUTPeak(curLUT)
		expectedPeak := expectedGammaPeak(pct)
		if absInt(int(curPeak)-int(expectedPeak)) <= gammaOverwriteTolerance {
			continue
		}

		newBase := normalizeBaseGammaLUT(curLUT)
		if err := b.setCrtcGamma(ctx, serial, crtcID, scaleGammaLUT(newBase, pct)); err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}

		b.gammaMu.Lock()
		b.ensureGammaMapsLocked()
		b.gammaBaseLUT[conn] = newBase
		b.gammaMu.Unlock()
	}
	return firstErr
}

// HybridExternalDisplayBackend tries hardware DDC/CI first and automatically falls back
// to compositor software dimming (Mutter CRTC gamma) for monitors that do not respond to DDC/CI.
type HybridExternalDisplayBackend struct {
	primary  ExternalDisplayBackend
	software SoftwareBrightnessBackend

	mu                 sync.RWMutex
	softwareConnectors map[string]string
	knownNoDDC         map[string]string
}

func NewHybridExternalDisplayBackend(
	primary ExternalDisplayBackend,
	software SoftwareBrightnessBackend,
) *HybridExternalDisplayBackend {
	return &HybridExternalDisplayBackend{
		primary:            primary,
		software:           software,
		softwareConnectors: make(map[string]string),
		knownNoDDC:         make(map[string]string),
	}
}

func monitorFingerprint(mon MonitorDescriptor) string {
	return strings.Join([]string{
		normalizeDRMConnector(mon.Connector),
		strings.TrimSpace(mon.Vendor),
		strings.TrimSpace(mon.Product),
		strings.TrimSpace(mon.Serial),
	}, "|")
}

func (h *HybridExternalDisplayBackend) allMonitorsKnownNoDDC(monitors []MonitorDescriptor) bool {
	if len(monitors) == 0 || h.software == nil {
		return false
	}
	h.mu.RLock()
	defer h.mu.RUnlock()
	if len(h.knownNoDDC) == 0 {
		return false
	}
	for _, mon := range monitors {
		id := externalDisplayID(mon.Connector)
		if h.knownNoDDC[id] != monitorFingerprint(mon) {
			return false
		}
	}
	return true
}

func (h *HybridExternalDisplayBackend) DetectExternal(
	ctx context.Context,
	monitors []MonitorDescriptor,
) ([]transport.DisplayInfoPayload, error) {
	if len(monitors) == 0 {
		h.replaceSoftwareConnectors(nil)
		return nil, nil
	}
	if errors.Is(ctx.Err(), context.Canceled) {
		return nil, ctx.Err()
	}

	var results []transport.DisplayInfoPayload
	skippedPrimary := false
	if h.allMonitorsKnownNoDDC(monitors) {
		skippedPrimary = true
		results = buildUnavailableExternalDisplays(monitors, DisplayUnavailableDDCUnsupported)
	} else if h.primary != nil {
		res, err := h.primary.DetectExternal(ctx, monitors)
		if errors.Is(ctx.Err(), context.Canceled) {
			return nil, ctx.Err()
		}
		if err == nil && len(res) > 0 {
			results = res
		} else {
			results = buildUnavailableExternalDisplays(monitors, DisplayUnavailableDDCError)
		}
	} else {
		results = buildUnavailableExternalDisplays(monitors, DisplayUnavailableDDCUtilMissing)
	}

	monByID := make(map[string]MonitorDescriptor, len(monitors))
	for _, mon := range monitors {
		monByID[externalDisplayID(mon.Connector)] = mon
	}

	nextSoftware := make(map[string]string)
	nextKnownNoDDC := make(map[string]string)
	if h.software != nil {
		for i := range results {
			if results[i].Available {
				continue
			}
			probeCtx := ctx
			var cancel context.CancelFunc
			if errors.Is(probeCtx.Err(), context.Canceled) {
				return nil, probeCtx.Err()
			}
			if errors.Is(probeCtx.Err(), context.DeadlineExceeded) {
				// Primary DDC scan may have exhausted the caller's deadline; give fast Mutter gamma fallback a short budget.
				probeCtx, cancel = context.WithTimeout(context.Background(), 2*time.Second)
			}
			pct, err := h.software.ProbeSoftwareBrightness(probeCtx, results[i].Connector)
			if cancel != nil {
				cancel()
			}
			if err != nil {
				continue
			}
			wasNoDDC := skippedPrimary || results[i].UnavailableReason == DisplayUnavailableDDCUnsupported
			if wasNoDDC {
				if mon, ok := monByID[results[i].ID]; ok {
					nextKnownNoDDC[results[i].ID] = monitorFingerprint(mon)
				}
			}
			results[i].Available = true
			results[i].Brightness = clampInt(pct, 0, 100)
			results[i].Backend = DisplayBackendMutterGamma
			results[i].UnavailableReason = ""
			nextSoftware[results[i].ID] = results[i].Connector
		}
	}

	h.replaceSoftwareConnectors(nextSoftware)
	h.replaceKnownNoDDC(nextKnownNoDDC)
	return results, nil
}

func (h *HybridExternalDisplayBackend) SetExternalBrightness(ctx context.Context, displayID string, percent int) error {
	if conn, ok := h.getSoftwareConnector(displayID); ok && h.software != nil {
		return h.software.SetSoftwareBrightness(ctx, conn, percent)
	}
	if h.primary != nil {
		return h.primary.SetExternalBrightness(ctx, displayID, percent)
	}
	return fmt.Errorf("external display %q backend unavailable", displayID)
}

func (h *HybridExternalDisplayBackend) ReapplySoftwareBrightness(ctx context.Context) error {
	if h.software == nil || !h.hasSoftwareConnectors() {
		return nil
	}
	return h.software.ReapplySoftwareBrightness(ctx)
}

func (h *HybridExternalDisplayBackend) replaceSoftwareConnectors(next map[string]string) {
	h.mu.Lock()
	if next == nil {
		h.softwareConnectors = make(map[string]string)
	} else {
		h.softwareConnectors = next
	}
	h.mu.Unlock()
}

func (h *HybridExternalDisplayBackend) replaceKnownNoDDC(next map[string]string) {
	h.mu.Lock()
	if next == nil {
		h.knownNoDDC = make(map[string]string)
	} else {
		h.knownNoDDC = next
	}
	h.mu.Unlock()
}

func (h *HybridExternalDisplayBackend) getSoftwareConnector(displayID string) (string, bool) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	conn, ok := h.softwareConnectors[displayID]
	return conn, ok
}

func (h *HybridExternalDisplayBackend) hasSoftwareConnectors() bool {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return len(h.softwareConnectors) > 0
}

func percentToGammaScale(percent int) float64 {
	p := clampInt(percent, 0, 100)
	return minSoftwareGammaScale + (float64(p)/100.0)*(1.0-minSoftwareGammaScale)
}

func gammaScaleToPercent(scale float64) int {
	if scale <= minSoftwareGammaScale {
		return 0
	}
	if scale >= 1.0 {
		return 100
	}
	ratio := (scale - minSoftwareGammaScale) / (1.0 - minSoftwareGammaScale)
	return clampInt(int(math.Round(ratio*100.0)), 0, 100)
}

func expectedGammaPeak(percent int) uint16 {
	return uint16(clampInt(int(math.Round(65535.0*percentToGammaScale(percent))), 0, 65535))
}

func gammaLUTPeak(lut gammaLUT) uint16 {
	var peak uint16
	for _, v := range lut.R {
		if v > peak {
			peak = v
		}
	}
	for _, v := range lut.G {
		if v > peak {
			peak = v
		}
	}
	for _, v := range lut.B {
		if v > peak {
			peak = v
		}
	}
	return peak
}

func estimateBrightnessFromGammaLUT(lut gammaLUT) int {
	peak := gammaLUTPeak(lut)
	if peak == 0 {
		return 0
	}
	return gammaScaleToPercent(float64(peak) / 65535.0)
}

func cloneGammaLUT(lut gammaLUT) gammaLUT {
	r := make([]uint16, len(lut.R))
	g := make([]uint16, len(lut.G))
	b := make([]uint16, len(lut.B))
	copy(r, lut.R)
	copy(g, lut.G)
	copy(b, lut.B)
	return gammaLUT{R: r, G: g, B: b}
}

func identityGammaLUT(size int) gammaLUT {
	if size < 2 {
		size = 256
	}
	r := make([]uint16, size)
	g := make([]uint16, size)
	b := make([]uint16, size)
	denom := float64(size - 1)
	for i := 0; i < size; i++ {
		v := uint16(clampInt(int(math.Round((float64(i)/denom)*65535.0)), 0, 65535))
		r[i] = v
		g[i] = v
		b[i] = v
	}
	return gammaLUT{R: r, G: g, B: b}
}

func normalizeBaseGammaLUT(lut gammaLUT) gammaLUT {
	n := len(lut.R)
	if n < 2 || len(lut.G) != n || len(lut.B) != n {
		return identityGammaLUT(256)
	}
	peak := gammaLUTPeak(lut)
	if peak == 0 {
		return identityGammaLUT(n)
	}
	if peak >= gammaFullPeakThreshold {
		return cloneGammaLUT(lut)
	}

	invScale := 65535.0 / float64(peak)
	out := gammaLUT{
		R: make([]uint16, n),
		G: make([]uint16, n),
		B: make([]uint16, n),
	}
	for i := 0; i < n; i++ {
		out.R[i] = uint16(clampInt(int(math.Round(float64(lut.R[i])*invScale)), 0, 65535))
		out.G[i] = uint16(clampInt(int(math.Round(float64(lut.G[i])*invScale)), 0, 65535))
		out.B[i] = uint16(clampInt(int(math.Round(float64(lut.B[i])*invScale)), 0, 65535))
	}
	return out
}

func scaleGammaLUT(base gammaLUT, percent int) gammaLUT {
	p := clampInt(percent, 0, 100)
	if p == 100 {
		return cloneGammaLUT(base)
	}
	scale := percentToGammaScale(p)
	n := len(base.R)
	out := gammaLUT{
		R: make([]uint16, n),
		G: make([]uint16, n),
		B: make([]uint16, n),
	}
	for i := 0; i < n; i++ {
		out.R[i] = uint16(clampInt(int(math.Round(float64(base.R[i])*scale)), 0, 65535))
		out.G[i] = uint16(clampInt(int(math.Round(float64(base.G[i])*scale)), 0, 65535))
		out.B[i] = uint16(clampInt(int(math.Round(float64(base.B[i])*scale)), 0, 65535))
	}
	return out
}

func absInt(v int) int {
	if v < 0 {
		return -v
	}
	return v
}
