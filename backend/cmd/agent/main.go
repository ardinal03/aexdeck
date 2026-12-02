package main

import (
	"context"
	"crypto/tls"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"ubuntu-control-panel/backend/internal/api/handlers"
	"ubuntu-control-panel/backend/internal/api/middleware"
	"ubuntu-control-panel/backend/internal/api/sse"
	"ubuntu-control-panel/backend/internal/applications"
	"ubuntu-control-panel/backend/internal/audio"
	"ubuntu-control-panel/backend/internal/auth"
	"ubuntu-control-panel/backend/internal/browser"
	"ubuntu-control-panel/backend/internal/config"
	"ubuntu-control-panel/backend/internal/discovery"
	"ubuntu-control-panel/backend/internal/media"
	"ubuntu-control-panel/backend/internal/metrics"
	"ubuntu-control-panel/backend/internal/tlsconfig"
)

func main() {
	logger := slog.New(slog.NewTextHandler(os.Stdout, nil))
	slog.SetDefault(logger)

	slog.Info("Starting Ubuntu Control Panel Agent Daemon...")

	cfg, err := config.LoadConfig()
	if err != nil {
		slog.Error("Failed to load configuration", "error", err)
		os.Exit(1)
	}

	// Generate a PIN only when none is active or the previous PIN has expired.
	if cfg.PairingPIN == "" || cfg.PinExpiresAt <= 0 || time.Now().Unix() >= cfg.PinExpiresAt {
		pin, err := auth.GeneratePIN()
		if err != nil {
			slog.Error("Failed to generate pairing PIN", "error", err)
			os.Exit(1)
		}
		cfg.PairingPIN = pin
		cfg.PinExpiresAt = time.Now().Add(24 * time.Hour).Unix()
	}

	if err := config.SaveConfig(cfg); err != nil {
		slog.Error("Failed to save startup configuration", "error", err)
		os.Exit(1)
	}

	slog.Info("==========================================")
	slog.Info(fmt.Sprintf("=== PAIRING PIN: %s ===", cfg.PairingPIN))
	slog.Info("==========================================")

	collector := metrics.NewMetricsCollector()
	broadcaster := sse.NewSSEBroadcaster(collector)
	systemHandler := handlers.NewSystemHandler(collector)

	chromeClient := browser.NewChromeClient()
	browserHandler := handlers.NewBrowserHandler(chromeClient)

	appHandler := handlers.NewApplicationsHandler()

	audioController := audio.NewAudioController()
	audioHandler := handlers.NewAudioHandler(audioController)

	mediaController := media.NewMediaController()
	mediaHandler := handlers.NewMediaHandler(mediaController)

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	// Start SSE Broadcaster in background
	go broadcaster.Start(ctx)

	mux := http.NewServeMux()

	// Unauthenticated routes
	mux.HandleFunc("GET /api/v1/health", handlers.HealthHandler)
	mux.HandleFunc("POST /api/v1/pair", handlers.PairHandler)

	// Authenticated routes
	mux.HandleFunc("POST /api/v1/unpair", handlers.UnpairHandler)
	mux.HandleFunc("GET /api/v1/devices", handlers.DevicesHandler)
	mux.HandleFunc("PATCH /api/v1/devices/{id}", handlers.RenameDeviceHandler)
	mux.HandleFunc("DELETE /api/v1/devices/{id}", handlers.RevokeDeviceHandler)
	mux.HandleFunc("GET /api/v1/system/snapshot", systemHandler.SnapshotHandler)
	mux.Handle("GET /api/v1/events", broadcaster)

	// Phase 2 Routes - Chrome Browser
	mux.HandleFunc("GET /api/v1/browser/tabs", browserHandler.GetTabsHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs", browserHandler.NewTabHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/{id}/activate", browserHandler.ActivateTabHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/index/{index}/activate", browserHandler.ActivateTabIndexHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/next", browserHandler.NextTabHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/previous", browserHandler.PreviousTabHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/close-active", browserHandler.CloseActiveTabHandler)
	mux.HandleFunc("POST /api/v1/browser/tabs/reload-active", browserHandler.ReloadActiveTabHandler)

	// Applications
	mux.HandleFunc("POST /api/v1/applications/{appID}/launch", appHandler.LaunchHandler)

	// Audio
	mux.HandleFunc("GET /api/v1/audio/status", audioHandler.GetStatusHandler)
	mux.HandleFunc("POST /api/v1/audio/volume", audioHandler.SetVolumeHandler)
	mux.HandleFunc("POST /api/v1/audio/mute", audioHandler.SetMuteHandler)

	// Media
	mux.HandleFunc("GET /api/v1/media/status", mediaHandler.GetStatusHandler)
	mux.HandleFunc("POST /api/v1/media/{action}", mediaHandler.ActionHandler)

	// Silence unused package import warning
	_ = applications.ApplicationCandidates

	// Wrap entire mux with AuthMiddleware
	handler := middleware.AuthMiddleware(mux)

	port := cfg.ServerPort
	if port == 0 {
		port = 8080
	}

	listenHost := cfg.ListenHost
	if envHost := os.Getenv("UCP_LISTEN_HOST"); envHost != "" {
		listenHost = envHost
	}
	if listenHost == "" {
		listenHost = "0.0.0.0"
	}
	if ip := net.ParseIP(listenHost); ip == nil {
		slog.Error("Invalid UCP_LISTEN_HOST/listen_host", "host", listenHost)
		os.Exit(1)
	}
	addr := net.JoinHostPort(listenHost, fmt.Sprintf("%d", port))

	cfgDir, err := config.GetStateDir()
	if err != nil {
		slog.Error("Failed to resolve TLS certificate directory", "error", err)
		os.Exit(1)
	}
	tlsDir := filepath.Join(cfgDir, "tls")
	certPath, keyPath, fingerprint, err := tlsconfig.EnsureCertificate(tlsDir)
	if err != nil {
		slog.Error("Failed to initialize TLS certificate", "error", err)
		os.Exit(1)
	}
	cfg.TLSCertPath = certPath
	cfg.TLSKeyPath = keyPath
	cfg.TLSFingerprint = fingerprint
	if err := config.SaveConfig(cfg); err != nil {
		slog.Error("Failed to save TLS configuration", "error", err)
		os.Exit(1)
	}

	server := &http.Server{
		Addr:         addr,
		Handler:      handler,
		ReadTimeout:  15 * time.Second,
		WriteTimeout: 0,
		IdleTimeout:  60 * time.Second,
		TLSConfig: &tls.Config{
			MinVersion: tls.VersionTLS12,
		},
	}

	// Start mDNS discovery advertisement
	mdnsService, err := discovery.StartMDNS(port, fingerprint)
	if err != nil {
		slog.Warn("Failed to start mDNS discovery", "error", err)
	}

	go func() {
		slog.Info(fmt.Sprintf("Ubuntu Agent listening on HTTPS %s", addr), "tls_fingerprint", fingerprint)
		if err := server.ListenAndServeTLS(certPath, keyPath); err != nil && err != http.ErrServerClosed {
			slog.Error("HTTPS server failed", "error", err)
			os.Exit(1)
		}
	}()

	// Graceful Shutdown
	quit := make(chan os.Signal, 1)
	signal.Notify(quit, syscall.SIGINT, syscall.SIGTERM)
	<-quit

	slog.Info("Shutting down Ubuntu Agent server gracefully...")

	if mdnsService != nil {
		mdnsService.Stop()
	}

	shutdownCtx, shutdownCancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer shutdownCancel()

	if err := server.Shutdown(shutdownCtx); err != nil {
		slog.Error("Server forced to shutdown", "error", err)
	}

	slog.Info("Ubuntu Agent stopped.")
}
