package identity

import (
	"crypto/ed25519"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// Device represents a remote client device (e.g., Huawei phone) tracked by Ubuntu Control Panel.
type Device struct {
	ID              string    `json:"id"`
	Name            string    `json:"name"`
	PublicKeyBase64 string    `json:"public_key"`
	Trusted         bool      `json:"trusted"`
	ActiveTransport string    `json:"active_transport,omitempty"`
	LastIP          string    `json:"last_ip,omitempty"`
	EndpointAddress string    `json:"endpoint_address,omitempty"`
	EndpointPort    int       `json:"endpoint_port,omitempty"`
	EndpointHostID  string    `json:"endpoint_host_id,omitempty"`
	LastSeen        time.Time `json:"last_seen"`
	CreatedAt       time.Time `json:"created_at"`
}

// GetPublicKey decodes the device's base64 public key into ed25519.PublicKey.
func (d Device) GetPublicKey() (ed25519.PublicKey, error) {
	return DecodePublicKey(d.PublicKeyBase64)
}

// Store manages persistence of known and trusted devices.
type Store struct {
	mu       sync.RWMutex
	filePath string
	devices  map[string]Device
}

// NewStore initializes a Store that persists data in `known_devices.json` within dataDir.
func NewStore(dataDir string) (*Store, error) {
	if err := os.MkdirAll(dataDir, 0700); err != nil {
		return nil, fmt.Errorf("failed to create data dir %s: %w", dataDir, err)
	}
	if err := os.Chmod(dataDir, 0700); err != nil {
		return nil, fmt.Errorf("failed to set permissions on data dir %s: %w", dataDir, err)
	}

	filePath := filepath.Join(dataDir, "known_devices.json")
	s := &Store{
		filePath: filePath,
		devices:  make(map[string]Device),
	}

	if err := s.load(); err != nil {
		return nil, err
	}

	return s, nil
}

func validateDevice(d Device) error {
	if d.ID == "" {
		return fmt.Errorf("device ID is required")
	}
	pub, err := DecodePublicKey(d.PublicKeyBase64)
	if err != nil {
		return fmt.Errorf("invalid public key for device %s: %w", d.ID, err)
	}
	if DeviceID(pub) != d.ID {
		return fmt.Errorf("device ID mismatch for device %s", d.ID)
	}
	return nil
}

func (s *Store) load() error {
	data, err := readFileStrict(s.filePath, maxKnownDevicesBytes)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return fmt.Errorf("failed to read known devices file: %w", err)
	}
	if len(data) == 0 {
		return nil
	}

	var list []Device
	if err := json.Unmarshal(data, &list); err != nil {
		return fmt.Errorf("failed to unmarshal known devices JSON: %w", err)
	}

	for _, d := range list {
		if err := validateDevice(d); err != nil {
			return err
		}
		s.devices[d.ID] = d
	}
	return nil
}

func (s *Store) saveLocked() error {
	list := make([]Device, 0, len(s.devices))
	for _, d := range s.devices {
		list = append(list, d)
	}

	data, err := json.MarshalIndent(list, "", "  ")
	if err != nil {
		return fmt.Errorf("failed to marshal known devices: %w", err)
	}

	if err := writeFileAtomicStrict(s.filePath, data); err != nil {
		return fmt.Errorf("failed to atomic replace known devices file: %w", err)
	}

	return nil
}

// Get retrieves a device by its ID.
func (s *Store) Get(id string) (Device, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	d, ok := s.devices[id]
	return d, ok
}

// List returns a copy of all tracked devices.
func (s *Store) List() []Device {
	s.mu.RLock()
	defer s.mu.RUnlock()
	list := make([]Device, 0, len(s.devices))
	for _, d := range s.devices {
		list = append(list, d)
	}
	return list
}

// AddOrUpdate inserts or updates a device record.
func (s *Store) AddOrUpdate(device Device) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	if err := validateDevice(device); err != nil {
		return err
	}

	existing, ok := s.devices[device.ID]
	if ok {
		if device.PublicKeyBase64 != existing.PublicKeyBase64 {
			return fmt.Errorf("cannot replace public key for trusted device %s", device.ID)
		}
		if device.Name == "" {
			device.Name = existing.Name
		}
		if device.EndpointAddress == "" {
			device.EndpointAddress = existing.EndpointAddress
			device.EndpointPort = existing.EndpointPort
			device.EndpointHostID = existing.EndpointHostID
		}
		if device.LastIP == "" {
			device.LastIP = existing.LastIP
		}
		if device.ActiveTransport == "" {
			device.ActiveTransport = existing.ActiveTransport
		}
		if existing.Trusted {
			device.Trusted = true
		}
		if device.CreatedAt.IsZero() {
			device.CreatedAt = existing.CreatedAt
		}
	} else if device.CreatedAt.IsZero() {
		device.CreatedAt = time.Now()
	}
	if device.LastSeen.IsZero() {
		device.LastSeen = time.Now()
	}

	s.devices[device.ID] = device
	if err := s.saveLocked(); err != nil {
		if ok {
			s.devices[device.ID] = existing
		} else {
			delete(s.devices, device.ID)
		}
		return err
	}
	return nil
}

// UpdateIfTrusted atomically updates metadata for an existing trusted device whose public key matches.
// Returns (false, nil) without modifying the store if the device was removed, revoked, or key-mismatched.
func (s *Store) UpdateIfTrusted(device Device) (bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	existing, ok := s.devices[device.ID]
	if !ok || !existing.Trusted || existing.PublicKeyBase64 != device.PublicKeyBase64 {
		return false, nil
	}

	updated := existing
	if device.Name != "" {
		updated.Name = device.Name
	}
	if device.LastIP != "" {
		updated.LastIP = device.LastIP
	}
	if device.ActiveTransport != "" {
		updated.ActiveTransport = device.ActiveTransport
	}
	if !device.LastSeen.IsZero() {
		updated.LastSeen = device.LastSeen
	} else {
		updated.LastSeen = time.Now()
	}

	s.devices[device.ID] = updated
	if err := s.saveLocked(); err != nil {
		s.devices[device.ID] = existing
		return false, err
	}
	return true, nil
}

// Remove removes a device from known devices by ID.
func (s *Store) Remove(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	existing, ok := s.devices[id]
	if !ok {
		return nil
	}

	delete(s.devices, id)
	if err := s.saveLocked(); err != nil {
		s.devices[id] = existing
		return err
	}
	return nil
}

// RemoveIfUntrusted atomically removes a device only if it is present and still untrusted.
func (s *Store) RemoveIfUntrusted(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	d, ok := s.devices[id]
	if !ok || d.Trusted {
		return nil
	}

	delete(s.devices, id)
	if err := s.saveLocked(); err != nil {
		s.devices[id] = d
		return err
	}
	return nil
}

// SetTrusted sets the trusted flag of a device.
func (s *Store) SetTrusted(id string, trusted bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	d, ok := s.devices[id]
	if !ok {
		return fmt.Errorf("device %s not found", id)
	}

	existing := d
	d.Trusted = trusted
	d.LastSeen = time.Now()
	s.devices[id] = d
	if err := s.saveLocked(); err != nil {
		s.devices[id] = existing
		return err
	}
	return nil
}

// UpdateTransport updates the active transport and last seen time for a device.
func (s *Store) UpdateTransport(id string, transport string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	d, ok := s.devices[id]
	if !ok {
		return fmt.Errorf("device %s not found", id)
	}

	existing := d
	d.ActiveTransport = transport
	d.LastSeen = time.Now()
	s.devices[id] = d
	if err := s.saveLocked(); err != nil {
		s.devices[id] = existing
		return err
	}
	return nil
}

// UpdateEndpoint persists the latest discovered network endpoint for a device.
func (s *Store) UpdateEndpoint(id, address string, port int, transport, hostID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	d, ok := s.devices[id]
	if !ok {
		return fmt.Errorf("device %s not found", id)
	}

	existing := d
	d.EndpointAddress = address
	d.EndpointPort = port
	d.EndpointHostID = hostID
	d.ActiveTransport = transport
	d.LastSeen = time.Now()
	s.devices[id] = d
	if err := s.saveLocked(); err != nil {
		s.devices[id] = existing
		return err
	}
	return nil
}

// UpdateLastIP persists the latest observed IP address for a device (used for unicast UDP wake).
func (s *Store) UpdateLastIP(id, ip string) error {
	if ip == "" {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()

	d, ok := s.devices[id]
	if !ok {
		return fmt.Errorf("device %s not found", id)
	}

	existing := d
	d.LastIP = ip
	d.LastSeen = time.Now()
	s.devices[id] = d
	if err := s.saveLocked(); err != nil {
		s.devices[id] = existing
		return err
	}
	return nil
}
