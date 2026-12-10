package main

import (
	"errors"
	"io/fs"
	"log"
	"net/http"
	"os"
	"regexp"
	"strings"
)

// A route is one allowlisted path shape and how it is served. Anything that matches no route is
// 404, so channel.json, directory listings and stray files are never served.
type route struct {
	pattern     *regexp.Regexp
	contentType string
	cache       string
	attachment  bool
	page        bool // the HTML page: CSP and Referrer-Policy
}

const (
	name      = `[A-Za-z0-9][A-Za-z0-9._+-]*`
	// A release key: the full commit SHA, or <commit>-dirty / -profileable / -preview for builds
	// that may be republished (served no-cache instead of immutable).
	commit    = `[0-9a-f]{40}(-(dirty|profileable|preview))?`
	noCache   = "no-cache"
	immutable = "public, max-age=31536000, immutable"
	apkType   = "application/vnd.android.package-archive"
	jsonType  = "application/json"
	textType  = "text/plain; charset=utf-8"
	octetType = "application/octet-stream"
	htmlType  = "text/html; charset=utf-8"
	pageCSP   = "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
)

var routes = []route{
	// The page and the channel pointers change on every publish.
	{pattern: regexp.MustCompile(`^/index\.html$`), contentType: htmlType, cache: noCache, page: true},
	{pattern: regexp.MustCompile(`^/(latest|releases)\.json$`), contentType: jsonType, cache: noCache},
	// The current APK at the root (stable short link).
	{pattern: regexp.MustCompile(`^/` + name + `\.apk$`), contentType: apkType, cache: noCache, attachment: true},
	{pattern: regexp.MustCompile(`^/` + name + `\.apk\.sha256$`), contentType: textType, cache: noCache},
	// Every release by full commit SHA: immutable once published.
	{pattern: regexp.MustCompile(`^/releases/` + commit + `/` + name + `\.apk$`), contentType: apkType, cache: immutable, attachment: true},
	{pattern: regexp.MustCompile(`^/releases/` + commit + `/` + name + `\.apk\.sha256$`), contentType: textType, cache: immutable},
	{pattern: regexp.MustCompile(`^/releases/` + commit + `/release\.json$`), contentType: jsonType, cache: immutable},
	// R8 mappings (by commit or by the pg_map_id R8 writes into the APK) and build-ID listings.
	{pattern: regexp.MustCompile(`^/symbols/(` + commit + `/(mapping|build-ids)|by-id/[0-9a-f]{64})\.txt$`), contentType: textType, cache: immutable},
	// Unstripped native libraries: per-ABI zip by commit, or one library by ELF build ID.
	{pattern: regexp.MustCompile(`^/symbols/(` + commit + `/native-debug-symbols\.zip|native/[0-9a-f]{16,64}/` + name + `\.so)$`), contentType: octetType, cache: immutable, attachment: true},
	// Symbolized Perfetto traces (open in ui.perfetto.dev).
	{pattern: regexp.MustCompile(`^/traces/` + commit + `/` + name + `\.perfetto-trace$`), contentType: octetType, cache: noCache, attachment: true},
}

var variantKey = regexp.MustCompile(`^/(releases|symbols|traces)/[0-9a-f]{40}-(dirty|profileable|preview)/`)

func match(path string) (route, bool) {
	if path == "/" {
		path = "/index.html"
	}
	for _, r := range routes {
		if r.pattern.MatchString(path) {
			if r.cache == immutable && variantKey.MatchString(path) {
				r.cache = noCache
			}
			return r, true
		}
	}
	return route{}, false
}

// handler serves the allowlisted files of one channel directory. Files are opened through os.Root,
// so a symlink or hard-to-spot path cannot reach anything outside the directory.
type handler struct {
	root *os.Root
	logf func(format string, args ...any)
}

func newHandler(dir string) (*handler, error) {
	root, err := os.OpenRoot(dir)
	if err != nil {
		return nil, err
	}
	return &handler{root: root, logf: log.Printf}, nil
}

func (h *handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	hdr := w.Header()
	hdr.Set("X-Content-Type-Options", "nosniff")
	hdr.Set("Server", "updatehost")
	status := h.serve(w, r)
	// Method, quoted path and status only: no client addresses, and the quoting keeps a request
	// from forging log lines with encoded newlines.
	h.logf("%s %q %d", r.Method, r.URL.Path, status)
}

func (h *handler) serve(w http.ResponseWriter, r *http.Request) int {
	hdr := w.Header()
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		hdr.Set("Allow", "GET, HEAD")
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return http.StatusMethodNotAllowed
	}
	path := r.URL.Path
	rt, ok := match(path)
	if !ok || r.URL.RawPath != "" {
		http.NotFound(w, r)
		return http.StatusNotFound
	}
	rel := strings.TrimPrefix(path, "/")
	if path == "/" {
		rel = "index.html"
	}
	f, err := h.root.Open(rel)
	if err != nil {
		if !errors.Is(err, fs.ErrNotExist) {
			h.logf("open %s: %v", rel, err)
		}
		http.NotFound(w, r)
		return http.StatusNotFound
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() {
		http.NotFound(w, r)
		return http.StatusNotFound
	}
	hdr.Set("Content-Type", rt.contentType)
	hdr.Set("Cache-Control", rt.cache)
	if rt.attachment {
		hdr.Set("Content-Disposition", "attachment")
	}
	if rt.page {
		hdr.Set("Content-Security-Policy", pageCSP)
		hdr.Set("Referrer-Policy", "no-referrer")
	}
	// ServeContent handles HEAD, Range and If-Modified-Since.
	sw := &statusWriter{ResponseWriter: w, status: http.StatusOK}
	http.ServeContent(sw, r, info.Name(), info.ModTime(), f)
	return sw.status
}

type statusWriter struct {
	http.ResponseWriter
	status int
}

func (s *statusWriter) WriteHeader(code int) {
	s.status = code
	s.ResponseWriter.WriteHeader(code)
}
