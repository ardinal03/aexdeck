package service

import (
	"context"
	"fmt"
	"math"
	"strings"
	"sync"

	"github.com/godbus/dbus/v5"
)

const (
	mprisBusPrefix  = "org.mpris.MediaPlayer2."
	mprisObjectPath = dbus.ObjectPath("/org/mpris/MediaPlayer2")
	mprisRootIface  = "org.mpris.MediaPlayer2"
	mprisPlayIface  = "org.mpris.MediaPlayer2.Player"
	dbusPropsIface  = "org.freedesktop.DBus.Properties"
)

// DBusMPRISBackend talks directly to Ubuntu's session D-Bus for native MPRIS discovery,
// playback control, metadata queries, and zero-polling signal subscriptions.
type DBusMPRISBackend struct {
	mu   sync.Mutex
	conn *dbus.Conn
}

func NewDBusMPRISBackend() *DBusMPRISBackend {
	return &DBusMPRISBackend{}
}

func (b *DBusMPRISBackend) getConn() (*dbus.Conn, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.conn != nil && b.conn.Connected() {
		return b.conn, nil
	}
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return nil, fmt.Errorf("connect session bus: %w", err)
	}
	b.conn = conn
	return conn, nil
}

func (b *DBusMPRISBackend) resetConn(failed *dbus.Conn) {
	b.mu.Lock()
	if b.conn != nil && (failed == nil || b.conn == failed) {
		_ = b.conn.Close()
		b.conn = nil
	}
	b.mu.Unlock()
}

func (b *DBusMPRISBackend) Close() error {
	b.mu.Lock()
	conn := b.conn
	b.conn = nil
	b.mu.Unlock()
	if conn != nil {
		return conn.Close()
	}
	return nil
}

func (b *DBusMPRISBackend) ListPlayers(ctx context.Context) ([]string, error) {
	conn, err := b.getConn()
	if err != nil {
		return nil, err
	}
	var names []string
	call := conn.BusObject().CallWithContext(ctx, "org.freedesktop.DBus.ListNames", 0)
	if err := call.Store(&names); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return nil, fmt.Errorf("list dbus names: %w", err)
	}
	players := make([]string, 0)
	for _, name := range names {
		if strings.HasPrefix(name, mprisBusPrefix) {
			players = append(players, name)
		}
	}
	return players, nil
}

func (b *DBusMPRISBackend) GetPlayerSnapshot(ctx context.Context, busName string) (MediaPlayerSnapshot, error) {
	conn, err := b.getConn()
	if err != nil {
		return MediaPlayerSnapshot{}, err
	}

	obj := conn.Object(busName, mprisObjectPath)
	snap := MediaPlayerSnapshot{
		BusName:        busName,
		PlaybackStatus: PlaybackStatusStopped,
	}

	// Root interface properties (Identity, DesktopEntry)
	var rootProps map[string]dbus.Variant
	if err := obj.CallWithContext(ctx, dbusPropsIface+".GetAll", 0, mprisRootIface).Store(&rootProps); err == nil {
		snap.Identity = variantString(rootProps["Identity"])
		snap.DesktopEntry = variantString(rootProps["DesktopEntry"])
	}

	// Player interface properties
	var playerProps map[string]dbus.Variant
	if err := obj.CallWithContext(ctx, dbusPropsIface+".GetAll", 0, mprisPlayIface).Store(&playerProps); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return MediaPlayerSnapshot{}, fmt.Errorf("get player properties for %s: %w", busName, err)
	}

	snap.PlaybackStatus = normalizePlaybackStatus(variantString(playerProps["PlaybackStatus"]))
	snap.CanPlay = variantBool(playerProps["CanPlay"])
	snap.CanPause = variantBool(playerProps["CanPause"])
	snap.CanGoNext = variantBool(playerProps["CanGoNext"])
	snap.CanGoPrevious = variantBool(playerProps["CanGoPrevious"])
	snap.CanSeek = variantBool(playerProps["CanSeek"])

	if metaVar, ok := playerProps["Metadata"]; ok {
		parseMPRISMetadata(metaVar, &snap)
	}

	return snap, nil
}

// GetPosition performs an on-demand read of MPRIS Position (used only for safe ±10s clamping).
func (b *DBusMPRISBackend) GetPosition(ctx context.Context, busName string) (int64, error) {
	conn, err := b.getConn()
	if err != nil {
		return 0, err
	}
	obj := conn.Object(busName, mprisObjectPath)
	var posVariant dbus.Variant
	if err := obj.CallWithContext(ctx, dbusPropsIface+".Get", 0, mprisPlayIface, "Position").Store(&posVariant); err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return 0, err
	}
	pos, ok := variantInt64(posVariant)
	if !ok || pos < 0 {
		return 0, fmt.Errorf("invalid position value")
	}
	return pos, nil
}

func (b *DBusMPRISBackend) PlayPause(ctx context.Context, busName string) error {
	return b.callPlayerMethod(ctx, busName, "PlayPause")
}

func (b *DBusMPRISBackend) Next(ctx context.Context, busName string) error {
	return b.callPlayerMethod(ctx, busName, "Next")
}

func (b *DBusMPRISBackend) Previous(ctx context.Context, busName string) error {
	return b.callPlayerMethod(ctx, busName, "Previous")
}

func (b *DBusMPRISBackend) Seek(ctx context.Context, busName string, offsetUs int64) error {
	return b.callPlayerMethod(ctx, busName, "Seek", offsetUs)
}

func (b *DBusMPRISBackend) SetPosition(ctx context.Context, busName string, trackID string, positionUs int64) error {
	path := dbus.ObjectPath(trackID)
	if !path.IsValid() {
		return fmt.Errorf("invalid mpris trackid %q", trackID)
	}
	return b.callPlayerMethod(ctx, busName, "SetPosition", path, positionUs)
}

func (b *DBusMPRISBackend) callPlayerMethod(ctx context.Context, busName, method string, args ...interface{}) error {
	conn, err := b.getConn()
	if err != nil {
		return err
	}
	obj := conn.Object(busName, mprisObjectPath)
	call := obj.CallWithContext(ctx, mprisPlayIface+"."+method, 0, args...)
	if call.Err != nil {
		if !conn.Connected() {
			b.resetConn(conn)
		}
		return call.Err
	}
	return nil
}

func (b *DBusMPRISBackend) Subscribe(ctx context.Context, onEvent func(MediaEvent)) error {
	// Use a dedicated private session bus connection for signal watching so closing it
	// on shutdown/reconnect never disrupts active command RPCs.
	conn, err := dbus.SessionBusPrivate()
	if err != nil {
		return fmt.Errorf("private session bus: %w", err)
	}
	defer conn.Close()

	if err := conn.Auth(nil); err != nil {
		return fmt.Errorf("dbus auth: %w", err)
	}
	if err := conn.Hello(); err != nil {
		return fmt.Errorf("dbus hello: %w", err)
	}

	rules := [][]dbus.MatchOption{
		{
			dbus.WithMatchInterface("org.freedesktop.DBus"),
			dbus.WithMatchMember("NameOwnerChanged"),
		},
		{
			dbus.WithMatchObjectPath(mprisObjectPath),
			dbus.WithMatchInterface(dbusPropsIface),
			dbus.WithMatchMember("PropertiesChanged"),
		},
	}

	for _, rule := range rules {
		if err := conn.AddMatchSignalContext(ctx, rule...); err != nil {
			return fmt.Errorf("add dbus match signal: %w", err)
		}
	}

	sigCh := make(chan *dbus.Signal, 32)
	conn.Signal(sigCh)
	defer conn.RemoveSignal(sigCh)

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case sig, ok := <-sigCh:
			if !ok {
				return fmt.Errorf("dbus signal channel closed")
			}
			if sig == nil {
				continue
			}
			switch sig.Name {
			case "org.freedesktop.DBus.NameOwnerChanged":
				if len(sig.Body) >= 1 {
					name, _ := sig.Body[0].(string)
					if strings.HasPrefix(name, mprisBusPrefix) {
						onEvent(MediaEvent{Kind: MediaEventPlayersChanged, BusName: name})
					}
				}
			case dbusPropsIface + ".PropertiesChanged":
				if len(sig.Body) >= 1 {
					iface, _ := sig.Body[0].(string)
					if iface == mprisPlayIface || iface == mprisRootIface {
						onEvent(MediaEvent{Kind: MediaEventPropertiesChanged})
					}
				}
			}
		}
	}
}

func parseMPRISMetadata(v dbus.Variant, snap *MediaPlayerSnapshot) {
	meta, ok := v.Value().(map[string]dbus.Variant)
	if !ok {
		return
	}
	snap.Title = strings.TrimSpace(variantString(meta["xesam:title"]))
	snap.Album = strings.TrimSpace(variantString(meta["xesam:album"]))
	snap.ArtURL = strings.TrimSpace(variantString(meta["mpris:artUrl"]))
	snap.TrackID = variantTrackID(meta["mpris:trackid"])
	if length, ok := variantInt64(meta["mpris:length"]); ok && length > 0 {
		snap.DurationUs = length
	}
	snap.Artist = variantArtist(meta["xesam:artist"])
}

func variantString(v dbus.Variant) string {
	switch val := v.Value().(type) {
	case string:
		return val
	case dbus.ObjectPath:
		return string(val)
	default:
		return ""
	}
}

func variantTrackID(v dbus.Variant) string {
	switch val := v.Value().(type) {
	case dbus.ObjectPath:
		return string(val)
	case string:
		return val
	default:
		return ""
	}
}

func variantArtist(v dbus.Variant) string {
	switch val := v.Value().(type) {
	case []string:
		clean := make([]string, 0, len(val))
		for _, s := range val {
			if t := strings.TrimSpace(s); t != "" {
				clean = append(clean, t)
			}
		}
		return strings.Join(clean, ", ")
	case string:
		return strings.TrimSpace(val)
	default:
		return ""
	}
}

func variantBool(v dbus.Variant) bool {
	val, _ := v.Value().(bool)
	return val
}

func variantInt64(v dbus.Variant) (int64, bool) {
	return anyInt64(v.Value())
}

func anyInt64(raw interface{}) (int64, bool) {
	switch val := raw.(type) {
	case int64:
		return val, true
	case uint64:
		if val > (1<<63 - 1) {
			return 0, false
		}
		return int64(val), true
	case int32:
		return int64(val), true
	case uint32:
		return int64(val), true
	case int:
		return int64(val), true
	case float64:
		if math.IsNaN(val) || math.IsInf(val, 0) || val < float64(math.MinInt64) || val >= float64(math.MaxInt64) {
			return 0, false
		}
		return int64(val), true
	default:
		return 0, false
	}
}
