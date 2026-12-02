package browser

type BrowserStatusDto struct {
	ActiveTabID string         `json:"active_tab_id"`
	Tabs        []ChromeTabDto `json:"tabs"`
}

type ChromeTabDto struct {
	ID         string `json:"id"`
	Index      int    `json:"index"`
	Title      string `json:"title"`
	URL        string `json:"url"`
	FaviconURL string `json:"favicon_url,omitempty"`
	IsActive   bool   `json:"is_active"`
}

type NewTabRequest struct {
	URL string `json:"url,omitempty"`
}
