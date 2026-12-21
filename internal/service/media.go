package service

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"image"
	"image/draw"
	_ "image/gif"
	"image/jpeg"
	_ "image/png"
	"io"
	"math"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"aexdeck/internal/transport"
)

const (
	mediaCmdTimeout           = 3 * time.Second
	mediaPerPlayerSyncTimeout = 1500 * time.Millisecond
	mediaEventDebounce        = 60 * time.Millisecond
	mediaTransitionGrace      = 1400 * time.Millisecond
	mediaArtworkMaxDim        = 160
	mediaArtworkMaxImageDim   = 4096
	mediaArtworkMaxPixels     = 16_000_000
	mediaArtworkMaxRead       = 5 * 1024 * 1024 // 5 MiB source cap
	mediaArtworkMaxWebPRaw    = 96 * 1024       // 96 KiB raw WebP pass-through cap
	mediaArtworkCacheLimit    = 32
	mediaArtworkSourcesLimit  = 64
	mediaArtworkHTTPTimeout   = 4 * time.Second
	mediaArtworkMaxRedirects  = 3
	mediaMaxSeekOffsetUs      = int64(24 * time.Hour / time.Microsecond)
)

var mediaArtworkMaxDataURILen = base64.StdEncoding.EncodedLen(mediaArtworkMaxRead) + 128

const (
	PlaybackStatusPlaying = "Playing"
	PlaybackStatusPaused  = "Paused"
	PlaybackStatusStopped = "Stopped"
)

type MediaEventKind int

const (
	MediaEventPlayersChanged MediaEventKind = iota
	MediaEventPropertiesChanged
)

type MediaEvent struct {
	Kind    MediaEventKind
	BusName string
}

type MediaPlayerSnapshot struct {
	BusName        string
	Identity       string
	DesktopEntry   string
	PlaybackStatus string
	Title          string
	Artist         string
	Album          string
	TrackID        string
	ArtURL         string
	DurationUs     int64
	CanPlay        bool
	CanPause       bool
	CanGoNext      bool
	CanGoPrevious  bool
	CanSeek        bool
}

// MediaBackend abstracts MPRIS over D-Bus so MediaController is independently testable.
type MediaBackend interface {
	ListPlayers(ctx context.Context) ([]string, error)
	GetPlayerSnapshot(ctx context.Context, busName string) (MediaPlayerSnapshot, error)
	GetPosition(ctx context.Context, busName string) (int64, error)
	PlayPause(ctx context.Context, busName string) error
	Next(ctx context.Context, busName string) error
	Previous(ctx context.Context, busName string) error
	Seek(ctx context.Context, busName string, offsetUs int64) error
	SetPosition(ctx context.Context, busName string, trackID string, positionUs int64) error
	Subscribe(ctx context.Context, onEvent func(MediaEvent)) error
}

type trackedMediaPlayer struct {
	snapshot          MediaPlayerSnapshot
	stableSnapshot    MediaPlayerSnapshot
	lastActiveSeq     uint64
	observedAt        time.Time
	transitionSince   time.Time
	lastTrackChangeAt time.Time
	artworkID         string
}

type artworkCacheEntry struct {
	mimeType   string
	dataBase64 string
}

// MediaController manages active MPRIS media sessions, playback actions, seek bounds,
// artwork resolution/caching, and synchronized media_state broadcasts independently of VolumeController.
type MediaController struct {
	cbMu            sync.Mutex
	mu              sync.Mutex
	backend         MediaBackend
	onChange        func(transport.MediaStatePayload)
	now             func() time.Time
	httpClient      *http.Client
	available       bool
	players         map[string]*trackedMediaPlayer
	selectedBusName string
	manualSelection bool
	activeSeq       uint64
	stateSeq        uint64
	publishedSeq    uint64
	lastPublished   *transport.MediaStatePayload

	// Hybrid artwork cache: artwork_id -> original source URL & encoded thumbnail
	artworkSources      map[string]string
	artworkSourcesOrder []string
	artworkCache        map[string]artworkCacheEntry
	artworkOrder        []string

	watcherCtx context.Context
	graceTimer *time.Timer
}

func NewMediaController(backend MediaBackend, onChange func(transport.MediaStatePayload)) *MediaController {
	return &MediaController{
		backend:        backend,
		onChange:       onChange,
		now:            time.Now,
		httpClient:     newHardenedArtworkHTTPClient(),
		available:      true,
		players:        make(map[string]*trackedMediaPlayer),
		artworkSources: make(map[string]string),
		artworkCache:   make(map[string]artworkCacheEntry),
	}
}

func newHardenedArtworkHTTPClient() *http.Client {
	dialer := &net.Dialer{
		Timeout:   3 * time.Second,
		KeepAlive: 30 * time.Second,
	}
	tr := &http.Transport{
		Proxy: nil,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			host, port, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, fmt.Errorf("invalid artwork address: %w", err)
			}
			var ips []net.IP
			if parsed := net.ParseIP(host); parsed != nil {
				ips = []net.IP{parsed}
			} else {
				resolved, err := net.DefaultResolver.LookupIPAddr(ctx, host)
				if err != nil {
					return nil, fmt.Errorf("resolve artwork host: %w", err)
				}
				if len(resolved) == 0 {
					return nil, fmt.Errorf("artwork host resolved to no addresses")
				}
				ips = make([]net.IP, 0, len(resolved))
				for _, r := range resolved {
					ips = append(ips, r.IP)
				}
			}
			for _, ip := range ips {
				if !isPublicArtworkIP(ip) {
					return nil, fmt.Errorf("blocked non-public artwork IP address")
				}
			}
			var lastErr error
			for _, ip := range ips {
				conn, err := dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			if lastErr != nil {
				return nil, lastErr
			}
			return nil, fmt.Errorf("failed to connect to artwork host")
		},
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          4,
		IdleConnTimeout:       30 * time.Second,
		TLSHandshakeTimeout:   3 * time.Second,
		ExpectContinueTimeout: 1 * time.Second,
	}
	return &http.Client{
		Timeout:   mediaArtworkHTTPTimeout,
		Transport: tr,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) > mediaArtworkMaxRedirects {
				return fmt.Errorf("too many artwork redirects (max %d)", mediaArtworkMaxRedirects)
			}
			scheme := strings.ToLower(req.URL.Scheme)
			if scheme != "http" && scheme != "https" {
				return fmt.Errorf("blocked redirect to unsupported scheme %q", req.URL.Scheme)
			}
			for _, prev := range via {
				if strings.EqualFold(prev.URL.Scheme, "https") && scheme != "https" {
					return fmt.Errorf("blocked https downgrade redirect to %q", req.URL.Scheme)
				}
			}
			return nil
		},
	}
}

func isPublicArtworkIP(ip net.IP) bool {
	if ip == nil {
		return false
	}
	if v4 := ip.To4(); v4 != nil {
		ip = v4
		// Reject 0.0.0.0/8 ("this network") and 100.64.0.0/10 (CGNAT / RFC 6598).
		if ip[0] == 0 || (ip[0] == 100 && ip[1] >= 64 && ip[1] <= 127) {
			return false
		}
	}
	if !ip.IsGlobalUnicast() {
		return false
	}
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() || ip.IsInterfaceLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified() {
		return false
	}
	return true
}

// GetState refreshes active MPRIS sessions and returns the current synchronized snapshot.
func (c *MediaController) GetState(ctx context.Context) transport.MediaStatePayload {
	c.mu.Lock()
	state, canceled := c.syncLocked(ctx)
	if canceled {
		c.mu.Unlock()
		return state
	}
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, state)
	return state
}

// SyncNow polls MPRIS state and broadcasts onChange only if semantically changed.
func (c *MediaController) SyncNow(ctx context.Context) transport.MediaStatePayload {
	c.mu.Lock()
	state, canceled := c.syncLocked(ctx)
	if canceled {
		c.mu.Unlock()
		return state
	}
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, state)
	return state
}

func (c *MediaController) PlayPause(ctx context.Context) (transport.MediaStatePayload, error) {
	c.mu.Lock()
	snap, err := c.requireActivePlayerLocked(ctx)
	if err != nil {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, err
	}
	if snap.PlaybackStatus == PlaybackStatusPlaying && !snap.CanPause {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("active player cannot pause")
	}
	if snap.PlaybackStatus != PlaybackStatusPlaying && !snap.CanPlay {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("active player cannot play")
	}
	busName := snap.BusName
	c.mu.Unlock()

	if err := c.backend.PlayPause(ctx, busName); err != nil {
		return c.SyncNow(ctx), fmt.Errorf("media play/pause failed: %w", err)
	}
	return c.SyncNow(ctx), nil
}

func (c *MediaController) Next(ctx context.Context) (transport.MediaStatePayload, error) {
	c.mu.Lock()
	snap, err := c.requireActivePlayerLocked(ctx)
	if err != nil {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, err
	}
	if !snap.CanGoNext {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("active player cannot go next")
	}
	busName := snap.BusName
	if tp, ok := c.players[busName]; ok {
		tp.lastTrackChangeAt = c.now()
	}
	c.mu.Unlock()

	if err := c.backend.Next(ctx, busName); err != nil {
		return c.SyncNow(ctx), fmt.Errorf("media next failed: %w", err)
	}
	return c.SyncNow(ctx), nil
}

func (c *MediaController) Previous(ctx context.Context) (transport.MediaStatePayload, error) {
	c.mu.Lock()
	snap, err := c.requireActivePlayerLocked(ctx)
	if err != nil {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, err
	}
	if !snap.CanGoPrevious {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("active player cannot go previous")
	}
	busName := snap.BusName
	if tp, ok := c.players[busName]; ok {
		tp.lastTrackChangeAt = c.now()
	}
	c.mu.Unlock()

	if err := c.backend.Previous(ctx, busName); err != nil {
		return c.SyncNow(ctx), fmt.Errorf("media previous failed: %w", err)
	}
	return c.SyncNow(ctx), nil
}

// SeekRelative seeks backward/forward by offsetUs. It prefers MPRIS SetPosition(trackID, targetPos)
// when Position and mpris:trackid are available so browsers (e.g., Chromium/YouTube) honor exact
// ±10s/±20s offsets instead of clamping to ±5s MediaSession seekforward/seekbackward, falling back
// to Seek(offset) otherwise.
func (c *MediaController) SeekRelative(ctx context.Context, offsetUs int64) (transport.MediaStatePayload, error) {
	if offsetUs < -mediaMaxSeekOffsetUs || offsetUs > mediaMaxSeekOffsetUs {
		c.mu.Lock()
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("seek offset_us %d outside bounds [%d, %d]", offsetUs, -mediaMaxSeekOffsetUs, mediaMaxSeekOffsetUs)
	}

	c.mu.Lock()
	snap, err := c.requireActivePlayerLocked(ctx)
	if err != nil {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, err
	}
	if !snap.CanSeek {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("active player does not support seeking")
	}
	busName := snap.BusName
	trackID := snap.TrackID
	durationUs := snap.DurationUs
	c.mu.Unlock()

	effectiveOffset := offsetUs
	curPos, posErr := c.backend.GetPosition(ctx, busName)
	hasPos := posErr == nil && curPos >= 0
	var targetPos int64
	if hasPos {
		clampedCur := clampMediaPosition(curPos, durationUs)
		targetPos = clampMediaPosition(safeAddInt64(clampedCur, offsetUs), durationUs)
		effectiveOffset = targetPos - clampedCur
	}

	if effectiveOffset != 0 {
		usedSetPosition := false
		if hasPos && strings.HasPrefix(trackID, "/") {
			if err := c.backend.SetPosition(ctx, busName, trackID, targetPos); err == nil {
				usedSetPosition = true
			}
		}
		if !usedSetPosition {
			if err := c.backend.Seek(ctx, busName, effectiveOffset); err != nil {
				return c.SyncNow(ctx), fmt.Errorf("media seek failed: %w", err)
			}
		}
	}

	c.mu.Lock()
	state := c.buildPayloadLocked()
	c.mu.Unlock()
	return state, nil
}

// SelectPlayer manually targets an available MPRIS session until another player starts playing
// or the selected session disappears.
func (c *MediaController) SelectPlayer(ctx context.Context, busName string) (transport.MediaStatePayload, error) {
	target := strings.TrimSpace(busName)
	if target == "" {
		return c.GetState(ctx), fmt.Errorf("player_id is required")
	}

	c.mu.Lock()
	_, _ = c.syncLocked(ctx)
	tp, exists := c.players[target]
	if !exists {
		state := c.buildPayloadLocked()
		c.mu.Unlock()
		return state, fmt.Errorf("media player %q is not available", target)
	}
	c.activeSeq++
	tp.lastActiveSeq = c.activeSeq
	c.selectedBusName = target
	c.manualSelection = true

	state := c.buildPayloadLocked()
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, state)
	return state, nil
}

// GetArtwork resolves and returns a cached compact thumbnail for the given artwork_id.
func (c *MediaController) GetArtwork(ctx context.Context, artworkID string) (transport.MediaArtworkPayload, error) {
	id := strings.TrimSpace(artworkID)
	if id == "" {
		return transport.MediaArtworkPayload{}, fmt.Errorf("artwork_id is required")
	}

	c.mu.Lock()
	if cached, ok := c.artworkCache[id]; ok {
		if _, hasSource := c.artworkSources[id]; hasSource {
			c.touchArtworkSourceLocked(id)
		}
		c.mu.Unlock()
		return transport.MediaArtworkPayload{
			ArtworkID:  id,
			MimeType:   cached.mimeType,
			DataBase64: cached.dataBase64,
		}, nil
	}
	sourceURL := c.artworkSources[id]
	if sourceURL != "" {
		c.touchArtworkSourceLocked(id)
	}
	c.mu.Unlock()

	if sourceURL == "" {
		return transport.MediaArtworkPayload{}, fmt.Errorf("artwork %q not found", id)
	}

	rawBytes, mimeHint, err := c.fetchArtworkBytes(ctx, sourceURL)
	if err != nil {
		return transport.MediaArtworkPayload{}, err
	}
	outBytes, outMime, err := encodeCompactThumbnail(rawBytes, mimeHint)
	if err != nil {
		return transport.MediaArtworkPayload{}, err
	}

	entry := artworkCacheEntry{
		mimeType:   outMime,
		dataBase64: base64.StdEncoding.EncodeToString(outBytes),
	}

	c.mu.Lock()
	c.putArtworkCacheLocked(id, entry)
	c.mu.Unlock()

	return transport.MediaArtworkPayload{
		ArtworkID:  id,
		MimeType:   entry.mimeType,
		DataBase64: entry.dataBase64,
	}, nil
}

// StartWatcher subscribes to D-Bus MPRIS signals and broadcasts synchronized media_state updates.
func (c *MediaController) StartWatcher(ctx context.Context) {
	if c.backend == nil {
		return
	}
	c.mu.Lock()
	c.watcherCtx = ctx
	c.mu.Unlock()

	go func() {
		defer func() {
			c.mu.Lock()
			if c.graceTimer != nil {
				c.graceTimer.Stop()
				c.graceTimer = nil
			}
			if c.watcherCtx == ctx {
				c.watcherCtx = nil
			}
			c.mu.Unlock()
		}()

		triggerCh := make(chan struct{}, 1)
		requestSync := func() {
			select {
			case triggerCh <- struct{}{}:
			default:
			}
		}

		// Pure event-driven debounced consumer (zero periodic polling)
		go func() {
			var debounceTimer *time.Timer
			var debounceC <-chan time.Time

			for {
				select {
				case <-ctx.Done():
					if debounceTimer != nil {
						debounceTimer.Stop()
					}
					return
				case <-triggerCh:
					if debounceTimer == nil {
						debounceTimer = time.NewTimer(mediaEventDebounce)
						debounceC = debounceTimer.C
					} else {
						if !debounceTimer.Stop() {
							select {
							case <-debounceTimer.C:
							default:
							}
						}
						debounceTimer.Reset(mediaEventDebounce)
						debounceC = debounceTimer.C
					}
				case <-debounceC:
					debounceC = nil
					syncCtx, cancel := context.WithTimeout(ctx, mediaCmdTimeout)
					c.SyncNow(syncCtx)
					cancel()
				}
			}
		}()

		for {
			if ctx.Err() != nil {
				return
			}
			syncCtx, cancel := context.WithTimeout(ctx, mediaCmdTimeout)
			c.SyncNow(syncCtx)
			cancel()

			err := c.backend.Subscribe(ctx, func(_ MediaEvent) {
				requestSync()
			})
			if ctx.Err() != nil {
				return
			}
			if err != nil {
				c.markUnavailable()
			}

			select {
			case <-ctx.Done():
				return
			case <-time.After(3 * time.Second):
			}
		}
	}()
}

func (c *MediaController) markUnavailable() {
	c.mu.Lock()
	if c.graceTimer != nil {
		c.graceTimer.Stop()
		c.graceTimer = nil
	}
	c.available = false
	c.players = make(map[string]*trackedMediaPlayer)
	c.selectedBusName = ""
	c.manualSelection = false
	state := c.buildPayloadLocked()
	seq := c.nextSeqLocked()
	c.mu.Unlock()

	c.publishIfLatest(seq, state)
}

func (c *MediaController) nextSeqLocked() uint64 {
	c.stateSeq++
	return c.stateSeq
}

func (c *MediaController) publishIfLatest(seq uint64, state transport.MediaStatePayload) {
	c.cbMu.Lock()
	defer c.cbMu.Unlock()
	c.mu.Lock()
	if seq < c.publishedSeq {
		c.mu.Unlock()
		return
	}
	changed := c.markPublishedLocked(state)
	c.publishedSeq = seq
	cb := c.onChange
	c.mu.Unlock()
	if changed && cb != nil {
		cb(state)
	}
}

func (c *MediaController) requireActivePlayerLocked(ctx context.Context) (MediaPlayerSnapshot, error) {
	_, _ = c.syncLocked(ctx)
	if !c.available {
		return MediaPlayerSnapshot{}, fmt.Errorf("media session service unavailable")
	}
	if c.selectedBusName == "" {
		return MediaPlayerSnapshot{}, fmt.Errorf("no active media player")
	}
	tp, ok := c.players[c.selectedBusName]
	if !ok {
		return MediaPlayerSnapshot{}, fmt.Errorf("active media player is no longer available")
	}
	return tp.snapshot, nil
}

func (c *MediaController) syncLocked(ctx context.Context) (transport.MediaStatePayload, bool) {
	if c.backend == nil {
		c.available = false
		c.players = make(map[string]*trackedMediaPlayer)
		c.selectedBusName = ""
		c.manualSelection = false
		c.stopGraceTimerLocked()
		return c.buildPayloadLocked(), false
	}
	if errors.Is(ctx.Err(), context.Canceled) {
		return c.buildPayloadLocked(), true
	}
	busNames, err := c.backend.ListPlayers(ctx)
	if err != nil {
		if errors.Is(ctx.Err(), context.Canceled) || errors.Is(err, context.Canceled) {
			return c.buildPayloadLocked(), true
		}
		c.available = false
		c.players = make(map[string]*trackedMediaPlayer)
		c.selectedBusName = ""
		c.manualSelection = false
		c.stopGraceTimerLocked()
		return c.buildPayloadLocked(), false
	}

	c.available = true
	now := c.now()
	seen := make(map[string]bool, len(busNames))
	newlyPlaying := ""
	var newlyPlayingSeq uint64
	var minGraceRemaining time.Duration
	hasTransient := false

	for _, busName := range busNames {
		if busName == "" {
			continue
		}
		if errors.Is(ctx.Err(), context.Canceled) {
			return c.buildPayloadLocked(), true
		}
		playerCtx, cancel := context.WithTimeout(ctx, mediaPerPlayerSyncTimeout)
		snap, err := c.backend.GetPlayerSnapshot(playerCtx, busName)
		cancel()
		if err != nil {
			if errors.Is(ctx.Err(), context.Canceled) || errors.Is(err, context.Canceled) {
				return c.buildPayloadLocked(), true
			}
			// Skip vanished or unresponsive players without failing the whole sync.
			continue
		}
		snap.BusName = busName
		snap.PlaybackStatus = normalizePlaybackStatus(snap.PlaybackStatus)
		if snap.DurationUs < 0 {
			snap.DurationUs = 0
		}

		seen[busName] = true
		existing, existed := c.players[busName]
		if !existed {
			c.activeSeq++
			c.players[busName] = &trackedMediaPlayer{
				snapshot:       snap,
				stableSnapshot: snap,
				lastActiveSeq:  c.activeSeq,
				observedAt:     now,
			}
			if snap.PlaybackStatus == PlaybackStatusPlaying {
				newlyPlaying = busName
				newlyPlayingSeq = c.activeSeq
			}
			continue
		}

		// Hold transient Stopped / empty-metadata snapshots briefly during track crossfades
		// (e.g., Chromium/YouTube Next/Previous) so the UI does not flash "Stopped" or lose artwork.
		prevStable := existing.stableSnapshot
		hasStableTrack := prevStable.Title != "" || prevStable.ArtURL != "" || prevStable.PlaybackStatus == PlaybackStatusPlaying
		inRecentTrackSwitch := !existing.lastTrackChangeAt.IsZero() && now.Sub(existing.lastTrackChangeAt) < mediaTransitionGrace
		isTransient := hasStableTrack && (snap.PlaybackStatus == PlaybackStatusStopped ||
			(snap.Title == "" && prevStable.Title != "") ||
			(inRecentTrackSwitch && !snap.CanSeek && prevStable.CanSeek && snap.Title == prevStable.Title && snap.TrackID == prevStable.TrackID))

		if isTransient {
			if existing.transitionSince.IsZero() {
				existing.transitionSince = now
			}
			elapsed := now.Sub(existing.transitionSince)
			if elapsed < mediaTransitionGrace {
				existing.snapshot = prevStable
				existing.observedAt = now
				rem := mediaTransitionGrace - elapsed
				if !hasTransient || rem < minGraceRemaining {
					minGraceRemaining = rem
					hasTransient = true
				}
				continue
			}
		}

		existing.transitionSince = time.Time{}
		if snap.Title != prevStable.Title || snap.Artist != prevStable.Artist || snap.TrackID != prevStable.TrackID {
			existing.lastTrackChangeAt = time.Time{}
		}

		prevStatus := existing.snapshot.PlaybackStatus
		becamePlaying := prevStatus != PlaybackStatusPlaying && snap.PlaybackStatus == PlaybackStatusPlaying
		trackChanged := existing.snapshot.Title != snap.Title ||
			existing.snapshot.Artist != snap.Artist ||
			existing.snapshot.TrackID != snap.TrackID

		existing.snapshot = snap
		existing.stableSnapshot = snap
		existing.observedAt = now
		if becamePlaying || trackChanged {
			c.activeSeq++
			existing.lastActiveSeq = c.activeSeq
			if becamePlaying && c.activeSeq >= newlyPlayingSeq {
				newlyPlaying = busName
				newlyPlayingSeq = c.activeSeq
			}
		}
	}

	// Prune terminated players
	for busName := range c.players {
		if !seen[busName] {
			delete(c.players, busName)
		}
	}

	if hasTransient {
		c.scheduleTransitionExpiryLocked(minGraceRemaining)
	} else {
		c.stopGraceTimerLocked()
	}

	c.selectSessionLocked(newlyPlaying)
	return c.buildPayloadLocked(), false
}

func (c *MediaController) stopGraceTimerLocked() {
	if c.graceTimer != nil {
		c.graceTimer.Stop()
		c.graceTimer = nil
	}
}

func (c *MediaController) scheduleTransitionExpiryLocked(remaining time.Duration) {
	if c.watcherCtx == nil || c.watcherCtx.Err() != nil {
		return
	}
	watcherCtx := c.watcherCtx
	if c.graceTimer != nil {
		c.graceTimer.Stop()
	}
	wait := remaining + 25*time.Millisecond
	c.graceTimer = time.AfterFunc(wait, func() {
		if watcherCtx.Err() != nil {
			return
		}
		syncCtx, cancel := context.WithTimeout(watcherCtx, mediaCmdTimeout)
		c.SyncNow(syncCtx)
		cancel()
	})
}

func (c *MediaController) selectSessionLocked(newlyPlaying string) {
	if len(c.players) == 0 {
		c.selectedBusName = ""
		c.manualSelection = false
		return
	}

	// If another player just became the active playback source, switch to it.
	if newlyPlaying != "" {
		if _, ok := c.players[newlyPlaying]; ok {
			c.selectedBusName = newlyPlaying
			c.manualSelection = false
			return
		}
	}

	// Keep the selected session consistent if it still exists and no other player is playing while selected isn't.
	if current, ok := c.players[c.selectedBusName]; ok {
		if current.snapshot.PlaybackStatus == PlaybackStatusPlaying {
			c.manualSelection = false
			return
		}
		if c.manualSelection {
			return
		}
		// Check if any other player is currently Playing; prioritize Playing session.
		if playing := c.bestPlayerLocked(true); playing != "" {
			c.selectedBusName = playing
			return
		}
		// No session is playing -> keep current selected session consistent!
		return
	}

	// Current selection disappeared or unset: pick Playing first, else most recently active.
	c.manualSelection = false
	if playing := c.bestPlayerLocked(true); playing != "" {
		c.selectedBusName = playing
		return
	}
	c.selectedBusName = c.bestPlayerLocked(false)
}

func (c *MediaController) bestPlayerLocked(playingOnly bool) string {
	var bestName string
	var best *trackedMediaPlayer
	for name, tp := range c.players {
		if playingOnly && tp.snapshot.PlaybackStatus != PlaybackStatusPlaying {
			continue
		}
		if best == nil {
			bestName = name
			best = tp
			continue
		}
		if playerPriority(tp, best, name, bestName) {
			bestName = name
			best = tp
		}
	}
	return bestName
}

func playerPriority(a, b *trackedMediaPlayer, nameA, nameB string) bool {
	rankA := statusRank(a.snapshot.PlaybackStatus)
	rankB := statusRank(b.snapshot.PlaybackStatus)
	if rankA != rankB {
		return rankA > rankB
	}
	if a.lastActiveSeq != b.lastActiveSeq {
		return a.lastActiveSeq > b.lastActiveSeq
	}
	return nameA < nameB
}

func statusRank(status string) int {
	switch status {
	case PlaybackStatusPlaying:
		return 3
	case PlaybackStatusPaused:
		return 2
	default:
		return 1
	}
}

func (c *MediaController) buildPayloadLocked() transport.MediaStatePayload {
	if !c.available {
		return transport.MediaStatePayload{
			Available:       false,
			HasActivePlayer: false,
			PlaybackStatus:  PlaybackStatusStopped,
		}
	}

	if len(c.players) == 0 || c.selectedBusName == "" {
		return transport.MediaStatePayload{
			Available:       true,
			HasActivePlayer: false,
			PlaybackStatus:  PlaybackStatusStopped,
		}
	}

	tp, ok := c.players[c.selectedBusName]
	if !ok {
		return transport.MediaStatePayload{
			Available:       true,
			HasActivePlayer: false,
			PlaybackStatus:  PlaybackStatusStopped,
		}
	}

	snap := tp.snapshot
	playerName := friendlyPlayerName(snap)
	artID, artURL, artInline := c.registerArtworkLocked(snap.ArtURL)
	tp.artworkID = artID

	summaries := make([]transport.MediaPlayerSummary, 0, len(c.players))
	for busName, p := range c.players {
		summaries = append(summaries, transport.MediaPlayerSummary{
			PlayerID:       busName,
			PlayerName:     friendlyPlayerName(p.snapshot),
			PlaybackStatus: p.snapshot.PlaybackStatus,
		})
	}
	sort.Slice(summaries, func(i, j int) bool {
		if summaries[i].PlayerID == c.selectedBusName {
			return true
		}
		if summaries[j].PlayerID == c.selectedBusName {
			return false
		}
		ri := statusRank(summaries[i].PlaybackStatus)
		rj := statusRank(summaries[j].PlaybackStatus)
		if ri != rj {
			return ri > rj
		}
		if summaries[i].PlayerName != summaries[j].PlayerName {
			return summaries[i].PlayerName < summaries[j].PlayerName
		}
		return summaries[i].PlayerID < summaries[j].PlayerID
	})

	return transport.MediaStatePayload{
		Available:       true,
		HasActivePlayer: true,
		PlayerID:        snap.BusName,
		PlayerName:      playerName,
		DesktopEntry:    snap.DesktopEntry,
		Title:           strings.TrimSpace(snap.Title),
		Artist:          strings.TrimSpace(snap.Artist),
		Album:           strings.TrimSpace(snap.Album),
		PlaybackStatus:  snap.PlaybackStatus,
		CanPlay:         snap.CanPlay,
		CanPause:        snap.CanPause,
		CanGoNext:       snap.CanGoNext,
		CanGoPrevious:   snap.CanGoPrevious,
		CanSeek:         snap.CanSeek,
		ArtworkID:       artID,
		ArtworkURL:      artURL,
		ArtworkInline:   artInline,
		Players:         summaries,
	}
}

func (c *MediaController) registerArtworkLocked(rawArtURL string) (artworkID, artworkURL string, inline bool) {
	trimmed := strings.TrimSpace(rawArtURL)
	if trimmed == "" {
		return "", "", false
	}

	lower := strings.ToLower(trimmed)
	switch {
	case strings.HasPrefix(lower, "https://"):
		id := shortHash(trimmed)
		c.putArtworkSourceLocked(id, trimmed)
		return id, trimmed, false

	case strings.HasPrefix(lower, "http://"):
		id := shortHash(trimmed)
		c.putArtworkSourceLocked(id, trimmed)
		return id, "", true

	case strings.HasPrefix(lower, "file://"):
		var key string
		if localPath, err := fileURLToPath(trimmed); err == nil {
			if st, err := os.Stat(localPath); err == nil && st.Mode().IsRegular() {
				key = fmt.Sprintf("%s|%d|%d", trimmed, st.Size(), st.ModTime().UnixNano())
			} else {
				return "", "", false
			}
		} else {
			return "", "", false
		}
		id := shortHash(key)
		c.putArtworkSourceLocked(id, trimmed)
		return id, "", true

	case strings.HasPrefix(lower, "data:image/"):
		if len(trimmed) > mediaArtworkMaxDataURILen {
			return "", "", false
		}
		id := shortHash(trimmed)
		c.putArtworkSourceLocked(id, trimmed)
		return id, "", true

	default:
		return "", "", false
	}
}

func (c *MediaController) touchArtworkSourceLocked(id string) {
	for i, existing := range c.artworkSourcesOrder {
		if existing == id {
			c.artworkSourcesOrder = append(c.artworkSourcesOrder[:i], c.artworkSourcesOrder[i+1:]...)
			break
		}
	}
	c.artworkSourcesOrder = append(c.artworkSourcesOrder, id)
}

func (c *MediaController) putArtworkSourceLocked(id, sourceURL string) {
	c.artworkSources[id] = sourceURL
	c.touchArtworkSourceLocked(id)
	if len(c.artworkSources) <= mediaArtworkSourcesLimit {
		return
	}

	activeArtIDs := make(map[string]bool, len(c.players)+1)
	activeArtIDs[id] = true
	for _, tp := range c.players {
		if tp.artworkID != "" {
			activeArtIDs[tp.artworkID] = true
		}
	}

	kept := c.artworkSourcesOrder[:0]
	for _, candidate := range c.artworkSourcesOrder {
		if len(c.artworkSources) > mediaArtworkSourcesLimit && candidate != id {
			_, inCache := c.artworkCache[candidate]
			if !inCache && !activeArtIDs[candidate] {
				delete(c.artworkSources, candidate)
				continue
			}
		}
		kept = append(kept, candidate)
	}
	c.artworkSourcesOrder = kept

	// Hard cap fallback: if still above limit (e.g., many cached/active entries), evict oldest non-current entries.
	if len(c.artworkSources) > mediaArtworkSourcesLimit {
		kept = c.artworkSourcesOrder[:0]
		for _, candidate := range c.artworkSourcesOrder {
			if len(c.artworkSources) > mediaArtworkSourcesLimit && candidate != id {
				delete(c.artworkSources, candidate)
				continue
			}
			kept = append(kept, candidate)
		}
		c.artworkSourcesOrder = kept
	}
}

func (c *MediaController) putArtworkCacheLocked(id string, entry artworkCacheEntry) {
	if _, exists := c.artworkCache[id]; !exists {
		c.artworkOrder = append(c.artworkOrder, id)
	}
	c.artworkCache[id] = entry
	for len(c.artworkOrder) > mediaArtworkCacheLimit {
		evict := c.artworkOrder[0]
		c.artworkOrder = c.artworkOrder[1:]
		delete(c.artworkCache, evict)
	}
}

func (c *MediaController) fetchArtworkBytes(ctx context.Context, sourceURL string) ([]byte, string, error) {
	lower := strings.ToLower(sourceURL)
	switch {
	case strings.HasPrefix(lower, "file://"):
		path, err := fileURLToPath(sourceURL)
		if err != nil {
			return nil, "", err
		}
		f, err := os.Open(path)
		if err != nil {
			return nil, "", fmt.Errorf("artwork file unavailable: %w", err)
		}
		defer f.Close()
		st, err := f.Stat()
		if err != nil {
			return nil, "", fmt.Errorf("artwork file stat failed: %w", err)
		}
		if !st.Mode().IsRegular() {
			return nil, "", fmt.Errorf("artwork path is not a regular file")
		}
		if st.Size() <= 0 || st.Size() > mediaArtworkMaxRead {
			return nil, "", fmt.Errorf("artwork file size %d outside bounds", st.Size())
		}
		data, err := io.ReadAll(io.LimitReader(f, mediaArtworkMaxRead+1))
		if err != nil {
			return nil, "", err
		}
		if len(data) == 0 || len(data) > mediaArtworkMaxRead {
			return nil, "", fmt.Errorf("artwork file size outside bounds")
		}
		return data, detectImageMime(data, filepath.Ext(path)), nil

	case strings.HasPrefix(lower, "data:image/"):
		if len(sourceURL) > mediaArtworkMaxDataURILen {
			return nil, "", fmt.Errorf("data URI artwork exceeds encoded length limit")
		}
		comma := strings.IndexByte(sourceURL, ',')
		if comma < 0 {
			return nil, "", fmt.Errorf("invalid data URI")
		}
		meta := sourceURL[5:comma]
		payload := sourceURL[comma+1:]
		if !strings.Contains(strings.ToLower(meta), ";base64") {
			return nil, "", fmt.Errorf("unsupported non-base64 data URI")
		}
		if base64.StdEncoding.DecodedLen(len(payload)) > mediaArtworkMaxRead {
			return nil, "", fmt.Errorf("data URI artwork size outside bounds")
		}
		mimeType := strings.Split(meta, ";")[0]
		data, err := base64.StdEncoding.DecodeString(payload)
		if err != nil {
			return nil, "", err
		}
		if len(data) == 0 || len(data) > mediaArtworkMaxRead {
			return nil, "", fmt.Errorf("data URI artwork size outside bounds")
		}
		return data, mimeType, nil

	case strings.HasPrefix(lower, "https://") || strings.HasPrefix(lower, "http://"):
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, sourceURL, nil)
		if err != nil {
			return nil, "", err
		}
		resp, err := c.httpClient.Do(req)
		if err != nil {
			return nil, "", err
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return nil, "", fmt.Errorf("artwork HTTP %d", resp.StatusCode)
		}
		data, err := io.ReadAll(io.LimitReader(resp.Body, mediaArtworkMaxRead+1))
		if err != nil {
			return nil, "", err
		}
		if len(data) == 0 || len(data) > mediaArtworkMaxRead {
			return nil, "", fmt.Errorf("remote artwork size outside bounds")
		}
		return data, detectImageMime(data, resp.Header.Get("Content-Type")), nil

	default:
		return nil, "", fmt.Errorf("unsupported artwork scheme")
	}
}

func (c *MediaController) markPublishedLocked(next transport.MediaStatePayload) bool {
	if c.lastPublished == nil {
		cp := cloneMediaPayload(next)
		c.lastPublished = &cp
		return true
	}
	if !mediaPayloadSemanticallyEqual(*c.lastPublished, next) {
		cp := cloneMediaPayload(next)
		c.lastPublished = &cp
		return true
	}
	return false
}

func cloneMediaPayload(p transport.MediaStatePayload) transport.MediaStatePayload {
	cp := p
	if len(p.Players) > 0 {
		cp.Players = append([]transport.MediaPlayerSummary(nil), p.Players...)
	}
	return cp
}

func mediaPayloadSemanticallyEqual(a, b transport.MediaStatePayload) bool {
	if a.Available != b.Available ||
		a.HasActivePlayer != b.HasActivePlayer ||
		a.PlayerID != b.PlayerID ||
		a.PlayerName != b.PlayerName ||
		a.DesktopEntry != b.DesktopEntry ||
		a.Title != b.Title ||
		a.Artist != b.Artist ||
		a.Album != b.Album ||
		a.PlaybackStatus != b.PlaybackStatus ||
		a.CanPlay != b.CanPlay ||
		a.CanPause != b.CanPause ||
		a.CanGoNext != b.CanGoNext ||
		a.CanGoPrevious != b.CanGoPrevious ||
		a.CanSeek != b.CanSeek ||
		a.ArtworkID != b.ArtworkID ||
		a.ArtworkURL != b.ArtworkURL ||
		a.ArtworkInline != b.ArtworkInline ||
		len(a.Players) != len(b.Players) {
		return false
	}
	for i := range a.Players {
		if a.Players[i] != b.Players[i] {
			return false
		}
	}
	return true
}

func safeAddInt64(a, b int64) int64 {
	if b > 0 && a > math.MaxInt64-b {
		return math.MaxInt64
	}
	if b < 0 && a < math.MinInt64-b {
		return math.MinInt64
	}
	return a + b
}

func clampMediaPosition(posUs, durationUs int64) int64 {
	if posUs < 0 {
		return 0
	}
	if durationUs > 0 && posUs > durationUs {
		return durationUs
	}
	return posUs
}

func normalizePlaybackStatus(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "playing":
		return PlaybackStatusPlaying
	case "paused":
		return PlaybackStatusPaused
	default:
		return PlaybackStatusStopped
	}
}

func friendlyPlayerName(snap MediaPlayerSnapshot) string {
	if id := strings.TrimSpace(snap.Identity); id != "" {
		return id
	}
	if entry := strings.TrimSpace(snap.DesktopEntry); entry != "" {
		return titleCaseSimple(entry)
	}
	trimmed := strings.TrimPrefix(snap.BusName, "org.mpris.MediaPlayer2.")
	if dot := strings.IndexByte(trimmed, '.'); dot > 0 {
		trimmed = trimmed[:dot]
	}
	if trimmed == "" {
		return "Media Player"
	}
	return titleCaseSimple(trimmed)
}

func titleCaseSimple(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	return strings.ToUpper(s[:1]) + s[1:]
}

func shortHash(s string) string {
	sum := sha256.Sum256([]byte(s))
	return hex.EncodeToString(sum[:8])
}

func fileURLToPath(raw string) (string, error) {
	u, err := url.Parse(raw)
	if err != nil {
		return "", err
	}
	if u.Scheme != "file" {
		return "", fmt.Errorf("not a file URL")
	}
	if u.Host != "" && !strings.EqualFold(u.Host, "localhost") {
		return "", fmt.Errorf("remote file URL host %q not allowed", u.Host)
	}
	p := u.Path
	if p == "" || strings.ContainsRune(p, '\x00') {
		return "", fmt.Errorf("empty or invalid file path")
	}
	return filepath.Clean(p), nil
}

func isWebPBytes(data []byte) bool {
	return len(data) >= 12 && string(data[:4]) == "RIFF" && string(data[8:12]) == "WEBP"
}

func detectImageMime(data []byte, hint string) string {
	if isWebPBytes(data) {
		return "image/webp"
	}
	if len(data) >= 3 && data[0] == 0xFF && data[1] == 0xD8 && data[2] == 0xFF {
		return "image/jpeg"
	}
	if len(data) >= 8 && bytes.Equal(data[:8], []byte{0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}) {
		return "image/png"
	}
	lowerHint := strings.ToLower(hint)
	switch {
	case strings.Contains(lowerHint, "webp"):
		return "image/webp"
	case strings.Contains(lowerHint, "png"):
		return "image/png"
	case strings.Contains(lowerHint, "jpeg") || strings.Contains(lowerHint, "jpg"):
		return "image/jpeg"
	default:
		return http.DetectContentType(data)
	}
}

func encodeCompactThumbnail(raw []byte, _ string) ([]byte, string, error) {
	// Android Coil natively decodes WebP; pass through small WebP thumbnails directly
	// only when the payload carries authentic RIFF....WEBP magic bytes.
	if isWebPBytes(raw) {
		if len(raw) <= mediaArtworkMaxWebPRaw {
			return raw, "image/webp", nil
		}
		return nil, "", fmt.Errorf("webp artwork exceeds inline limit (%d bytes)", len(raw))
	}

	cfg, _, err := image.DecodeConfig(bytes.NewReader(raw))
	if err != nil {
		return nil, "", fmt.Errorf("failed to inspect artwork image config: %w", err)
	}
	if cfg.Width <= 0 || cfg.Height <= 0 ||
		cfg.Width > mediaArtworkMaxImageDim || cfg.Height > mediaArtworkMaxImageDim ||
		int64(cfg.Width)*int64(cfg.Height) > mediaArtworkMaxPixels {
		return nil, "", fmt.Errorf("artwork dimensions %dx%d exceed safe limits", cfg.Width, cfg.Height)
	}

	src, _, err := image.Decode(bytes.NewReader(raw))
	if err != nil {
		return nil, "", fmt.Errorf("failed to decode artwork image: %w", err)
	}

	resized := downscaleImage(src, mediaArtworkMaxDim)
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, resized, &jpeg.Options{Quality: 82}); err != nil {
		return nil, "", fmt.Errorf("failed to encode artwork thumbnail: %w", err)
	}
	return buf.Bytes(), "image/jpeg", nil
}

func downscaleImage(src image.Image, maxDim int) image.Image {
	b := src.Bounds()
	srcW, srcH := b.Dx(), b.Dy()
	if srcW <= 0 || srcH <= 0 {
		return src
	}
	if srcW <= maxDim && srcH <= maxDim {
		dst := image.NewRGBA(image.Rect(0, 0, srcW, srcH))
		draw.Draw(dst, dst.Bounds(), src, b.Min, draw.Src)
		return dst
	}

	var dstW, dstH int
	if srcW >= srcH {
		dstW = maxDim
		dstH = max(1, int(math.Round(float64(srcH)*float64(maxDim)/float64(srcW))))
	} else {
		dstH = maxDim
		dstW = max(1, int(math.Round(float64(srcW)*float64(maxDim)/float64(srcH))))
	}

	dst := image.NewRGBA(image.Rect(0, 0, dstW, dstH))
	for y := 0; y < dstH; y++ {
		srcY := b.Min.Y + (y * srcH / dstH)
		for x := 0; x < dstW; x++ {
			srcX := b.Min.X + (x * srcW / dstW)
			dst.Set(x, y, src.At(srcX, srcY))
		}
	}
	return dst
}
