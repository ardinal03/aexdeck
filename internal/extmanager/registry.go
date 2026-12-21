package extmanager

import (
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"regexp"
	"strings"
	"time"

	"aexdeck/internal/extsdk"
)

const (
	// DefaultOfficialRegistryURL points to the curated official AEXDeck extensions catalog in GitHub.
	DefaultOfficialRegistryURL = "https://raw.githubusercontent.com/ardinal03/aexdeck/main/registry/extensions.json"

	maxRegistryJSONBytes = 512 * 1024
	maxRegistryEntries   = 100
	registryHTTPTimeout  = 20 * time.Second
	maxRegistryRedirects = 5
)

var sha256HexPattern = regexp.MustCompile(`^[a-fA-F0-9]{64}$`)

// RegistryEntry describes one downloadable .aexext bundle in the Official Registry.
type RegistryEntry struct {
	ID             string `json:"id"`
	Name           string `json:"name"`
	Description    string `json:"description,omitempty"`
	Version        string `json:"version"`
	Runtime        string `json:"runtime,omitempty"`
	Author         string `json:"author,omitempty"`
	DownloadURL    string `json:"download_url"`
	SHA256         string `json:"sha256"`
	MinCoreVersion string `json:"min_core_version,omitempty"`
	Homepage       string `json:"homepage,omitempty"`
}

// RegistryIndex is the top-level schema of registry/extensions.json.
type RegistryIndex struct {
	SchemaVersion int             `json:"schema_version"`
	UpdatedAt     string          `json:"updated_at,omitempty"`
	Extensions    []RegistryEntry `json:"extensions"`
}

// RegistryClient fetches the official extension catalog and downloads SHA-256-verified .aexext bundles.
type RegistryClient struct {
	registryURL string
	httpClient  *http.Client
}

// NewOfficialRegistryClient creates an SSRF-hardened HTTPS-only client pinned to the Official Registry.
func NewOfficialRegistryClient() *RegistryClient {
	return &RegistryClient{
		registryURL: DefaultOfficialRegistryURL,
		httpClient:  newSSRFProtectedHTTPClient(false),
	}
}

func newSSRFProtectedHTTPClient(allowLoopback bool) *http.Client {
	dialer := &net.Dialer{Timeout: 8 * time.Second}
	transport := &http.Transport{
		Proxy: nil,
		TLSClientConfig: &tls.Config{
			MinVersion: tls.VersionTLS12,
		},
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			host, port, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, err
			}
			ips, err := net.DefaultResolver.LookupIPAddr(ctx, host)
			if err != nil {
				return nil, err
			}
			for _, ipAddr := range ips {
				if isBlockedRegistryIP(ipAddr.IP, allowLoopback) {
					return nil, fmt.Errorf("blocked non-public registry address %s", ipAddr.IP.String())
				}
			}
			var lastErr error
			for _, ipAddr := range ips {
				c, dErr := dialer.DialContext(ctx, network, net.JoinHostPort(ipAddr.IP.String(), port))
				if dErr == nil {
					return c, nil
				}
				lastErr = dErr
			}
			if lastErr != nil {
				return nil, lastErr
			}
			return nil, errors.New("no routable public IP for registry host")
		},
	}
	return &http.Client{
		Timeout:   registryHTTPTimeout,
		Transport: transport,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) >= maxRegistryRedirects {
				return errors.New("too many redirects")
			}
			return validateHTTPSRegistryURL(req.URL.String())
		},
	}
}

func isBlockedRegistryIP(ip net.IP, allowLoopback bool) bool {
	if ip == nil {
		return true
	}
	addr, ok := netip.AddrFromSlice(ip)
	if !ok {
		return true
	}
	addr = addr.Unmap()
	if addr.IsLoopback() {
		return !allowLoopback
	}
	if addr.IsPrivate() || addr.IsLinkLocalUnicast() || addr.IsLinkLocalMulticast() || addr.IsMulticast() || addr.IsUnspecified() {
		return true
	}
	if addr.Is4() {
		b := addr.As4()
		switch {
		case b[0] == 0: // 0.0.0.0/8 ("this network")
			return true
		case b[0] == 100 && b[1] >= 64 && b[1] <= 127: // CGNAT 100.64.0.0/10
			return true
		case b[0] == 198 && (b[1] == 18 || b[1] == 19): // Benchmarking 198.18.0.0/15
			return true
		case b[0] >= 240: // Reserved / broadcast 240.0.0.0/4
			return true
		}
	}
	return false
}

func validateHTTPSRegistryURL(raw string) error {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return fmt.Errorf("invalid registry URL: %w", err)
	}
	if !strings.EqualFold(u.Scheme, "https") {
		return fmt.Errorf("registry URL must use https:// (got %q)", u.Scheme)
	}
	if u.Host == "" {
		return errors.New("registry URL missing host")
	}
	if u.User != nil {
		return errors.New("registry URL must not contain user credentials")
	}
	return nil
}

// FetchCatalog downloads and validates the official extensions registry JSON.
func (c *RegistryClient) FetchCatalog(ctx context.Context) (RegistryIndex, error) {
	if err := validateHTTPSRegistryURL(c.registryURL); err != nil {
		return RegistryIndex{}, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.registryURL, nil)
	if err != nil {
		return RegistryIndex{}, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "AEXDeck-ExtensionRegistry/1")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return RegistryIndex{}, fmt.Errorf("fetch official registry: %w", err)
	}
	defer func() { _ = resp.Body.Close() }()
	if resp.StatusCode != http.StatusOK {
		return RegistryIndex{}, fmt.Errorf("official registry returned HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxRegistryJSONBytes+1))
	if err != nil {
		return RegistryIndex{}, fmt.Errorf("read registry body: %w", err)
	}
	if len(raw) > maxRegistryJSONBytes {
		return RegistryIndex{}, errors.New("official registry exceeds max size")
	}

	var idx RegistryIndex
	if err := json.Unmarshal(raw, &idx); err != nil {
		return RegistryIndex{}, fmt.Errorf("parse official registry: %w", err)
	}
	if idx.SchemaVersion != 1 {
		return RegistryIndex{}, fmt.Errorf("unsupported registry schema_version %d", idx.SchemaVersion)
	}
	valid := make([]RegistryEntry, 0, min(len(idx.Extensions), maxRegistryEntries))
	seen := make(map[string]bool)
	for _, e := range idx.Extensions {
		if len(valid) >= maxRegistryEntries {
			break
		}
		if !safeInstallIDPattern.MatchString(e.ID) || seen[e.ID] {
			continue
		}
		if err := validateHTTPSRegistryURL(e.DownloadURL); err != nil {
			continue
		}
		if !sha256HexPattern.MatchString(e.SHA256) {
			continue
		}
		seen[e.ID] = true
		e.Name = extsdk.SanitizeText(e.Name, 80)
		e.Description = extsdk.SanitizeText(e.Description, 200)
		e.Version = extsdk.SanitizeText(e.Version, 32)
		e.Runtime = extsdk.SanitizeText(e.Runtime, 16)
		e.Author = extsdk.SanitizeText(e.Author, 64)
		e.SHA256 = strings.ToLower(e.SHA256)
		valid = append(valid, e)
	}
	idx.Extensions = valid
	return idx, nil
}

// DownloadAndInstall fetches an entry's .aexext over HTTPS, verifies its SHA-256 digest before
// extraction, and installs it into userDir as pending_approval.
func (c *RegistryClient) DownloadAndInstall(
	ctx context.Context,
	entry RegistryEntry,
	userDir string,
	prefs *PrefStore,
	development bool,
) (InstallResult, error) {
	if !safeInstallIDPattern.MatchString(entry.ID) {
		return InstallResult{}, fmt.Errorf("invalid registry extension id %q", extsdk.SanitizeText(entry.ID, 32))
	}
	if err := validateHTTPSRegistryURL(entry.DownloadURL); err != nil {
		return InstallResult{}, err
	}
	wantSHA := strings.ToLower(strings.TrimSpace(entry.SHA256))
	if !sha256HexPattern.MatchString(wantSHA) {
		return InstallResult{}, errors.New("registry entry missing valid 64-char sha256")
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, entry.DownloadURL, nil)
	if err != nil {
		return InstallResult{}, err
	}
	req.Header.Set("User-Agent", "AEXDeck-ExtensionRegistry/1")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return InstallResult{}, fmt.Errorf("download bundle: %w", err)
	}
	defer func() { _ = resp.Body.Close() }()
	if resp.StatusCode != http.StatusOK {
		return InstallResult{}, fmt.Errorf("download bundle returned HTTP %d", resp.StatusCode)
	}

	if err := os.MkdirAll(userDir, 0700); err != nil {
		return InstallResult{}, err
	}
	if err := os.Chmod(userDir, 0700); err != nil {
		return InstallResult{}, err
	}
	tmpFile, err := os.CreateTemp(userDir, ".download-*.aexext")
	if err != nil {
		return InstallResult{}, err
	}
	tmpPath := tmpFile.Name()
	defer func() { _ = os.Remove(tmpPath) }()
	_ = tmpFile.Chmod(0600)

	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(tmpFile, h), io.LimitReader(resp.Body, maxBundleCompressedBytes+1))
	closeErr := tmpFile.Close()
	if err != nil {
		return InstallResult{}, fmt.Errorf("write downloaded bundle: %w", err)
	}
	if closeErr != nil {
		return InstallResult{}, closeErr
	}
	if n > maxBundleCompressedBytes {
		return InstallResult{}, errors.New("downloaded bundle exceeds max size")
	}
	gotSHA := hex.EncodeToString(h.Sum(nil))
	if subtle.ConstantTimeCompare([]byte(gotSHA), []byte(wantSHA)) != 1 {
		return InstallResult{}, fmt.Errorf("downloaded bundle SHA-256 mismatch (got %s, want %s)", gotSHA[:16], wantSHA[:16])
	}

	res, err := installBundleFromFile(userDir, tmpPath, entry.ID, prefs, development)
	if err != nil {
		return InstallResult{}, err
	}
	return res, nil
}

// InstallFromRegistry downloads a SHA-256-verified .aexext entry from the Official Registry,
// installs it into this Manager's userDir (always pending_approval), and rescans immediately.
func (m *Manager) InstallFromRegistry(ctx context.Context, client *RegistryClient, entry RegistryEntry) (InstallResult, error) {
	if client == nil {
		client = NewOfficialRegistryClient()
	}
	m.reconcileMu.Lock()
	defer m.reconcileMu.Unlock()

	res, err := client.DownloadAndInstall(ctx, entry, m.cfg.UserDir, m.prefs, m.cfg.Development)
	if err != nil {
		return InstallResult{}, err
	}
	m.rescanLocked()
	return res, nil
}

func jsonUnmarshalStrict(raw []byte, dst any) error {
	return json.Unmarshal(raw, dst)
}
