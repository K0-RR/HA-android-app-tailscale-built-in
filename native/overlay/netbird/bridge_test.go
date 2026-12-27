package netbird

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net"
	"os"
	"path/filepath"
	"testing"
)

func TestSocksProxyRejectsWrongPassword(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	p := &socksProxy{
		pass: "secret",
		dial: func(context.Context, string, string) (net.Conn, error) {
			t.Error("dialed after a failed login")
			return nil, errors.New("unexpected dial")
		},
	}
	go p.handle(server)

	write(t, client, []byte{5, 1, 2})
	expect(t, client, []byte{5, 2})
	write(t, client, authPacket("netbird", "wrong!"))
	expect(t, client, []byte{1, 1})
}

func TestSocksProxyRefusesUnsupportedAuth(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	p := &socksProxy{pass: "secret"}
	go p.handle(server)

	// No-auth only: the proxy must refuse, since any app can reach loopback.
	write(t, client, []byte{5, 1, 0})
	expect(t, client, []byte{5, 0xFF})
}

func TestSocksProxyRelaysThroughDialer(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	upstreamClient, upstreamServer := net.Pipe()
	defer upstreamClient.Close()
	dialed := make(chan string, 1)
	p := &socksProxy{
		pass: "secret",
		dial: func(_ context.Context, network, addr string) (net.Conn, error) {
			dialed <- network + " " + addr
			return upstreamServer, nil
		},
	}
	go p.handle(server)

	write(t, client, []byte{5, 1, 2})
	expect(t, client, []byte{5, 2})
	write(t, client, authPacket("netbird", "secret"))
	expect(t, client, []byte{1, 0})
	write(t, client, connectPacket("example.com", 8123))
	expect(t, client, socksReply(0x00))

	if got := <-dialed; got != "tcp example.com:8123" {
		t.Fatalf("dialed %q, want tcp example.com:8123", got)
	}
	write(t, client, []byte("ping"))
	expect(t, upstreamClient, []byte("ping"))
	write(t, upstreamClient, []byte("pong"))
	expect(t, client, []byte("pong"))
}

func TestNameHelpers(t *testing.T) {
	if got := networkDomain("nas.tail123.netbird.cloud"); got != "tail123.netbird.cloud" {
		t.Errorf("networkDomain = %q", got)
	}
	if got := networkDomain("no-domain"); got != "" {
		t.Errorf("networkDomain = %q, want empty", got)
	}
	if got := peerHost("nas.tail123.netbird.cloud"); got != "nas" {
		t.Errorf("peerHost = %q", got)
	}
	if got := peerHost(""); got != "" {
		t.Errorf("peerHost = %q, want empty", got)
	}
}

func TestSavedPrivateKey(t *testing.T) {
	path := filepath.Join(t.TempDir(), configFile)
	if got := savedPrivateKey(path); got != "" {
		t.Errorf("missing file: got %q", got)
	}
	if err := os.WriteFile(path, []byte(`{"PrivateKey":"abc","AuthKey":"xyz"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	if got := savedPrivateKey(path); got != "abc" {
		t.Errorf("savedPrivateKey = %q, want abc", got)
	}
	if err := os.WriteFile(path, []byte("not json"), 0o600); err != nil {
		t.Fatal(err)
	}
	if got := savedPrivateKey(path); got != "" {
		t.Errorf("bad json: got %q, want empty", got)
	}
}

func authPacket(user, pass string) []byte {
	out := []byte{0x01, byte(len(user))}
	out = append(out, user...)
	out = append(out, byte(len(pass)))
	return append(out, pass...)
}

func connectPacket(host string, port uint16) []byte {
	out := []byte{5, 1, 0, 3, byte(len(host))}
	out = append(out, host...)
	return append(out, byte(port>>8), byte(port))
}

func write(t *testing.T, conn net.Conn, data []byte) {
	t.Helper()
	if _, err := conn.Write(data); err != nil {
		t.Fatalf("write: %v", err)
	}
}

func expect(t *testing.T, conn net.Conn, want []byte) {
	t.Helper()
	got := make([]byte, len(want))
	if _, err := io.ReadFull(conn, got); err != nil {
		t.Fatalf("read: %v", err)
	}
	if !bytes.Equal(got, want) {
		t.Fatalf("got %v, want %v", got, want)
	}
}
