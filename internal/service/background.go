package service

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"fmt"
	"log"
	"math/big"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"ubuntu-control-panel/internal/buildinfo"
	"ubuntu-control-panel/internal/connmanager"
	"ubuntu-control-panel/internal/desktop"
	"ubuntu-control-panel/internal/discovery"
	"ubuntu-control-panel/internal/identity"
	"ubuntu-control-panel/internal/transport"
	"ubuntu-control-panel/internal/transport/ip"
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
	webCtrl      *WebController
	powerCtrl    *PowerController
	cancelBg     context.CancelFunc
}

const certRenewalLeadTime = 30 * 24 * time.Hour

func isValidLocalCertificate(certPath, keyPath string, now time.Time) bool {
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
	tmpPath := path + ".tmp"
	f, err := os.OpenFile(tmpPath, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0600)
	if err != nil {
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmpPath)
		return err
	}
	if err := os.Chmod(tmpPath, 0600); err != nil {
		_ = os.Remove(tmpPath)
		return err
	}
	if err := os.Rename(tmpPath, path); err != nil {
		_ = os.Remove(tmpPath)
		return err
	}
	return nil
}

func ensureCertificate(dir string) (string, string, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return "", "", err
	}
	certPath := filepath.Join(dir, "cert.pem")
	keyPath := filepath.Join(dir, "key.pem")
	if isValidLocalCertificate(certPath, keyPath, time.Now()) {
		_ = os.Chmod(certPath, 0600)
		_ = os.Chmod(keyPath, 0600)
		return certPath, keyPath, nil
	}
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return "", "", err
	}
	template := x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject:      pkix.Name{CommonName: "Ubuntu Control Panel"},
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
	b.mediaCtrl = NewMediaController(NewDBusMPRISBackend(), func(state transport.MediaStatePayload) {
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
	b.batteryCtrl = NewBatteryController(NewDBusBatteryBackend(), func(state transport.BatteryStatePayload) {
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
	b.powerCtrl = NewPowerController(NewDBusPowerBackend(), NewSysfsHwmonBackend(), func(state transport.PowerStatePayload) {
		if b.connManager != nil {
			b.connManager.BroadcastMessage(transport.TypePowerState, state)
		}
	})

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
						desktop.OpenCurrent()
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
		OnSessionStart: func(sess *connmanager.Session) {
			log.Printf("Device connected: %s (%s) via %s", sess.DeviceName, sess.DeviceID[:8], sess.ActiveTransport)
			desktop.RefreshCurrent()
			desktop.OpenCurrent()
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
		},
		OnSessionEnd: func(deviceID string) {
			log.Printf("Device disconnected: %s", deviceID)
			desktop.RefreshCurrent()
			desktop.OpenCurrent()
		},
		OnMacroCommand: func(deviceID string, cmd transport.MacroCommandRequest) (*transport.MacroCommandResponse, error) {
			log.Printf("Received macro command from device %s: action=%s, macroID=%s", deviceID, cmd.Action, cmd.MacroID)
			output, err := executeMacroWithServices(cmd.Action, cmd.MacroID, cmd.Params, macroControllers{
				volume:  b.volumeCtrl,
				media:   b.mediaCtrl,
				display: b.displayCtrl,
				battery: b.batteryCtrl,
				apps:    b.appsCtrl,
				audio:   b.audioCtrl,
				web:     b.webCtrl,
				power:   b.powerCtrl,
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
		_, _ = w.Write([]byte(fmt.Sprintf(`{"status":"running","service":"ubuntu-control-panel","version":"%s","host_id":"%s"}`, buildinfo.Version, hostIdent.ID)))
	})
	b.server = &http.Server{
		Addr:              net.JoinHostPort("127.0.0.1", strconv.Itoa(httpsPort+1000)),
		Handler:           mux,
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      10 * time.Second,
		IdleTimeout:       30 * time.Second,
	}

	go func() {
		b.server.TLSConfig = tlsCfg
		if err := b.server.ListenAndServeTLS("", ""); err != nil && err != http.ErrServerClosed {
			log.Printf("HTTP status server stopped: %v", err)
		}
	}()

	// 6. Start Discovery Engine (mDNS + UDP Fallback)
	instanceName := "Ubuntu Control Panel"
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
	b.connManager.AddDiscovery(discMgr, udpPort)
	b.connManager.SetTCPPort(httpsPort)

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

func (b *Background) Shutdown() {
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
}
