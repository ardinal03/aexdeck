package identity

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/pem"
	"errors"
	"fmt"
	"os"
	"path/filepath"
)

const (
	PEMBlockHostPrivateKey = "UBUNTU CONTROL PANEL PRIVATE KEY"
)

// DeviceID computes a unique, deterministic ID string for a given Ed25519 public key.
func DeviceID(pub ed25519.PublicKey) string {
	hash := sha256.Sum256(pub)
	return hex.EncodeToString(hash[:])
}

// HostIdentity represents the local Ubuntu host's cryptographic identity.
type HostIdentity struct {
	PrivateKey ed25519.PrivateKey
	PublicKey  ed25519.PublicKey
	ID         string
}

// EnsureHostIdentity loads the host identity key from the specified directory or generates a new key pair if it does not exist.
func EnsureHostIdentity(dir string) (*HostIdentity, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, fmt.Errorf("failed to create directory %s: %w", dir, err)
	}
	_ = os.Chmod(dir, 0700)

	keyPath := filepath.Join(dir, "host_key.pem")
	if info, statErr := os.Stat(keyPath); statErr == nil {
		if info.IsDir() {
			return nil, errors.New("host key path is a directory")
		}
		if info.Mode().Perm()&0o077 != 0 {
			return nil, fmt.Errorf("host key file %s has overly permissive mode %04o (expected 0600)", keyPath, info.Mode().Perm())
		}
	}

	data, err := os.ReadFile(keyPath)
	if err == nil {
		block, rest := pem.Decode(data)
		if block == nil || len(rest) != 0 || block.Type != PEMBlockHostPrivateKey {
			return nil, errors.New("invalid or corrupted host key PEM format")
		}
		if len(block.Bytes) != ed25519.PrivateKeySize {
			return nil, errors.New("invalid private key length")
		}
		privKey := ed25519.PrivateKey(block.Bytes)
		pubKey, ok := privKey.Public().(ed25519.PublicKey)
		if !ok || len(pubKey) != ed25519.PublicKeySize {
			return nil, errors.New("invalid host public key")
		}
		return &HostIdentity{PrivateKey: privKey, PublicKey: pubKey, ID: DeviceID(pubKey)}, nil
	}
	if !os.IsNotExist(err) {
		return nil, fmt.Errorf("failed to read host key file: %w", err)
	}

	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, fmt.Errorf("failed to generate ed25519 host key: %w", err)
	}

	pemData := pem.EncodeToMemory(&pem.Block{Type: PEMBlockHostPrivateKey, Bytes: []byte(priv)})
	defer func() {
		for i := range pemData {
			pemData[i] = 0
		}
	}()
	if err := writeFileAtomicStrict(keyPath, pemData); err != nil {
		return nil, fmt.Errorf("failed to atomically persist host key: %w", err)
	}

	return &HostIdentity{PrivateKey: priv, PublicKey: pub, ID: DeviceID(pub)}, nil
}

func writeFileAtomicStrict(path string, data []byte) error {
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

// Sign signs a message using the private key.
func Sign(priv ed25519.PrivateKey, message []byte) []byte {
	return ed25519.Sign(priv, message)
}

// Verify verifies a signature against a public key and message.
func Verify(pub ed25519.PublicKey, message, signature []byte) bool {
	if len(pub) != ed25519.PublicKeySize {
		return false
	}
	return ed25519.Verify(pub, message, signature)
}

// EncodePublicKey encodes an ed25519.PublicKey into a base64 string.
func EncodePublicKey(pub ed25519.PublicKey) string {
	return base64.StdEncoding.EncodeToString(pub)
}

// DecodePublicKey decodes a base64 string into an ed25519.PublicKey.
func DecodePublicKey(s string) (ed25519.PublicKey, error) {
	buf, err := base64.StdEncoding.DecodeString(s)
	if err != nil {
		return nil, err
	}
	if len(buf) != ed25519.PublicKeySize {
		return nil, errors.New("invalid public key length after decoding")
	}
	return ed25519.PublicKey(buf), nil
}
