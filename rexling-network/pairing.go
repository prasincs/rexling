package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
	"github.com/tailscale/tailcat"
	"go4.org/mem"
	"tailscale.com/tailcfg"
	"tailscale.com/types/key"
)

type pairedHost struct {
	Address tailcat.Addr
	Key     key.NodePrivate
}

var invalidInvite = errors.New("Invalid Rex pairing invitation")
var pairingCode = regexp.MustCompile("^[0-9]{6}$")

func parseInvitation(raw string) (url.Values, map[byte][]byte, error) {
	if len(raw) > 8192 {
		return nil, nil, invalidInvite
	}
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "rex" || u.Host != "pair" || u.User != nil || u.Path != "" || u.Fragment != "" {
		return nil, nil, invalidInvite
	}
	q, err := url.ParseQuery(u.RawQuery)
	if err != nil || len(q["a"]) != 1 || len(q["t"]) != 1 {
		return nil, nil, invalidInvite
	}
	token, err := base64.RawURLEncoding.DecodeString(q.Get("t"))
	addr := q.Get("a")
	if err != nil || len(token) != 16 || !strings.HasPrefix(addr, "rx") {
		return nil, nil, invalidInvite
	}
	data, err := base64.RawURLEncoding.DecodeString(addr[2:])
	if err != nil || len(data) == 0 || data[0] != 1 {
		return nil, nil, invalidInvite
	}
	fields := map[byte][]byte{}
	for data = data[1:]; len(data) > 0; {
		if len(data) < 2 || int(data[1])+2 > len(data) {
			return nil, nil, invalidInvite
		}
		n := int(data[1]) + 2
		if _, ok := fields[data[0]]; ok {
			return nil, nil, invalidInvite
		}
		fields[data[0]] = data[2:n]
		data = data[n:]
	}
	if len(fields[1]) != 32 || len(fields[2]) != 32 || len(fields[3]) != 32 || len(fields[4]) == 0 || len(fields[4])%2 != 0 {
		return nil, nil, invalidInvite
	}
	return q, fields, nil
}

func (h pairedHost) client() *tailcat.Client {
	return &tailcat.Client{Server: h.Address, Key: h.Key, Logf: func(string, ...any) {}}
}

func pairedHTTP(c *tailcat.Client) *http.Transport {
	return &http.Transport{DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) { return c.DialTCPPort(ctx, 80) }}
}

func startPair(raw, name string) (any, error) {
	q, fields, err := parseInvitation(raw)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, "GET", "https://relays.superlogical.com/v1/relays.json", nil)
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return nil, errors.New("Could not load Rex relays")
	}
	defer res.Body.Close()
	var list struct {
		Relays []struct {
			ID       int
			Host     string
			Port     int
			StunPort int `json:"stun_port"`
		}
	}
	if res.StatusCode != 200 || json.NewDecoder(io.LimitReader(res.Body, 1<<20)).Decode(&list) != nil {
		return nil, errors.New("Could not read Rex relays")
	}
	ci := tailcat.ConnInfo{}
	ci.ServerPublic.NodePublic = key.NodePublicFromRaw32(mem.B(fields[1]))
	ci.ServerDiscoPublic.DiscoPublic = key.DiscoPublicFromRaw32(mem.B(fields[2]))
	copy(ci.PresharedKey[:], fields[3])
	identity := key.NewNode()
	for ids := fields[4]; len(ids) > 0; ids = ids[2:] {
		id := tailcfg.DERPRegionID(binary.BigEndian.Uint16(ids))
		for _, r := range list.Relays {
			if r.ID != int(id) {
				continue
			}
			node := &tailcfg.DERPNode{Name: "rex", RegionID: id, HostName: r.Host, DERPPort: r.Port, STUNPort: r.StunPort}
			ci.Region = []*tailcfg.DERPRegion{{RegionID: id, RegionCode: "rex", Nodes: []*tailcfg.DERPNode{node}}}
			host := pairedHost{ci.Addr(), identity}
			c := host.client()
			attempt, stop := context.WithTimeout(ctx, 7*time.Second)
			_, err = c.Ping(attempt)
			stop()
			if err != nil {
				c.Close()
				continue
			}
			defer c.Close()
			tr := pairedHTTP(c)
			defer tr.CloseIdleConnections()
			body, _ := json.Marshal(map[string]string{"name": name, "token": q.Get("t")})
			post, _ := http.NewRequestWithContext(ctx, "POST", "http://rex/pair", bytes.NewReader(body))
			post.Header.Set("Content-Type", "application/json")
			reply, err := tr.RoundTrip(post)
			if err != nil {
				return nil, errors.New("Could not submit pairing request")
			}
			defer reply.Body.Close()
			var ack struct{ Code string }
			if reply.StatusCode != 200 || json.NewDecoder(io.LimitReader(reply.Body, 16384)).Decode(&ack) != nil || !pairingCode.MatchString(ack.Code) {
				return nil, errors.New("Pairing invitation was declined or expired")
			}
			return map[string]any{"code": ack.Code, "credential": host, "name": q.Get("n"), "endpoint": "pair://" + hex.EncodeToString(fields[1][:16])}, nil
		}
	}
	return nil, errors.New("Could not reach the Rex host through its relays")
}

// A welcome verifies that the host has granted this device access.
func verifyPair(h pairedHost) bool {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	c := h.client()
	defer c.Close()
	tr := pairedHTTP(c)
	defer tr.CloseIdleConnections()
	ws, _, err := websocket.Dial(ctx, "ws://rex/api/control", &websocket.DialOptions{HTTPClient: &http.Client{Transport: tr}, Subprotocols: []string{"rex.control.v1"}})
	if err != nil {
		return false
	}
	defer ws.CloseNow()
	hello := map[string]any{"type": "hello", "api_revision": 19, "api_min_revision": 7, "client": map[string]string{"kind": "app", "name": "rexling", "platform": "other", "version": "1"}}
	if wsjson.Write(ctx, ws, hello) != nil {
		return false
	}
	var welcome struct{ Type, Protocol string }
	return wsjson.Read(ctx, ws, &welcome) == nil && welcome.Type == "welcome" && welcome.Protocol == "rex.control.v1"
}

type pairedStream struct {
	net.Conn
	release func()
	once    sync.Once
}

func (c *pairedStream) Close() error { err := c.Conn.Close(); c.once.Do(c.release); return err }

type pairedTunnel struct {
	client *tailcat.Client
	users  int
}

var tunnels = struct {
	sync.Mutex
	open map[string]*pairedTunnel
}{open: map[string]*pairedTunnel{}}

func dialPaired(ctx context.Context, endpoint string) (net.Conn, error) {
	state.Lock()
	h, ok := state.config.Paired[strings.TrimSuffix(endpoint, "/")]
	state.Unlock()
	if !ok {
		return nil, errors.New("Pair this host again")
	}
	tunnels.Lock()
	id := h.Key.Public().String()
	t := tunnels.open[id]
	if t == nil {
		t = &pairedTunnel{client: h.client()}
		tunnels.open[id] = t
	}
	t.users++
	tunnels.Unlock()
	release := func() {
		tunnels.Lock()
		t.users--
		last := t.users == 0
		if last {
			delete(tunnels.open, id)
		}
		tunnels.Unlock()
		if last {
			t.client.Close()
		}
	}
	conn, err := t.client.DialTCPPort(ctx, 80)
	if err != nil {
		release()
		return nil, errors.New("Could not connect to the paired Rex host")
	}
	return &pairedStream{Conn: conn, release: release}, nil
}
