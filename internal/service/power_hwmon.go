package service

import (
	"fmt"
	"math"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"

	"golang.org/x/sys/unix"
	"ubuntu-control-panel/internal/transport"
)

const defaultHwmonRoot = "/sys/class/hwmon"

var (
	fanInputRegex  = regexp.MustCompile(`^fan([0-9]+)_input$`)
	tempInputRegex = regexp.MustCompile(`^temp([0-9]+)_input$`)
	pwmEnableRegex = regexp.MustCompile(`^pwm([0-9]+)_enable$`)
)

// SysfsHwmonBackend reads Linux /sys/class/hwmon fan RPM, pwm*_enable control mode,
// and CPU/GPU thermal sensors without spawning external subprocesses.
type SysfsHwmonBackend struct {
	mu      sync.Mutex
	rootDir string
	// writeCheck allows unit tests to simulate non-writable sysfs attributes even under root/CI.
	writeCheck func(path string) bool
}

func NewSysfsHwmonBackend() *SysfsHwmonBackend {
	return NewSysfsHwmonBackendWithRoot(defaultHwmonRoot)
}

func NewSysfsHwmonBackendWithRoot(rootDir string) *SysfsHwmonBackend {
	return &SysfsHwmonBackend{
		rootDir: rootDir,
		writeCheck: func(path string) bool {
			return unix.Access(path, unix.W_OK) == nil
		},
	}
}

type discoveredFanDevice struct {
	dir          string
	driver       string
	pwmPath      string
	controllable bool
	priority     int
	fans         []transport.FanReadingPayload
}

func (b *SysfsHwmonBackend) ReadFanState() transport.FanStatePayload {
	dev := b.discoverFanDevice()
	if dev == nil {
		return transport.FanStatePayload{
			Supported:     false,
			Controllable:  false,
			SetupRequired: false,
			Mode:          FanModeUnknown,
			Fans:          []transport.FanReadingPayload{},
		}
	}

	mode := FanModeUnknown
	if dev.pwmPath != "" {
		if raw, err := os.ReadFile(dev.pwmPath); err == nil {
			mode = parsePWMEnableMode(string(raw))
		}
	}

	supported := dev.pwmPath != ""
	controllable := supported && dev.controllable
	return transport.FanStatePayload{
		Supported:     supported,
		Controllable:  controllable,
		SetupRequired: supported && !controllable,
		Mode:          mode,
		Driver:        dev.driver,
		Fans:          dev.fans,
	}
}

func (b *SysfsHwmonBackend) SetFanMode(mode string) error {
	normalized := strings.ToLower(strings.TrimSpace(mode))
	var targetValue string
	switch normalized {
	case FanModeAuto:
		targetValue = "2\n"
	case FanModeMax:
		targetValue = "0\n"
	default:
		return fmt.Errorf("invalid fan mode %q", mode)
	}

	b.mu.Lock()
	defer b.mu.Unlock()

	dev := b.discoverFanDevice()
	if dev == nil || dev.pwmPath == "" {
		return fmt.Errorf("fan control is not supported on this hardware")
	}
	if !dev.controllable {
		return fmt.Errorf("fan control permission denied; run sudo ./scripts/setup-fan-control.sh on Ubuntu")
	}

	f, err := os.OpenFile(dev.pwmPath, os.O_WRONLY, 0)
	if err != nil {
		return fmt.Errorf("open %s: %w (run sudo ./scripts/setup-fan-control.sh on Ubuntu)", dev.pwmPath, err)
	}

	if _, err := f.WriteString(targetValue); err != nil {
		_ = f.Close()
		return fmt.Errorf("write fan mode %s to %s: %w", mode, dev.pwmPath, err)
	}
	if err := f.Close(); err != nil {
		return fmt.Errorf("close %s: %w", dev.pwmPath, err)
	}

	raw, err := os.ReadFile(dev.pwmPath)
	if err != nil {
		return fmt.Errorf("verify fan mode %s on %s: %w", mode, dev.pwmPath, err)
	}
	if actual := parsePWMEnableMode(string(raw)); actual != normalized {
		return fmt.Errorf("fan mode write to %s did not take effect (expected %s, got %s)", dev.pwmPath, normalized, actual)
	}
	return nil
}

func (b *SysfsHwmonBackend) ReadThermalState() transport.ThermalStatePayload {
	dirs := b.listHwmonDirs()
	if len(dirs) == 0 {
		return transport.ThermalStatePayload{
			Available: false,
			Sensors:   []transport.ThermalSensorPayload{},
		}
	}

	var cpuCandidate *transport.ThermalSensorPayload
	cpuPriority := -1
	var gpuCandidate *transport.ThermalSensorPayload
	gpuPriority := -1

	for _, dir := range dirs {
		driver := strings.ToLower(readTrimmedFile(filepath.Join(dir, "name")))
		if driver == "" {
			continue
		}

		if p := cpuThermalDriverPriority(driver); p > cpuPriority {
			if temp, ok := readBestHwmonTemp(dir, []string{"tctl", "package id 0", "tdie", "cpu"}); ok {
				cpuPriority = p
				cpuCandidate = &transport.ThermalSensorPayload{
					ID:     "cpu",
					Label:  "CPU",
					TempC:  temp,
					Source: driver,
				}
			}
		}

		if p := gpuThermalDriverPriority(driver); p > gpuPriority {
			if temp, ok := readBestHwmonTemp(dir, []string{"edge", "junction", "gpu"}); ok {
				gpuPriority = p
				gpuCandidate = &transport.ThermalSensorPayload{
					ID:     "gpu",
					Label:  "GPU",
					TempC:  temp,
					Source: driver,
				}
			}
		}
	}

	sensors := make([]transport.ThermalSensorPayload, 0, 2)
	if cpuCandidate != nil {
		sensors = append(sensors, *cpuCandidate)
	}
	if gpuCandidate != nil {
		sensors = append(sensors, *gpuCandidate)
	}

	return transport.ThermalStatePayload{
		Available: len(sensors) > 0,
		Sensors:   sensors,
	}
}

func (b *SysfsHwmonBackend) discoverFanDevice() *discoveredFanDevice {
	dirs := b.listHwmonDirs()
	var best *discoveredFanDevice

	for _, dir := range dirs {
		driver := strings.ToLower(readTrimmedFile(filepath.Join(dir, "name")))
		fans := readHwmonFans(dir)
		pwmPath := findPWMEnablePath(dir)
		if pwmPath == "" && len(fans) == 0 {
			continue
		}

		controllable := pwmPath != "" && b.isWritable(pwmPath)
		priority := fanDriverPriority(driver, pwmPath != "", len(fans) > 0, controllable)
		candidate := &discoveredFanDevice{
			dir:          dir,
			driver:       driver,
			pwmPath:      pwmPath,
			controllable: controllable,
			priority:     priority,
			fans:         fans,
		}
		if best == nil || candidate.priority > best.priority {
			best = candidate
		}
	}

	return best
}

func (b *SysfsHwmonBackend) isWritable(path string) bool {
	if b.writeCheck != nil {
		return b.writeCheck(path)
	}
	return unix.Access(path, unix.W_OK) == nil
}

func (b *SysfsHwmonBackend) listHwmonDirs() []string {
	root := b.rootDir
	if root == "" {
		root = defaultHwmonRoot
	}
	entries, err := os.ReadDir(root)
	if err != nil {
		return nil
	}
	dirs := make([]string, 0, len(entries))
	for _, entry := range entries {
		if strings.HasPrefix(entry.Name(), "hwmon") {
			dirs = append(dirs, filepath.Join(root, entry.Name()))
		}
	}
	sort.Strings(dirs)
	return dirs
}

func findPWMEnablePath(dir string) string {
	// Prefer pwm1_enable; fall back to lowest-numbered pwmN_enable.
	p1 := filepath.Join(dir, "pwm1_enable")
	if info, err := os.Stat(p1); err == nil && !info.IsDir() {
		return p1
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return ""
	}
	type pwmCandidate struct {
		num  int
		path string
	}
	var matches []pwmCandidate
	for _, e := range entries {
		if e.IsDir() {
			continue
		}
		m := pwmEnableRegex.FindStringSubmatch(e.Name())
		if len(m) != 2 {
			continue
		}
		num, err := strconv.Atoi(m[1])
		if err != nil || num <= 0 {
			continue
		}
		matches = append(matches, pwmCandidate{num: num, path: filepath.Join(dir, e.Name())})
	}
	sort.Slice(matches, func(i, j int) bool { return matches[i].num < matches[j].num })
	if len(matches) > 0 {
		return matches[0].path
	}
	return ""
}

func readHwmonFans(dir string) []transport.FanReadingPayload {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return []transport.FanReadingPayload{}
	}
	type fanEntry struct {
		num int
		rpm int
		lbl string
	}
	var parsed []fanEntry
	for _, e := range entries {
		m := fanInputRegex.FindStringSubmatch(e.Name())
		if len(m) != 2 {
			continue
		}
		num, err := strconv.Atoi(m[1])
		if err != nil || num <= 0 {
			continue
		}
		raw := readTrimmedFile(filepath.Join(dir, e.Name()))
		rpm, err := strconv.Atoi(raw)
		if err != nil || rpm < 0 {
			continue
		}
		label := readTrimmedFile(filepath.Join(dir, fmt.Sprintf("fan%d_label", num)))
		if label == "" {
			label = fmt.Sprintf("Fan %d", num)
		}
		parsed = append(parsed, fanEntry{num: num, rpm: rpm, lbl: label})
	}
	sort.Slice(parsed, func(i, j int) bool { return parsed[i].num < parsed[j].num })

	out := make([]transport.FanReadingPayload, 0, len(parsed))
	for _, item := range parsed {
		out = append(out, transport.FanReadingPayload{
			ID:    fmt.Sprintf("fan%d", item.num),
			Label: item.lbl,
			RPM:   item.rpm,
		})
	}
	return out
}

func readBestHwmonTemp(dir string, preferredLabels []string) (float64, bool) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, false
	}
	type tempCandidate struct {
		num   int
		label string
		tempC float64
	}
	var candidates []tempCandidate
	for _, e := range entries {
		m := tempInputRegex.FindStringSubmatch(e.Name())
		if len(m) != 2 {
			continue
		}
		num, err := strconv.Atoi(m[1])
		if err != nil || num <= 0 {
			continue
		}
		raw := readTrimmedFile(filepath.Join(dir, e.Name()))
		milliC, err := strconv.ParseFloat(raw, 64)
		if err != nil || math.IsNaN(milliC) || math.IsInf(milliC, 0) {
			continue
		}
		tempC := math.Round((milliC/1000.0)*10.0) / 10.0
		if tempC < -20.0 || tempC > 150.0 {
			continue
		}
		lbl := strings.ToLower(readTrimmedFile(filepath.Join(dir, fmt.Sprintf("temp%d_label", num))))
		candidates = append(candidates, tempCandidate{num: num, label: lbl, tempC: tempC})
	}
	if len(candidates) == 0 {
		return 0, false
	}
	sort.Slice(candidates, func(i, j int) bool { return candidates[i].num < candidates[j].num })

	// Prefer active positive readings over dead 0°C channels on both preferred-label and fallback passes.
	for _, pref := range preferredLabels {
		for _, c := range candidates {
			if c.tempC > 0.0 && (c.label == pref || strings.Contains(c.label, pref)) {
				return c.tempC, true
			}
		}
	}
	for _, pref := range preferredLabels {
		for _, c := range candidates {
			if c.label == pref || strings.Contains(c.label, pref) {
				return c.tempC, true
			}
		}
	}
	for _, c := range candidates {
		if c.tempC > 0.0 {
			return c.tempC, true
		}
	}
	return candidates[0].tempC, true
}

func parsePWMEnableMode(raw string) string {
	switch strings.TrimSpace(raw) {
	case "0":
		return FanModeMax
	case "1":
		return FanModeManual
	case "2":
		return FanModeAuto
	default:
		return FanModeUnknown
	}
}

func fanDriverPriority(driver string, hasPWM, hasFans, controllable bool) int {
	score := 0
	if hasPWM {
		score += 100
	}
	if hasFans {
		score += 50
	}
	if controllable {
		score += 10
	}
	switch driver {
	case "hp", "asus-nb-wmi", "asus_ec_sensors", "dell_smm", "thinkpad", "acer", "msi-ec", "legion_hwmon", "gigabyte_wmi":
		score += 30
	case "amdgpu", "nouveau":
		// Prefer laptop EC/system fans over discrete GPU fan controllers when both exist.
		score -= 20
	}
	return score
}

func cpuThermalDriverPriority(driver string) int {
	switch driver {
	case "k10temp", "coretemp", "zenpower":
		return 30
	case "cpu_thermal", "x86_pkg_temp":
		return 20
	case "acpitz":
		return 10
	default:
		return -1
	}
}

func gpuThermalDriverPriority(driver string) int {
	switch driver {
	case "amdgpu", "nvidia", "nouveau":
		return 30
	default:
		return -1
	}
}

func readTrimmedFile(path string) string {
	data, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	return strings.TrimSpace(string(data))
}
