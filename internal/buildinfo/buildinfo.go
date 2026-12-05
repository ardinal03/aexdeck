package buildinfo

import "fmt"

// Version, Commit, and BuildDate are stamped at compile time via -ldflags.
var (
	Version   = "1.2.0-dev"
	Commit    = "unknown"
	BuildDate = "unknown"
)

// Summary returns a human-readable build identifier for CLI and diagnostics.
func Summary() string {
	return fmt.Sprintf("ubuntu-control-panel %s (commit %s, built %s)", Version, Commit, BuildDate)
}
