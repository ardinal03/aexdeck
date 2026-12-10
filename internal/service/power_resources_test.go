package service

import (
	"os"
	"path/filepath"
	"strconv"
	"testing"
	"time"
)

func TestProcSystemResourcesBackendDeltaAndCaching(t *testing.T) {
	dir := t.TempDir()
	statPath := filepath.Join(dir, "stat")
	memPath := filepath.Join(dir, "meminfo")
	netPath := filepath.Join(dir, "net_dev")
	uptimePath := filepath.Join(dir, "uptime")
	sysNetDir := filepath.Join(dir, "sys_net")

	// Mark wlp0s20f3 as physical NIC; docker0 and wg0 are virtual.
	if err := os.MkdirAll(filepath.Join(sysNetDir, "wlp0s20f3", "device"), 0o755); err != nil {
		t.Fatal(err)
	}

	writeFixtures := func(stat, mem, net, uptime string) {
		t.Helper()
		if err := os.WriteFile(statPath, []byte(stat), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(memPath, []byte(mem), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(netPath, []byte(net), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(uptimePath, []byte(uptime), 0o600); err != nil {
			t.Fatal(err)
		}
	}

	now := time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)
	statfsCalls := 0
	backend := &ProcSystemResourcesBackend{
		procStatPath:    statPath,
		procMeminfoPath: memPath,
		procNetDevPath:  netPath,
		procUptimePath:  uptimePath,
		sysClassNetDir:  sysNetDir,
		diskMountPath:   "/",
		statfsFn: func(string) (uint64, uint64, bool) {
			statfsCalls++
			return 120 * 1024 * 1024 * 1024, 500 * 1024 * 1024 * 1024, true
		},
		nowFn: func() time.Time { return now },
	}

	memFixture := `MemTotal:       16384000 kB
MemFree:         2048000 kB
MemAvailable:    8192000 kB
SwapTotal:       4194304 kB
SwapFree:        3145728 kB
`
	// 1. Cold start: CPU & Net must be nil (strict zero-sleep), while RAM/Swap/Disk/Uptime are immediately populated.
	writeFixtures(
		"cpu  100 0 50 850 0 0 0 0 0 0\n",
		memFixture,
		`Inter-|   Receive |  Transmit
 face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
    lo: 999999 10 0 0 0 0 0 0 999999 10 0 0 0 0 0 0
docker0: 500000 10 0 0 0 0 0 0 500000 10 0 0 0 0 0 0
   wg0: 500000 10 0 0 0 0 0 0 500000 10 0 0 0 0 0 0
wlp0s20f3: 1000 10 0 0 0 0 0 0 2000 10 0 0 0 0 0 0
`,
		"3665.42 12000.00\n",
	)

	r1 := backend.ReadResources()
	if !r1.Available {
		t.Fatalf("expected resources available")
	}
	if r1.CPUPercent != nil {
		t.Fatalf("expected nil CPUPercent on cold start, got %v", *r1.CPUPercent)
	}
	if r1.NetRxBytesPerSec != nil || r1.NetTxBytesPerSec != nil {
		t.Fatalf("expected nil Net speed on cold start")
	}
	if r1.MemoryPercent != 50.0 {
		t.Fatalf("expected MemoryPercent 50.0, got %.1f", r1.MemoryPercent)
	}
	if r1.SwapUsedBytes != 1048576*1024 || r1.SwapTotalBytes != 4194304*1024 {
		t.Fatalf("unexpected swap values: used=%d total=%d", r1.SwapUsedBytes, r1.SwapTotalBytes)
	}
	if r1.DiskPercent != 24.0 {
		t.Fatalf("expected DiskPercent 24.0, got %.1f", r1.DiskPercent)
	}
	if r1.UptimeSec != 3665 {
		t.Fatalf("expected UptimeSec 3665, got %d", r1.UptimeSec)
	}
	if statfsCalls != 1 {
		t.Fatalf("expected 1 statfs call, got %d", statfsCalls)
	}

	// 2. Second poll 2.5s later: delta total=200, idle=150 => busy=50 => 25.0% CPU.
	// Net wlp0s20f3: +25000 RX / 2.5s = 10000 B/s, +5000 TX / 2.5s = 2000 B/s (docker0/wg0/lo ignored).
	now = now.Add(2500 * time.Millisecond)
	writeFixtures(
		"cpu  130 0 70 1000 0 0 0 0 0 0\n",
		memFixture,
		`Inter-|   Receive |  Transmit
 face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
    lo: 9999999 10 0 0 0 0 0 0 9999999 10 0 0 0 0 0 0
docker0: 9999999 10 0 0 0 0 0 0 9999999 10 0 0 0 0 0 0
   wg0: 9999999 10 0 0 0 0 0 0 9999999 10 0 0 0 0 0 0
wlp0s20f3: 26000 20 0 0 0 0 0 0 7000 20 0 0 0 0 0 0
`,
		"3668.00 12000.00\n",
	)

	r2 := backend.ReadResources()
	if r2.CPUPercent == nil || *r2.CPUPercent != 25.0 {
		t.Fatalf("expected CPUPercent 25.0, got %v", r2.CPUPercent)
	}
	if r2.NetRxBytesPerSec == nil || *r2.NetRxBytesPerSec != 10000 {
		t.Fatalf("expected NetRxBytesPerSec 10000, got %v", r2.NetRxBytesPerSec)
	}
	if r2.NetTxBytesPerSec == nil || *r2.NetTxBytesPerSec != 2000 {
		t.Fatalf("expected NetTxBytesPerSec 2000, got %v", r2.NetTxBytesPerSec)
	}
	// Disk must still be cached (still 1 statfs call).
	if statfsCalls != 1 {
		t.Fatalf("expected disk statfs to be cached, got %d calls", statfsCalls)
	}

	// 3. Stale poll 35s later (> 10s stale window AND > 30s disk cache TTL):
	// CPU & Net reset to nil; Disk re-reads statfs.
	now = now.Add(35 * time.Second)
	writeFixtures(
		"cpu  200 0 100 1200 0 0 0 0 0 0\n",
		memFixture,
		`Inter-|   Receive |  Transmit
 face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
wlp0s20f3: 90000 30 0 0 0 0 0 0 40000 30 0 0 0 0 0 0
`,
		"3703.00 12000.00\n",
	)

	r3 := backend.ReadResources()
	if r3.CPUPercent != nil {
		t.Fatalf("expected nil CPUPercent on stale baseline (>10s), got %.1f", *r3.CPUPercent)
	}
	if r3.NetRxBytesPerSec != nil || r3.NetTxBytesPerSec != nil {
		t.Fatalf("expected nil Net speed on stale baseline (>10s)")
	}
	if statfsCalls != 2 {
		t.Fatalf("expected disk statfs cache refresh after 30s, got %d calls", statfsCalls)
	}
}

func TestDiscoverPhysicalMountsFiltersAndDeduplicates(t *testing.T) {
	dir := t.TempDir()
	mountsPath := filepath.Join(dir, "mounts")
	content := `/dev/nvme0n1p5 / ext4 rw,relatime 0 0
/dev/nvme0n1p5 /var/snap/docker/common ext4 rw,relatime 0 0
/dev/nvme0n1p1 /boot/efi vfat rw 0 0
/dev/loop0 /snap/core24/2124 squashfs ro 0 0
tmpfs /run tmpfs rw 0 0
/dev/nvme1n1p1 /data ext4 rw,relatime 0 0
`
	if err := os.WriteFile(mountsPath, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}

	got := discoverPhysicalMounts(mountsPath, "/")
	if len(got) != 2 || got[0] != "/" || got[1] != "/data" {
		t.Fatalf("expected [/ /data], got %v", got)
	}
}

func TestProcSystemResourcesBackendRapidCallsPreserveDeltaAndLastReading(t *testing.T) {
	dir := t.TempDir()
	statPath := filepath.Join(dir, "stat")
	netPath := filepath.Join(dir, "net_dev")
	sysNetDir := filepath.Join(dir, "sys_net")
	if err := os.MkdirAll(filepath.Join(sysNetDir, "wlp0s20f3", "device"), 0o755); err != nil {
		t.Fatal(err)
	}

	writeSample := func(cpuLine string, rx, tx uint64) {
		if err := os.WriteFile(statPath, []byte(cpuLine), 0o600); err != nil {
			t.Fatal(err)
		}
		netBody := "Inter-|   Receive |  Transmit\n" +
			" face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n" +
			"wlp0s20f3: " + strconv.FormatUint(rx, 10) + " 1 0 0 0 0 0 0 " + strconv.FormatUint(tx, 10) + " 1 0 0 0 0 0 0\n"
		if err := os.WriteFile(netPath, []byte(netBody), 0o600); err != nil {
			t.Fatal(err)
		}
	}

	now := time.Date(2026, 4, 1, 12, 0, 0, 0, time.UTC)
	backend := &ProcSystemResourcesBackend{
		procStatPath:   statPath,
		procNetDevPath: netPath,
		sysClassNetDir: sysNetDir,
		nowFn:          func() time.Time { return now },
	}

	// Sample 0 (baseline)
	writeSample("cpu  100 0 0 900 0 0 0 0 0 0\n", 1000, 500)
	_ = backend.ReadResources()

	// Sample 1 (+1s): 50% CPU (50 busy / 100 total), 2000 B/s RX, 1000 B/s TX.
	now = now.Add(1 * time.Second)
	writeSample("cpu  150 0 0 950 0 0 0 0 0 0\n", 3000, 1500)
	r1 := backend.ReadResources()
	if r1.CPUPercent == nil || *r1.CPUPercent != 50.0 {
		t.Fatalf("expected 50.0%% CPU, got %+v", r1.CPUPercent)
	}
	if r1.NetRxBytesPerSec == nil || *r1.NetRxBytesPerSec != 2000 || r1.NetTxBytesPerSec == nil || *r1.NetTxBytesPerSec != 1000 {
		t.Fatalf("expected 2000/1000 B/s net, got rx=%v tx=%v", r1.NetRxBytesPerSec, r1.NetTxBytesPerSec)
	}

	// Rapid call only +20ms later (below 250ms min window) with unchanged counters:
	// must NOT blank out to nil and must NOT shift prevCPU/prevNet baseline.
	now = now.Add(20 * time.Millisecond)
	rRapid := backend.ReadResources()
	if rRapid.CPUPercent == nil || *rRapid.CPUPercent != 50.0 {
		t.Fatalf("expected cached 50.0%% CPU during rapid burst, got %+v", rRapid.CPUPercent)
	}
	if rRapid.NetRxBytesPerSec == nil || *rRapid.NetRxBytesPerSec != 2000 {
		t.Fatalf("expected cached 2000 B/s RX during rapid burst, got %+v", rRapid.NetRxBytesPerSec)
	}
}
