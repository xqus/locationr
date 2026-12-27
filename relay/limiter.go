package main

import (
	"sync"
	"time"
)

// limiter counts requests per client in fixed windows of one minute. All counts are forgotten when
// the minute ends, so client addresses never stay longer than that.
type limiter struct {
	mu     sync.Mutex
	counts map[string]int
	window time.Time
	max    int
	now    func() time.Time
}

func newLimiter(max int, now func() time.Time) *limiter {
	return &limiter{counts: make(map[string]int), max: max, now: now}
}

func (l *limiter) allow(client string) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.roll()
	l.counts[client]++
	return l.counts[client] <= l.max
}

func (l *limiter) sweep() {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.roll()
}

func (l *limiter) roll() {
	if window := l.now().Truncate(time.Minute); !window.Equal(l.window) {
		l.window = window
		clear(l.counts)
	}
}
