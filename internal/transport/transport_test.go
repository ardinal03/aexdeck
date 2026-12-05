package transport

import (
	"bytes"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"testing"
	"time"
)

type chunkedWriter struct {
	buf       bytes.Buffer
	maxChunk  int
	failAfter int
	writes    int
}

func (w *chunkedWriter) Write(p []byte) (int, error) {
	w.writes++
	if w.failAfter > 0 && w.writes > w.failAfter {
		return 0, errors.New("injected write error")
	}
	if w.maxChunk > 0 && len(p) > w.maxChunk {
		p = p[:w.maxChunk]
	}
	return w.buf.Write(p)
}

type zeroWriter struct{}

func (zeroWriter) Write([]byte) (int, error) { return 0, nil }

func TestFrameConnSmallAndLargeRoundTrip(t *testing.T) {
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()

	fc1 := NewFrameConn(c1, TransportWiFi)
	fc2 := NewFrameConn(c2, TransportLAN)

	if fc1.TransportType() != TransportWiFi {
		t.Fatalf("got transport %q, want wifi", fc1.TransportType())
	}
	if fc2.TransportType() != TransportLAN {
		t.Fatalf("got transport %q, want lan", fc2.TransportType())
	}
	if fc1.RemoteAddr() == "" {
		t.Fatalf("expected non-empty RemoteAddr")
	}

	small := []byte(`{"type":"ping"}`)
	large := bytes.Repeat([]byte("A"), 80*1024) // >64KB split-write path

	errCh := make(chan error, 2)
	go func() {
		if err := fc1.WriteMessage(small); err != nil {
			errCh <- err
			return
		}
		errCh <- fc1.WriteMessage(large)
	}()

	gotSmall, err := fc2.ReadMessage()
	if err != nil {
		t.Fatalf("ReadMessage(small) error: %v", err)
	}
	if !bytes.Equal(gotSmall, small) {
		t.Fatalf("small payload mismatch: got %q want %q", gotSmall, small)
	}

	gotLarge, err := fc2.ReadMessage()
	if err != nil {
		t.Fatalf("ReadMessage(large) error: %v", err)
	}
	if !bytes.Equal(gotLarge, large) {
		t.Fatalf("large payload mismatch: got len %d want %d", len(gotLarge), len(large))
	}

	if err := <-errCh; err != nil {
		t.Fatalf("writer error: %v", err)
	}
}

func TestFrameConnMaxLengthGuards(t *testing.T) {
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()

	fc1 := NewFrameConn(c1, TransportWiFi)
	fc2 := NewFrameConn(c2, TransportWiFi)

	oversized := make([]byte, 10*1024*1024+1)
	if err := fc1.WriteMessage(oversized); err == nil {
		t.Fatalf("expected WriteMessage error for oversized payload")
	}

	// Send forged length prefix exceeding 10MB directly over the pipe.
	go func() {
		var hdr [4]byte
		binary.BigEndian.PutUint32(hdr[:], 10*1024*1024+5)
		_, _ = c1.Write(hdr[:])
	}()
	if _, err := fc2.ReadMessage(); err == nil {
		t.Fatalf("expected ReadMessage error for oversized frame header")
	}
}

func TestFrameConnTruncatedBodyAndDeadline(t *testing.T) {
	c1, c2 := net.Pipe()
	fc2 := NewFrameConn(c2, TransportWiFi)
	defer fc2.Close()

	go func() {
		var hdr [4]byte
		binary.BigEndian.PutUint32(hdr[:], 16)
		_, _ = c1.Write(hdr[:])
		_, _ = c1.Write([]byte("short"))
		_ = c1.Close()
	}()

	if _, err := fc2.ReadMessage(); !errors.Is(err, io.ErrUnexpectedEOF) {
		t.Fatalf("expected ErrUnexpectedEOF on truncated body, got %v", err)
	}

	p1, p2 := net.Pipe()
	defer p1.Close()
	defer p2.Close()
	fcp := NewFrameConn(p1, TransportWiFi)
	if err := fcp.SetDeadline(time.Now().Add(20 * time.Millisecond)); err != nil {
		t.Fatalf("SetDeadline error: %v", err)
	}
	if _, err := fcp.ReadMessage(); err == nil {
		t.Fatalf("expected deadline timeout error")
	}
}

func TestFrameConnNilSafeAccessors(t *testing.T) {
	fc := NewFrameConn(nil, TransportLAN)
	if fc.RemoteAddr() != "" {
		t.Fatalf("expected empty RemoteAddr for nil netConn")
	}
	if err := fc.SetDeadline(time.Now()); err != nil {
		t.Fatalf("expected nil error on SetDeadline with nil netConn, got %v", err)
	}
	if err := fc.Close(); err != nil {
		t.Fatalf("expected nil error on Close with nil netConn, got %v", err)
	}
}

func TestWriteFull(t *testing.T) {
	cw := &chunkedWriter{maxChunk: 3}
	payload := []byte("abcdefghij")
	if err := writeFull(cw, payload); err != nil {
		t.Fatalf("writeFull failed: %v", err)
	}
	if !bytes.Equal(cw.buf.Bytes(), payload) {
		t.Fatalf("writeFull wrote %q, want %q", cw.buf.Bytes(), payload)
	}

	if err := writeFull(zeroWriter{}, []byte("x")); !errors.Is(err, io.ErrShortWrite) {
		t.Fatalf("expected ErrShortWrite, got %v", err)
	}

	failing := &chunkedWriter{maxChunk: 2, failAfter: 1}
	if err := writeFull(failing, []byte("abcdef")); err == nil {
		t.Fatalf("expected injected write error")
	}
}
