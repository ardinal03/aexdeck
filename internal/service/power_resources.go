package service

import (
	"bufio"
	"math"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/sys/unix"
	"ubuntu-control-panel/internal/transport"
)

const (
	resourceDeltaMinAge = 250 * time.Millisecond
	resourceDeltaMaxAge = 10 * time.Second
	diskCacheTTL        = 30 * time.Second
)

// SystemResourcesBackend reads lightweight kernel resource telemetry (CPU, RAM/Swap, Disk /, Network, Uptime).
type SystemResourcesBackend interface {
	ReadResources() *transport.SystemResourcesPayload
}

type cpuSample struct {
	total uint64
	idle  uint64
	at    time.Time
	valid bool
}

type netSample struct {
	rxBytes uint64
	txBytes uint64
	at      time.Time
	valid   bool
}

type diskSample struct {
	usedBytes  uint64
	totalBytes uint64
	percent    float64
	disks      []transport.DiskUsagePayload
	at         time.Time
	valid      bool
}

// ProcSystemResourcesBackend reads /proc/* and unix.Statfs directly with zero subprocesses
// and strict zero-sleep latency (< 0.2 ms/poll).
type ProcSystemResourcesBackend struct {
	mu              sync.Mutex
	procStatPath    string
	procMeminfoPath string
	procNetDevPath  string
	procUptimePath  string
	procMountsPath  string
	sysClassNetDir  string
	diskMountPath   string
	statfsFn        func(path string) (usedBytes, totalBytes uint64, ok bool)
	nowFn           func() time.Time

	prevCPU        cpuSample
	lastCPUPercent float64
	lastCPUAt      time.Time
	hasLastCPU     bool

	prevNet    netSample
	lastNetRx  uint64
	lastNetTx  uint64
	lastNetAt  time.Time
	hasLastNet bool

	lastDisk diskSample
}

func NewProcSystemResourcesBackend() *ProcSystemResourcesBackend {
	return &ProcSystemResourcesBackend{
		procStatPath:    "/proc/stat",
		procMeminfoPath: "/proc/meminfo",
		procNetDevPath:  "/proc/net/dev",
		procUptimePath:  "/proc/uptime",
		procMountsPath:  "/proc/mounts",
		sysClassNetDir:  "/sys/class/net",
		diskMountPath:   "/",
		statfsFn:        defaultReadStatfs,
		nowFn:           time.Now,
	}
}

func (b *ProcSystemResourcesBackend) ReadResources() *transport.SystemResourcesPayload {
	b.mu.Lock()
	defer b.mu.Unlock()

	now := b.nowFn()
	payload := &transport.SystemResourcesPayload{}
	hasAny := false

	// 1. CPU % (delta between 2 /proc/stat samples; strict zero-sleep on cold/stale baseline)
	if total, idle, ok := parseProcStatCPUFile(b.procStatPath); ok {
		hasAny = true
		if b.prevCPU.valid {
			elapsed := now.Sub(b.prevCPU.at)
			if elapsed >= 0 && elapsed < resourceDeltaMinAge {
				if b.hasLastCPU && now.Sub(b.lastCPUAt) >= 0 && now.Sub(b.lastCPUAt) <= resourceDeltaMaxAge {
					pct := b.lastCPUPercent
					payload.CPUPercent = &pct
				}
			} else {
				if elapsed >= resourceDeltaMinAge && elapsed <= resourceDeltaMaxAge && total > b.prevCPU.total {
					dTotal := total - b.prevCPU.total
					var dIdle uint64
					if idle >= b.prevCPU.idle {
						dIdle = idle - b.prevCPU.idle
					}
					var busy uint64
					if dTotal > dIdle {
						busy = dTotal - dIdle
					}
					pct := roundOneDecimal((float64(busy) / float64(dTotal)) * 100.0)
					pct = clampFloat64(pct, 0, 100)
					payload.CPUPercent = &pct
					b.lastCPUPercent = pct
					b.lastCPUAt = now
					b.hasLastCPU = true
				}
				b.prevCPU = cpuSample{total: total, idle: idle, at: now, valid: true}
			}
		} else {
			b.prevCPU = cpuSample{total: total, idle: idle, at: now, valid: true}
		}
	}

	// 2. RAM & Swap (/proc/meminfo: MemTotal - MemAvailable, SwapTotal - SwapFree)
	if memUsed, memTotal, swapUsed, swapTotal, ok := parseProcMeminfoFile(b.procMeminfoPath); ok {
		hasAny = true
		payload.MemoryUsedBytes = memUsed
		payload.MemoryTotalBytes = memTotal
		if memTotal > 0 {
			payload.MemoryPercent = clampFloat64(roundOneDecimal((float64(memUsed)/float64(memTotal))*100.0), 0, 100)
		}
		payload.SwapUsedBytes = swapUsed
		payload.SwapTotalBytes = swapTotal
	}

	// 3. Physical Disks (/proc/mounts + unix.Statfs, cached 30 seconds)
	if b.lastDisk.valid && now.Sub(b.lastDisk.at) < diskCacheTTL && now.Sub(b.lastDisk.at) >= 0 {
		hasAny = true
		payload.DiskUsedBytes = b.lastDisk.usedBytes
		payload.DiskTotalBytes = b.lastDisk.totalBytes
		payload.DiskPercent = b.lastDisk.percent
		payload.Disks = append([]transport.DiskUsagePayload{}, b.lastDisk.disks...)
	} else if b.statfsFn != nil {
		mounts := discoverPhysicalMounts(b.procMountsPath, b.diskMountPath)
		var disks []transport.DiskUsagePayload
		var totalUsed, totalCap uint64
		for _, m := range mounts {
			used, total, ok := b.statfsFn(m)
			if !ok || total == 0 {
				continue
			}
			pct := clampFloat64(roundOneDecimal((float64(used)/float64(total))*100.0), 0, 100)
			disks = append(disks, transport.DiskUsagePayload{
				Mount:      m,
				UsedBytes:  used,
				TotalBytes: total,
				Percent:    pct,
			})
			totalUsed += used
			totalCap += total
		}
		if len(disks) > 0 {
			hasAny = true
			totalPct := 0.0
			if totalCap > 0 {
				totalPct = clampFloat64(roundOneDecimal((float64(totalUsed)/float64(totalCap))*100.0), 0, 100)
			}
			b.lastDisk = diskSample{
				usedBytes:  totalUsed,
				totalBytes: totalCap,
				percent:    totalPct,
				disks:      append([]transport.DiskUsagePayload{}, disks...),
				at:         now,
				valid:      true,
			}
			payload.DiskUsedBytes = totalUsed
			payload.DiskTotalBytes = totalCap
			payload.DiskPercent = totalPct
			payload.Disks = disks
		}
	}

	// 4. Live Network Speed (/proc/net/dev physical non-loopback non-virtual interfaces)
	if rx, tx, ok := parseProcNetDevFile(b.procNetDevPath, b.sysClassNetDir); ok {
		hasAny = true
		if b.prevNet.valid {
			elapsed := now.Sub(b.prevNet.at)
			if elapsed >= 0 && elapsed < resourceDeltaMinAge {
				if b.hasLastNet && now.Sub(b.lastNetAt) >= 0 && now.Sub(b.lastNetAt) <= resourceDeltaMaxAge {
					rxBps := b.lastNetRx
					txBps := b.lastNetTx
					payload.NetRxBytesPerSec = &rxBps
					payload.NetTxBytesPerSec = &txBps
				}
			} else {
				if elapsed >= resourceDeltaMinAge && elapsed <= resourceDeltaMaxAge && rx >= b.prevNet.rxBytes && tx >= b.prevNet.txBytes {
					sec := elapsed.Seconds()
					rxBps := uint64(math.Round(float64(rx-b.prevNet.rxBytes) / sec))
					txBps := uint64(math.Round(float64(tx-b.prevNet.txBytes) / sec))
					payload.NetRxBytesPerSec = &rxBps
					payload.NetTxBytesPerSec = &txBps
					b.lastNetRx = rxBps
					b.lastNetTx = txBps
					b.lastNetAt = now
					b.hasLastNet = true
				}
				b.prevNet = netSample{rxBytes: rx, txBytes: tx, at: now, valid: true}
			}
		} else {
			b.prevNet = netSample{rxBytes: rx, txBytes: tx, at: now, valid: true}
		}
	}

	// 5. Uptime (/proc/uptime)
	if uptimeSec, ok := parseProcUptimeFile(b.procUptimePath); ok {
		hasAny = true
		payload.UptimeSec = uptimeSec
	}

	payload.Available = hasAny
	return payload
}

func defaultReadStatfs(path string) (usedBytes, totalBytes uint64, ok bool) {
	var st unix.Statfs_t
	if err := unix.Statfs(path, &st); err != nil {
		return 0, 0, false
	}
	if st.Bsize <= 0 || st.Blocks == 0 {
		return 0, 0, false
	}
	blockSize := uint64(st.Bsize)
	total := st.Blocks * blockSize
	var usedBlocks uint64
	if st.Blocks >= st.Bfree {
		usedBlocks = st.Blocks - st.Bfree
	}
	used := usedBlocks * blockSize
	return used, total, true
}

func discoverPhysicalMounts(procMountsPath, fallbackMount string) []string {
	fallback := strings.TrimSpace(fallbackMount)
	if fallback == "" {
		fallback = "/"
	}
	if procMountsPath == "" {
		return []string{fallback}
	}
	f, err := os.Open(procMountsPath) //nolint:gosec // reads fixed kernel procfs path or test fixture
	if err != nil {
		return []string{fallback}
	}
	defer func() { _ = f.Close() }()

	// Track shortest mount path per block device so bind mounts are never double-counted.
	bestMountByDev := make(map[string]string)
	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		fields := strings.Fields(scanner.Text())
		if len(fields) < 3 {
			continue
		}
		dev := fields[0]
		mount := unescapeProcMountPath(fields[1])
		fsType := strings.ToLower(fields[2])

		if !isPhysicalDiskMount(dev, mount, fsType) {
			continue
		}
		if prev, exists := bestMountByDev[dev]; !exists || mountPriorityLess(mount, prev) {
			bestMountByDev[dev] = mount
		}
	}

	if len(bestMountByDev) == 0 {
		return []string{fallback}
	}

	mounts := make([]string, 0, len(bestMountByDev))
	seenMount := make(map[string]bool, len(bestMountByDev))
	for _, m := range bestMountByDev {
		if !seenMount[m] {
			seenMount[m] = true
			mounts = append(mounts, m)
		}
	}
	sort.Slice(mounts, func(i, j int) bool {
		return mountPriorityLess(mounts[i], mounts[j])
	})
	return mounts
}

func isPhysicalDiskMount(dev, mount, fsType string) bool {
	if !strings.HasPrefix(dev, "/dev/") {
		return false
	}
	if strings.HasPrefix(dev, "/dev/loop") || strings.HasPrefix(dev, "/dev/sr") || strings.HasPrefix(dev, "/dev/fd") {
		return false
	}
	switch fsType {
	case "squashfs", "tmpfs", "devtmpfs", "overlay", "efivarfs", "iso9660", "udf", "proc", "sysfs", "cgroup", "cgroup2", "autofs":
		return false
	}
	if mount == "" || mount == "/boot" || strings.HasPrefix(mount, "/boot/") ||
		strings.HasPrefix(mount, "/snap/") || strings.HasPrefix(mount, "/var/snap/") ||
		strings.HasPrefix(mount, "/run/") || strings.HasPrefix(mount, "/dev/") ||
		strings.HasPrefix(mount, "/proc/") || strings.HasPrefix(mount, "/sys/") {
		return false
	}
	return true
}

func mountPriorityLess(a, b string) bool {
	if a == "/" && b != "/" {
		return true
	}
	if b == "/" && a != "/" {
		return false
	}
	if len(a) != len(b) && (strings.HasPrefix(a, b+"/") || strings.HasPrefix(b, a+"/")) {
		return len(a) < len(b)
	}
	return a < b
}

func unescapeProcMountPath(raw string) string {
	if !strings.ContainsRune(raw, '\\') {
		return raw
	}
	r := strings.NewReplacer(`\040`, " ", `\011`, "\t", `\012`, "\n", `\134`, `\`)
	return r.Replace(raw)
}

func parseProcStatCPUFile(path string) (total, idle uint64, ok bool) {
	f, err := os.Open(path) //nolint:gosec // reads fixed kernel procfs path or test fixture
	if err != nil {
		return 0, 0, false
	}
	defer func() { _ = f.Close() }()

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if !strings.HasPrefix(line, "cpu ") {
			continue
		}
		return parseProcStatCPULine(line)
	}
	return 0, 0, false
}

func parseProcStatCPULine(line string) (total, idle uint64, ok bool) {
	fields := strings.Fields(line)
	// Expected: cpu user nice system idle [iowait irq softirq steal ...]
	if len(fields) < 5 || fields[0] != "cpu" {
		return 0, 0, false
	}
	limit := len(fields)
	if limit > 9 {
		// Columns beyond steal (guest, guest_nice) are already accounted in user/nice on Linux.
		limit = 9
	}
	var values [8]uint64
	for i := 1; i < limit; i++ {
		v, err := strconv.ParseUint(fields[i], 10, 64)
		if err != nil {
			return 0, 0, false
		}
		values[i-1] = v
		total += v
	}
	// idle (index 3) + iowait (index 4)
	idle = values[3] + values[4]
	return total, idle, total > 0
}

func parseProcMeminfoFile(path string) (memUsed, memTotal, swapUsed, swapTotal uint64, ok bool) {
	f, err := os.Open(path) //nolint:gosec // reads fixed kernel procfs path or test fixture
	if err != nil {
		return 0, 0, 0, 0, false
	}
	defer func() { _ = f.Close() }()

	var memTotalKB, memAvailKB, memFreeKB, buffersKB, cachedKB uint64
	var swapTotalKB, swapFreeKB uint64
	var hasMemTotal, hasMemAvail bool

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := scanner.Text()
		colon := strings.IndexByte(line, ':')
		if colon <= 0 {
			continue
		}
		key := line[:colon]
		fields := strings.Fields(line[colon+1:])
		if len(fields) == 0 {
			continue
		}
		val, err := strconv.ParseUint(fields[0], 10, 64)
		if err != nil {
			continue
		}
		switch key {
		case "MemTotal":
			memTotalKB = val
			hasMemTotal = true
		case "MemAvailable":
			memAvailKB = val
			hasMemAvail = true
		case "MemFree":
			memFreeKB = val
		case "Buffers":
			buffersKB = val
		case "Cached":
			cachedKB = val
		case "SwapTotal":
			swapTotalKB = val
		case "SwapFree":
			swapFreeKB = val
		}
	}

	if !hasMemTotal || memTotalKB == 0 {
		return 0, 0, 0, 0, false
	}

	availKB := memAvailKB
	if !hasMemAvail {
		availKB = memFreeKB + buffersKB + cachedKB
	}
	if availKB > memTotalKB {
		availKB = memTotalKB
	}
	memUsedKB := memTotalKB - availKB

	var swapUsedKB uint64
	if swapTotalKB >= swapFreeKB {
		swapUsedKB = swapTotalKB - swapFreeKB
	}

	return memUsedKB * 1024, memTotalKB * 1024, swapUsedKB * 1024, swapTotalKB * 1024, true
}

func parseProcNetDevFile(path, sysClassNetDir string) (rxBytes, txBytes uint64, ok bool) {
	f, err := os.Open(path) //nolint:gosec // reads fixed kernel procfs path or test fixture
	if err != nil {
		return 0, 0, false
	}
	defer func() { _ = f.Close() }()

	type ifaceTraffic struct {
		name string
		rx   uint64
		tx   uint64
		phys bool
	}

	var candidates []ifaceTraffic
	hasPhysical := false

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		colon := strings.IndexByte(line, ':')
		if colon <= 0 {
			continue
		}
		iface := strings.TrimSpace(line[:colon])
		if isVirtualOrLoopbackNetIface(iface) {
			continue
		}
		fields := strings.Fields(line[colon+1:])
		if len(fields) < 9 {
			continue
		}
		rx, err1 := strconv.ParseUint(fields[0], 10, 64)
		tx, err2 := strconv.ParseUint(fields[8], 10, 64)
		if err1 != nil || err2 != nil {
			continue
		}
		phys := isPhysicalNetIface(sysClassNetDir, iface)
		if phys {
			hasPhysical = true
		}
		candidates = append(candidates, ifaceTraffic{
			name: iface,
			rx:   rx,
			tx:   tx,
			phys: phys,
		})
	}

	if len(candidates) == 0 {
		return 0, 0, false
	}

	for _, c := range candidates {
		if hasPhysical && !c.phys {
			continue
		}
		rxBytes += c.rx
		txBytes += c.tx
	}
	return rxBytes, txBytes, true
}

var virtualNetIfacePrefixes = []string{
	"lo",
	"docker",
	"br-",
	"veth",
	"virbr",
	"podman",
	"cni",
	"flannel",
	"cali",
	"kube",
	"tun",
	"tap",
	"wg",
	"tailscale",
	"zt",
	"lxc",
	"lxd",
	"vboxnet",
	"vmnet",
	"ifb",
	"dummy",
}

func isVirtualOrLoopbackNetIface(name string) bool {
	lower := strings.ToLower(strings.TrimSpace(name))
	if lower == "" || lower == "lo" {
		return true
	}
	for _, prefix := range virtualNetIfacePrefixes {
		if prefix == "lo" {
			continue
		}
		if strings.HasPrefix(lower, prefix) {
			return true
		}
	}
	return false
}

func isPhysicalNetIface(sysClassNetDir, iface string) bool {
	if sysClassNetDir == "" || iface == "" {
		return false
	}
	_, err := os.Lstat(filepath.Join(sysClassNetDir, iface, "device"))
	return err == nil
}

func parseProcUptimeFile(path string) (uint64, bool) {
	data, err := os.ReadFile(path) //nolint:gosec // reads fixed kernel procfs path or test fixture
	if err != nil {
		return 0, false
	}
	fields := strings.Fields(string(data))
	if len(fields) == 0 {
		return 0, false
	}
	val, err := strconv.ParseFloat(fields[0], 64)
	if err != nil || val < 0 || math.IsNaN(val) || math.IsInf(val, 0) {
		return 0, false
	}
	return uint64(val), true
}

func roundOneDecimal(v float64) float64 {
	return math.Round(v*10) / 10
}

func clampFloat64(v, minVal, maxVal float64) float64 {
	if math.IsNaN(v) {
		return minVal
	}
	if v < minVal {
		return minVal
	}
	if v > maxVal {
		return maxVal
	}
	return v
}
