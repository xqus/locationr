package main

import (
	"bufio"
	"encoding/base64"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

type stream struct {
	t     *testing.T
	lines chan string
	close func()
}

// open starts a real server with short limits, because those must not end a watch.
func (f *fixture) open(boxes string) (*stream, *httptest.Server) {
	web := httptest.NewUnstartedServer(f.handler())
	web.Config.ReadTimeout = 200 * time.Millisecond
	web.Config.WriteTimeout = 200 * time.Millisecond
	web.Config.RegisterOnShutdown(f.watches.close)
	web.Start()
	f.t.Cleanup(web.Close)
	return f.connect(web, boxes), web
}

func (f *fixture) connect(web *httptest.Server, boxes string) *stream {
	f.t.Helper()
	r, _ := http.NewRequest("GET", web.URL+"/v1/watch", nil)
	r.Header.Set("Mailboxes", boxes)
	answer, err := http.DefaultClient.Do(r)
	if err != nil || answer.StatusCode != 200 {
		f.t.Fatal(answer, err)
	}
	s := &stream{f.t, make(chan string, 100), func() { answer.Body.Close() }}
	f.t.Cleanup(s.close)
	go func() {
		defer close(s.lines)
		for scan := bufio.NewScanner(answer.Body); scan.Scan(); {
			if scan.Text() != "" {
				s.lines <- scan.Text()
			}
		}
	}()
	return s
}

func (s *stream) expect(want string) {
	s.t.Helper()
	select {
	case got, ok := <-s.lines:
		if !ok || got != want {
			s.t.Fatalf("got %q, want %q", got, want)
		}
	case <-time.After(2 * time.Second):
		s.t.Fatalf("nothing came, want %q", want)
	}
}

func data(index, body string) string {
	return "data: " + index + " " + base64.RawURLEncoding.EncodeToString([]byte(body))
}

func TestWatch(t *testing.T) {
	f := setup(t)
	f.call("PUT", boxB, "before", "60", 204)
	s, _ := f.open(boxA + "," + boxB)
	s.expect(data("0", ""))
	s.expect(data("1", "before"))
	time.Sleep(500 * time.Millisecond) // Longer than the limits of the server.
	f.call("PUT", boxA, "one", "60", 204)
	s.expect(data("0", "one"))
	f.call("DELETE", boxA, "", "", 204)
	s.expect(data("0", ""))
}

func TestWatchIsForgotten(t *testing.T) {
	f := setup(t)
	s, web := f.open(boxA)
	s.expect(data("0", ""))
	other := f.connect(web, boxA)
	other.expect(data("0", ""))
	s.close()
	wait(t, func() bool { return f.watches.open() == 1 })
	f.call("PUT", boxA, "one", "60", 204)
	other.expect(data("0", "one"))
	other.close()
	wait(t, func() bool {
		open := f.watches.open()
		f.store.mu.Lock()
		defer f.store.mu.Unlock()
		return open == 0 && len(f.store.watchers) == 0 && len(f.watches.counts) == 0
	})
}

func wait(t *testing.T, done func() bool) {
	t.Helper()
	for range 200 {
		if done() {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatal("it did not happen")
}

func TestSlowPhoneGetsOnlyTheNewest(t *testing.T) {
	f := setup(t)
	w := f.store.watch([]string{boxA})
	for _, body := range []string{"one", "two", "three"} {
		f.store.put(boxA, []byte(body), time.Minute)
	}
	if all := f.store.news(w); len(all) != 1 || string(all[0].body) != "three" {
		t.Fatal(all)
	}
	if all := f.store.news(w); len(all) != 0 {
		t.Fatal(all)
	}
}

func TestShutdownEndsWatches(t *testing.T) {
	f := setup(t)
	s, web := f.open(boxA)
	s.expect(data("0", ""))
	start := time.Now()
	if err := web.Config.Shutdown(t.Context()); err != nil || time.Since(start) > 2*time.Second {
		t.Fatal(err, time.Since(start))
	}
}

func TestRefusedWatches(t *testing.T) {
	f := setup(t)
	ask := func(boxes string, want int) {
		t.Helper()
		r := httptest.NewRequest("GET", "/v1/watch", nil)
		r.Header.Set("Mailboxes", boxes)
		w := httptest.NewRecorder()
		f.handler().ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("got %d, want %d", w.Code, want)
		}
	}
	ask("", 400)
	ask(boxA+",short", 400)
	ask(strings.Repeat(boxA+",", maxWatched)+boxA, 400)
	for range 3 {
		f.watches.enter("someone")
	}
	ask(boxA, 429)
}
