package metrics

import (
	"context"
	"testing"
)

func TestMetricsCollectorSnapshot(t *testing.T) {
	collector := NewMetricsCollector()
	metrics, err := collector.CollectSnapshot(context.Background())

	if err != nil {
		t.Fatalf("Expected no error collecting snapshot, got %v", err)
	}

	if metrics == nil {
		t.Fatalf("Expected non-nil metrics snapshot")
	}

	if metrics.CPU.Cores <= 0 {
		t.Errorf("Expected CPU Cores > 0, got %d", metrics.CPU.Cores)
	}

	if metrics.RAM.TotalBytes <= 0 {
		t.Errorf("Expected RAM TotalBytes > 0, got %d", metrics.RAM.TotalBytes)
	}

	if metrics.Disk.TotalBytes <= 0 {
		t.Errorf("Expected Disk TotalBytes > 0, got %d", metrics.Disk.TotalBytes)
	}
}
