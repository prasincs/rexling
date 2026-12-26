package main

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"golang.org/x/crypto/ssh"
	"io"
	"net"
	"net/url"
	"os"
	"tailscale.com/ipn"
	"testing"
	"time"
)

func testSSH(t *testing.T, keyAuth bool) (string, string, string) {
	t.Helper()
	_, private, _ := ed25519.GenerateKey(rand.Reader)
	host, _ := ssh.NewSignerFromKey(private)
	_, userKey, _ := ed25519.GenerateKey(rand.Reader)
	user, _ := ssh.NewSignerFromKey(userKey)
	config := &ssh.ServerConfig{NoClientAuth: !keyAuth}
	if keyAuth {
		config.PublicKeyCallback = func(_ ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
			if string(key.Marshal()) != string(user.PublicKey().Marshal()) {
				return nil, fmt.Errorf("key refused")
			}
			return nil, nil
		}
	}
	config.AddHostKey(host)
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go func() {
				server, channels, requests, err := ssh.NewServerConn(conn, config)
				if err != nil {
					conn.Close()
					return
				}
				defer server.Close()
				go ssh.DiscardRequests(requests)
				for channel := range channels {
					switch channel.ChannelType() {
					case "session":
						stream, requests, err := channel.Accept()
						if err != nil {
							continue
						}
						go func() {
							defer stream.Close()
							for request := range requests {
								if request.Type == "exec" {
									request.Reply(true, nil)
									io.WriteString(stream, `{"endpoint":"unix:///tmp/rex%20test.sock"}`)
									stream.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{0}))
									return
								}
								request.Reply(false, nil)
							}
						}()
					case "direct-streamlocal@openssh.com":
						var payload struct {
							Path     string
							Reserved string
							Port     uint32
						}
						ssh.Unmarshal(channel.ExtraData(), &payload)
						if payload.Path != "/tmp/rex test.sock" {
							channel.Reject(ssh.ConnectionFailed, "wrong socket")
							continue
						}
						stream, requests, err := channel.Accept()
						if err != nil {
							continue
						}
						go ssh.DiscardRequests(requests)
						go func() { defer stream.Close(); io.Copy(stream, stream) }()
					default:
						channel.Reject(ssh.UnknownChannelType, "unsupported")
					}
				}
			}()
		}
	}()
	encoded, _ := ssh.MarshalPrivateKey(userKey, "")
	return "ssh://tester@" + listener.Addr().String(), string(pem.EncodeToMemory(encoded)), ssh.FingerprintSHA256(host.PublicKey())
}
func reset(t *testing.T, config configuration) {
	t.Helper()
	config.Directory = t.TempDir()
	if err := configure(config); err != nil {
		t.Fatal(err)
	}
}
func TestSSHTrustAuthenticationAndStream(t *testing.T) {
	for _, keyAuth := range []bool{false, true} {
		t.Run(fmt.Sprint(keyAuth), func(t *testing.T) {
			endpoint, key, fingerprint := testSSH(t, keyAuth)
			u, _ := url.Parse(endpoint)
			reset(t, configuration{})
			defer reset(t, configuration{})
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			if _, err := dial(ctx, endpoint); err == nil {
				t.Fatal("unknown host accepted")
			}
			state.Lock()
			prompt := state.prompts[hostIdentity(u)]
			state.Unlock()
			if prompt.Fingerprint != fingerprint || prompt.Previous != "" {
				t.Fatalf("missing trust prompt: %+v", prompt)
			}
			config := configuration{Trusted: map[string]string{hostIdentity(u): fingerprint}}
			reset(t, config)
			if keyAuth {
				if _, err := dial(ctx, endpoint); err == nil {
					t.Fatal("missing key accepted")
				}
				config.SSH = map[string]sshCredential{endpoint: {Key: key}}
				reset(t, config)
			}
			conn, err := dial(ctx, endpoint)
			if err != nil {
				t.Fatal(err)
			}
			defer conn.Close()
			conn.SetDeadline(time.Now().Add(time.Second))
			if _, err = conn.Write([]byte("hello")); err != nil {
				t.Fatal(err)
			}
			buffer := make([]byte, 5)
			if _, err = io.ReadFull(conn, buffer); err != nil || string(buffer) != "hello" {
				t.Fatalf("stream: %q %v", buffer, err)
			}
			config.Trusted[hostIdentity(u)] = "SHA256:old"
			reset(t, config)
			if _, err = dial(ctx, endpoint); err == nil {
				t.Fatal("changed key accepted")
			}
			state.Lock()
			prompt = state.prompts[hostIdentity(u)]
			state.Unlock()
			if prompt.Previous != "SHA256:old" {
				t.Fatal("changed-key prompt lost previous fingerprint")
			}
		})
	}
}
func TestDraftSSHProbeUsesItsOwnRouteAndKeyWithoutChangingSavedState(t *testing.T) {
	endpoint, key, fingerprint := testSSH(t, true)
	u, _ := url.Parse(endpoint)
	identity := hostIdentity(u)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	reset(t, configuration{})
	defer reset(t, configuration{})
	if _, err := dialProbe(ctx, endpoint, probeOptions{Key: key}); !errors.Is(err, errProbeUnknownSSHHost) {
		t.Fatalf("unknown host: %v", err)
	}
	reset(t, configuration{Trusted: map[string]string{identity: "SHA256:old"}})
	if _, err := dialProbe(ctx, endpoint, probeOptions{Key: key}); !errors.Is(err, errProbeChangedSSHKey) {
		t.Fatalf("changed host key: %v", err)
	}
	state.Lock()
	prompts := len(state.prompts)
	state.Unlock()
	if prompts != 0 {
		t.Fatal("a draft created a host trust prompt")
	}
	reset(t, configuration{
		Suspended: true,
		Routes:    map[string]string{endpoint: "builtin"},
		Trusted:   map[string]string{identity: fingerprint},
	})
	connection, err := dialProbe(ctx, endpoint, probeOptions{Key: key})
	if err != nil {
		t.Fatal(err)
	}
	connection.Close()
	state.Lock()
	defer state.Unlock()
	if !state.config.builtInFor(endpoint) || len(state.config.SSH) != 0 || len(state.clients) != 0 {
		t.Fatal("draft changed the saved route, credentials, or cached clients")
	}
}

func TestConfigurationRejectsUnsafeControlURL(t *testing.T) {
	for _, value := range []string{"ftp://host", "https://user:secret@host", "https://host?token=x", "garbage"} {
		if configure(configuration{Directory: t.TempDir(), ControlURL: value}) == nil {
			t.Fatalf("accepted %s", value)
		}
	}
}

// Optional fixture for the Android integration test. Only reaches the disposable socket supplied by the test runner.
func TestAndroidFixture(t *testing.T) {
	path := os.Getenv("REXLING_SSH_FIXTURE_SOCKET")
	if path == "" {
		t.Skip("Android fixture not requested")
	}
	_, private, _ := ed25519.GenerateKey(rand.Reader)
	host, _ := ssh.NewSignerFromKey(private)
	config := &ssh.ServerConfig{NoClientAuth: true}
	config.AddHostKey(host)
	listener, err := net.Listen("tcp", "127.0.0.1:19703")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	data, _ := json.Marshal(map[string]string{"fingerprint": ssh.FingerprintSHA256(host.PublicKey()), "socket": path})
	if err = os.WriteFile("/tmp/rexling-ssh-fixture.json", data, 0600); err != nil {
		t.Fatal(err)
	}
	for {
		conn, err := listener.Accept()
		if err != nil {
			return
		}
		go func() {
			server, channels, requests, err := ssh.NewServerConn(conn, config)
			if err != nil {
				conn.Close()
				return
			}
			defer server.Close()
			go ssh.DiscardRequests(requests)
			for channel := range channels {
				if channel.ChannelType() != "direct-streamlocal@openssh.com" {
					channel.Reject(ssh.UnknownChannelType, "unsupported")
					continue
				}
				var payload struct {
					Path     string
					Reserved string
					Port     uint32
				}
				ssh.Unmarshal(channel.ExtraData(), &payload)
				if payload.Path != path {
					channel.Reject(ssh.ConnectionFailed, "wrong socket")
					continue
				}
				remote, err := net.Dial("unix", path)
				if err != nil {
					channel.Reject(ssh.ConnectionFailed, err.Error())
					continue
				}
				stream, requests, err := channel.Accept()
				if err != nil {
					remote.Close()
					continue
				}
				go ssh.DiscardRequests(requests)
				go func() {
					defer stream.Close()
					defer remote.Close()
					go func() { io.Copy(remote, stream); remote.Close() }()
					io.Copy(stream, remote)
				}()
			}
		}()
	}
}

func TestPerServerNetworkRoutes(t *testing.T) {
	c := configuration{BuiltIn: false, Routes: map[string]string{"https://studio": "builtin", "ssh://me@shipyard": "phone"}}
	if !c.tailscaleEnabled() {
		t.Fatal("a built-in server must enable the tailnet transport")
	}
	if !c.builtInFor("https://studio/") {
		t.Fatal("Rust URL's root slash must match saved server")
	}
	if c.builtInFor("https://other/") {
		t.Fatal("unrelated servers must keep phone routing")
	}
	c.BuiltIn = true
	if c.builtInFor("ssh://me@shipyard") {
		t.Fatal("phone override must bypass global built-in default")
	}
	if !c.builtInFor("https://other") {
		t.Fatal("default must follow global setting")
	}
	c.BuiltIn = false
	c.Routes = nil
	c.Enabled = true
	if !c.tailscaleEnabled() || c.builtInFor("https://other") {
		t.Fatal("preparing sign-in must not change other servers' routes")
	}
}

func TestCancelledEnrollmentKeepsServerRoutesButDoesNotRestartTailscale(t *testing.T) {
	c := configuration{Enabled: true, Suspended: true, Routes: map[string]string{"https://tailnet": "builtin", "https://phone": "phone"}}
	if c.tailscaleEnabled() {
		t.Fatal("cancelled enrollment must not restart from a saved built-in route")
	}
	if !c.builtInFor("https://tailnet/") || c.builtInFor("https://phone/") {
		t.Fatal("cancellation must preserve each server route")
	}
	c.Suspended = false
	if !c.tailscaleEnabled() {
		t.Fatal("explicit setup must be able to resume")
	}
}

func TestRemovingOneHostPreservesSharedTailnetRoute(t *testing.T) {
	const studio, shipyard, work = "https://studio", "https://shipyard", "https://work"
	before := configuration{
		Routes:        map[string]string{studio: "builtin", shipyard: "builtin", work: "builtin"},
		TailnetRoutes: map[string]string{studio: "personal", shipyard: "personal", work: "work"},
		Tailnets:      map[string]tailnetConfig{"personal": {}, "work": {}},
	}
	after := before
	after.Routes = map[string]string{shipyard: "builtin", work: "builtin"}
	after.TailnetRoutes = map[string]string{shipyard: "personal", work: "work"}
	if before.tailscaleEnabled() || after.tailscaleEnabled() {
		t.Fatal("explicit profiles should not enable the legacy node")
	}
	if !endpointNetworkChanged(before, after, studio) || endpointNetworkChanged(before, after, shipyard) ||
		endpointNetworkChanged(before, after, work) {
		t.Fatal("only the removed host's route should change")
	}
	if after.tailnetFor(shipyard+"/") != "personal" || after.tailnetFor(work) != "work" {
		t.Fatal("remaining hosts lost their tailnet assignment")
	}
	if tailnetDirectory("state", "personal", "") == tailnetDirectory("state", "work", "") {
		t.Fatal("sign-ins must have separate state even with the same control server")
	}
	if tailnetDirectory("state", "", "") == tailnetDirectory("state", "personal", "") {
		t.Fatal("existing shared state must stay separate from new sign-ins")
	}
	if before.hostTrustKey("personal", "machine:22") == before.hostTrustKey("work", "machine:22") {
		t.Fatal("SSH hosts with the same address on different tailnets must have separate trust")
	}
}

func TestRemoveTailnetStateOnlyDeletesAnUnusedProfile(t *testing.T) {
	root := t.TempDir()
	const removed, attached = "removed", "attached"
	for _, profile := range []string{removed, attached} {
		if err := os.MkdirAll(tailnetDirectory(root, profile, ""), 0700); err != nil {
			t.Fatal(err)
		}
	}
	if err := configureNetwork(configuration{Directory: root,
		Tailnets: map[string]tailnetConfig{attached: {Suspended: true}},
	}, true); err != nil {
		t.Fatal(err)
	}
	if err := removeTailnetState(attached); err == nil {
		t.Fatal("removed a configured connection")
	}
	if err := removeTailnetState(removed); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(tailnetProfileDirectory(root, removed)); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("unused sign-in is still present: %v", err)
	}
	if _, err := os.Stat(tailnetDirectory(root, attached, "")); err != nil {
		t.Fatalf("other sign-in was removed: %v", err)
	}
}

func TestImportedSSHKeyIdentityIsStableAcrossPassphrasesAndEncoding(t *testing.T) {
	_, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	signer, _ := ssh.NewSignerFromKey(private)
	plain, _ := ssh.MarshalPrivateKey(private, "")
	encrypted, err := ssh.MarshalPrivateKeyWithPassphrase(private, "", []byte("test-passphrase"))
	if err != nil {
		t.Fatal(err)
	}
	text := string(pem.EncodeToMemory(encrypted))
	a, err := importSSHKey(string(pem.EncodeToMemory(plain)), "")
	if err != nil {
		t.Fatal(err)
	}
	b, err := importSSHKey(text, "test-passphrase")
	if err != nil {
		t.Fatal(err)
	}
	if a["fingerprint"] != ssh.FingerprintSHA256(signer.PublicKey()) || a["fingerprint"] != b["fingerprint"] || b["kind"] != "ssh-ed25519" {
		t.Fatal("imported key identity changed")
	}
	if _, err := ssh.ParsePrivateKey([]byte(b["key"].(string))); err != nil {
		t.Fatal("normalized key still needs its passphrase:", err)
	}
	if _, err := importSSHKey(text, "wrong"); err == nil {
		t.Fatal("wrong passphrase accepted")
	}
	if _, err := importSSHKey("not a key", ""); err == nil {
		t.Fatal("malformed key accepted")
	}
}

func TestTailHostnameDefaultsAndTrims(t *testing.T) {
	if got := tailHostname(configuration{}); got != "rexling-android" {
		t.Fatalf("default hostname = %q", got)
	}
	if got := tailHostname(configuration{Hostname: "  shulhi-s22 "}); got != "shulhi-s22" {
		t.Fatalf("custom hostname = %q", got)
	}
}

func TestTailnetStartupWaitsForRunning(t *testing.T) {
	states := []ipn.State{ipn.NoState, ipn.NeedsLogin, ipn.Starting, ipn.Running}
	next := func() (ipn.Notify, error) {
		if len(states) == 0 {
			t.Fatal("read past Running notification")
		}
		state := states[0]
		states = states[1:]
		return ipn.Notify{State: &state}, nil
	}
	if err := waitForTailnetStartup(next); err != nil || len(states) != 0 {
		t.Fatalf("startup wait returned %v with %d unread states", err, len(states))
	}
}

func TestTailnetStartupHonorsDeadline(t *testing.T) {
	err := waitForTailnetStartup(func() (ipn.Notify, error) {
		return ipn.Notify{}, context.DeadlineExceeded
	})
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("startup wait returned %v", err)
	}
}

func TestTailnetStartupUsesSelectedRoute(t *testing.T) {
	state.Lock()
	previous := state.config
	state.config = configuration{
		Suspended: true,
		Routes:    map[string]string{"https://tailnet": "builtin", "https://phone": "phone"},
	}
	state.Unlock()
	t.Cleanup(func() {
		state.Lock()
		state.config = previous
		state.Unlock()
	})
	if err := waitForConfiguredTailnet("https://phone/"); err != nil {
		t.Fatalf("phone network waited for the suspended tailnet: %v", err)
	}
	if err := waitForConfiguredTailnet("https://tailnet/"); err == nil {
		t.Fatal("built-in route accepted a suspended tailnet")
	}
}
