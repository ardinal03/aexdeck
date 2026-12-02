package sse

import (
	"context"
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"sync"
	"time"

	"ubuntu-control-panel/backend/internal/metrics"
)

type SSEBroadcaster struct {
	clients    map[chan string]bool
	newClients chan chan string
	defClients chan chan string
	collector  metrics.MetricsCollector
	mu         sync.RWMutex
}

func NewSSEBroadcaster(collector metrics.MetricsCollector) *SSEBroadcaster {
	return &SSEBroadcaster{
		clients:    make(map[chan string]bool),
		newClients: make(chan chan string),
		defClients: make(chan chan string),
		collector:  collector,
	}
}

func (b *SSEBroadcaster) Start(ctx context.Context) {
	ticker := time.NewTicker(1500 * time.Millisecond)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case client := <-b.newClients:
			b.mu.Lock()
			b.clients[client] = true
			b.mu.Unlock()
			slog.Info("New SSE client connected")

		case client := <-b.defClients:
			b.mu.Lock()
			if _, ok := b.clients[client]; ok {
				delete(b.clients, client)
				close(client)
			}
			b.mu.Unlock()
			slog.Info("SSE client disconnected")

		case <-ticker.C:
			b.mu.RLock()
			clientCount := len(b.clients)
			b.mu.RUnlock()

			if clientCount == 0 {
				continue
			}

			snapshot, err := b.collector.CollectSnapshot(ctx)
			if err != nil {
				slog.Error("Failed to collect metrics for SSE", "error", err)
				continue
			}

			jsonData, err := json.Marshal(snapshot)
			if err != nil {
				continue
			}

			eventMsg := fmt.Sprintf("event: system.metrics\ndata: %s\n\n", string(jsonData))

			b.mu.RLock()
			for client := range b.clients {
				select {
				case client <- eventMsg:
				default:
					// Slow client, skip or queue
				}
			}
			b.mu.RUnlock()
		}
	}
}

func (b *SSEBroadcaster) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "Streaming unsupported", http.StatusInternalServerError)
		return
	}

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("Access-Control-Allow-Origin", "*")

	messageChan := make(chan string, 10)
	b.newClients <- messageChan

	defer func() {
		b.defClients <- messageChan
	}()

	// Send initial status heartbeat
	_, _ = fmt.Fprintf(w, "event: agent.status\ndata: {\"status\":\"connected\"}\n\n")
	flusher.Flush()

	ctx := r.Context()
	for {
		select {
		case <-ctx.Done():
			return
		case msg, ok := <-messageChan:
			if !ok {
				return
			}
			_, err := fmt.Fprint(w, msg)
			if err != nil {
				return
			}
			flusher.Flush()
		}
	}
}
