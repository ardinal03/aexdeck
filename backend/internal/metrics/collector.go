package metrics

import (
	"context"
	"os/exec"
	"strconv"
	"strings"
	"time"

	"github.com/shirou/gopsutil/v3/cpu"
	"github.com/shirou/gopsutil/v3/disk"
	"github.com/shirou/gopsutil/v3/host"
	"github.com/shirou/gopsutil/v3/mem"
)

type MetricsCollector interface {
	CollectSnapshot(ctx context.Context) (*SystemMetricsDto, error)
}

type DefaultMetricsCollector struct{}

func NewMetricsCollector() MetricsCollector {
	return &DefaultMetricsCollector{}
}

func (c *DefaultMetricsCollector) CollectSnapshot(ctx context.Context) (*SystemMetricsDto, error) {
	now := time.Now().Unix()

	// CPU Metrics
	cpuPercent, err := cpu.PercentWithContext(ctx, 0, false)
	cpuVal := 0.0
	if err == nil && len(cpuPercent) > 0 {
		cpuVal = cpuPercent[0]
	}

	cpuCores, _ := cpu.CountsWithContext(ctx, true)

	// CPU Temp (optional attempt)
	var cpuTemp *float64
	sensors, err := host.SensorsTemperaturesWithContext(ctx)
	if err == nil {
		for _, s := range sensors {
			if strings.Contains(strings.ToLower(s.SensorKey), "cpu") || strings.Contains(strings.ToLower(s.SensorKey), "core") || strings.Contains(strings.ToLower(s.SensorKey), "package") {
				t := s.Temperature
				cpuTemp = &t
				break
			}
		}
	}

	// RAM Metrics
	vMem, err := mem.VirtualMemoryWithContext(ctx)
	var ramDto RamMetricsDto
	if err == nil {
		ramDto = RamMetricsDto{
			UsedBytes:    vMem.Used,
			TotalBytes:   vMem.Total,
			UsagePercent: vMem.UsedPercent,
		}
	}

	// Disk Metrics (Root partition "/")
	diskStat, err := disk.UsageWithContext(ctx, "/")
	var diskDto DiskMetricsDto
	if err == nil {
		diskDto = DiskMetricsDto{
			UsedBytes:    diskStat.Used,
			TotalBytes:   diskStat.Total,
			UsagePercent: diskStat.UsedPercent,
		}
	}

	// Uptime
	hostInfo, err := host.InfoWithContext(ctx)
	var uptime int64
	if err == nil {
		uptime = int64(hostInfo.Uptime)
	}

	// GPU Metrics (NVIDIA)
	gpuDto := collectGpuMetrics(ctx)

	snapshot := &SystemMetricsDto{
		Timestamp: now,
		CPU: CpuMetricsDto{
			UsagePercent: cpuVal,
			Cores:        cpuCores,
			TempCelsius:  cpuTemp,
		},
		RAM:           ramDto,
		GPU:           gpuDto,
		Disk:          diskDto,
		UptimeSeconds: uptime,
	}

	return snapshot, nil
}

func collectGpuMetrics(ctx context.Context) *GpuMetricsDto {
	// Execute nvidia-smi with 5 queried metrics
	cmd := exec.CommandContext(ctx, "nvidia-smi",
		"--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu",
		"--format=csv,noheader,nounits")

	out, err := cmd.Output()
	if err != nil {
		return nil
	}

	line := strings.TrimSpace(string(out))
	if line == "" {
		return nil
	}

	parts := strings.Split(line, ",")
	if len(parts) < 5 {
		return nil
	}

	name := strings.TrimSpace(parts[0])
	usagePct, _ := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
	memUsedMB, _ := strconv.ParseUint(strings.TrimSpace(parts[2]), 10, 64)
	memTotalMB, _ := strconv.ParseUint(strings.TrimSpace(parts[3]), 10, 64)
	tempC, errTemp := strconv.ParseFloat(strings.TrimSpace(parts[4]), 64)

	var tempPtr *float64
	if errTemp == nil {
		tempPtr = &tempC
	}

	return &GpuMetricsDto{
		Name:             name,
		UsagePercent:     usagePct,
		MemoryUsedBytes:  memUsedMB * 1024 * 1024,
		MemoryTotalBytes: memTotalMB * 1024 * 1024,
		TempCelsius:      tempPtr,
	}
}
