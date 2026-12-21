package service

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
	"unicode"

	"aexdeck/internal/buildinfo"
	"aexdeck/internal/connmanager"
	"aexdeck/internal/desktop"
	"aexdeck/internal/discovery"
	"aexdeck/internal/extmanager"
	"aexdeck/internal/identity"
	"aexdeck/internal/transport"
	"aexdeck/internal/transport/ip"
)

type Background struct {
	server       *http.Server
	discovery    *discovery.Manager
	connManager  *connmanager.Manager
	hostIdentity *identity.HostIdentity
	store        *identity.Store
	volumeCtrl   *VolumeController
	mediaCtrl    *MediaController
	displayCtrl  *DisplayController
	batteryCtrl  *BatteryController
	appsCtrl     *AppsController
	audioCtrl    *AudioController
	webCtrl         *WebController
	powerCtrl       *PowerController
	extMgr          *extmanager.Manager
	connectNotifier *HostConnectionNotifier
	closers         []io.Closer
	cancelBg        context.CancelFunc
}

const certRenewalLeadTime = 30 * 24 * time.Hour

func validatePrivateKeyFileMode(keyPath string) error {
	info, err := os.Lstat(keyPath)
	if err != nil {
		return err
	}
	if info.Mode()&os.ModeSymlink != 0 || !info.Mode().IsRegular() {
		return fmt.Errorf("private key path %s is not a regular file", keyPath)
	}
	if info.Mode().Perm()&0o077 != 0 {
		return fmt.Errorf("private key %s has overly permissive mode %04o (expected 0600)", keyPath, info.Mode().Perm())
	}
	return nil
}

func isValidLocalCertificate(certPath, keyPath string, now time.Time) bool {
	if err := validatePrivateKeyFileMode(keyPath); err != nil {
		return false
	}
	pair, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil || len(pair.Certificate) == 0 {
		return false
	}
	leaf, err := x509.ParseCertificate(pair.Certificate[0])
	if err != nil {
		return false
	}
	if now.Before(leaf.NotBefore) {
		return false
	}
	if leaf.NotAfter.Sub(now) < certRenewalLeadTime {
		return false
	}
	return true
}

func writePrivateFileAtomic(path string, data []byte) error {
	dir := filepath.Dir(path)
	f, err := os.CreateTemp(dir, ".aexdeck-tmp-*")
	if err != nil {
		return err
	}
	tmpPath := f.Name()
	cleanup := func() {
		_ = os.Remove(tmpPath)
	}
	if err := f.Chmod(0600); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		cleanup()
		return err
	}
	if err := f.Close(); err != nil {
		cleanup()
		return err
	}
	if err := os.Rename(tmpPath, path); err != nil {
		cleanup()
		return err
	}
	if dirFile, err := os.Open(dir); err == nil {
		_ = dirFile.Sync()
		_ = dirFile.Close()
	}
	return nil
}

func newRandomCertSerial() (*big.Int, error) {
	limit := new(big.Int).Lsh(big.NewInt(1), 128)
	serial, err := rand.Int(rand.Reader, limit)
	if err != nil {
		return nil, err
	}
	if serial.Sign() <= 0 {
		return big.NewInt(1), nil
	}
	return serial, nil
}

func ensureCertificate(dir string) (string, string, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", "", err
	}
	if err := os.Chmod(dir, 0700); err != nil {
		return "", "", err
	}
	certPath := filepath.Join(dir, "cert.pem")
	keyPath := filepath.Join(dir, "key.pem")
	if err := validatePrivateKeyFileMode(keyPath); err != nil && !errors.Is(err, os.ErrNotExist) {
		return "", "", err
	}
	if isValidLocalCertificate(certPath, keyPath, time.Now()) {
		info, err := os.Lstat(certPath)
		if err != nil {
			return "", "", err
		}
		if info.Mode()&os.ModeSymlink != 0 || !info.Mode().IsRegular() {
			return "", "", fmt.Errorf("certificate path %s is not a regular file", certPath)
		}
		if err := os.Chmod(certPath, 0600); err != nil {
			return "", "", err
		}
		if err := os.Chmod(keyPath, 0600); err != nil {
			return "", "", err
		}
		return certPath, keyPath, nil
	}
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return "", "", err
	}
	serial, err := newRandomCertSerial()
	if err != nil {
		return "", "", err
	}
	template := x509.Certificate{
		SerialNumber: serial,
		Subject:      pkix.Name{CommonName: "AEXDeck"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(365 * 24 * time.Hour),
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  localCertIPs(),
		DNSNames:     []string{"localhost"},
	}
	der, err := x509.CreateCertificate(rand.Reader, &template, &template, &key.PublicKey, key)
	if err != nil {
		return "", "", err
	}
	certPEM := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyPEM := pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)})
	defer clear(keyPEM)
	if err := writePrivateFileAtomic(certPath, certPEM); err != nil {
		return "", "", err
	}
	if err := writePrivateFileAtomic(keyPath, keyPEM); err != nil {
		return "", "", err
	}
	return certPath, keyPath, nil
}

func localCertIPs() []net.IP {
	ips := []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("0.0.0.0")}
	seen := map[string]bool{"127.0.0.1": true, "0.0.0.0": true}
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return ips
	}
	for _, addr := range addrs {
		ipNet, ok := addr.(*net.IPNet)
		if !ok || ipNet.IP == nil || ipNet.IP.IsLoopback() || ipNet.IP.IsLinkLocalUnicast() {
			continue
		}
		if ip4 := ipNet.IP.To4(); ip4 != nil {
			if s := ip4.String(); !seen[s] {
				seen[s] = true
				ips = append(ips, ip4)
			}
		}
	}
	return ips
}

func Start(dir string, httpsPort, mdnsPort int, development bool) (*Background, error) {
	return StartWithConfigDir(dir, dir, httpsPort, mdnsPort, development)
}

func StartWithConfigDir(configDir, dir string, httpsPort, mdnsPort int, development bool) (*Background, error) {
	b := &Background{}

	// 1. Initialize Host Identity & Store
	hostIdent, err := identity.EnsureHostIdentity(dir)
	if err != nil {
		return nil, fmt.Errorf("failed to init host identity: %w", err)
	}
	b.hostIdentity = hostIdent

	store, err := identity.NewStore(dir)
	if err != nil {
		return nil, fmt.Errorf("failed to init identity store: %w", err)
	}
	b.store = store

	// 2. Setup TLS certificate
	certPath, keyPath, err := ensureCertificate(dir)
	if err != nil {
		return nil, err
	}
	cert, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil {
		return nil, fmt.Errorf("failed to load TLS key pair: %w", err)
	}
	tlsCfg := &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12}

	bgCtx, cancelBg := context.WithCancel(context.Background())
	b.cancelBg = cancelBg
	b.volumeCtrl = NewVolumeController(NewPactlBackend(), func(state transport.VolumeStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypeVolumeState, state)
		}
	})
	mediaBackend := NewDBusMPRISBackend()
	b.mediaCtrl = NewMediaController(mediaBackend, func(state transport.MediaStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypeMediaState, state)
		}
	})
	displayBackend := NewDBusDisplayBackend()
	externalBackend := NewHybridExternalDisplayBackend(NewDDCUtilBackend(), displayBackend)
	b.displayCtrl = NewDisplayController(displayBackend, externalBackend, dir, func(state transport.DisplayStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypeDisplayState, state)
		}
	})
	batteryBackend := NewDBusBatteryBackend()
	b.batteryCtrl = NewBatteryController(batteryBackend, func(state transport.BatteryStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypeBatteryState, state)
		}
	})
	b.batteryCtrl.SetGalaxyBudsProvider(NewGalaxyBudsBatteryMonitor())
	b.appsCtrl = NewAppsController(NewXDGAppsBackend())
	b.webCtrl = NewWebController(NewChromeWebBackend())
	b.audioCtrl = NewAudioController(NewPactlAudioBackend(), func(state transport.AudioStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypeAudioState, state)
		}
	})
	powerBackend := NewDBusPowerBackend()
	b.powerCtrl = NewPowerController(powerBackend, NewSysfsHwmonBackend(), func(state transport.PowerStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypePowerState, state)
		}
	})
	b.powerCtrl.SetResourcesBackend(NewProcSystemResourcesBackend())
	b.connectNotifier = NewHostConnectionNotifier()
	b.closers = []io.Closer{mediaBackend, displayBackend, batteryBackend, powerBackend}

	extMgr, err := extmanager.NewManager(extmanager.Config{
		ConfigDir:   configDir,
		DataDir:     dir,
		Development: development,
		OnStatePush: func(deviceID, stateType string, payload json.RawMessage) {
			if b.connManager == nil {
				return
			}
			if deviceID != "" {
				_ = b.connManager.SendMessage(deviceID, stateType, payload)
			} else {
				b.connManager.BroadcastMessage(stateType, payload)
			}
		},
		OnExtensionsChange: func(state transport.ExtensionsStatePayload) {
			if b.connManager != nil {
				b.connManager.BroadcastMessage(transport.TypeExtensionsState, state)
			}
			desktop.RefreshExtensionsCurrent()
		},
	})
	if err != nil {
		cancelBg()
		return nil, fmt.Errorf("failed to init extension manager: %w", err)
	}
	extMgr.RegisterHostService("apps.resolve_window_app", func(ctx context.Context, params json.RawMessage) (json.RawMessage, error) {
		var req struct {
			AppID           string `json:"app_id"`
			WMClass         string `json:"wm_class"`
			WMClassInstance string `json:"wm_class_instance"`
		}
		if err := json.Unmarshal(params, &req); err != nil {
			return nil, err
		}
		resolved := b.appsCtrl.ResolveWindowApp(ctx, req.AppID, req.WMClass, req.WMClassInstance)
		return json.Marshal(resolved)
	})
	b.extMgr = extMgr

	// 3. Initialize Connection Manager
	callbacks := connmanager.Callbacks{
		OnPendingPairing: func(pending connmanager.PendingPairing) {
			desktop.ShowPairingDialog(
				desktop.GetWindow(),
				pending.DeviceName,
				pending.DeviceID,
				func() {
					go func(deviceID string) {
						if err := b.connManager.ApprovePairing(deviceID); err != nil {
							log.Printf("ApprovePairing failed for %s: %v", deviceID, err)
						}
					}(pending.DeviceID)
				},
				func() {
					go func(deviceID string) {
						if err := b.connManager.RejectPairing(deviceID); err != nil {
							log.Printf("RejectPairing failed for %s: %v", deviceID, err)
						}
					}(pending.DeviceID)
				},
			)
		},
		OnPendingPairingExpired: func(deviceID string) {
			desktop.DismissPairingDialog(deviceID)
		},
		OnSessionStart: func(sess *connmanager.Session) {
			log.Printf("Device connected: %q (%s) via %s", truncateForLog(sess.DeviceName, 128), shortID(sess.DeviceID, 8), sess.ActiveTransport)
			desktop.RefreshCurrent()
			go b.connectNotifier.NotifyConnected(bgCtx, sess.DeviceID, sess.DeviceName, string(sess.ActiveTransport))
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, volumeCmdTimeout)
				defer cancel()
				state := b.volumeCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypeVolumeState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, mediaCmdTimeout)
				defer cancel()
				state := b.mediaCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypeMediaState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, displayRefreshTimeout)
				defer cancel()
				state := b.displayCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypeDisplayState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, batteryCmdTimeout)
				defer cancel()
				state := b.batteryCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypeBatteryState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, audioCmdTimeout)
				defer cancel()
				state := b.audioCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypeAudioState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				syncCtx, cancel := context.WithTimeout(bgCtx, powerCmdTimeout)
				defer cancel()
				state := b.powerCtrl.GetState(syncCtx)
				_ = b.connManager.SendMessage(deviceID, transport.TypePowerState, state)
			}(sess.DeviceID)
			go func(deviceID string) {
				if b.extMgr != nil {
					_ = b.connManager.SendMessage(deviceID, transport.TypeExtensionsState, b.extMgr.StatePayload())
					b.extMgr.SyncDevice(deviceID)
				}
			}(sess.DeviceID)
		},
		OnSessionEnd: func(deviceID string) {
			log.Printf("Device disconnected: %s", shortID(deviceID, 8))
			desktop.RefreshCurrent()
		},
		OnMacroCommand: func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error) {
			log.Printf("Received macro command from device %s: action=%q, macroID=%q", shortID(deviceID, 8), truncateForLog(cmd.Action, 64), truncateForLog(cmd.MacroID, 64))
			output, err := executeMacroWithServices(cmd.Action, cmd.MacroID, cmd.Params, macroControllers{
				volume:      b.volumeCtrl,
				media:       b.mediaCtrl,
				display:     b.displayCtrl,
				battery:     b.batteryCtrl,
				apps:        b.appsCtrl,
				audio:       b.audioCtrl,
				web:         b.webCtrl,
				power:       b.powerCtrl,
				extDispatch: b.extMgr.DispatchAction,
			})
			if err != nil {
				return &transport.MacroCommandResponse{Success: false, Error: err.Error()}, nil
			}
			return &transport.MacroCommandResponse{Success: true, Output: output}, nil
		},
	}

	b.connManager = connmanager.NewManager(hostIdent, store, callbacks)
	b.connManager.SetHostVersion(buildinfo.Version)
	b.volumeCtrl.StartWatcher(bgCtx)
	b.mediaCtrl.StartWatcher(bgCtx)
	b.displayCtrl.StartWatcher(bgCtx)
	b.batteryCtrl.StartWatcher(bgCtx)
	b.audioCtrl.StartWatcher(bgCtx)
	b.powerCtrl.StartWatcher(bgCtx)
	b.extMgr.Start()

	// 4. Add Transports
	// IP Transport (Wi-Fi / LAN)
	ipListener, err := ip.Listen("0.0.0.0:"+strconv.Itoa(httpsPort), tlsCfg, transport.TransportWiFi)
	if err != nil {
		log.Printf("Warning: failed to start IP transport listener: %v", err)
	} else {
		b.connManager.AddListener(ipListener)
		b.connManager.AddDialer(ip.NewDialer(tlsCfg, transport.TransportWiFi))
		b.connManager.AddDialer(ip.NewDialer(tlsCfg, transport.TransportLAN))
	}

	// 5. Setup Status/Control HTTP Server
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(struct {
			Status  string `json:"status"`
			Service string `json:"service"`
			Version string `json:"version"`
			HostID  string `json:"host_id"`
		}{
			Status:  "running",
			Service: "aexdeck",
			Version: buildinfo.Version,
			HostID:  hostIdent.ID,
		})
	})
	b.server = &http.Server{
		Addr:              net.JoinHostPort("127.0.0.1", strconv.Itoa(httpsPort+1000)),
		Handler:           mux,
		TLSConfig:         tlsCfg.Clone(),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      10 * time.Second,
		IdleTimeout:       30 * time.Second,
	}

	go func() {
		if err := b.server.ListenAndServeTLS("", ""); err != nil && err != http.ErrServerClosed {
			log.Printf("HTTP status server stopped: %v", err)
		}
	}()

	// 6. Start Discovery Engine (mDNS + UDP Fallback)
	instanceName := "AEXDeck"
	if development {
		instanceName += " Development"
	}
	udpPort := 18444
	if !development {
		udpPort = 8444
	}

	discMgr, err := discovery.Start(discovery.Config{
		InstanceName:     instanceName,
		HostID:           hostIdent.ID,
		TCPPort:          httpsPort,
		UDPDiscoveryPort: udpPort,
	})
	if err != nil {
		log.Printf("Warning: discovery manager startup issue: %v", err)
	}
	b.discovery = discMgr
	if discMgr != nil {
		discMgr.SetOnNetworkChange(b.connManager.OnNetworkChanged)
	}
	b.connManager.AddDiscovery(discMgr, udpPort)
	b.connManager.SetTCPPort(httpsPort)

	// Proactively wake trusted devices once listeners and discovery are ready (handles
	// both OS boot startup and reopening the daemon after a manual Quit).
	b.connManager.OnNetworkChanged()

	return b, nil
}

// GetDiscovery returns the discovery manager used for mDNS and UDP fallback.
func (b *Background) GetDiscovery() *discovery.Manager {
	return b.discovery
}

func (b *Background) GetConnManager() *connmanager.Manager {
	return b.connManager
}

func (b *Background) GetStore() *identity.Store {
	return b.store
}

func (b *Background) GetExtensionManager() *extmanager.Manager {
	return b.extMgr
}

func (b *Background) Shutdown() {
	if b.extMgr != nil {
		b.extMgr.Close()
	}
	if b.cancelBg != nil {
		b.cancelBg()
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if b.discovery != nil {
		b.discovery.Stop()
	}
	if b.connManager != nil {
		b.connManager.Close()
	}
	if b.server != nil {
		_ = b.server.Shutdown(ctx)
	}
	for _, c := range b.closers {
		if c != nil {
			_ = c.Close()
		}
	}
}

func shortID(id string, maxLen int) string {
	if maxLen <= 0 || len(id) <= maxLen {
		return id
	}
	return id[:maxLen]
}

func truncateForLog(s string, maxRunes int) string {
	var b strings.Builder
	count := 0
	for _, r := range s {
		if unicode.IsControl(r) {
			continue
		}
		if maxRunes > 0 && count >= maxRunes {
			break
		}
		b.WriteRune(r)
		count++
	}
	return b.String()
}
