// Command relay passes encrypted positions between phones that run Locationr. It keeps only the
// newest message of each mailbox, in memory, and can't read any of them.
package main

import (
	"context"
	"errors"
	"io"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"
)

func main() {
	port := setting("PORT", "8080")
	if len(os.Args) > 1 && os.Args[1] == "health" {
		os.Exit(checkHealth(port))
	}

	s := &server{
		store:      newStore(number("MAX_MAILBOXES", 10000), time.Now),
		limiter:    newLimiter(number("REQUESTS_PER_MINUTE", 120), time.Now),
		watches:    newWatches(number("MAX_CONNECTIONS", 1000)),
		trustProxy: setting("TRUST_PROXY", "false") == "true",
	}
	start := time.Now()
	go func() {
		for range time.Tick(time.Minute) {
			s.store.sweep()
			s.limiter.sweep()
			log.Print(s.status(time.Since(start)))
		}
	}()

	web := &http.Server{
		Addr:              ":" + port,
		Handler:           s.handler(),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      10 * time.Second,
		IdleTimeout:       time.Minute,
		MaxHeaderBytes:    8 << 10,
		// Go's own messages about broken connections name the client's address.
		ErrorLog: log.New(io.Discard, "", 0),
	}
	// They would hold up the shutdown until its time is out.
	web.RegisterOnShutdown(s.watches.close)
	stop, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	done := make(chan struct{})
	go func() {
		defer close(done)
		<-stop.Done()
		timeout, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		web.Shutdown(timeout)
	}()

	log.Printf("Locationr relay listening on port %s", port)
	if err := web.ListenAndServe(); !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
	<-done
}

// checkHealth lets the container test itself. Its image holds nothing but this program.
func checkHealth(port string) int {
	client := http.Client{Timeout: 3 * time.Second}
	response, err := client.Get("http://127.0.0.1:" + port + "/health")
	if err != nil {
		return 1
	}
	response.Body.Close()
	if response.StatusCode != http.StatusNoContent {
		return 1
	}
	return 0
}

func setting(name, fallback string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return fallback
}

func number(name string, fallback int) int {
	value := setting(name, strconv.Itoa(fallback))
	n, err := strconv.Atoi(value)
	if err != nil || n < 1 {
		log.Fatalf("%s must be a whole number above 0, not %q", name, value)
	}
	return n
}
