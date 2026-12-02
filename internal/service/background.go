package service

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"log"
	"math/big"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"github.com/grandcat/zeroconf"
)

type Background struct {
	server *http.Server
	mdns *zeroconf.Server
}

func ensureCertificate(dir string) (string, string, error) {
	certPath := filepath.Join(dir, "cert.pem")
	keyPath := filepath.Join(dir, "key.pem")
	if _, err := os.Stat(certPath); err == nil {
		return certPath, keyPath, nil
	}
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil { return "", "", err }
	template := x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject: pkix.Name{CommonName: "Ubuntu Control Panel"},
		NotBefore: time.Now().Add(-time.Hour),
		NotAfter: time.Now().Add(365 * 24 * time.Hour),
		KeyUsage: x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses: []net.IP{net.ParseIP("127.0.0.1")},
		DNSNames: []string{"localhost"},
	}
	der, err := x509.CreateCertificate(rand.Reader, &template, &template, &key.PublicKey, key)
	if err != nil { return "", "", err }
	certFile, err := os.OpenFile(certPath, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0600)
	if err != nil { return "", "", err }
	_ = pem.Encode(certFile, &pem.Block{Type: "CERTIFICATE", Bytes: der})
	_ = certFile.Close()
	keyFile, err := os.OpenFile(keyPath, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0600)
	if err != nil { return "", "", err }
	_ = pem.Encode(keyFile, &pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)})
	_ = keyFile.Close()
	return certPath, keyPath, nil
}

func Start(dir string, httpsPort, mdnsPort int, development bool) (*Background, error) {
	b := &Background{}
	certPath, keyPath, err := ensureCertificate(dir)
	if err != nil { return nil, err }

	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"status":"running","service":"ubuntu-control-panel"}`))
	})
	b.server = &http.Server{Addr: net.JoinHostPort("127.0.0.1", strconv.Itoa(httpsPort)), Handler: mux}

	go func() {
		cert, err := tls.LoadX509KeyPair(certPath, keyPath)
		if err != nil {
			log.Printf("HTTPS certificate error: %v", err)
			return
		}
		b.server.TLSConfig = &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12}
		if err := b.server.ListenAndServeTLS("", ""); err != nil && err != http.ErrServerClosed {
			log.Printf("HTTPS server stopped: %v", err)
		}
	}()

	instanceName := "Ubuntu Control Panel"
	if development { instanceName += " Development" }
	mdnsServer, err := zeroconf.Register(instanceName, "_ubuntu-control-panel._tcp", "local.", mdnsPort, []string{"status=running"}, nil)
	if err != nil { return nil, err }
	b.mdns = mdnsServer
	return b, nil
}

func (b *Background) Shutdown() {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if b.server != nil { _ = b.server.Shutdown(ctx) }
	if b.mdns != nil { b.mdns.Shutdown() }
}
