package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

const sha = "75a13e9ec09ed51631a363f705dc171b98e87d14"

func channel(t *testing.T) (*handler, string) {
	t.Helper()
	dir := t.TempDir()
	files := map[string]string{
		"index.html":    "<!doctype html>page",
		"latest.json":   `{"schema":1}`,
		"releases.json": `{"releases":[]}`,
		"channel.json":  `{"cert_sha256":"secret-ish"}`,
		"App-1.apk":     "apk-bytes-0123456789",
		"App-1.apk.sha256":                      "abc  App-1.apk\n",
		"releases/" + sha + "/App-1.apk":        "apk-bytes-0123456789",
		"releases/" + sha + "/release.json":     `{}`,
		"symbols/" + sha + "/mapping.txt":       "# pg_map_id: x\n",
		"symbols/" + sha + "/build-ids.txt":     "arm64-v8a libx.so 5ecdbdbc5175fd60\n",
		"symbols/native/5ecdbdbc5175fd60/libx.so": "\x7fELF",
		"traces/" + sha + "/startup.perfetto-trace": "trace",
		"notes.txt": "not served",
	}
	for rel, body := range files {
		p := filepath.Join(dir, rel)
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	h, err := newHandler(dir)
	if err != nil {
		t.Fatal(err)
	}
	h.logf = func(string, ...any) {}
	return h, dir
}

func do(h http.Handler, method, target string) *httptest.ResponseRecorder {
	w := httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest(method, target, nil))
	return w
}

func TestServedPaths(t *testing.T) {
	h, _ := channel(t)
	cases := []struct{ path, ctype, cache string; attach bool }{
		{"/", htmlType, noCache, false},
		{"/index.html", htmlType, noCache, false},
		{"/latest.json", jsonType, noCache, false},
		{"/releases.json", jsonType, noCache, false},
		{"/App-1.apk", apkType, noCache, true},
		{"/App-1.apk.sha256", textType, noCache, false},
		{"/releases/" + sha + "/App-1.apk", apkType, immutable, true},
		{"/releases/" + sha + "/release.json", jsonType, immutable, false},
		{"/symbols/" + sha + "/mapping.txt", textType, immutable, false},
		{"/symbols/" + sha + "/build-ids.txt", textType, immutable, false},
		{"/symbols/native/5ecdbdbc5175fd60/libx.so", octetType, immutable, true},
		{"/traces/" + sha + "/startup.perfetto-trace", octetType, noCache, true},
	}
	for _, c := range cases {
		w := do(h, "GET", c.path)
		if w.Code != 200 {
			t.Errorf("%s: status %d", c.path, w.Code)
			continue
		}
		if got := w.Header().Get("Content-Type"); got != c.ctype {
			t.Errorf("%s: Content-Type %q, want %q", c.path, got, c.ctype)
		}
		if got := w.Header().Get("Cache-Control"); got != c.cache {
			t.Errorf("%s: Cache-Control %q, want %q", c.path, got, c.cache)
		}
		if got := w.Header().Get("Content-Disposition") == "attachment"; got != c.attach {
			t.Errorf("%s: attachment %v, want %v", c.path, got, c.attach)
		}
		if w.Header().Get("X-Content-Type-Options") != "nosniff" {
			t.Errorf("%s: no nosniff", c.path)
		}
	}
	if csp := do(h, "GET", "/").Header().Get("Content-Security-Policy"); csp != pageCSP {
		t.Errorf("page CSP %q", csp)
	}
}

func TestRefused(t *testing.T) {
	h, dir := channel(t)
	if err := os.Symlink("/etc/hosts", filepath.Join(dir, "escape.apk")); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(filepath.Join(dir, "dir.apk"), 0o755); err != nil {
		t.Fatal(err)
	}
	for _, p := range []string{
		"/channel.json", "/notes.txt", "/releases/", "/releases/" + sha + "/", "/symbols/",
		"/releases/" + sha[:10] + "/App-1.apk", "/symbols/" + sha[:10] + "/mapping.txt",
		"/releases/../channel.json", "/releases/" + sha + "/..%2fchannel.json", "/%2e%2e/etc/passwd",
		"/.hidden.apk", "/escape.apk", "/dir.apk", "/missing.apk",
	} {
		if w := do(h, "GET", p); w.Code != 404 {
			t.Errorf("%s: status %d, want 404", p, w.Code)
		}
	}
	for _, m := range []string{"POST", "PUT", "DELETE", "OPTIONS", "PATCH"} {
		w := do(h, m, "/latest.json")
		if w.Code != 405 || w.Header().Get("Allow") != "GET, HEAD" {
			t.Errorf("%s: status %d allow %q", m, w.Code, w.Header().Get("Allow"))
		}
	}
}

func TestHeadAndRange(t *testing.T) {
	h, _ := channel(t)
	if w := do(h, "HEAD", "/App-1.apk"); w.Code != 200 || w.Body.Len() != 0 || w.Header().Get("Content-Length") != "20" {
		t.Errorf("HEAD: %d body %d length %q", w.Code, w.Body.Len(), w.Header().Get("Content-Length"))
	}
	req := httptest.NewRequest("GET", "/App-1.apk", nil)
	req.Header.Set("Range", "bytes=0-8")
	w := httptest.NewRecorder()
	h.ServeHTTP(w, req)
	if w.Code != 206 || !strings.HasPrefix(w.Body.String(), "apk-bytes") {
		t.Errorf("Range: %d %q", w.Code, w.Body.String())
	}
}

func TestCheckListen(t *testing.T) {
	for _, ok := range []string{"127.0.0.1:8088", "[::1]:8088", "100.64.0.1:80", "localhost:8088"} {
		if err := checkListen(ok); err != nil {
			t.Errorf("%s: %v", ok, err)
		}
	}
	for _, bad := range []string{":8088", "0.0.0.0:8088", "[::]:8088", "[::0]:8088", "[0:0:0:0:0:0:0:0]:8088",
		"0:8088", "example.com:8088", "127.0.0.1", "127.0.0.1:"} {
		if checkListen(bad) == nil {
			t.Errorf("%s accepted", bad)
		}
	}
}

func TestLogQuotesPath(t *testing.T) {
	h, _ := channel(t)
	var line string
	h.logf = func(format string, args ...any) { line = fmt.Sprintf(format, args...) }
	do(h, "GET", "/x%0A2026/12/05%20GET%20/fake%20200")
	if strings.Contains(line, "\n") {
		t.Errorf("log line contains a raw newline: %q", line)
	}
}

func TestRedact(t *testing.T) {
	for _, in := range []string{
		"http: TLS handshake error from 100.64.1.2:51234: EOF",
		"http: TLS handshake error from 100.64.1.2:51234: tls: no certificate for updates.tail1.ts.net",
		"http: panic serving 100.64.1.2:51234: boom",
	} {
		if got := string(redact([]byte(in))); strings.Contains(got, "100.64") || strings.Contains(got, "ts.net") {
			t.Errorf("not redacted: %q -> %q", in, got)
		}
	}
}

func TestVariantKeys(t *testing.T) {
	h, dir := channel(t)
	key := sha + "-profileable"
	for _, rel := range []string{"releases/" + key + "/App-1.apk", "symbols/" + key + "/mapping.txt"} {
		p := filepath.Join(dir, rel)
		os.MkdirAll(filepath.Dir(p), 0o755)
		os.WriteFile(p, []byte("x"), 0o644)
	}
	if w := do(h, "GET", "/releases/"+key+"/App-1.apk"); w.Code != 200 || w.Header().Get("Cache-Control") != noCache {
		t.Errorf("variant release: %d %q", w.Code, w.Header().Get("Cache-Control"))
	}
	if w := do(h, "GET", "/symbols/"+key+"/mapping.txt"); w.Code != 200 || w.Header().Get("Cache-Control") != noCache {
		t.Errorf("variant symbols: %d %q", w.Code, w.Header().Get("Cache-Control"))
	}
	if w := do(h, "GET", "/releases/"+sha+"/App-1.apk"); w.Header().Get("Cache-Control") != immutable {
		t.Errorf("clean release lost immutable")
	}
	pk := sha + "-preview"
	os.MkdirAll(filepath.Join(dir, "releases", pk), 0o755)
	os.WriteFile(filepath.Join(dir, "releases", pk, "App-1.apk"), []byte("x"), 0o644)
	if w := do(h, "GET", "/releases/"+pk+"/App-1.apk"); w.Code != 200 || w.Header().Get("Cache-Control") != noCache {
		t.Errorf("preview release: %d %q", w.Code, w.Header().Get("Cache-Control"))
	}
	if w := do(h, "GET", "/releases/"+sha+"-other/App-1.apk"); w.Code != 404 {
		t.Errorf("unknown variant served: %d", w.Code)
	}
}
