package service

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"hash/crc32"
	"image"
	"image/color"
	"image/png"
	"math"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"aexdeck/internal/transport"
)

type fakeMediaBackend struct {
	mu             sync.Mutex
	listErr        error
	setPosErr      error
	players        map[string]MediaPlayerSnapshot
	positions      map[string]int64
	order          []string
	playPauseCalls []string
	nextCalls      []string
	prevCalls      []string
	seekCalls      []struct {
		busName string
		offset  int64
	}
	setPosCalls []struct {
		busName    string
		trackID    string
		positionUs int64
	}
}

func newFakeMediaBackend() *fakeMediaBackend {
	return &fakeMediaBackend{
		players:   make(map[string]MediaPlayerSnapshot),
		positions: make(map[string]int64),
	}
}

func (f *fakeMediaBackend) setPlayer(snap MediaPlayerSnapshot) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if _, exists := f.players[snap.BusName]; !exists {
		f.order = append(f.order, snap.BusName)
	}
	f.players[snap.BusName] = snap
}

func (f *fakeMediaBackend) removePlayer(busName string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	delete(f.players, busName)
	nextOrder := f.order[:0]
	for _, n := range f.order {
		if n != busName {
			nextOrder = append(nextOrder, n)
		}
	}
	f.order = nextOrder
}

func (f *fakeMediaBackend) ListPlayers(ctx context.Context) ([]string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.listErr != nil {
		return nil, f.listErr
	}
	out := append([]string(nil), f.order...)
	return out, nil
}

func (f *fakeMediaBackend) GetPlayerSnapshot(ctx context.Context, busName string) (MediaPlayerSnapshot, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	snap, ok := f.players[busName]
	if !ok {
		return MediaPlayerSnapshot{}, errors.New("player vanished")
	}
	return snap, nil
}

func (f *fakeMediaBackend) GetPosition(ctx context.Context, busName string) (int64, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	pos, ok := f.positions[busName]
	if !ok {
		return 0, errors.New("position unavailable")
	}
	return pos, nil
}

func (f *fakeMediaBackend) PlayPause(ctx context.Context, busName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.playPauseCalls = append(f.playPauseCalls, busName)
	if snap, ok := f.players[busName]; ok {
		if snap.PlaybackStatus == PlaybackStatusPlaying {
			snap.PlaybackStatus = PlaybackStatusPaused
		} else {
			snap.PlaybackStatus = PlaybackStatusPlaying
		}
		f.players[busName] = snap
	}
	return nil
}

func (f *fakeMediaBackend) Next(ctx context.Context, busName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.nextCalls = append(f.nextCalls, busName)
	return nil
}

func (f *fakeMediaBackend) Previous(ctx context.Context, busName string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.prevCalls = append(f.prevCalls, busName)
	return nil
}

func (f *fakeMediaBackend) Seek(ctx context.Context, busName string, offsetUs int64) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.seekCalls = append(f.seekCalls, struct {
		busName string
		offset  int64
	}{busName: busName, offset: offsetUs})
	if snap, ok := f.players[busName]; ok {
		f.positions[busName] = clampMediaPosition(f.positions[busName]+offsetUs, snap.DurationUs)
	}
	return nil
}

func (f *fakeMediaBackend) SetPosition(ctx context.Context, busName string, trackID string, positionUs int64) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.setPosErr != nil {
		return f.setPosErr
	}
	f.setPosCalls = append(f.setPosCalls, struct {
		busName    string
		trackID    string
		positionUs int64
	}{busName: busName, trackID: trackID, positionUs: positionUs})
	if snap, ok := f.players[busName]; ok {
		f.positions[busName] = clampMediaPosition(positionUs, snap.DurationUs)
	}
	return nil
}

func (f *fakeMediaBackend) Subscribe(ctx context.Context, onEvent func(MediaEvent)) error {
	<-ctx.Done()
	return ctx.Err()
}

func TestMediaControllerEmptyAndUnavailable(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	state := ctrl.GetState(ctx)
	if !state.Available || state.HasActivePlayer {
		t.Fatalf("expected available empty state, got %+v", state)
	}

	backend.listErr = errors.New("dbus disconnected")
	state = ctrl.GetState(ctx)
	if state.Available || state.HasActivePlayer {
		t.Fatalf("expected unavailable state, got %+v", state)
	}
}

func TestMediaControllerMultiPlayerSelectionAndFallback(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	spotify := MediaPlayerSnapshot{
		BusName:        "org.mpris.MediaPlayer2.spotify",
		Identity:       "Spotify",
		Title:          "Track A",
		Artist:         "Artist A",
		PlaybackStatus: PlaybackStatusPaused,
		CanPlay:        true,
		CanPause:       true,
	}
	chrome := MediaPlayerSnapshot{
		BusName:        "org.mpris.MediaPlayer2.chromium.instance1",
		Identity:       "Chromium",
		Title:          "YouTube Video",
		Artist:         "Channel",
		PlaybackStatus: PlaybackStatusPlaying,
		CanPlay:        true,
		CanPause:       true,
	}

	backend.setPlayer(spotify)
	backend.setPlayer(chrome)

	// Prioritize currently playing player (Chromium)
	state := ctrl.GetState(ctx)
	if !state.HasActivePlayer || state.PlayerID != chrome.BusName {
		t.Fatalf("expected playing Chromium selected, got %q", state.PlayerID)
	}
	if len(state.Players) != 2 {
		t.Fatalf("expected 2 players listed, got %d", len(state.Players))
	}

	// Pause Chromium -> should remain selected consistently since nothing else is playing
	chrome.PlaybackStatus = PlaybackStatusPaused
	backend.setPlayer(chrome)
	state = ctrl.GetState(ctx)
	if state.PlayerID != chrome.BusName {
		t.Fatalf("expected Chromium to remain selected after pause, got %q", state.PlayerID)
	}

	// Manual switch to Spotify while both are paused
	state, err := ctrl.SelectPlayer(ctx, spotify.BusName)
	if err != nil {
		t.Fatalf("SelectPlayer failed: %v", err)
	}
	if state.PlayerID != spotify.BusName {
		t.Fatalf("expected manual selection Spotify, got %q", state.PlayerID)
	}

	// Chromium starts playing -> active playback source takes priority
	chrome.PlaybackStatus = PlaybackStatusPlaying
	backend.setPlayer(chrome)
	state = ctrl.GetState(ctx)
	if state.PlayerID != chrome.BusName {
		t.Fatalf("expected newly playing Chromium to take focus, got %q", state.PlayerID)
	}

	// Chromium terminates -> automatically fall back to Spotify
	backend.removePlayer(chrome.BusName)
	state = ctrl.GetState(ctx)
	if !state.HasActivePlayer || state.PlayerID != spotify.BusName {
		t.Fatalf("expected automatic fallback to Spotify, got %+v", state)
	}
}

func TestMediaControllerRelativeSeekBounds(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	bus := "org.mpris.MediaPlayer2.vlc"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "VLC",
		Title:          "Podcast",
		PlaybackStatus: PlaybackStatusPlaying,
		DurationUs:     100_000_000, // 100s
		CanPlay:        true,
		CanPause:       true,
		CanSeek:        true,
	})
	backend.positions[bus] = 4_000_000 // 4s

	// Rewind 10s from 4s -> clamped offset must be -4s (never negative)
	if _, err := ctrl.SeekRelative(ctx, -10_000_000); err != nil {
		t.Fatalf("SeekRelative rewind failed: %v", err)
	}
	if len(backend.seekCalls) != 1 || backend.seekCalls[0].offset != -4_000_000 {
		t.Fatalf("expected clamped rewind offset -4_000_000, got %+v", backend.seekCalls)
	}

	// Forward 10s near end (96s / 100s) -> clamped offset must be +4s
	backend.positions[bus] = 96_000_000
	if _, err := ctrl.SeekRelative(ctx, 10_000_000); err != nil {
		t.Fatalf("SeekRelative forward failed: %v", err)
	}
	if len(backend.seekCalls) != 2 || backend.seekCalls[1].offset != 4_000_000 {
		t.Fatalf("expected clamped forward offset 4_000_000, got %+v", backend.seekCalls)
	}

	// Forward 10s at end (100s) -> 0 offset, should not issue out-of-bounds Seek
	prevSeekCount := len(backend.seekCalls)
	if _, err := ctrl.SeekRelative(ctx, 10_000_000); err != nil {
		t.Fatalf("SeekRelative at end failed: %v", err)
	}
	if len(backend.seekCalls) != prevSeekCount {
		t.Fatalf("expected no seek call when already at duration end")
	}
}

func TestMediaControllerCapabilitiesAndHybridArtwork(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	// Create a local 320x320 PNG file to verify file:// thumbnail downscaling + caching
	tmpDir := t.TempDir()
	artPath := filepath.Join(tmpDir, "cover.png")
	img := image.NewRGBA(image.Rect(0, 0, 320, 320))
	for y := 0; y < 320; y++ {
		for x := 0; x < 320; x++ {
			img.Set(x, y, color.RGBA{R: 233, G: 84, B: 32, A: 255})
		}
	}
	f, err := os.Create(artPath)
	if err != nil {
		t.Fatalf("create temp png: %v", err)
	}
	if err := png.Encode(f, img); err != nil {
		t.Fatalf("encode temp png: %v", err)
	}
	_ = f.Close()

	fileURL := (&url.URL{Scheme: "file", Path: artPath}).String()
	bus := "org.mpris.MediaPlayer2.firefox.instance2"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Firefox",
		Title:          "Live Stream",
		PlaybackStatus: PlaybackStatusPlaying,
		DurationUs:     0,
		ArtURL:         fileURL,
		CanPlay:        true,
		CanPause:       true,
		CanGoNext:      false,
		CanGoPrevious:  false,
		CanSeek:        false,
	})

	state := ctrl.GetState(ctx)
	if !state.ArtworkInline || state.ArtworkURL != "" || state.ArtworkID == "" {
		t.Fatalf("expected inline artwork metadata for file://, got id=%q url=%q inline=%v", state.ArtworkID, state.ArtworkURL, state.ArtworkInline)
	}

	// Unsupported controls must return error without invoking backend
	if _, err := ctrl.Next(ctx); err == nil {
		t.Fatalf("expected Next error when CanGoNext=false")
	}
	if _, err := ctrl.SeekRelative(ctx, 10_000_000); err == nil {
		t.Fatalf("expected SeekRelative error when CanSeek=false")
	}

	// Fetch artwork via macro dispatcher and verify resized JPEG bytes
	params, _ := json.Marshal(mediaGetArtworkParams{ArtworkID: state.ArtworkID})
	out, err := executeMacroWithControllers("media_get_artwork", "art-1", params, nil, ctrl)
	if err != nil {
		t.Fatalf("media_get_artwork macro failed: %v", err)
	}
	var art transport.MediaArtworkPayload
	if err := json.Unmarshal([]byte(out), &art); err != nil {
		t.Fatalf("unmarshal artwork payload: %v", err)
	}
	if art.ArtworkID != state.ArtworkID || art.MimeType != "image/jpeg" || art.DataBase64 == "" {
		t.Fatalf("unexpected artwork payload: %+v", art)
	}
	rawThumb, err := base64.StdEncoding.DecodeString(art.DataBase64)
	if err != nil {
		t.Fatalf("decode artwork base64: %v", err)
	}
	cfg, _, err := image.DecodeConfig(bytes.NewReader(rawThumb))
	if err != nil {
		t.Fatalf("decode thumbnail config: %v", err)
	}
	if cfg.Width > mediaArtworkMaxDim || cfg.Height > mediaArtworkMaxDim {
		t.Fatalf("expected downscaled <= %dpx, got %dx%d", mediaArtworkMaxDim, cfg.Width, cfg.Height)
	}
}

func TestMediaControllerManualSelectPersistsWhileOtherPlayerPlaying(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	playerA := MediaPlayerSnapshot{
		BusName:        "org.mpris.MediaPlayer2.chromium.instance1",
		Identity:       "Chromium",
		Title:          "Live Stream",
		PlaybackStatus: PlaybackStatusPlaying,
		CanPlay:        true,
		CanPause:       true,
	}
	playerB := MediaPlayerSnapshot{
		BusName:        "org.mpris.MediaPlayer2.spotify",
		Identity:       "Spotify",
		Title:          "Paused Song",
		PlaybackStatus: PlaybackStatusPaused,
		CanPlay:        true,
		CanPause:       true,
	}
	backend.setPlayer(playerA)
	backend.setPlayer(playerB)

	// Initial state selects playing Player A.
	state := ctrl.GetState(ctx)
	if state.PlayerID != playerA.BusName {
		t.Fatalf("expected initial selection %q, got %q", playerA.BusName, state.PlayerID)
	}

	// Manually select paused Player B while Player A is still Playing.
	state, err := ctrl.SelectPlayer(ctx, playerB.BusName)
	if err != nil {
		t.Fatalf("SelectPlayer(B) failed: %v", err)
	}
	if state.PlayerID != playerB.BusName {
		t.Fatalf("expected Player B after SelectPlayer, got %q", state.PlayerID)
	}

	// Subsequent SyncNow must NOT snap back to Player A.
	state = ctrl.SyncNow(ctx)
	if state.PlayerID != playerB.BusName {
		t.Fatalf("expected SyncNow to keep manually selected Player B, got %q", state.PlayerID)
	}

	// PlayPause must target Player B (not Player A).
	state, err = ctrl.PlayPause(ctx)
	if err != nil {
		t.Fatalf("PlayPause failed: %v", err)
	}
	if len(backend.playPauseCalls) != 1 || backend.playPauseCalls[0] != playerB.BusName {
		t.Fatalf("expected PlayPause to target Player B (%q), got %+v", playerB.BusName, backend.playPauseCalls)
	}
	if state.PlayerID != playerB.BusName || state.PlaybackStatus != PlaybackStatusPlaying {
		t.Fatalf("expected Player B Playing after PlayPause, got id=%q status=%q", state.PlayerID, state.PlaybackStatus)
	}
}

func TestMediaControllerArtworkSourcesLRUBounded(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	// Secondary active player with a pinned artwork URL.
	pinnedPlayerURL := "https://example.com/art/pinned-player.jpg"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        "org.mpris.MediaPlayer2.vlc",
		Identity:       "VLC",
		Title:          "Pinned Track",
		PlaybackStatus: PlaybackStatusPaused,
		ArtURL:         pinnedPlayerURL,
		CanPlay:        true,
		CanPause:       true,
	})
	// Register pinned player's artwork first so it becomes the oldest entry in artworkSourcesOrder.
	_ = ctrl.SyncNow(ctx)
	pinnedPlayerID := shortHash(pinnedPlayerURL)

	// Also insert a cached entry in artworkCache to verify cached IDs are preserved during eviction.
	cachedURL := "https://example.com/art/cached.jpg"
	cachedID := shortHash(cachedURL)
	ctrl.mu.Lock()
	ctrl.putArtworkSourceLocked(cachedID, cachedURL)
	ctrl.putArtworkCacheLocked(cachedID, artworkCacheEntry{mimeType: "image/jpeg", dataBase64: "AAAA"})
	ctrl.mu.Unlock()

	// Cycle primary player through 120 distinct artwork URIs (>100).
	var firstTrackID, lastTrackID string
	for i := 0; i < 120; i++ {
		artURL := fmt.Sprintf("https://example.com/art/track-%03d.jpg", i)
		if i == 0 {
			firstTrackID = shortHash(artURL)
		}
		if i == 119 {
			lastTrackID = shortHash(artURL)
		}
		backend.setPlayer(MediaPlayerSnapshot{
			BusName:        "org.mpris.MediaPlayer2.spotify",
			Identity:       "Spotify",
			Title:          fmt.Sprintf("Track %d", i),
			TrackID:        fmt.Sprintf("/track/%d", i),
			PlaybackStatus: PlaybackStatusPlaying,
			ArtURL:         artURL,
			CanPlay:        true,
			CanPause:       true,
		})
		_ = ctrl.SyncNow(ctx)
	}

	ctrl.mu.Lock()
	defer ctrl.mu.Unlock()

	if len(ctrl.artworkSources) > mediaArtworkSourcesLimit {
		t.Fatalf("expected len(artworkSources) <= %d, got %d", mediaArtworkSourcesLimit, len(ctrl.artworkSources))
	}
	if _, ok := ctrl.artworkSources[firstTrackID]; ok {
		t.Fatalf("expected oldest unreferenced artwork ID %q to be evicted", firstTrackID)
	}
	if _, ok := ctrl.artworkSources[lastTrackID]; !ok {
		t.Fatalf("expected latest active artwork ID %q to be retained", lastTrackID)
	}
	if _, ok := ctrl.artworkSources[pinnedPlayerID]; !ok {
		t.Fatalf("expected active secondary player's artwork ID %q to be preserved", pinnedPlayerID)
	}
	if _, ok := ctrl.artworkSources[cachedID]; !ok {
		t.Fatalf("expected cached artwork ID %q to be preserved", cachedID)
	}
}

func TestMediaControllerSeekUsesSetPositionWhenTrackIDPresent(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	bus := "org.mpris.MediaPlayer2.chromium.instance123"
	trackID := "/org/chromium/MediaPlayer2/TrackList/Track1"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		Title:          "Long Video",
		TrackID:        trackID,
		PlaybackStatus: PlaybackStatusPlaying,
		DurationUs:     120_000_000, // 120s
		CanPlay:        true,
		CanPause:       true,
		CanSeek:        true,
	})
	backend.positions[bus] = 30_000_000 // 30s

	// Forward +10s -> SetPosition(trackID, 40s), not Seek() (which Chrome clamps to 5s)
	if _, err := ctrl.SeekRelative(ctx, 10_000_000); err != nil {
		t.Fatalf("SeekRelative +10s failed: %v", err)
	}
	if len(backend.setPosCalls) != 1 || backend.setPosCalls[0].positionUs != 40_000_000 || backend.setPosCalls[0].trackID != trackID {
		t.Fatalf("expected SetPosition to 40_000_000, got %+v", backend.setPosCalls)
	}
	if len(backend.seekCalls) != 0 {
		t.Fatalf("expected zero Seek fallback calls, got %+v", backend.seekCalls)
	}

	// Rewind -20s from 40s -> SetPosition(trackID, 20s)
	if _, err := ctrl.SeekRelative(ctx, -20_000_000); err != nil {
		t.Fatalf("SeekRelative -20s failed: %v", err)
	}
	if len(backend.setPosCalls) != 2 || backend.setPosCalls[1].positionUs != 20_000_000 {
		t.Fatalf("expected SetPosition to 20_000_000, got %+v", backend.setPosCalls)
	}

	// Fallback to Seek() if SetPosition fails
	backend.setPosErr = errors.New("SetPosition unsupported")
	if _, err := ctrl.SeekRelative(ctx, 10_000_000); err != nil {
		t.Fatalf("SeekRelative fallback failed: %v", err)
	}
	if len(backend.seekCalls) != 1 || backend.seekCalls[0].offset != 10_000_000 {
		t.Fatalf("expected Seek fallback offset 10_000_000, got %+v", backend.seekCalls)
	}
}

func TestMediaControllerTransitionGraceHoldsTransientStopped(t *testing.T) {
	ctx := context.Background()
	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)

	fakeNow := time.Date(2026, 12, 3, 22, 0, 0, 0, time.UTC)
	ctrl.now = func() time.Time { return fakeNow }

	bus := "org.mpris.MediaPlayer2.chromium.instance123"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		Title:          "Video 1",
		Artist:         "Channel A",
		TrackID:        "/track/1",
		ArtURL:         "https://example.com/v1.jpg",
		PlaybackStatus: PlaybackStatusPlaying,
		CanPlay:        true,
		CanPause:       true,
		CanGoNext:      true,
		CanSeek:        true,
	})

	state := ctrl.GetState(ctx)
	if state.Title != "Video 1" || state.PlaybackStatus != PlaybackStatusPlaying {
		t.Fatalf("unexpected initial state: %+v", state)
	}

	// Trigger Next() -> Chromium transiently reports Stopped with empty metadata for 500ms
	if _, err := ctrl.Next(ctx); err != nil {
		t.Fatalf("Next failed: %v", err)
	}
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		PlaybackStatus: PlaybackStatusStopped,
		CanPlay:        false,
		CanPause:       false,
		CanGoNext:      true,
		CanSeek:        false,
	})

	fakeNow = fakeNow.Add(400 * time.Millisecond)
	state = ctrl.SyncNow(ctx)
	if state.PlaybackStatus != PlaybackStatusPlaying || state.Title != "Video 1" || !state.CanSeek || state.ArtworkURL != "https://example.com/v1.jpg" {
		t.Fatalf("expected transient Stopped to be held cleanly during grace window, got %+v", state)
	}

	// New video loads at +700ms -> should transition directly to Video 2 without ever flashing Stopped
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		Title:          "Video 2",
		Artist:         "Channel B",
		TrackID:        "/track/2",
		ArtURL:         "https://example.com/v2.jpg",
		PlaybackStatus: PlaybackStatusPlaying,
		CanPlay:        true,
		CanPause:       true,
		CanGoNext:      true,
		CanSeek:        true,
	})
	fakeNow = fakeNow.Add(300 * time.Millisecond)
	state = ctrl.SyncNow(ctx)
	if state.Title != "Video 2" || state.PlaybackStatus != PlaybackStatusPlaying || state.ArtworkURL != "https://example.com/v2.jpg" {
		t.Fatalf("expected clean transition to Video 2, got %+v", state)
	}

	// Genuinely stopped beyond grace window -> should commit Stopped after grace expires
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		PlaybackStatus: PlaybackStatusStopped,
	})
	state = ctrl.SyncNow(ctx)
	if state.PlaybackStatus != PlaybackStatusPlaying {
		t.Fatalf("expected initial Stopped held during grace, got %q", state.PlaybackStatus)
	}
	fakeNow = fakeNow.Add(mediaTransitionGrace + 100*time.Millisecond)
	state = ctrl.SyncNow(ctx)
	if state.PlaybackStatus != PlaybackStatusStopped {
		t.Fatalf("expected Stopped after grace expiry, got %q", state.PlaybackStatus)
	}
}

func TestMediaArtworkSSRFBlockingAndFileDataGuards(t *testing.T) {
	blockedIPs := []string{
		"127.0.0.1", "::1", "10.0.0.1", "172.16.0.1", "192.168.1.10",
		"169.254.169.254", "100.64.0.1", "0.0.0.0", "fe80::1", "fc00::1", "224.0.0.1",
	}
	for _, s := range blockedIPs {
		if ip := net.ParseIP(s); ip == nil || isPublicArtworkIP(ip) {
			t.Fatalf("expected %s to be blocked by isPublicArtworkIP", s)
		}
	}
	if !isPublicArtworkIP(net.ParseIP("8.8.8.8")) {
		t.Fatalf("expected public IP 8.8.8.8 to be allowed")
	}

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("secret-metadata"))
	}))
	defer srv.Close()

	ctrl := NewMediaController(&fakeMediaBackend{}, nil)
	if _, _, err := ctrl.fetchArtworkBytes(context.Background(), srv.URL+"/latest/meta-data/"); err == nil {
		t.Fatalf("expected hardened HTTP client to block loopback SSRF request to %s", srv.URL)
	}

	if _, err := fileURLToPath("file://attacker.example/etc/passwd"); err == nil {
		t.Fatalf("expected remote host in file:// URL to be rejected")
	}
	if p, err := fileURLToPath("file://localhost/tmp/cover.png"); err != nil || p != "/tmp/cover.png" {
		t.Fatalf("expected file://localhost path accepted, got p=%q err=%v", p, err)
	}

	oversizedData := "data:image/png;base64," + strings.Repeat("A", mediaArtworkMaxDataURILen+10)
	if _, _, err := ctrl.fetchArtworkBytes(context.Background(), oversizedData); err == nil {
		t.Fatalf("expected oversized data URI to be rejected")
	}
	if safeAddInt64(math.MaxInt64-10, 50) != math.MaxInt64 {
		t.Fatalf("expected safeAddInt64 to clamp positive overflow")
	}
	if safeAddInt64(math.MinInt64+10, -50) != math.MinInt64 {
		t.Fatalf("expected safeAddInt64 to clamp negative overflow")
	}
}

func TestMediaThumbnailDecompressionBombAndWebPMagic(t *testing.T) {
	// Construct a PNG signature + IHDR claiming 5000x5000 pixels (exceeds 4096x4096).
	var buf bytes.Buffer
	buf.Write([]byte{0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'})
	ihdr := make([]byte, 13)
	binary.BigEndian.PutUint32(ihdr[0:4], 5000)
	binary.BigEndian.PutUint32(ihdr[4:8], 5000)
	ihdr[8] = 8 // bit depth
	ihdr[9] = 2 // RGB
	_ = binary.Write(&buf, binary.BigEndian, uint32(len(ihdr)))
	buf.WriteString("IHDR")
	buf.Write(ihdr)
	crc := crc32.ChecksumIEEE(append([]byte("IHDR"), ihdr...))
	_ = binary.Write(&buf, binary.BigEndian, crc)

	if _, _, err := encodeCompactThumbnail(buf.Bytes(), "image/png"); err == nil || !strings.Contains(err.Error(), "exceed safe limits") {
		t.Fatalf("expected oversized PNG dimensions to be rejected by DecodeConfig, got %v", err)
	}

	// Non-WebP bytes must NOT bypass decoding even if mimeHint claims image/webp.
	if _, mime, err := encodeCompactThumbnail([]byte("<html>not webp</html>"), "image/webp"); err == nil {
		t.Fatalf("expected fake WebP payload to be rejected, got mime=%q", mime)
	}
}

func TestMediaRegisterArtworkHTTPUsesInlineHostFetch(t *testing.T) {
	ctrl := NewMediaController(newFakeMediaBackend(), nil)

	ctrl.mu.Lock()
	httpID, httpURL, httpInline := ctrl.registerArtworkLocked("http://cdn.example.com/cover.jpg")
	httpsID, httpsURL, httpsInline := ctrl.registerArtworkLocked("https://cdn.example.com/cover.jpg")
	ctrl.mu.Unlock()

	if httpID == "" || httpURL != "" || !httpInline {
		t.Fatalf("expected http:// artwork to use inline host fetch with empty URL, got id=%q url=%q inline=%v", httpID, httpURL, httpInline)
	}
	if httpsID == "" || httpsURL != "https://cdn.example.com/cover.jpg" || httpsInline {
		t.Fatalf("expected https:// artwork to stay direct URL, got id=%q url=%q inline=%v", httpsID, httpsURL, httpsInline)
	}
}

func TestMediaArtworkHTTPClientBlocksHTTPSDowngradeRedirect(t *testing.T) {
	client := newHardenedArtworkHTTPClient()
	initialReq, _ := http.NewRequest(http.MethodGet, "https://example.com/cover.jpg", nil)
	downgradeReq, _ := http.NewRequest(http.MethodGet, "http://example.com/cover.jpg", nil)
	upgradeReq, _ := http.NewRequest(http.MethodGet, "https://cdn.example.com/cover.jpg", nil)

	if err := client.CheckRedirect(downgradeReq, []*http.Request{initialReq}); err == nil {
		t.Fatalf("expected https -> http redirect downgrade to be rejected")
	}
	if err := client.CheckRedirect(upgradeReq, []*http.Request{initialReq}); err != nil {
		t.Fatalf("expected https -> https redirect to be allowed, got %v", err)
	}
}

func TestMediaControllerNilBackendSafe(t *testing.T) {
	ctx := context.Background()
	ctrl := NewMediaController(nil, nil)
	ctrl.StartWatcher(ctx)
	state := ctrl.SyncNow(ctx)
	if state.Available || state.HasActivePlayer {
		t.Fatalf("expected unavailable empty state for nil backend, got %+v", state)
	}
}

func TestMediaControllerStopsGraceTimerOnRecoveryAndListError(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	backend := newFakeMediaBackend()
	ctrl := NewMediaController(backend, nil)
	fakeNow := time.Date(2026, 4, 1, 12, 0, 0, 0, time.UTC)
	ctrl.now = func() time.Time { return fakeNow }
	ctrl.mu.Lock()
	ctrl.watcherCtx = ctx
	ctrl.mu.Unlock()

	bus := "org.mpris.MediaPlayer2.chromium.instance1"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		Title:          "Track 1",
		PlaybackStatus: PlaybackStatusPlaying,
	})
	_ = ctrl.SyncNow(ctx)

	// Enter transient Stopped -> graceTimer must be scheduled.
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		PlaybackStatus: PlaybackStatusStopped,
	})
	fakeNow = fakeNow.Add(100 * time.Millisecond)
	_ = ctrl.SyncNow(ctx)

	ctrl.mu.Lock()
	hasTimer := ctrl.graceTimer != nil
	ctrl.mu.Unlock()
	if !hasTimer {
		t.Fatalf("expected graceTimer to be scheduled during transient state")
	}

	// Player recovers before grace expiry -> graceTimer must be stopped & cleared.
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		Title:          "Track 2",
		PlaybackStatus: PlaybackStatusPlaying,
	})
	fakeNow = fakeNow.Add(100 * time.Millisecond)
	_ = ctrl.SyncNow(ctx)

	ctrl.mu.Lock()
	hasTimer = ctrl.graceTimer != nil
	ctrl.mu.Unlock()
	if hasTimer {
		t.Fatalf("expected graceTimer to be stopped and cleared after player recovered")
	}

	// Enter transient again, then fail ListPlayers -> graceTimer must be stopped & cleared.
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Chrome",
		PlaybackStatus: PlaybackStatusStopped,
	})
	fakeNow = fakeNow.Add(100 * time.Millisecond)
	_ = ctrl.SyncNow(ctx)

	backend.mu.Lock()
	backend.listErr = errors.New("dbus disconnected")
	backend.mu.Unlock()
	_ = ctrl.SyncNow(ctx)

	ctrl.mu.Lock()
	hasTimer = ctrl.graceTimer != nil
	ctrl.mu.Unlock()
	if hasTimer {
		t.Fatalf("expected graceTimer to be stopped and cleared on ListPlayers error")
	}
}

func TestArtworkHTTPClientBlocksMultiHopHTTPSDowngrade(t *testing.T) {
	client := newHardenedArtworkHTTPClient()
	hop1, _ := url.Parse("http://example.com/start")
	hop2, _ := url.Parse("https://example.com/upgraded")
	hop3, _ := url.Parse("http://example.com/downgraded")

	err := client.CheckRedirect(
		&http.Request{URL: hop3},
		[]*http.Request{{URL: hop1}, {URL: hop2}},
	)
	if err == nil {
		t.Fatalf("expected multi-hop http -> https -> http downgrade redirect to be blocked")
	}
}

func TestMediaControllerSyncCanceledPreservesCachedState(t *testing.T) {
	backend := newFakeMediaBackend()
	bus := "org.mpris.MediaPlayer2.spotify"
	backend.setPlayer(MediaPlayerSnapshot{
		BusName:        bus,
		Identity:       "Spotify",
		Title:          "Track A",
		Artist:         "Artist A",
		PlaybackStatus: PlaybackStatusPlaying,
		CanPlay:        true,
		CanPause:       true,
	})

	var broadcasts []transport.MediaStatePayload
	ctrl := NewMediaController(backend, func(s transport.MediaStatePayload) {
		broadcasts = append(broadcasts, s)
	})

	initial := ctrl.SyncNow(context.Background())
	if !initial.Available || !initial.HasActivePlayer || initial.Title != "Track A" {
		t.Fatalf("expected active media state, got %+v", initial)
	}
	beforeCount := len(broadcasts)

	// 1. Pre-canceled context preserves cached player and does not publish.
	canceledCtx, cancel := context.WithCancel(context.Background())
	cancel()
	gotPre := ctrl.SyncNow(canceledCtx)
	if !gotPre.Available || !gotPre.HasActivePlayer || gotPre.Title != "Track A" {
		t.Fatalf("expected pre-canceled SyncNow to preserve cached player, got %+v", gotPre)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on canceled SyncNow, count went %d -> %d", beforeCount, len(broadcasts))
	}

	// 2. Backend returning context.Canceled preserves cached player and does not publish.
	backend.mu.Lock()
	backend.listErr = context.Canceled
	backend.mu.Unlock()
	gotErr := ctrl.GetState(context.Background())
	if !gotErr.Available || !gotErr.HasActivePlayer || gotErr.Title != "Track A" {
		t.Fatalf("expected context.Canceled from ListPlayers to preserve cached state, got %+v", gotErr)
	}
	if len(broadcasts) != beforeCount {
		t.Fatalf("expected no broadcast on backend context.Canceled, count went %d -> %d", beforeCount, len(broadcasts))
	}
}
