// updatehost serves a channel directory written by publish.py: read-only, GET/HEAD only, and only
// the allowlisted paths in routes.go.
//
//	updatehost serve --dir STATE [--listen 127.0.0.1:8088]
//	updatehost version
//
// --listen refuses wildcard addresses (0.0.0.0, ::): use loopback or one specific interface
// address. Inside a container, whose own address is not known in advance, --any-interface allows
// a wildcard; publish the container port on loopback only (rebuild.sh: -p 127.0.0.1:8088:8080).
// For HTTPS on a tailnet, put the host's Tailscale in front of the loopback port:
// `tailscale serve --bg --https=443 http://127.0.0.1:8088`. Standard library only.
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"regexp"
	"runtime/debug"
	"syscall"
	"time"
)

func main() {
	log.SetFlags(log.LstdFlags | log.LUTC)
	if len(os.Args) < 2 {
		usage()
	}
	switch os.Args[1] {
	case "serve":
		if err := serve(os.Args[2:]); err != nil {
			log.Fatal(err)
		}
	case "version":
		fmt.Println(version())
	default:
		usage()
	}
}

func usage() {
	fmt.Fprintln(os.Stderr, "usage: updatehost serve --dir STATE [--listen ADDR] [--any-interface] | updatehost version")
	os.Exit(2)
}

func version() string {
	info, ok := debug.ReadBuildInfo()
	if !ok {
		return "updatehost (unknown)"
	}
	return "updatehost " + info.Main.Version + " " + info.GoVersion
}

// checkListen accepts only a literal IP address (or "localhost") that is not a wildcard, so the
// server is never exposed on every interface by accident. Hostnames are refused: the resolver can
// turn one into 0.0.0.0 (macOS resolves "0" that way).
func checkListen(addr string) error {
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return fmt.Errorf("--listen %q: %w", addr, err)
	}
	if port == "" {
		return fmt.Errorf("--listen %q: no port", addr)
	}
	if host == "localhost" {
		return nil
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return fmt.Errorf("--listen %q: give a literal IP address (loopback or one interface), not a hostname", addr)
	}
	if ip.IsUnspecified() {
		return fmt.Errorf("--listen %q: wildcard address; give loopback or one interface address", addr)
	}
	return nil
}

// redactWriter drops client addresses from net/http's error log ("TLS handshake error from
// 100.x.y.z:port", panics with the remote address).
type redactWriter struct{}

var (
	addrPattern = regexp.MustCompile(`\b(from|serving|client) \S+`)
	tlsDetail   = regexp.MustCompile(`(TLS handshake error).*`)
)

func redact(b []byte) []byte {
	b = tlsDetail.ReplaceAll(b, []byte("$1")) // the rest can name the client and the SNI it sent
	return addrPattern.ReplaceAll(b, []byte("$1 [client]"))
}

func (redactWriter) Write(b []byte) (int, error) {
	out := redact(b)
	if len(out) == 0 || out[len(out)-1] != '\n' {
		out = append(out, '\n')
	}
	os.Stderr.Write(out)
	return len(b), nil
}

// interactive reports whether stderr is a terminal. The listen address is shown only there: under
// a container runtime, compose or launchd, stderr is the same stream as the access log.
func interactive() bool {
	fi, err := os.Stderr.Stat()
	return err == nil && fi.Mode()&os.ModeCharDevice != 0
}

func say(format string, args ...any) {
	if interactive() {
		fmt.Fprintf(os.Stderr, format+"\n", args...)
	}
}

func newServer(h http.Handler) *http.Server {
	return &http.Server{
		Handler:           h,
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		IdleTimeout:       2 * time.Minute,
		MaxHeaderBytes:    16 << 10,
		ErrorLog:          log.New(redactWriter{}, "http: ", log.LstdFlags|log.LUTC),
	}
}

func serve(args []string) error {
	fl := flag.NewFlagSet("serve", flag.ExitOnError)
	dir := fl.String("dir", "", "channel directory written by publish.py (required)")
	listen := fl.String("listen", "127.0.0.1:8088", "address to listen on")
	anyInterface := fl.Bool("any-interface", false, "allow a wildcard --listen (inside a container only)")
	fl.Parse(args)
	if *dir == "" {
		return errors.New("--dir is required")
	}
	if *listen == "" {
		return errors.New("--listen is required")
	}
	h, err := newHandler(*dir)
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	errc := make(chan error, 1)
	if err := checkListen(*listen); err != nil && !*anyInterface {
		return err
	}
	ln, err := net.Listen("tcp", *listen)
	if err != nil {
		return err
	}
	if tcp, ok := ln.Addr().(*net.TCPAddr); ok && tcp.IP.IsUnspecified() && !*anyInterface {
		ln.Close()
		return fmt.Errorf("--listen %q bound every interface; refusing", *listen)
	}
	s := newServer(h)
	where := "an interface address"
	if tcp, ok := ln.Addr().(*net.TCPAddr); ok && tcp.IP.IsLoopback() {
		where = "loopback"
	}
	say("listening on %s", *listen)
	log.Printf("serving %s on %s", *dir, where)
	go func() { errc <- s.Serve(ln) }()

	select {
	case <-ctx.Done():
	case err := <-errc:
		if !errors.Is(err, http.ErrServerClosed) {
			return err
		}
	}
	shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	return s.Shutdown(shutdown)
}
