package main

import (
	"encoding/base64"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"
)

const (
	maxWatched = 100
	// Phones on mobile data can share an address with many others.
	maxWatchesPerClient = 50
	// Proxies close connections that are silent for a minute.
	aliveEvery = 45 * time.Second
	writeTime  = 10 * time.Second
)

// watcher is one open connection. It holds which mailboxes have news, not the news, so a slow
// phone gets only the newest message and takes no more memory.
type watcher struct {
	addresses []string
	// changed is guarded by the store.
	changed map[string]bool
	wake    chan struct{}
}

type news struct {
	index int
	// body is nil if the mailbox is empty.
	body []byte
}

// watch starts with news about every mailbox, so nothing is missed in between.
func (s *store) watch(addresses []string) *watcher {
	w := &watcher{addresses, make(map[string]bool), make(chan struct{}, 1)}
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, address := range addresses {
		if s.watchers[address] == nil {
			s.watchers[address] = make(map[*watcher]struct{})
		}
		s.watchers[address][w] = struct{}{}
		s.tell(address)
	}
	return w
}

func (s *store) unwatch(w *watcher) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, address := range w.addresses {
		delete(s.watchers[address], w)
		if len(s.watchers[address]) == 0 {
			delete(s.watchers, address)
		}
	}
}

// tell must be called with the lock held.
func (s *store) tell(address string) {
	for w := range s.watchers[address] {
		w.changed[address] = true
		select {
		case w.wake <- struct{}{}:
		default:
		}
	}
}

func (s *store) news(w *watcher) []news {
	s.mu.Lock()
	defer s.mu.Unlock()
	var all []news
	for i, address := range w.addresses {
		if w.changed[address] {
			body, _ := s.read(address)
			all = append(all, news{i, body})
		}
	}
	clear(w.changed)
	return all
}

// watches counts the open connections.
type watches struct {
	mu     sync.Mutex
	counts map[string]int
	total  int
	max    int
	closed chan struct{}
}

func newWatches(max int) *watches {
	return &watches{counts: make(map[string]int), max: max, closed: make(chan struct{})}
}

func (w *watches) enter(client string) bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.total >= w.max || w.counts[client] >= maxWatchesPerClient {
		return false
	}
	w.total++
	w.counts[client]++
	return true
}

func (w *watches) leave(client string) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.total--
	if w.counts[client]--; w.counts[client] == 0 {
		delete(w.counts, client)
	}
}

func (w *watches) open() int {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.total
}

func (w *watches) close() { close(w.closed) }

// watch keeps the answer open and writes what comes into the mailboxes. The format is that of
// server-sent events, because proxies know not to hold those back.
func (s *server) watch(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store, no-transform")
	client := s.client(r)
	if !s.limiter.allow(client) {
		s.tooMany(w)
		return
	}
	addresses := strings.Split(r.Header.Get("Mailboxes"), ",")
	if len(addresses) > maxWatched {
		http.Error(w, "too many mailboxes", http.StatusBadRequest)
		return
	}
	for _, address := range addresses {
		if !isMailbox(address) {
			http.Error(w, "Mailboxes must each be 32 bytes in base64url", http.StatusBadRequest)
			return
		}
	}
	if !s.watches.enter(client) {
		s.tooMany(w)
		return
	}
	defer s.watches.leave(client)
	watcher := s.store.watch(addresses)
	defer s.store.unwatch(watcher)

	connection := http.NewResponseController(w)
	// The server's limits are for short requests.
	connection.SetReadDeadline(time.Time{})
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("X-Accel-Buffering", "no") // For nginx.
	alive := time.NewTicker(aliveEvery)
	defer alive.Stop()
	for {
		var text strings.Builder
		var messages int64
		select {
		case <-r.Context().Done():
			return
		case <-s.watches.closed:
			return
		case <-watcher.wake:
			for _, n := range s.store.news(watcher) {
				fmt.Fprintf(&text, "data: %d %s\n\n", n.index, base64.RawURLEncoding.EncodeToString(n.body))
				if n.body != nil {
					messages++
				}
			}
		case <-alive.C:
			text.WriteString(":\n\n")
		}
		connection.SetWriteDeadline(time.Now().Add(writeTime))
		if _, err := w.Write([]byte(text.String())); err != nil {
			return
		}
		if connection.Flush() != nil {
			return
		}
		s.stats.pushed.Add(messages)
	}
}
