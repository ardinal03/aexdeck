package main

import (
	"log"
	"os"
	"os/signal"
	"sync"
	"syscall"

	"ubuntu-control-panel/internal/config"
	"ubuntu-control-panel/internal/desktop"
	"ubuntu-control-panel/internal/service"
	"ubuntu-control-panel/internal/singleinstance"
)

func main() {
	cfg := config.Load()

	logFile, err := os.OpenFile(cfg.LogFile, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0600)
	if err == nil {
		log.SetOutput(logFile)
		defer logFile.Close()
	}
	log.SetFlags(log.LstdFlags)
	if cfg.Development {
		log.SetFlags(log.LstdFlags | log.Lmicroseconds)
		log.Printf("starting development instance")
	} else {
		log.Printf("starting production instance")
	}

	if singleinstance.TryOpen(cfg.ConfigDir, cfg.RuntimeName) {
		log.Printf("existing instance notified")
		return
	}

	instance, err := singleinstance.Acquire(cfg.ConfigDir, cfg.RuntimeName)
	if err != nil {
		// One final repeat-launch check handles a race between two processes.
		if singleinstance.TryOpen(cfg.ConfigDir, cfg.RuntimeName) {
			return
		}
		log.Printf("could not acquire single-instance lock: %v", err)
		return
	}
	defer instance.Close()

	background, err := service.Start(cfg.DataDir, cfg.HTTPSPort, cfg.MDNSPort, cfg.Development)
	if err != nil {
		log.Printf("background service startup failed: %v", err)
		return
	}

	var shutdownOnce sync.Once
	shutdown := func() {
		shutdownOnce.Do(func() {
			log.Printf("shutting down")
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

	log.Printf("background services ready; HTTPS port: %d", cfg.HTTPSPort)
	desktop.Run(cfg.RuntimeName, background.GetConnManager(), background.GetStore(), shutdown)
}
