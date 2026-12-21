package main

import (
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/signal"
	"sync"
	"syscall"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/config"
	"aexdeck/internal/desktop"
	"aexdeck/internal/service"
	"aexdeck/internal/singleinstance"
)

const maxLogFileBytes int64 = 5 * 1024 * 1024 // 5 MiB

func rotateLogIfOversized(path string, maxBytes int64) {
	if maxBytes <= 0 || path == "" {
		return
	}
	info, err := os.Lstat(path)
	if err != nil || info.Mode()&os.ModeSymlink != 0 || !info.Mode().IsRegular() || info.Size() < maxBytes {
		return
	}
	rotateLogFile(path)
}

func rotateLogFile(path string) {
	backup := path + ".1"
	if info, err := os.Lstat(backup); err == nil && (info.Mode()&os.ModeSymlink != 0 || info.Mode().IsRegular()) {
		_ = os.Remove(backup)
	}
	if err := os.Rename(path, backup); err == nil {
		_ = os.Chmod(backup, 0600)
	}
}

func openLogFileStrict(path string) (*os.File, int64, error) {
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND|syscall.O_NOFOLLOW, 0600)
	if err != nil {
		return nil, 0, err
	}
	info, err := f.Stat()
	if err != nil {
		_ = f.Close()
		return nil, 0, err
	}
	if !info.Mode().IsRegular() {
		_ = f.Close()
		return nil, 0, fmt.Errorf("log path %s is not a regular file", path)
	}
	_ = f.Chmod(0600)
	return f, info.Size(), nil
}

type rotatingLogWriter struct {
	mu       sync.Mutex
	path     string
	maxBytes int64
	file     *os.File
	size     int64
}

func newRotatingLogWriter(path string, maxBytes int64) (*rotatingLogWriter, error) {
	rotateLogIfOversized(path, maxBytes)
	f, size, err := openLogFileStrict(path)
	if err != nil {
		return nil, err
	}
	return &rotatingLogWriter{
		path:     path,
		maxBytes: maxBytes,
		file:     f,
		size:     size,
	}, nil
}

func (w *rotatingLogWriter) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()

	if w.file == nil {
		return 0, os.ErrClosed
	}
	if w.maxBytes > 0 && w.size > 0 && w.size+int64(len(p)) > w.maxBytes {
		_ = w.file.Close()
		w.file = nil
		rotateLogFile(w.path)
		f, size, err := openLogFileStrict(w.path)
		if err != nil {
			return 0, err
		}
		w.file = f
		w.size = size
	}
	n, err := w.file.Write(p)
	w.size += int64(n)
	return n, err
}

func (w *rotatingLogWriter) Close() error {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.file == nil {
		return nil
	}
	err := w.file.Close()
	w.file = nil
	return err
}

func setupLogging(logPath string, debug bool) io.Closer {
	level := slog.LevelInfo
	if debug {
		level = slog.LevelDebug
	}

	var output io.Writer = os.Stderr
	var logCloser io.Closer
	if rw, err := newRotatingLogWriter(logPath, maxLogFileBytes); err == nil {
		logCloser = rw
		// Mirror to stderr when running under systemd/journald or explicit --debug.
		if debug || os.Getenv("JOURNAL_STREAM") != "" {
			output = io.MultiWriter(rw, os.Stderr)
		} else {
			output = rw
		}
	}

	logger := slog.New(slog.NewTextHandler(output, &slog.HandlerOptions{
		Level: level,
	}))
	slog.SetDefault(logger)
	return logCloser
}

type cliAction int

const (
	actionRun cliAction = iota
	actionVersion
	actionDoctor
	actionExt
	actionHelp
)

type cliOptions struct {
	action     cliAction
	debug      bool
	background bool
	extArgs    []string
}

func parseCLIArgs(args []string) cliOptions {
	opts := cliOptions{action: actionRun}
	for i := 0; i < len(args); i++ {
		arg := args[i]
		switch arg {
		case "--version", "-version", "-v", "version":
			opts.action = actionVersion
		case "doctor", "--doctor":
			opts.action = actionDoctor
		case "ext":
			opts.action = actionExt
			opts.extArgs = append([]string(nil), args[i+1:]...)
			return opts
		case "--help", "-h", "help":
			opts.action = actionHelp
		case "--debug", "-debug":
			opts.debug = true
		case "--background", "-background":
			opts.background = true
		}
	}
	return opts
}

func printUsage(w io.Writer) {
	fmt.Fprintf(w, "%s\n\n", buildinfo.Summary())
	fmt.Fprintln(w, "Usage:")
	fmt.Fprintln(w, "  aexdeck [flags]            Start desktop app & tray daemon")
	fmt.Fprintln(w, "  aexdeck ext <subcommand>   Manage pluggable extensions (list, enable, disable, info)")
	fmt.Fprintln(w, "  aexdeck doctor             Inspect Ubuntu prerequisites & permissions")
	fmt.Fprintln(w, "  aexdeck --version          Print version and build metadata")
	fmt.Fprintln(w, "\nFlags:")
	fmt.Fprintln(w, "  --background                            Start silently in system tray without opening the window")
	fmt.Fprintln(w, "  --debug                                 Enable verbose debug logging")
	fmt.Fprintln(w, "  -h, --help                              Show this help message")
}

func handleExistingInstance(configDir, runtimeName string, background bool) bool {
	if background {
		if singleinstance.IsRunning(configDir, runtimeName) {
			slog.Info("existing instance already running; skipping background launch")
			return true
		}
		return false
	}
	if singleinstance.TryOpen(configDir, runtimeName) {
		slog.Info("existing instance notified")
		return true
	}
	return false
}

func main() {
	os.Exit(run(os.Args[1:]))
}

func run(args []string) int {
	opts := parseCLIArgs(args)

	switch opts.action {
	case actionVersion:
		fmt.Println(buildinfo.Summary())
		return 0
	case actionHelp:
		printUsage(os.Stdout)
		return 0
	}

	cfg := config.Load()

	if opts.action == actionDoctor {
		return runDoctor(os.Stdout, cfg, defaultDoctorDeps(cfg))
	}
	if opts.action == actionExt {
		return runExtCommand(os.Stdout, cfg, opts.extArgs)
	}

	// Check/acquire single-instance lock BEFORE setupLogging so a repeat launch
	// never rotates application.log out from under an already-running daemon.
	if handleExistingInstance(cfg.ConfigDir, cfg.RuntimeName, opts.background) {
		return 0
	}

	instance, err := singleinstance.Acquire(cfg.ConfigDir, cfg.RuntimeName)
	if err != nil {
		// One final repeat-launch check handles a race between two processes.
		if handleExistingInstance(cfg.ConfigDir, cfg.RuntimeName, opts.background) {
			return 0
		}
		fmt.Fprintf(os.Stderr, "could not acquire single-instance lock: %v\n", err)
		return 1
	}
	defer instance.Close()

	debug := opts.debug || cfg.Development || os.Getenv("AEXDECK_DEBUG") == "1"
	logCloser := setupLogging(cfg.LogFile, debug)
	var closeLogOnce sync.Once
	closeLog := func() {
		closeLogOnce.Do(func() {
			if logCloser != nil {
				_ = logCloser.Close()
			}
		})
	}
	defer closeLog()

	slog.Info("starting aexdeck",
		"version", buildinfo.Version,
		"commit", buildinfo.Commit,
		"development", cfg.Development,
		"background", opts.background,
		"https_port", cfg.HTTPSPort,
	)

	background, err := service.StartWithConfigDir(cfg.ConfigDir, cfg.DataDir, cfg.HTTPSPort, cfg.MDNSPort, cfg.Development)
	if err != nil {
		slog.Error("background service startup failed", "error", err)
		return 1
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

	instance.ReceiveCommands(desktop.OpenCurrent, func() {
		if extMgr := background.GetExtensionManager(); extMgr != nil {
			extMgr.Rescan()
		}
	})

	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGINT, syscall.SIGTERM, syscall.SIGHUP)
	defer signal.Stop(signals)
	go func() {
		<-signals
		if !desktop.QuitCurrent() {
			shutdown()
			closeLog()
			os.Exit(0)
		}
	}()

	slog.Info("background services ready", "https_port", cfg.HTTPSPort)
	desktop.Run(cfg.RuntimeName, background.GetConnManager(), background.GetStore(), background.GetExtensionManager(), shutdown, !opts.background)
	return 0
}
