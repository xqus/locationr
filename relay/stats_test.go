package main

import (
	"strings"
	"testing"
	"time"
)

func TestStatus(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxA, "one", "60", 204, "X-Forwarded-For", "203.0.113.7")
	f.call("GET", boxA, "", "", 200)
	f.call("GET", boxB, "", "", 404)
	s, _ := f.open(boxA + "," + boxB)
	s.expect(data("0", "one"))
	s.expect(data("1", ""))
	wait(t, func() bool { return f.stats.pushed.Load() == 1 })
	f.now = f.now.Add(time.Minute)
	line := f.status(90 * time.Second)
	want := "connections=1 mailboxes=1 callers=2 received=1 pushed=1 fetched=2 deleted=0 refused=0 "
	if !strings.Contains(line, want) || !strings.HasSuffix(line, "uptime=1m0s") {
		t.Fatal(line)
	}
	for _, private := range []string{boxA, boxB, "203.0.113.7", "192.0.2.1", "127.0.0.1"} {
		if strings.Contains(line, private) {
			t.Fatal("names a caller or a mailbox:", line)
		}
	}
	if line = f.status(0); !strings.Contains(line, "received=0 pushed=0 fetched=0") {
		t.Fatal("counts again:", line)
	}
}
