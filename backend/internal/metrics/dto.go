package metrics

type SystemMetricsDto struct {
	Timestamp     int64          `json:"timestamp"`
	CPU           CpuMetricsDto  `json:"cpu"`
	RAM           RamMetricsDto  `json:"ram"`
	GPU           *GpuMetricsDto `json:"gpu,omitempty"`
	Disk          DiskMetricsDto `json:"disk"`
	UptimeSeconds int64          `json:"uptime_seconds"`
}

type CpuMetricsDto struct {
	UsagePercent float64  `json:"usage_percent"`
	Cores        int      `json:"cores"`
	TempCelsius  *float64 `json:"temp_celsius,omitempty"`
}

type RamMetricsDto struct {
	UsedBytes    uint64  `json:"used_bytes"`
	TotalBytes   uint64  `json:"total_bytes"`
	UsagePercent float64 `json:"usage_percent"`
}

type GpuMetricsDto struct {
	Name             string   `json:"name"`
	UsagePercent     float64  `json:"usage_percent"`
	MemoryUsedBytes  uint64   `json:"memory_used_bytes"`
	MemoryTotalBytes uint64   `json:"memory_total_bytes"`
	TempCelsius      *float64 `json:"temp_celsius,omitempty"`
}

type DiskMetricsDto struct {
	UsedBytes    uint64  `json:"used_bytes"`
	TotalBytes   uint64  `json:"total_bytes"`
	UsagePercent float64 `json:"usage_percent"`
}
