package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

const (
	boxA = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
	boxB = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE"
)

type fixture struct {
	*server
	t   *testing.T
	now time.Time
}

func setup(t *testing.T) *fixture {
	f := &fixture{t: t, now: time.Date(2026, 12, 25, 12, 0, 0, 0, time.UTC)}
	clock := func() time.Time { return f.now }
	f.server = &server{store: newStore(2, clock), limiter: newLimiter(20, clock), watches: newWatches(3)}
	return f
}

func (f *fixture) call(method, box, body, expires string, want int, extra ...string) string {
	f.t.Helper()
	r := httptest.NewRequest(method, "/v1/box", strings.NewReader(body))
	r.Header.Set("Mailbox", box)
	r.Header.Set("Expires-In", expires)
	for i := 0; i < len(extra); i += 2 {
		r.Header.Set(extra[i], extra[i+1])
	}
	w := httptest.NewRecorder()
	f.handler().ServeHTTP(w, r)
	if w.Code != want {
		f.t.Fatalf("%s gave %d, want %d: %s", method, w.Code, want, w.Body)
	}
	return w.Body.String()
}

func TestKeepsOnlyTheNewestMessage(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxA, "one", "60", 204)
	f.call("PUT", boxA, "two", "60", 204)
	if got := f.call("GET", boxA, "", "", 200); got != "two" {
		t.Fatalf("got %q", got)
	}
	f.call("GET", boxB, "", "", 404)
}

func TestDelete(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxA, "one", "60", 204)
	f.call("DELETE", boxA, "", "", 204)
	f.call("GET", boxA, "", "", 404)
}

func TestExpiry(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxA, "one", "60", 204)
	f.now = f.now.Add(59 * time.Second)
	f.call("GET", boxA, "", "", 200)
	f.now = f.now.Add(time.Second)
	f.call("GET", boxA, "", "", 404)
	f.store.sweep()
	if len(f.store.boxes) != 0 {
		t.Fatal("an expired message is still in memory")
	}
}

func TestExpiryIsCappedAtADay(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxA, "one", "99999999", 204)
	f.now = f.now.Add(24 * time.Hour)
	f.call("GET", boxA, "", "", 404)
}

func TestRefusesBadRequests(t *testing.T) {
	f := setup(t)
	f.call("PUT", "short", "one", "60", 400)
	f.call("PUT", boxA+"A", "one", "60", 400)
	f.call("PUT", boxA, "one", "", 400)
	f.call("PUT", boxA, "one", "0", 400)
	f.call("PUT", boxA, "", "60", 400)
	f.call("PUT", boxA, strings.Repeat("x", 257), "60", 413)
	f.call("PUT", boxA, strings.Repeat("x", 256), "60", 204)
	f.call("POST", boxA, "one", "60", 405)
}

func TestFullRelayStillUpdatesKnownMailboxes(t *testing.T) {
	f := setup(t)
	third := strings.Replace(boxB, "AQ", "Ag", 1)
	f.call("PUT", boxA, "one", "60", 204)
	f.call("PUT", boxB, "one", "60", 204)
	f.call("PUT", third, "one", "60", 503)
	f.call("PUT", boxA, "two", "60", 204)
}

func TestRateLimit(t *testing.T) {
	f := setup(t)
	f.trustProxy = true
	for range 20 {
		// The client can write what it likes in front of the address the proxy adds.
		f.call("GET", boxA, "", "", 404, "X-Forwarded-For", "1.1.1.1, 2001:db8::1")
	}
	f.call("GET", boxA, "", "", 429, "X-Forwarded-For", "9.9.9.9, 2001:db8::2")
	f.call("GET", boxA, "", "", 404, "X-Forwarded-For", "2001:db8:0:1::1")
	f.now = f.now.Add(time.Minute)
	f.call("GET", boxA, "", "", 404, "X-Forwarded-For", "2001:db8::1")
}

func TestForwardedAddressIsIgnoredWithoutAProxy(t *testing.T) {
	f := setup(t)
	for range 20 {
		f.call("GET", boxA, "", "", 404, "X-Forwarded-For", "1.1.1.1")
	}
	f.call("GET", boxA, "", "", 429, "X-Forwarded-For", "2.2.2.2")
}

func TestHealth(t *testing.T) {
	w := httptest.NewRecorder()
	setup(t).handler().ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/health", nil))
	if w.Code != 204 {
		t.Fatal(w.Code)
	}
}
