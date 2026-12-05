package main

import (
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/signal"
	"sync"
	"syscall"

	"ubuntu-control-panel/internal/buildinfo"
	"ubuntu-control-panel/internal/config"
	"ubuntu-control-panel/internal/desktop"
	"ubuntu-control-panel/internal/service"
	"ubuntu-control-panel/internal/singleinstance"
)

const maxLogFileBytes int64 = 5 * 1024 * 1024 // 5 MiB

func rotateLogIfOversized(path string, maxBytes int64) {
	if maxBytes <= 0 || path == "" {
		return
	}
	info, err := os.Stat(path)
	if err != nil || info.IsDir() || info.Size() < maxBytes {
		return
	}
	backup := path + ".1"
	_ = os.Remove(backup)
	if err := os.Rename(path, backup); err == nil {
		_ = os.Chmod(backup, 0600)
	}
}

func setupLogging(logPath string, debug bool) *os.File {
	rotateLogIfOversized(logPath, maxLogFileBytes)
	level := slog.LevelInfo
	if debug {
		level = slog.LevelDebug
	}

	var output io.Writer = os.Stderr
	var logFile *os.File
	if f, err := os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0600); err == nil {
		_ = f.Chmod(0600)
		logFile = f
		// Mirror to stderr when running under systemd/journald or explicit --debug.
		if debug || os.Getenv("JOURNAL_STREAM") != "" {
			output = io.MultiWriter(f, os.Stderr)
		} else {
			output = f
		}
	}

	logger := slog.New(slog.NewTextHandler(output, &slog.HandlerOptions{
		Level: level,
	}))
	slog.SetDefault(logger)
	return logFile
}

type cliAction int

const (
	actionRun cliAction = iota
	actionVersion
	actionDoctor
	actionHelp
)

type cliOptions struct {
	action cliAction
	debug  bool
}

func parseCLIArgs(args []string) cliOptions {
	opts := cliOptions{action: actionRun}
	for _, arg := range args {
		switch arg {
		case "--version", "-version", "-v", "version":
			opts.action = actionVersion
		case "doctor", "--doctor":
			opts.action = actionDoctor
		case "--help", "-h", "help":
			opts.action = actionHelp
		case "--debug", "-debug":
			opts.debug = true
		}
	}
	return opts
}

func printUsage(w io.Writer) {
	fmt.Fprintf(w, "%s\n\n", buildinfo.Summary())
	fmt.Fprintln(w, "Usage:")
	fmt.Fprintln(w, "  ubuntu-control-panel [flags]            Start desktop tray daemon")
	fmt.Fprintln(w, "  ubuntu-control-panel doctor             Inspect Ubuntu prerequisites & permissions")
	fmt.Fprintln(w, "  ubuntu-control-panel --version          Print version and build metadata")
	fmt.Fprintln(w, "\nFlags:")
	fmt.Fprintln(w, "  --debug                                 Enable verbose debug logging")
	fmt.Fprintln(w, "  -h, --help                              Show this help message")
}

func main() {
	cfg := config.Load()
	opts := parseCLIArgs(os.Args[1:])

	switch opts.action {
	case actionVersion:
		fmt.Println(buildinfo.Summary())
		return
	case actionHelp:
		printUsage(os.Stdout)
		return
	case actionDoctor:
		os.Exit(runDoctor(os.Stdout, cfg, defaultDoctorDeps()))
	}

	debug := opts.debug || cfg.Development || os.Getenv("UCP_DEBUG") == "1"
	logFile := setupLogging(cfg.LogFile, debug)
	if logFile != nil {
		defer logFile.Close()
	}

	slog.Info("starting ubuntu-control-panel",
		"version", buildinfo.Version,
		"commit", buildinfo.Commit,
		"development", cfg.Development,
		"https_port", cfg.HTTPSPort,
	)

	if singleinstance.TryOpen(cfg.ConfigDir, cfg.RuntimeName) {
		slog.Info("existing instance notified")
		return
	}

	instance, err := singleinstance.Acquire(cfg.ConfigDir, cfg.RuntimeName)
	if err != nil {
		// One final repeat-launch check handles a race between two processes.
		if singleinstance.TryOpen(cfg.ConfigDir, cfg.RuntimeName) {
			return
		}
		slog.Error("could not acquire single-instance lock", "error", err)
		return
	}
	defer instance.Close()

	background, err := service.Start(cfg.DataDir, cfg.HTTPSPort, cfg.MDNSPort, cfg.Development)
	if err != nil {
		slog.Error("background service startup failed", "error", err)
		return
	}

	var shutdownOnce sync.Once
	shutdown := func() {
		shutdownOnce.Do(func() {
			slog.Info("shutting down")
			background.Shutdown()
			_ = instance.Close()
		})
	}
	defer shutdown()

	instance.ReceiveOpen(desktop.OpenCurrent)

	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGINT, syscall.SIGTERM, syscall.SIGHUP)
	go func() {
		<-signals
		if !desktop.QuitCurrent() {
			shutdown()
			os.Exit(0)
		}
	}()

	slog.Info("background services ready", "https_port", cfg.HTTPSPort)
	desktop.Run(cfg.RuntimeName, background.GetConnManager(), background.GetStore(), shutdown)
}
