// Package main provides the app-private Tailscale and SSH byte transports.
package main

/*
#include <stdlib.h>
*/
import "C"

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"strings"
	"sync"
	"time"
	"unsafe"

	"golang.org/x/crypto/ssh"
	"golang.org/x/sys/unix"
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
)

type sshCredential struct {
	Key string `json:"key"`
}
type configuration struct {
	Paired        map[string]pairedHost    `json:"paired"`
	Suspended     bool                     `json:"built_in_suspended"`
	Enabled       bool                     `json:"built_in_enabled"`
	Routes        map[string]string        `json:"routes"`
	BuiltIn       bool                     `json:"built_in"`
	ControlURL    string                   `json:"control_url"`
	Hostname      string                   `json:"hostname"`
	Directory     string                   `json:"directory"`
	SSH           map[string]sshCredential `json:"ssh"`
	Trusted       map[string]string        `json:"trusted"`
	Tailnets      map[string]tailnetConfig `json:"tailnets"`
	TailnetRoutes map[string]string        `json:"tailnet_routes"`
}

type tailnetConfig struct {
	ControlURL string `json:"control_url"`
	Hostname   string `json:"hostname"`
	Suspended  bool   `json:"suspended"`
}

func (c configuration) tailscaleEnabled() bool {
	if c.Suspended {
		return false
	}
	if c.BuiltIn || c.Enabled {
		return true
	}
	for endpoint, route := range c.Routes {
		if route == "builtin" && c.tailnetFor(endpoint) == "" {
			return true
		}
	}
	return false
}
func routeEndpoint(endpoint string) string {
	if u, err := url.Parse(endpoint); err == nil && u.Path == "/" {
		u.Path = ""
		endpoint = u.String()
	}
	return endpoint
}

func (c configuration) tailnetFor(endpoint string) string {
	return c.TailnetRoutes[routeEndpoint(endpoint)]
}

func (c configuration) builtInFor(endpoint string) bool {
	switch c.Routes[routeEndpoint(endpoint)] {
	case "builtin":
		return true
	case "phone":
		return false
	}
	return c.BuiltIn
}

type interfaceInfo struct {
	Name      string   `json:"name"`
	Index     int      `json:"index"`
	MTU       int      `json:"mtu"`
	Flags     int      `json:"flags"`
	Addresses []string `json:"addresses"`
}
type hostPrompt struct {
	Host        string `json:"host"`
	Tailnet     string `json:"tailnet,omitempty"`
	TrustID     string `json:"trust_id,omitempty"`
	Fingerprint string `json:"fingerprint"`
	Previous    string `json:"previous"`
	Type        string `json:"type"`
	endpoint    string
}

var state = struct {
	sync.Mutex
	config     configuration
	interfaces []interfaceInfo
	prompts    map[string]hostPrompt
	banners    map[string]string
	clients    map[string]*ssh.Client
	generation uint64
}{prompts: map[string]hostPrompt{}, banners: map[string]string{}, clients: map[string]*ssh.Client{}}
var tail = struct {
	sync.Mutex
	server   *tsnet.Server
	profiles map[string]*tsnet.Server
}{profiles: make(map[string]*tsnet.Server)}

func init() {
	if runtime.GOOS == "android" {
		// java.net.NetworkInterface uses Android's permitted interface discovery path.
		netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
			state.Lock()
			snapshot := append([]interfaceInfo(nil), state.interfaces...)
			state.Unlock()
			result := make([]netmon.Interface, 0, len(snapshot))
			for _, entry := range snapshot {
				item := netmon.Interface{Interface: &net.Interface{Name: entry.Name, Index: entry.Index, MTU: entry.MTU, Flags: net.Flags(entry.Flags)}}
				for _, address := range entry.Addresses {
					_, prefix, err := net.ParseCIDR(address)
					if err == nil {
						item.AltAddrs = append(item.AltAddrs, prefix)
					}
				}
				result = append(result, item)
			}
			return result, nil
		})
	}
}

var configureMutex sync.Mutex

func configure(next configuration) error {
	return configureNetwork(next, false)
}

func configureNetwork(next configuration, scoped bool) error {
	configureMutex.Lock()
	defer configureMutex.Unlock()
	if next.Directory == "" {
		return errors.New("network state directory is missing")
	}
	if err := validateTailnetControl(next.ControlURL); err != nil {
		return err
	}
	for _, profile := range next.Tailnets {
		if err := validateTailnetControl(profile.ControlURL); err != nil {
			return err
		}
	}
	if runtime.GOOS == "android" {
		logs := filepath.Join(next.Directory, "logs")
		if err := os.MkdirAll(logs, 0700); err != nil {
			return err
		}
		if err := os.Setenv("TS_LOGS_DIR", logs); err != nil {
			return err
		}
	}
	tail.Lock()
	state.Lock()
	previous := state.config
	state.config = next
	if !scoped {
		state.generation++
	}
	var clients []*ssh.Client
	for endpoint, client := range state.clients {
		if !scoped || endpointNetworkChanged(previous, next, endpoint) {
			delete(state.clients, endpoint)
			delete(state.banners, endpoint)
			clients = append(clients, client)
		}
	}
	for identity, prompt := range state.prompts {
		if !scoped || endpointNetworkChanged(previous, next, prompt.endpoint) {
			delete(state.prompts, identity)
		}
	}
	if !scoped {
		state.banners = map[string]string{}
	}
	state.Unlock()
	var stopped []*tsnet.Server
	for id, node := range tail.profiles {
		profile, exists := next.Tailnets[id]
		if !exists || previous.Tailnets[id] != profile || previous.Directory != next.Directory {
			delete(tail.profiles, id)
			stopped = append(stopped, node)
		}
	}
	if previous.tailscaleEnabled() != next.tailscaleEnabled() || previous.ControlURL != next.ControlURL || previous.Hostname != next.Hostname || previous.Directory != next.Directory {
		if tail.server != nil {
			stopped = append(stopped, tail.server)
		}
		tail.server = nil
	}
	for _, node := range stopped {
		node.Close()
	}
	tail.Unlock()
	for _, client := range clients {
		client.Close()
	}
	if next.tailscaleEnabled() {
		go func() { _, _ = tailServer() }()
	}
	return nil
}

func endpointNetworkChanged(previous, next configuration, endpoint string) bool {
	oldBuiltIn, newBuiltIn := previous.builtInFor(endpoint), next.builtInFor(endpoint)
	oldProfile, newProfile := previous.tailnetFor(endpoint), next.tailnetFor(endpoint)
	if oldBuiltIn != newBuiltIn || previous.SSH[endpoint] != next.SSH[endpoint] {
		return true
	}
	if u, err := url.Parse(endpoint); err == nil {
		authority := hostIdentity(u)
		if previous.Trusted[previous.hostTrustKey(previous.activeTailnet(endpoint), authority)] !=
			next.Trusted[next.hostTrustKey(next.activeTailnet(endpoint), authority)] {
			return true
		}
	}
	if !newBuiltIn {
		return false
	}
	if oldProfile != newProfile || previous.Directory != next.Directory {
		return true
	}
	if newProfile != "" {
		return previous.Tailnets[oldProfile] != next.Tailnets[newProfile]
	}
	return previous.tailscaleEnabled() != next.tailscaleEnabled() ||
		previous.ControlURL != next.ControlURL || previous.Hostname != next.Hostname
}

func validateTailnetControl(control string) error {
	if control != "" {
		u, err := url.Parse(control)
		if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
			return errors.New("enter a complete control server HTTP(S) URL")
		}
	}
	return nil
}

// tailHostname is the device name the built-in Tailscale node presents, defaulting to rexling-android.
func tailHostname(config configuration) string {
	if name := strings.TrimSpace(config.Hostname); name != "" {
		return name
	}
	return "rexling-android"
}
func tailServer() (*tsnet.Server, error) {
	return hostTailServer("")
}

func hostTailServer(id string) (*tsnet.Server, error) {
	tail.Lock()
	defer tail.Unlock()
	state.Lock()
	config := state.config
	state.Unlock()
	profile := tailnetConfig{ControlURL: config.ControlURL, Hostname: config.Hostname}
	if id == "" {
		if tail.server != nil {
			return tail.server, nil
		}
		if !config.tailscaleEnabled() {
			return nil, errors.New("built-in Tailscale is off")
		}
	} else {
		if node := tail.profiles[id]; node != nil {
			return node, nil
		}
		var exists bool
		profile, exists = config.Tailnets[id]
		if !exists || profile.Suspended {
			return nil, errors.New("set up built-in Tailscale for this host")
		}
	}
	dir := tailnetDirectory(config.Directory, id, profile.ControlURL)
	server := &tsnet.Server{Dir: dir, Hostname: tailHostname(configuration{Hostname: profile.Hostname}), ControlURL: profile.ControlURL,
		Logf: startupLogf("log"), UserLogf: startupLogf("user")}
	began := time.Now()
	androidLog("RexTailscale", "tsnet Start begin")
	if err := server.Start(); err != nil {
		androidLog("RexTailscale", "tsnet Start failed: "+err.Error())
		server.Close()
		return nil, err
	}
	androidLog("RexTailscale", fmt.Sprintf("tsnet Start returned after %d ms", time.Since(began).Milliseconds()))
	forgetWarmPeers()
	if id == "" {
		tail.server = server
	} else {
		tail.profiles[id] = server
	}
	return server, nil
}

func tailnetDirectory(root, id, control string) string {
	if control == "" {
		control = "https://controlplane.tailscale.com"
	}
	sum := sha256.Sum256([]byte(control))
	if id != "" {
		root = tailnetProfileDirectory(root, id)
	}
	return filepath.Join(root, hex.EncodeToString(sum[:16]))
}

func tailnetProfileDirectory(root, id string) string {
	digest := sha256.Sum256([]byte(id))
	return filepath.Join(root, "profiles", hex.EncodeToString(digest[:16]))
}

func removeTailnetState(id string) error {
	configureMutex.Lock()
	defer configureMutex.Unlock()
	tail.Lock()
	defer tail.Unlock()
	state.Lock()
	config := state.config
	state.Unlock()
	if config.Directory == "" {
		return errors.New("network state directory is missing")
	}
	if id == "" {
		if tail.server != nil || config.tailscaleEnabled() {
			return errors.New("this Tailscale connection is still in use")
		}
		return os.RemoveAll(tailnetDirectory(config.Directory, id, config.ControlURL))
	}
	if _, exists := config.Tailnets[id]; exists || tail.profiles[id] != nil {
		return errors.New("this Tailscale connection is still in use")
	}
	for endpoint, profile := range config.TailnetRoutes {
		if profile == id && config.builtInFor(endpoint) {
			return errors.New("this Tailscale connection is still in use")
		}
	}
	return os.RemoveAll(tailnetProfileDirectory(config.Directory, id))
}
func networkDial(ctx context.Context, endpoint string, address string) (net.Conn, error) {
	state.Lock()
	builtIn := state.config.builtInFor(endpoint)
	profile := state.config.tailnetFor(endpoint)
	state.Unlock()
	return dialNetwork(ctx, builtIn, profile, address)
}

const tailnetStartupTimeout = 30 * time.Second

// Start the embedded node before starting the deadline for the Rex host dial.
func waitForConfiguredTailnet(endpoint string) error {
	state.Lock()
	builtIn := state.config.builtInFor(endpoint)
	profile := state.config.tailnetFor(endpoint)
	state.Unlock()
	if !builtIn {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), tailnetStartupTimeout)
	defer cancel()
	server, err := hostTailServer(profile)
	if err != nil {
		return fmt.Errorf("waiting for built-in Tailscale to start: %w", err)
	}
	return waitForTailnet(ctx, server)
}

func dialNetwork(ctx context.Context, builtIn bool, profile, address string) (net.Conn, error) {
	if builtIn {
		server, err := hostTailServer(profile)
		if err != nil {
			return nil, err
		}
		// The first dial to a peer waits (at most warmHold) for a disco ping, so its WireGuard
		// handshake does not go out through a relay region that is still connecting.
		warmPeer(ctx, server, address, true)
		connection, err := server.Dial(ctx, "tcp", address)
		if err == nil || err.Error() != "tsnet: backend in state NoState" {
			return connection, err
		}
		// A route can change after the readiness check. Keep this retry within the dial's deadline.
		if err := waitForTailnet(ctx, server); err != nil {
			return nil, err
		}
		return server.Dial(ctx, "tcp", address)
	}
	return (&net.Dialer{KeepAlive: 20 * time.Second}).DialContext(ctx, "tcp", address)
}

func waitForTailnet(ctx context.Context, server *tsnet.Server) error {
	local, err := server.LocalClient()
	if err != nil {
		return fmt.Errorf("waiting for built-in Tailscale to start: %w", err)
	}
	watcher, err := local.WatchIPNBus(ctx, ipn.NotifyInitialState)
	if err != nil {
		return fmt.Errorf("waiting for built-in Tailscale to start: %w", err)
	}
	defer watcher.Close()
	return waitForTailnetStartup(watcher.Next)
}

func waitForTailnetStartup(next func() (ipn.Notify, error)) error {
	for {
		notification, err := next()
		if err != nil {
			return fmt.Errorf("waiting for built-in Tailscale to start: %w", err)
		}
		if notification.State == nil {
			continue
		}
		switch *notification.State {
		case ipn.Running:
			return nil
		case ipn.NoState, ipn.Starting, ipn.NeedsLogin:
			// A persisted login can briefly pass through NeedsLogin on cold start.
		default:
			return fmt.Errorf("built-in Tailscale backend in state %v", *notification.State)
		}
	}
}

// Cancelling unfinished enrollment must not reset SSH clients or other routes.
func cancelLogin(id string) error {
	configureMutex.Lock()
	defer configureMutex.Unlock()
	tail.Lock()
	defer tail.Unlock()
	server := tail.server
	if id != "" {
		server = tail.profiles[id]
	}
	if server != nil {
		local, err := server.LocalClient()
		if err != nil {
			return err
		}
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		current, err := local.Status(ctx)
		if err != nil {
			cancel()
			return err
		}
		if current.BackendState == "Running" {
			cancel()
			return errors.New("Tailscale is already connected; sign-in was not cancelled")
		}
		// The local logout clears the pending interactive login before shutdown.
		err = local.Logout(ctx)
		cancel()
		if err != nil {
			return err
		}
	}
	state.Lock()
	if id == "" {
		state.config.Suspended = true
	} else if profile, ok := state.config.Tailnets[id]; ok {
		profiles := make(map[string]tailnetConfig, len(state.config.Tailnets))
		for key, config := range state.config.Tailnets {
			profiles[key] = config
		}
		profile.Suspended = true
		profiles[id] = profile
		state.config.Tailnets = profiles
	}
	state.Unlock()
	if id == "" {
		tail.server = nil
	} else {
		delete(tail.profiles, id)
	}
	if server != nil {
		server.Close()
	}
	return nil
}
func hostIdentity(u *url.URL) string {
	port := u.Port()
	if port == "" {
		port = "22"
	}
	return net.JoinHostPort(strings.ToLower(u.Hostname()), port)
}

func (c configuration) hostTrustKey(profile, authority string) string {
	if profile == "" {
		return authority
	}
	return profile + "\n" + c.Tailnets[profile].ControlURL + "\n" + authority
}

func (c configuration) activeTailnet(endpoint string) string {
	if c.builtInFor(endpoint) {
		return c.tailnetFor(endpoint)
	}
	return ""
}

func sshClient(ctx context.Context, u *url.URL) (*ssh.Client, error) {
	endpoint := u.String()
	state.Lock()
	cached := state.clients[endpoint]
	config := state.config
	credential := config.SSH[endpoint]
	generation := state.generation
	state.Unlock()
	if cached != nil {
		return cached, nil
	}
	authority := hostIdentity(u)
	profile := config.activeTailnet(endpoint)
	identity := config.hostTrustKey(profile, authority)
	hostKey := func(_ string, _ net.Addr, key ssh.PublicKey) error {
		fingerprint := ssh.FingerprintSHA256(key)
		state.Lock()
		defer state.Unlock()
		if endpointNetworkChanged(config, state.config, endpoint) {
			return errors.New("SSH network route changed")
		}
		trusted := state.config.Trusted[identity]
		if trusted == fingerprint {
			delete(state.prompts, identity)
			return nil
		}
		state.prompts[identity] = hostPrompt{Host: authority, Tailnet: profile, TrustID: identity, Fingerprint: fingerprint,
			Previous: trusted, Type: key.Type(), endpoint: endpoint}
		return errors.New("review the SSH host fingerprint in Rexling")
	}
	banner := func(message string) error {
		state.Lock()
		state.banners[endpoint] = message
		state.Unlock()
		return nil
	}
	client, err := openSSH(ctx, u, credential.Key, hostKey, banner, func(ctx context.Context, address string) (net.Conn, error) {
		return dialNetwork(ctx, config.builtInFor(endpoint), profile, address)
	})
	if err != nil {
		return nil, err
	}
	state.Lock()
	if generation != state.generation || endpointNetworkChanged(config, state.config, endpoint) {
		state.Unlock()
		client.Close()
		return nil, errors.New("SSH settings changed")
	}
	if existing := state.clients[endpoint]; existing != nil {
		state.Unlock()
		client.Close()
		return existing, nil
	}
	state.clients[endpoint] = client
	delete(state.banners, endpoint)
	state.Unlock()
	return client, nil
}
func openSSH(ctx context.Context, u *url.URL, key string, hostKey ssh.HostKeyCallback, banner ssh.BannerCallback,
	dial func(context.Context, string) (net.Conn, error)) (*ssh.Client, error) {
	user := ""
	if u.User != nil {
		user = u.User.Username()
	}
	if user == "" {
		return nil, errors.New("include the SSH username, such as ssh://alice@host")
	}
	config := &ssh.ClientConfig{User: user, Timeout: 20 * time.Second}
	identity := hostIdentity(u)
	config.HostKeyCallback = hostKey
	config.BannerCallback = banner
	if key != "" {
		signer, err := ssh.ParsePrivateKey([]byte(key))
		if err != nil {
			return nil, errors.New("could not read the saved SSH key")
		}
		config.Auth = []ssh.AuthMethod{ssh.PublicKeys(signer)}
	}
	connection, err := dial(ctx, identity)
	if err != nil {
		return nil, err
	}
	deadline := time.Now().Add(25 * time.Second)
	if limit, ok := ctx.Deadline(); ok && limit.Before(deadline) {
		deadline = limit
	}
	connection.SetDeadline(deadline)
	transport, channels, requests, err := ssh.NewClientConn(connection, identity, config)
	if err != nil {
		connection.Close()
		return nil, fmt.Errorf("SSH login failed: %w", err)
	}
	connection.SetDeadline(time.Time{})
	return ssh.NewClient(transport, channels, requests), nil
}
func rexSocket(ctx context.Context, client *ssh.Client, u *url.URL, probe bool) (string, error) {
	if u.Path != "" && u.Path != "/" {
		return u.Path, nil
	}
	session, err := client.NewSession()
	if err != nil {
		return "", err
	}
	defer session.Close()
	stop := context.AfterFunc(ctx, func() { session.Close() })
	defer stop()
	// Match Rex's CLI discovery. No user text is interpolated into the command.
	const locate = `sh -c '
if command -v rex >/dev/null 2>&1; then
    r=rex
elif test -x "$HOME/.local/bin/rex"; then
    r="$HOME/.local/bin/rex"
elif test -x /opt/homebrew/bin/rex; then
    r=/opt/homebrew/bin/rex
elif test -x /usr/local/bin/rex; then
    r=/usr/local/bin/rex
else
    echo "Rex is not installed on this SSH host" >&2
    exit 127
fi
`
	command := locate + `case "${REX_AUTOSTART-}" in ""|1|t|T|true|TRUE|True) "$r" server start --json;; *) "$r" server status --json;; esac'`
	if probe {
		command = locate + `"$r" --autostart=false server status --json'`
	}
	output, err := session.Output(command)
	if err != nil {
		if probe {
			return "", errors.New("Rex is not running on this SSH host")
		}
		return "", errors.New("could not find or start Rex over SSH; install Rex on the host")
	}
	var status struct {
		Endpoint string `json:"endpoint"`
	}
	if json.Unmarshal(output, &status) != nil {
		return "", errors.New("Rex returned an invalid server status")
	}
	remote, err := url.Parse(status.Endpoint)
	if err != nil || remote.Scheme != "unix" || remote.Path == "" {
		return "", errors.New("this SSH host does not expose a Unix-socket Rex server")
	}
	return remote.Path, nil
}
func dial(ctx context.Context, endpoint string) (net.Conn, error) {
	u, err := url.Parse(endpoint)
	if err != nil {
		return nil, err
	}
	if u.Scheme == "pair" {
		return dialPaired(ctx, endpoint)
	}
	if u.Scheme == "ssh" {
		client, err := sshClient(ctx, u)
		if err != nil {
			return nil, err
		}
		path, err := rexSocket(ctx, client, u, false)
		if err == nil {
			var conn net.Conn
			conn, err = client.DialContext(ctx, "unix", path)
			if err == nil {
				return conn, nil
			}
		}
		state.Lock()
		if state.clients[endpoint] == client {
			delete(state.clients, endpoint)
		}
		state.Unlock()
		client.Close()
		return nil, err
	}
	return networkDial(ctx, endpoint, serverAddress(u))
}

func serverAddress(u *url.URL) string {
	port := u.Port()
	if port == "" {
		if u.Scheme == "https" || u.Scheme == "wss" {
			port = "443"
		} else {
			port = "80"
		}
	}
	return net.JoinHostPort(u.Hostname(), port)
}

type probeOptions struct {
	BuiltIn bool   `json:"builtin"`
	Key     string `json:"key"`
	Tailnet string `json:"tailnet"`
}

var (
	errProbeUnknownSSHHost = errors.New("SSH probe requires host verification")
	errProbeChangedSSHKey  = errors.New("SSH probe detected a changed host key")
)

type probeSSHConn struct {
	net.Conn
	client *ssh.Client
}

func (c probeSSHConn) Close() error {
	err := c.Conn.Close()
	c.client.Close()
	return err
}

func dialProbe(ctx context.Context, endpoint string, options probeOptions) (net.Conn, error) {
	u, err := url.Parse(endpoint)
	if err != nil {
		return nil, err
	}
	if u.Scheme == "pair" {
		return dialPaired(ctx, endpoint)
	}
	if u.Scheme != "ssh" {
		return dialNetwork(ctx, options.BuiltIn, options.Tailnet, serverAddress(u))
	}
	profile := options.Tailnet
	if !options.BuiltIn {
		profile = ""
	}
	state.Lock()
	identity := state.config.hostTrustKey(profile, hostIdentity(u))
	trusted := state.config.Trusted[identity]
	state.Unlock()
	// Only saved host trust is used. A draft never creates a trust prompt or a cached client.
	if trusted == "" {
		return nil, errProbeUnknownSSHHost
	}
	client, err := openSSH(ctx, u, options.Key, func(_ string, _ net.Addr, key ssh.PublicKey) error {
		if ssh.FingerprintSHA256(key) != trusted {
			return errProbeChangedSSHKey
		}
		return nil
	}, nil, func(ctx context.Context, address string) (net.Conn, error) {
		return dialNetwork(ctx, options.BuiltIn, options.Tailnet, address)
	})
	if err != nil {
		return nil, err
	}
	stop := context.AfterFunc(ctx, func() { client.Close() })
	defer stop()
	path, err := rexSocket(ctx, client, u, true)
	if err == nil {
		conn, dialErr := client.DialContext(ctx, "unix", path)
		if dialErr == nil {
			return probeSSHConn{conn, client}, nil
		}
		err = dialErr
	}
	client.Close()
	return nil, err
}

// warmed holds the peers already pinged since the node started or the app woke.
var warmed = struct {
	sync.Mutex
	peers  map[netip.Addr]*warmth
	routes bool
}{peers: map[netip.Addr]*warmth{}}

// warmth is one peer's warm-up: its disco ping (answered closes when a pong arrives) and whether
// a dial has already been held for it.
type warmth struct {
	answered chan struct{}
	pinging  bool
	held     bool
}

// warmPeer disco-pings a peer before the first dial to it. On a cold start (or after sleep) the
// first WireGuard handshake can go out through a DERP region that is still connecting and be
// lost; WireGuard then waits 5 s before retrying. The ping connects the peer's DERP region and
// starts path discovery first, so the dial's handshake has a route. Bounded; failures are ignored
// and the dial proceeds as before.
func warmPeer(ctx context.Context, server *tsnet.Server, address string, hold bool) {
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return
	}
	local, err := server.LocalClient()
	if err != nil {
		return
	}
	lookup, cancel := context.WithTimeout(ctx, time.Second)
	status, err := local.Status(lookup)
	cancel()
	// Before Running there is no route to ping (and the dial fails anyway): don't use up the
	// peer's one warm-up.
	if err != nil || status == nil || status.BackendState != "Running" {
		return
	}
	ip, err := netip.ParseAddr(host)
	if err != nil {
		name := strings.TrimSuffix(strings.ToLower(host), ".")
		for _, peer := range status.Peer {
			dns := strings.TrimSuffix(strings.ToLower(peer.DNSName), ".")
			if (dns == name || strings.SplitN(dns, ".", 2)[0] == name) && len(peer.TailscaleIPs) > 0 {
				ip = peer.TailscaleIPs[0]
				break
			}
		}
		if !ip.IsValid() {
			return
		}
	}
	// One ping per peer per start or wake, and one held dial, answered or not: later dials
	// (redials, pane data) go straight through. A background warm-up (hold false) starts the ping
	// but leaves the hold to the first real dial, which then waits on that same ping.
	warmed.Lock()
	w := warmed.peers[ip]
	if w == nil {
		w = &warmth{answered: make(chan struct{})}
		warmed.peers[ip] = w
	}
	holdNow := hold && !w.held
	if holdNow {
		w.held = true
	}
	// Ping unless a ping is under way or answered. A background ping that went unanswered (the
	// relay was still connecting) is retried by the first real dial.
	start := !w.pinging && !isClosed(w.answered) && (holdNow || !hold && !w.held)
	if start {
		w.pinging = true
	}
	warmed.Unlock()
	// Ping in the background and hold the dial only briefly: what helps is the peer's DERP
	// region connecting or a direct path appearing (both within a few hundred ms), not the pong,
	// which may never come (disco to a peer can go unanswered while WireGuard over DERP works).
	if start {
		go func() {
			defer func() { warmed.Lock(); w.pinging = false; warmed.Unlock() }()
			for attempt := 0; attempt < 2; attempt++ {
				ping, cancel := context.WithTimeout(context.Background(), 1500*time.Millisecond)
				result, err := local.Ping(ping, ip, tailcfg.PingDisco)
				cancel()
				if err == nil && result != nil && result.Err == "" {
					close(w.answered)
					return
				}
			}
		}()
	}
	if !holdNow {
		return
	}
	timer := time.NewTimer(warmHold)
	defer timer.Stop()
	select {
	case <-w.answered:
	case <-timer.C:
	case <-ctx.Done():
	}
}

func isClosed(c chan struct{}) bool {
	select {
	case <-c:
		return true
	default:
		return false
	}
}

// warmHold bounds how long a first dial waits for its peer's disco ping.
const warmHold = 500 * time.Millisecond

func forgetWarmPeers() {
	warmed.Lock()
	warmed.peers = map[netip.Addr]*warmth{}
	warmed.routes = false
	warmed.Unlock()
}

// warmRoutes disco-pings, in the background, every server routed over the built-in node, once
// per start or wake, as soon as the node is Running. Without it only the first server dialed is
// warm: switching to a pane on another server sent its first handshake down a cold path
// (733 ms on a Chromebook). Nothing waits on these pings.
func warmRoutes(server *tsnet.Server) {
	warmed.Lock()
	done := warmed.routes
	warmed.routes = true
	warmed.Unlock()
	if done {
		return
	}
	state.Lock()
	config := state.config
	state.Unlock()
	for endpoint := range config.Routes {
		if !config.builtInFor(endpoint) {
			continue
		}
		u, err := url.Parse(endpoint)
		if err != nil || u.Hostname() == "" {
			continue
		}
		address := serverAddress(u)
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
			defer cancel()
			warmPeer(ctx, server, address, false)
		}()
	}
}

// nudgeTailscale makes a running built-in node re-check the network (netmon event) and, with a
// reason, re-discover its endpoints (magicsock ReSTUN). No-op when the node is not running.
func nudgeTailscale(restun string) {
	tail.Lock()
	servers := make([]*tsnet.Server, 0, 1+len(tail.profiles))
	if tail.server != nil {
		servers = append(servers, tail.server)
	}
	for _, node := range tail.profiles {
		servers = append(servers, node)
	}
	tail.Unlock()
	for _, server := range servers {
		sys := server.Sys()
		if sys == nil {
			continue
		}
		if monitor, ok := sys.NetMon.GetOK(); ok && monitor != nil {
			monitor.InjectEvent()
		}
		if restun != "" {
			if conn, ok := sys.MagicSock.GetOK(); ok && conn != nil {
				conn.ReSTUN(restun)
			}
		}
	}
}

func status() map[string]any {
	state.Lock()
	builtIn := state.config.tailscaleEnabled()
	ids := make([]string, 0, len(state.config.Tailnets))
	for id, profile := range state.config.Tailnets {
		if !profile.Suspended {
			ids = append(ids, id)
		}
	}
	prompts := make([]hostPrompt, 0, len(state.prompts))
	for _, p := range state.prompts {
		prompts = append(prompts, p)
	}
	banners := make(map[string]string, len(state.banners))
	for k, v := range state.banners {
		banners[k] = v
	}
	state.Unlock()
	value := map[string]any{"built_in": builtIn, "hosts": prompts, "banners": banners}
	var legacy map[string]any
	if builtIn {
		legacy = tailnetStatus("")
	}
	for key, current := range legacy {
		value[key] = current
	}
	type hostStatus struct {
		id    string
		value map[string]any
	}
	results := make(chan hostStatus, len(ids))
	for _, id := range ids {
		go func() { results <- hostStatus{id, tailnetStatus(id)} }()
	}
	hosts := make(map[string]any, len(ids))
	for range ids {
		result := <-results
		hosts[result.id] = result.value
	}
	value["tailnets"] = hosts
	return value
}

func tailnetStatus(id string) map[string]any {
	server, err := hostTailServer(id)
	if err != nil {
		return map[string]any{"error": err.Error()}
	}
	local, err := server.LocalClient()
	if err != nil {
		return map[string]any{"error": err.Error()}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	current, err := local.Status(ctx)
	if err != nil {
		return map[string]any{"error": err.Error()}
	}
	if current.BackendState == "Running" {
		warmRoutes(server)
	}
	return map[string]any{"tailscale": current}
}

func importSSHKey(text, passphrase string) (map[string]any, error) {
	var key any
	var err error
	if passphrase == "" {
		key, err = ssh.ParseRawPrivateKey([]byte(text))
	} else {
		key, err = ssh.ParseRawPrivateKeyWithPassphrase([]byte(text), []byte(passphrase))
	}
	if err != nil {
		return nil, err
	}
	block, err := ssh.MarshalPrivateKey(key, "")
	if err != nil {
		return nil, err
	}
	signer, err := ssh.NewSignerFromKey(key)
	if err != nil {
		return nil, err
	}
	return map[string]any{"key": string(pem.EncodeToMemory(block)), "fingerprint": ssh.FingerprintSHA256(signer.PublicKey()), "kind": signer.PublicKey().Type()}, nil
}

//export rexnet_command
func rexnet_command(raw *C.char) *C.char {
	var request struct {
		Name       string
		Credential pairedHost
		Type       string          `json:"type"`
		Endpoint   string          `json:"endpoint"`
		Tailnet    string          `json:"tailnet"`
		Scoped     bool            `json:"scoped"`
		Config     configuration   `json:"config"`
		Interfaces []interfaceInfo `json:"interfaces"`
		Key        string          `json:"key"`
		Passphrase string          `json:"passphrase"`
	}
	var result any = map[string]any{}
	err := json.Unmarshal([]byte(C.GoString(raw)), &request)
	if err == nil {
		switch request.Type {
		case "pair_start":
			result, err = startPair(request.Endpoint, request.Name)
		case "pair_verify":
			result = map[string]bool{"approved": verifyPair(request.Credential)}
		case "configure":
			if request.Scoped {
				err = configureNetwork(request.Config, true)
			} else {
				err = configure(request.Config)
			}
		case "interfaces":
			state.Lock()
			changed := state.interfaces != nil && !reflect.DeepEqual(state.interfaces, request.Interfaces)
			state.interfaces = request.Interfaces
			state.Unlock()
			// Android tells us about link changes; netmon cannot see them itself (no netlink).
			// Like the Tailscale app, make every node re-check now rather than on its next poll. Only
			// on a real change: the callbacks repeat the same list at startup and on every resume,
			// and a re-check while a node is starting delays its first dial.
			if changed {
				nudgeTailscale("")
			}
		case "wake":
			// The app returned to the foreground, possibly after the device slept: DERP and
			// peer paths may be stale. Re-check the network and re-STUN before the first dial.
			forgetWarmPeers()
			nudgeTailscale("rexling-wake")
		case "status":
			result = status()
		case "wait_ready":
			err = waitForConfiguredTailnet(request.Endpoint)
		case "login":
			var server *tsnet.Server
			server, err = hostTailServer(request.Tailnet)
			if err == nil {
				local, e := server.LocalClient()
				err = e
				if err == nil {
					ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
					err = local.StartLoginInteractive(ctx)
					cancel()
				}
			}
		case "cancel_login":
			err = cancelLogin(request.Tailnet)
		case "remove_tailnet_state":
			err = removeTailnetState(request.Tailnet)
		case "import_key":
			result, err = importSSHKey(request.Key, request.Passphrase)
		default:
			err = errors.New("unknown network command")
		}
	}
	if err != nil {
		result = map[string]any{"error": err.Error()}
	}
	bytes, _ := json.Marshal(result)
	return C.CString(string(bytes))
}

//export rexnet_dial
func rexnet_dial(raw *C.char, milliseconds C.int, errorOut **C.char) C.int {
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(milliseconds)*time.Millisecond)
	defer cancel()
	connection, err := dial(ctx, C.GoString(raw))
	return relay(connection, err, errorOut)
}

//export rexnet_probe_dial
func rexnet_probe_dial(raw *C.char, options *C.char, milliseconds C.int, errorOut **C.char) C.int {
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(milliseconds)*time.Millisecond)
	defer cancel()
	var draft probeOptions
	err := json.Unmarshal([]byte(C.GoString(options)), &draft)
	if err != nil {
		return relay(nil, err, errorOut)
	}
	connection, err := dialProbe(ctx, C.GoString(raw), draft)
	return relay(connection, err, errorOut)
}

func relay(connection net.Conn, err error, errorOut **C.char) C.int {
	if err != nil {
		*errorOut = C.CString(err.Error())
		return -1
	}
	pair, err := unix.Socketpair(unix.AF_UNIX, unix.SOCK_STREAM, 0)
	if err != nil {
		connection.Close()
		*errorOut = C.CString(err.Error())
		return -1
	}
	unix.CloseOnExec(pair[0])
	unix.CloseOnExec(pair[1])
	file := os.NewFile(uintptr(pair[1]), "rexnet-relay")
	local, err := net.FileConn(file)
	file.Close()
	if err != nil {
		unix.Close(pair[0])
		connection.Close()
		*errorOut = C.CString(err.Error())
		return -1
	}
	go func() {
		defer local.Close()
		defer connection.Close()
		done := make(chan struct{})
		go func() { io.Copy(connection, local); connection.Close(); close(done) }()
		io.Copy(local, connection)
		local.Close()
		<-done
	}()
	return C.int(pair[0])
}

//export rexnet_free
func rexnet_free(pointer unsafe.Pointer) { C.free(pointer) }
func main()                              {}
