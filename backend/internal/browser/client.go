package browser

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"sync"
	"time"
)

var (
	ErrCDPUnavailable = errors.New("CHROME_CDP_UNAVAILABLE")
	ErrTabNotFound     = errors.New("TAB_NOT_FOUND")
	ErrInvalidIndex    = errors.New("INVALID_PARAMETER")
)

type cdpTarget struct {
	ID                  string `json:"id"`
	Title               string `json:"title"`
	Type                string `json:"type"`
	URL                 string `json:"url"`
	FaviconURL          string `json:"faviconUrl,omitempty"`
	DevtoolsFrontendURL string `json:"devtoolsFrontendUrl,omitempty"`
}

type ChromeClient struct {
	cdpURL       string
	httpClient   *http.Client
	mu           sync.Mutex
	activeTabID string
}

func NewChromeClient() *ChromeClient {
	return &ChromeClient{
		cdpURL: "http://127.0.0.1:9222",
		httpClient: &http.Client{
			Timeout: 3 * time.Second,
		},
	}
}

func (c *ChromeClient) GetTabs() (*BrowserStatusDto, error) {
	c.mu.Lock()
	defer c.mu.Unlock()

	reqURL := fmt.Sprintf("%s/json/list", c.cdpURL)
	resp, err := c.httpClient.Get(reqURL)
	if err != nil {
		return nil, ErrCDPUnavailable
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, ErrCDPUnavailable
	}

	var targets []cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&targets); err != nil {
		return nil, fmt.Errorf("failed to decode CDP targets: %w", err)
	}

	var tabs []ChromeTabDto
	index := 1
	var foundActive bool

	for _, target := range targets {
		if target.Type == "page" {
			isActive := false
			if c.activeTabID != "" && target.ID == c.activeTabID {
				isActive = true
				foundActive = true
			}

			tabs = append(tabs, ChromeTabDto{
				ID:         target.ID,
				Index:      index,
				Title:      target.Title,
				URL:        target.URL,
				FaviconURL: target.FaviconURL,
				IsActive:   isActive,
			})
			index++
		}
	}

	// If activeTabID is not set or not found, set first tab as active
	if !foundActive && len(tabs) > 0 {
		tabs[0].IsActive = true
		c.activeTabID = tabs[0].ID
	}

	activeID := c.activeTabID
	if activeID == "" && len(tabs) > 0 {
		activeID = tabs[0].ID
	}

	return &BrowserStatusDto{
		ActiveTabID: activeID,
		Tabs:        tabs,
	}, nil
}

func (c *ChromeClient) ActivateTab(id string) error {
	c.mu.Lock()
	defer c.mu.Unlock()

	reqURL := fmt.Sprintf("%s/json/activate/%s", c.cdpURL, id)
	resp, err := c.httpClient.Get(reqURL)
	if err != nil {
		return ErrCDPUnavailable
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return ErrTabNotFound
	}

	c.activeTabID = id
	return nil
}

func (c *ChromeClient) ActivateTabIndex(index int) error {
	status, err := c.GetTabs()
	if err != nil {
		return err
	}

	if index < 1 || index > len(status.Tabs) {
		return ErrInvalidIndex
	}

	targetTab := status.Tabs[index-1]
	return c.ActivateTab(targetTab.ID)
}

func (c *ChromeClient) NextTab() error {
	status, err := c.GetTabs()
	if err != nil {
		return err
	}

	if len(status.Tabs) == 0 {
		return ErrTabNotFound
	}

	currentIndex := -1
	for i, tab := range status.Tabs {
		if tab.IsActive {
			currentIndex = i
			break
		}
	}

	nextIndex := (currentIndex + 1) % len(status.Tabs)
	return c.ActivateTab(status.Tabs[nextIndex].ID)
}

func (c *ChromeClient) PreviousTab() error {
	status, err := c.GetTabs()
	if err != nil {
		return err
	}

	if len(status.Tabs) == 0 {
		return ErrTabNotFound
	}

	currentIndex := 0
	for i, tab := range status.Tabs {
		if tab.IsActive {
			currentIndex = i
			break
		}
	}

	prevIndex := (currentIndex - 1 + len(status.Tabs)) % len(status.Tabs)
	return c.ActivateTab(status.Tabs[prevIndex].ID)
}

func (c *ChromeClient) NewTab(targetURL string) (*ChromeTabDto, error) {
	c.mu.Lock()
	defer c.mu.Unlock()

	reqURL := fmt.Sprintf("%s/json/new", c.cdpURL)
	if targetURL != "" {
		reqURL = fmt.Sprintf("%s/json/new?%s", c.cdpURL, url.QueryEscape(targetURL))
	}

	resp, err := c.httpClient.Get(reqURL)
	if err != nil {
		return nil, ErrCDPUnavailable
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, ErrCDPUnavailable
	}

	var target cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&target); err != nil {
		return nil, fmt.Errorf("failed to decode new tab target: %w", err)
	}

	c.activeTabID = target.ID

	return &ChromeTabDto{
		ID:         target.ID,
		Index:      0,
		Title:      target.Title,
		URL:        target.URL,
		FaviconURL: target.FaviconURL,
		IsActive:   true,
	}, nil
}

func (c *ChromeClient) CloseActiveTab() error {
	status, err := c.GetTabs()
	if err != nil {
		return err
	}

	if status.ActiveTabID == "" {
		return ErrTabNotFound
	}

	c.mu.Lock()
	defer c.mu.Unlock()

	reqURL := fmt.Sprintf("%s/json/close/%s", c.cdpURL, status.ActiveTabID)
	resp, err := c.httpClient.Get(reqURL)
	if err != nil {
		return ErrCDPUnavailable
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return ErrTabNotFound
	}

	c.activeTabID = ""
	return nil
}

func (c *ChromeClient) ReloadActiveTab() error {
	status, err := c.GetTabs()
	if err != nil {
		return err
	}

	if status.ActiveTabID == "" {
		return ErrTabNotFound
	}

	// Re-activating the active tab or calling CDP activate triggers page focus/refresh on CDP
	return c.ActivateTab(status.ActiveTabID)
}
