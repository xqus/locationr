package main

import (
	"encoding/base64"
	"errors"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"time"
)

const (
	maxBody = 256
	maxTTL  = 24 * time.Hour
)

type server struct {
	store   *store
	limiter *limiter
	watches *watches
	stats   stats
	// trustProxy takes the client's address from X-Forwarded-For. Only safe behind a reverse proxy.
	trustProxy bool
}

func (s *server) handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	})
	mux.HandleFunc("PUT /v1/box", s.box(s.put))
	mux.HandleFunc("GET /v1/box", s.box(s.get))
	mux.HandleFunc("DELETE /v1/box", s.box(s.remove))
	mux.HandleFunc("GET /v1/watch", s.watch)
	return mux
}

// box does what every mailbox request needs. The mailbox address comes in a header and not in the
// URL, because web servers and proxies write URLs to their logs.
func (s *server) box(next func(http.ResponseWriter, *http.Request, string)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		if !s.limiter.allow(s.client(r)) {
			s.tooMany(w)
			return
		}
		address := r.Header.Get("Mailbox")
		if !isMailbox(address) {
			http.Error(w, "Mailbox must be 32 bytes in base64url", http.StatusBadRequest)
			return
		}
		next(w, r, address)
	}
}

func (s *server) tooMany(w http.ResponseWriter) {
	s.stats.refused.Add(1)
	w.Header().Set("Retry-After", "60")
	http.Error(w, "too many requests", http.StatusTooManyRequests)
}

func isMailbox(address string) bool {
	raw, err := base64.RawURLEncoding.Strict().DecodeString(address)
	return err == nil && len(raw) == 32
}

func (s *server) put(w http.ResponseWriter, r *http.Request, address string) {
	seconds, err := strconv.Atoi(r.Header.Get("Expires-In"))
	if err != nil || seconds < 1 {
		http.Error(w, "Expires-In must be a number of seconds", http.StatusBadRequest)
		return
	}
	ttl := time.Duration(min(seconds, int(maxTTL/time.Second))) * time.Second

	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxBody))
	var tooLarge *http.MaxBytesError
	switch {
	case errors.As(err, &tooLarge):
		http.Error(w, "message too large", http.StatusRequestEntityTooLarge)
		return
	case err != nil || len(body) == 0:
		http.Error(w, "message missing", http.StatusBadRequest)
		return
	}
	if err := s.store.put(address, body, ttl); err != nil {
		s.stats.refused.Add(1)
		http.Error(w, err.Error(), http.StatusServiceUnavailable)
		return
	}
	s.stats.received.Add(1)
	w.WriteHeader(http.StatusNoContent)
}

func (s *server) get(w http.ResponseWriter, _ *http.Request, address string) {
	s.stats.fetched.Add(1)
	body, ok := s.store.get(address)
	if !ok {
		http.Error(w, "no message", http.StatusNotFound)
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Write(body)
}

func (s *server) remove(w http.ResponseWriter, _ *http.Request, address string) {
	s.store.remove(address)
	s.stats.deleted.Add(1)
	w.WriteHeader(http.StatusNoContent)
}

// client names the caller for the rate limit. An IPv6 user controls a whole /64, so it counts as one.
func (s *server) client(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	if s.trustProxy {
		// The last entry is the one our own proxy added. The client can invent the others.
		if values := r.Header.Values("X-Forwarded-For"); len(values) > 0 {
			entries := strings.Split(values[len(values)-1], ",")
			host = strings.TrimSpace(entries[len(entries)-1])
		}
	}
	ip, err := netip.ParseAddr(host)
	if err != nil {
		return host
	}
	ip = ip.Unmap()
	if ip.Is6() {
		if prefix, err := ip.WithZone("").Prefix(64); err == nil {
			return prefix.String()
		}
	}
	return ip.String()
}
