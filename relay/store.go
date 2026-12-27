package main

import (
	"errors"
	"sync"
	"time"
)

var errFull = errors.New("the relay is full")

type message struct {
	body    []byte
	expires time.Time
}

// store holds the newest message of each mailbox, in memory only.
type store struct {
	mu    sync.Mutex
	boxes map[string]message
	max   int
	now   func() time.Time
}

func newStore(max int, now func() time.Time) *store {
	return &store{boxes: make(map[string]message), max: max, now: now}
}

func (s *store) put(address string, body []byte, ttl time.Duration) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, exists := s.boxes[address]; !exists && len(s.boxes) >= s.max {
		return errFull
	}
	s.boxes[address] = message{body, s.now().Add(ttl)}
	return nil
}

func (s *store) get(address string) ([]byte, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	m, ok := s.boxes[address]
	if !ok || !s.now().Before(m.expires) {
		return nil, false
	}
	return m.body, true
}

func (s *store) remove(address string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.boxes, address)
}

func (s *store) sweep() {
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.now()
	for address, m := range s.boxes {
		if !now.Before(m.expires) {
			delete(s.boxes, address)
		}
	}
}
