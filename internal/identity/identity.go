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
	"io"
	"os"
	"path/filepath"
	"syscall"
)

const (
	PEMBlockHostPrivateKey = "UBUNTU CONTROL PANEL PRIVATE KEY"
	maxHostKeyFileBytes    = 64 * 1024
	maxKnownDevicesBytes   = 4 * 1024 * 1024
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
	if err := os.Chmod(dir, 0700); err != nil {
		return nil, fmt.Errorf("failed to set permissions on directory %s: %w", dir, err)
	}

	keyPath := filepath.Join(dir, "host_key.pem")
	data, err := readFileStrict(keyPath, maxHostKeyFileBytes)
	if err == nil {
		defer clear(data)
		block, rest := pem.Decode(data)
		clear(data)
		if block == nil || len(rest) != 0 || block.Type != PEMBlockHostPrivateKey {
			if block != nil {
				clear(block.Bytes)
			}
			return nil, errors.New("invalid or corrupted host key PEM format")
		}
		if len(block.Bytes) != ed25519.PrivateKeySize {
			clear(block.Bytes)
			return nil, errors.New("invalid private key length")
		}
		privKey := ed25519.PrivateKey(block.Bytes)
		pubKey, ok := privKey.Public().(ed25519.PublicKey)
		if !ok || len(pubKey) != ed25519.PublicKeySize {
			clear(block.Bytes)
			return nil, errors.New("invalid host public key")
		}
		return &HostIdentity{PrivateKey: privKey, PublicKey: pubKey, ID: DeviceID(pubKey)}, nil
	}
	if !errors.Is(err, os.ErrNotExist) {
		return nil, fmt.Errorf("failed to read host key file: %w", err)
	}

	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, fmt.Errorf("failed to generate ed25519 host key: %w", err)
	}

	pemData := pem.EncodeToMemory(&pem.Block{Type: PEMBlockHostPrivateKey, Bytes: []byte(priv)})
	defer clear(pemData)
	if err := writeFileAtomicStrict(keyPath, pemData); err != nil {
		return nil, fmt.Errorf("failed to atomically persist host key: %w", err)
	}

	return &HostIdentity{PrivateKey: priv, PublicKey: pub, ID: DeviceID(pub)}, nil
}

func readFileStrict(path string, maxBytes int64) ([]byte, error) {
	f, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0)
	if err != nil {
		return nil, err
	}
	defer f.Close()

	info, err := f.Stat()
	if err != nil {
		return nil, err
	}
	if info.IsDir() {
		return nil, fmt.Errorf("%s is a directory", path)
	}
	if !info.Mode().IsRegular() {
		return nil, fmt.Errorf("%s is not a regular file", path)
	}
	if info.Mode().Perm()&0o077 != 0 {
		return nil, fmt.Errorf("file %s has overly permissive mode %04o (expected 0600)", path, info.Mode().Perm())
	}

	if maxBytes > 0 {
		data, err := io.ReadAll(io.LimitReader(f, maxBytes+1))
		if err != nil {
			return nil, err
		}
		if int64(len(data)) > maxBytes {
			return nil, fmt.Errorf("file %s exceeds maximum allowed size (%d bytes)", path, maxBytes)
		}
		return data, nil
	}
	return io.ReadAll(f)
}

func writeFileAtomicStrict(path string, data []byte) error {
	dir := filepath.Dir(path)
	f, err := os.CreateTemp(dir, ".ucp-tmp-*")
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
