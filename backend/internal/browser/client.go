package browser

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

var (
	ErrCDPUnavailable = errors.New("CHROME_CDP_UNAVAILABLE")
	ErrTabNotFound    = errors.New("TAB_NOT_FOUND")
	ErrInvalidIndex   = errors.New("INVALID_PARAMETER")
)

type cdpTarget struct {
	ID                   string `json:"id"`
	Title                string `json:"title"`
	Type                 string `json:"type"`
	URL                  string `json:"url"`
	FaviconURL           string `json:"faviconUrl,omitempty"`
	DevtoolsFrontendURL  string `json:"devtoolsFrontendUrl,omitempty"`
	WebSocketDebuggerURL string `json:"webSocketDebuggerUrl,omitempty"`
}

type ChromeClient struct {
	cdpURL      string
	httpClient  *http.Client
	mu          sync.Mutex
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

	reqURL := fmt.Sprintf("%s/json/new", c.cdpURL)
	if targetURL != "" {
		reqURL = fmt.Sprintf("%s/json/new?%s", c.cdpURL, url.QueryEscape(targetURL))
	}
	resp, err := c.httpClient.Get(reqURL)
	if err != nil {
		c.mu.Unlock()
		return nil, ErrCDPUnavailable
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		c.mu.Unlock()
		return nil, ErrCDPUnavailable
	}
	var target cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&target); err != nil {
		c.mu.Unlock()
		return nil, fmt.Errorf("failed to decode new tab target: %w", err)
	}
	c.activeTabID = target.ID
	c.mu.Unlock()

	status, err := c.GetTabs()
	if err != nil {
		return &ChromeTabDto{ID: target.ID, Index: 1, Title: target.Title, URL: target.URL, FaviconURL: target.FaviconURL, IsActive: true}, nil
	}
	for _, tab := range status.Tabs {
		if tab.ID == target.ID {
			return &tab, nil
		}
	}
	return &ChromeTabDto{ID: target.ID, Index: len(status.Tabs), Title: target.Title, URL: target.URL, FaviconURL: target.FaviconURL, IsActive: true}, nil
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

	resp, err := c.httpClient.Get(fmt.Sprintf("%s/json/list", c.cdpURL))
	if err != nil {
		return ErrCDPUnavailable
	}
	defer resp.Body.Close()
	var targets []cdpTarget
	if err := json.NewDecoder(resp.Body).Decode(&targets); err != nil {
		return fmt.Errorf("failed to decode CDP targets: %w", err)
	}
	for _, target := range targets {
		if target.ID == status.ActiveTabID && target.Type == "page" && target.WebSocketDebuggerURL != "" {
			conn, _, dialErr := websocket.DefaultDialer.Dial(target.WebSocketDebuggerURL, nil)
			if dialErr != nil {
				return ErrCDPUnavailable
			}
			defer conn.Close()
			command := map[string]any{"id": 1, "method": "Page.reload", "params": map[string]bool{"ignoreCache": false}}
			if err := conn.WriteJSON(command); err != nil {
				return fmt.Errorf("failed to send Page.reload: %w", err)
			}
			if _, _, err := conn.ReadMessage(); err != nil {
				return fmt.Errorf("failed to receive Page.reload response: %w", err)
			}
			return nil
		}
	}
	return ErrTabNotFound
}
