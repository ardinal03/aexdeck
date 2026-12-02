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

	keyPath := filepath.Join(dir, "host_key.pem")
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
		if len(privKey.Public().(ed25519.PublicKey)) != ed25519.PublicKeySize {
			return nil, errors.New("invalid host private/public key pair")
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
	tmpPath := keyPath + ".tmp"
	if err := os.WriteFile(tmpPath, pemData, 0600); err != nil {
		return nil, fmt.Errorf("failed to write temporary host key file: %w", err)
	}
	if err := os.Rename(tmpPath, keyPath); err != nil {
		_ = os.Remove(tmpPath)
		return nil, fmt.Errorf("failed to atomically persist host key: %w", err)
	}

	return &HostIdentity{PrivateKey: priv, PublicKey: pub, ID: DeviceID(pub)}, nil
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
