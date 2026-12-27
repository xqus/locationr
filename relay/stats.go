package main

import (
	"fmt"
	"runtime"
	"sync/atomic"
	"time"
)

// stats counts since the last status line. Only totals, never who or which mailbox.
type stats struct {
	received, fetched, pushed, deleted, refused atomic.Int64
}

// status describes the last minute and starts counting anew.
func (s *server) status(uptime time.Duration) string {
	var memory runtime.MemStats
	runtime.ReadMemStats(&memory)
	return fmt.Sprintf(
		"status: connections=%d mailboxes=%d callers=%d received=%d pushed=%d fetched=%d deleted=%d refused=%d memory=%dMB uptime=%s",
		s.watches.open(), s.store.size(), s.limiter.callers(),
		s.stats.received.Swap(0), s.stats.pushed.Swap(0), s.stats.fetched.Swap(0),
		s.stats.deleted.Swap(0), s.stats.refused.Swap(0),
		memory.Sys>>20, uptime.Truncate(time.Minute))
}
