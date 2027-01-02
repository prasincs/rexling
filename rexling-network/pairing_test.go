package main

import (
	"encoding/base64"
	"strings"
	"testing"
)

func TestPairingInvitation(t *testing.T) {
	data := []byte{1}
	for _, tag := range []byte{1, 2, 3} {
		data = append(data, tag, 32)
		data = append(data, make([]byte, 32)...)
	}
	data = append(data, 4, 2, 3, 235)
	link := "rex://pair?t=" + base64.RawURLEncoding.EncodeToString(make([]byte, 16)) + "&a=rx" + base64.RawURLEncoding.EncodeToString(data)
	if _, _, err := parseInvitation(link); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []string{link + "&t=other", link + "#fragment", link[:len(link)-1], strings.Replace(link, "rex://pair", "rex://other", 1), strings.Replace(link, "?t=", "?t=x", 1)} {
		if _, _, err := parseInvitation(bad); err == nil {
			t.Fatal("accepted malformed invitation")
		}
	}
}
