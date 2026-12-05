package service

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"ubuntu-control-panel/internal/transport"
)

const (
	ddcDetectTimeout = 8 * time.Second
	ddcGetTimeout    = 3 * time.Second
	ddcSetTimeout    = 3 * time.Second
)

var (
	reI2CBus          = regexp.MustCompile(`/dev/i2c-(\d+)`)
	reDRMCardPrefix   = regexp.MustCompile(`^card\d+-`)
	reBriefVCP10      = regexp.MustCompile(`(?i)\bVCP\s+10\s+C\s+(\d+)\s+(\d+)\b`)
	reVerboseVCPValue = regexp.MustCompile(`(?i)current\s+value\s*=\s*(\d+)\s*,\s*max\s+value\s*=\s*(\d+)`)
)

type ddcDetectedDisplay struct {
	DisplayNumber int
	Invalid       bool
	I2CBus        int
	HasBus        bool
	DRMConnector  string
	MfgID         string
	Model         string
	Serial        string
}

type ddcTarget struct {
	Bus      int
	MaxValue int
}

// DDCUtilBackend implements ExternalDisplayBackend using the ddcutil CLI over Linux I2C (DDC/CI).
type DDCUtilBackend struct {
	cmdMu          sync.Mutex
	cacheMu        sync.RWMutex
	targets        map[string]ddcTarget
	lookPath       func(string) (string, error)
	runCmd         func(ctx context.Context, name string, args ...string) ([]byte, error)
	checkI2CAccess func() (hasDevices bool, hasAccess bool)
}

func NewDDCUtilBackend() *DDCUtilBackend {
	return &DDCUtilBackend{
		targets:  make(map[string]ddcTarget),
		lookPath: exec.LookPath,
		runCmd: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return newCommandWithCLocale(ctx, name, args...).CombinedOutput()
		},
		checkI2CAccess: probeI2CDeviceAccess,
	}
}

func probeI2CDeviceAccess() (bool, bool) {
	matches, err := filepath.Glob("/dev/i2c-*")
	if err != nil || len(matches) == 0 {
		return false, false
	}
	for _, dev := range matches {
		f, err := os.OpenFile(dev, os.O_RDWR, 0)
		if err == nil {
			_ = f.Close()
			return true, true
		}
	}
	return true, false
}

func (b *DDCUtilBackend) DetectExternal(
	ctx context.Context,
	monitors []MonitorDescriptor,
) ([]transport.DisplayInfoPayload, error) {
	if len(monitors) == 0 {
		b.clearTargets()
		return nil, nil
	}

	if _, err := b.lookPath("ddcutil"); err != nil {
		b.clearTargets()
		return buildUnavailableExternalDisplays(monitors, DisplayUnavailableDDCUtilMissing), nil
	}

	if hasDevices, hasAccess := b.checkI2CAccess(); hasDevices && !hasAccess {
		b.clearTargets()
		return buildUnavailableExternalDisplays(monitors, DisplayUnavailableI2CPermission), nil
	}

	b.cmdMu.Lock()
	if ctx.Err() != nil {
		b.cmdMu.Unlock()
		return nil, ctx.Err()
	}
	detectCtx, cancel := context.WithTimeout(ctx, ddcDetectTimeout)
	out, err := b.runCmd(detectCtx, "ddcutil", "detect")
	cancel()
	b.cmdMu.Unlock()

	outStr := string(out)
	detected := parseDDCUtilDetect(outStr)
	validDetected := make([]ddcDetectedDisplay, 0, len(detected))
	for _, d := range detected {
		if !d.Invalid && d.HasBus {
			validDetected = append(validDetected, d)
		}
	}

	if len(validDetected) == 0 {
		b.clearTargets()
		reason := classifyDDCFailure(outStr, err)
		return buildUnavailableExternalDisplays(monitors, reason), nil
	}

	matched := correlateExternalMonitors(monitors, validDetected)
	newTargets := make(map[string]ddcTarget, len(matched))
	results := make([]transport.DisplayInfoPayload, 0, len(monitors))

	for i, mon := range monitors {
		id := externalDisplayID(mon.Connector)
		ddcDisp, ok := matched[i]
		if !ok {
			results = append(results, fallbackExternalDisplay(mon, DisplayUnavailableDDCUnsupported))
			continue
		}

		curVal, maxVal, vcpOut, vcpErr := b.readBrightnessVCP(ctx, ddcDisp.I2CBus)
		if vcpErr != nil || maxVal <= 0 {
			reason := classifyDDCFailure(vcpOut, vcpErr)
			results = append(results, fallbackExternalDisplay(mon, reason))
			continue
		}

		newTargets[id] = ddcTarget{
			Bus:      ddcDisp.I2CBus,
			MaxValue: maxVal,
		}
		name := externalDisplayName(mon)
		if strings.HasPrefix(name, "External") && strings.TrimSpace(ddcDisp.Model) != "" {
			name = strings.TrimSpace(ddcDisp.Model)
		}
		results = append(results, transport.DisplayInfoPayload{
			ID:         id,
			Name:       name,
			Connector:  mon.Connector,
			IsBuiltin:  false,
			Brightness: rawToPercent(curVal, 0, maxVal),
			Available:  true,
			Backend:    "ddcutil",
		})
	}

	b.replaceTargets(newTargets)
	return results, nil
}

func (b *DDCUtilBackend) SetExternalBrightness(ctx context.Context, displayID string, percent int) error {
	target, ok := b.getTarget(displayID)
	if !ok {
		return fmt.Errorf("external display %q is not mapped to an I2C bus; refresh displays first", displayID)
	}
	if _, err := b.lookPath("ddcutil"); err != nil {
		return fmt.Errorf("ddcutil not found: %w", err)
	}

	maxVal := target.MaxValue
	if maxVal <= 0 {
		maxVal = 100
	}
	raw := percentToRaw(percent, 0, maxVal)

	b.cmdMu.Lock()
	if ctx.Err() != nil {
		b.cmdMu.Unlock()
		return ctx.Err()
	}
	setCtx, cancel := context.WithTimeout(ctx, ddcSetTimeout)
	out, err := b.runCmd(
		setCtx,
		"ddcutil",
		"--bus", strconv.Itoa(target.Bus),
		"setvcp", "10", strconv.Itoa(raw),
		"--noverify",
	)
	cancel()
	b.cmdMu.Unlock()
	if err != nil {
		return fmt.Errorf("ddcutil setvcp bus %d -> %d failed: %w (%s)", target.Bus, raw, err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (b *DDCUtilBackend) readBrightnessVCP(ctx context.Context, bus int) (int, int, string, error) {
	b.cmdMu.Lock()
	if ctx.Err() != nil {
		b.cmdMu.Unlock()
		return 0, 0, "", ctx.Err()
	}
	getCtx, cancel := context.WithTimeout(ctx, ddcGetTimeout)
	out, err := b.runCmd(
		getCtx,
		"ddcutil",
		"--bus", strconv.Itoa(bus),
		"getvcp", "10",
		"--brief",
	)
	cancel()
	b.cmdMu.Unlock()

	outStr := string(out)
	curVal, maxVal, ok := parseDDCUtilGetVCP10(outStr)
	if ok {
		return curVal, maxVal, outStr, nil
	}
	if err != nil {
		return 0, 0, outStr, err
	}
	return 0, 0, outStr, fmt.Errorf("unrecognized getvcp 10 output: %s", strings.TrimSpace(outStr))
}

func (b *DDCUtilBackend) clearTargets() {
	b.cacheMu.Lock()
	b.targets = make(map[string]ddcTarget)
	b.cacheMu.Unlock()
}

func (b *DDCUtilBackend) replaceTargets(next map[string]ddcTarget) {
	b.cacheMu.Lock()
	b.targets = next
	b.cacheMu.Unlock()
}

func (b *DDCUtilBackend) getTarget(displayID string) (ddcTarget, bool) {
	b.cacheMu.RLock()
	defer b.cacheMu.RUnlock()
	t, ok := b.targets[displayID]
	return t, ok
}

func buildUnavailableExternalDisplays(monitors []MonitorDescriptor, reason string) []transport.DisplayInfoPayload {
	out := make([]transport.DisplayInfoPayload, 0, len(monitors))
	for _, mon := range monitors {
		out = append(out, fallbackExternalDisplay(mon, reason))
	}
	return out
}

func parseDDCUtilDetect(output string) []ddcDetectedDisplay {
	lines := strings.Split(output, "\n")
	var displays []ddcDetectedDisplay
	var current *ddcDetectedDisplay

	flush := func() {
		if current != nil {
			displays = append(displays, *current)
			current = nil
		}
	}

	for _, rawLine := range lines {
		line := strings.TrimSpace(rawLine)
		if line == "" {
			continue
		}

		if strings.HasPrefix(line, "Display ") {
			numStr := strings.TrimSpace(strings.TrimPrefix(line, "Display "))
			if num, err := strconv.Atoi(numStr); err == nil {
				flush()
				current = &ddcDetectedDisplay{DisplayNumber: num}
				continue
			}
		}
		if strings.HasPrefix(line, "Invalid display") {
			flush()
			current = &ddcDetectedDisplay{Invalid: true}
			continue
		}
		if current == nil {
			continue
		}

		lower := strings.ToLower(line)
		switch {
		case strings.HasPrefix(lower, "i2c bus:"):
			if m := reI2CBus.FindStringSubmatch(line); len(m) == 2 {
				if bus, err := strconv.Atoi(m[1]); err == nil {
					current.I2CBus = bus
					current.HasBus = true
				}
			}
		case strings.HasPrefix(lower, "drm connector:"), strings.HasPrefix(lower, "drm_connector:"):
			val := strings.TrimSpace(line[strings.Index(line, ":")+1:])
			current.DRMConnector = normalizeDRMConnector(val)
		case strings.HasPrefix(lower, "mfg id:"):
			val := strings.TrimSpace(line[strings.Index(line, ":")+1:])
			if fields := strings.Fields(val); len(fields) > 0 {
				current.MfgID = fields[0]
			}
		case strings.HasPrefix(lower, "model:"):
			current.Model = strings.TrimSpace(line[strings.Index(line, ":")+1:])
		case strings.HasPrefix(lower, "serial number:"):
			val := strings.TrimSpace(line[strings.Index(line, ":")+1:])
			if val != "" && !strings.EqualFold(val, "unspecified") {
				current.Serial = val
			}
		}
	}
	flush()
	return displays
}

func parseDDCUtilGetVCP10(output string) (int, int, bool) {
	if m := reBriefVCP10.FindStringSubmatch(output); len(m) == 3 {
		cur, err1 := strconv.Atoi(m[1])
		maxVal, err2 := strconv.Atoi(m[2])
		if err1 == nil && err2 == nil && maxVal > 0 {
			return cur, maxVal, true
		}
	}
	if m := reVerboseVCPValue.FindStringSubmatch(output); len(m) == 3 {
		cur, err1 := strconv.Atoi(m[1])
		maxVal, err2 := strconv.Atoi(m[2])
		if err1 == nil && err2 == nil && maxVal > 0 {
			return cur, maxVal, true
		}
	}
	return 0, 0, false
}

func normalizeDRMConnector(raw string) string {
	s := strings.TrimSpace(raw)
	return reDRMCardPrefix.ReplaceAllString(s, "")
}

// correlateExternalMonitors matches Mutter external monitors to valid ddcutil displays
// using connector -> serial -> product/model -> single-remaining fallback priority.
func correlateExternalMonitors(
	monitors []MonitorDescriptor,
	detected []ddcDetectedDisplay,
) map[int]ddcDetectedDisplay {
	matched := make(map[int]ddcDetectedDisplay, len(monitors))
	usedDDC := make([]bool, len(detected))

	// Pass 1: exact normalized DRM connector match (e.g. DP-1 == card1-DP-1).
	for mi, mon := range monitors {
		normConn := normalizeDRMConnector(mon.Connector)
		if normConn == "" {
			continue
		}
		for di, d := range detected {
			if usedDDC[di] || d.DRMConnector == "" {
				continue
			}
			if strings.EqualFold(normConn, d.DRMConnector) {
				matched[mi] = d
				usedDDC[di] = true
				break
			}
		}
	}

	// Pass 2: exact serial match.
	for mi, mon := range monitors {
		if _, ok := matched[mi]; ok || strings.TrimSpace(mon.Serial) == "" {
			continue
		}
		for di, d := range detected {
			if usedDDC[di] || strings.TrimSpace(d.Serial) == "" {
				continue
			}
			if strings.EqualFold(strings.TrimSpace(mon.Serial), strings.TrimSpace(d.Serial)) {
				matched[mi] = d
				usedDDC[di] = true
				break
			}
		}
	}

	// Pass 3: product / display-name <-> ddcutil model match.
	for mi, mon := range monitors {
		if _, ok := matched[mi]; ok {
			continue
		}
		monProd := strings.ToLower(strings.TrimSpace(mon.Product))
		monName := strings.ToLower(strings.TrimSpace(mon.DisplayName))
		for di, d := range detected {
			if usedDDC[di] {
				continue
			}
			ddcModel := strings.ToLower(strings.TrimSpace(d.Model))
			if ddcModel == "" {
				continue
			}
			if (monProd != "" && (monProd == ddcModel || strings.Contains(monProd, ddcModel) || strings.Contains(ddcModel, monProd))) ||
				(monName != "" && (monName == ddcModel || strings.Contains(monName, ddcModel) || strings.Contains(ddcModel, monName))) {
				matched[mi] = d
				usedDDC[di] = true
				break
			}
		}
	}

	// Pass 4: if exactly 1 unmatched external monitor and 1 unmatched DDC display remain, pair them.
	unmatchedMon := make([]int, 0)
	for mi := range monitors {
		if _, ok := matched[mi]; !ok {
			unmatchedMon = append(unmatchedMon, mi)
		}
	}
	unmatchedDDC := make([]int, 0)
	for di := range detected {
		if !usedDDC[di] {
			unmatchedDDC = append(unmatchedDDC, di)
		}
	}
	if len(unmatchedMon) == 1 && len(unmatchedDDC) == 1 {
		matched[unmatchedMon[0]] = detected[unmatchedDDC[0]]
	}

	return matched
}

func classifyDDCFailure(output string, err error) string {
	combined := strings.ToLower(output)
	if err != nil {
		combined += " " + strings.ToLower(err.Error())
	}

	switch {
	case strings.Contains(combined, "permission denied"),
		strings.Contains(combined, "eacces"),
		strings.Contains(combined, "not readable"),
		strings.Contains(combined, "no /dev/i2c"),
		strings.Contains(combined, "i2c-dev"):
		return DisplayUnavailableI2CPermission
	case strings.Contains(combined, "unsupported feature"),
		strings.Contains(combined, "ddc communication failed"),
		strings.Contains(combined, "invalid display"),
		strings.Contains(combined, "no displays found"),
		strings.Contains(combined, "ddcrc_unsupported"),
		strings.Contains(combined, "err_unsupported"):
		return DisplayUnavailableDDCUnsupported
	default:
		if err == nil {
			return DisplayUnavailableDDCUnsupported
		}
		return DisplayUnavailableDDCError
	}
}
