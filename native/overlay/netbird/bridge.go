// Package netbird embeds a userspace NetBird node into the Home Assistant
// Android app and exposes it through a gomobile-friendly API.
//
// The node runs in NetBird's netstack mode, so it never creates a TUN device
// and never touches VpnService. NetBird's embed package skips its own SOCKS
// proxy in that mode (NB_NETSTACK_SKIP_PROXY), so this package serves loopback
// proxies itself:
//
//   - a SOCKS5 proxy (user "netbird", random per-process password) for the
//     app's own HTTP stacks, because any app on the device can reach loopback.
//   - a plain HTTP forward proxy (CONNECT and absolute-form requests) that does
//     not authenticate, for the frontend WebView, which cannot send proxy
//     credentials. It dials only through the node, so it reaches only network
//     hosts, and it exists only while the user has remote access switched on.
package netbird

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/netbirdio/netbird/client/embed"
)

// socksUser is the SOCKS5 user name this package's proxy expects.
const socksUser = "netbird"

const (
	stopTimeout        = 15 * time.Second
	dialAttemptTimeout = 4 * time.Second
	dialRetryPause     = 250 * time.Millisecond
	dialTotalTimeout   = 30 * time.Second
	configFile         = "netbird-config.json"
	stateFile          = "netbird-state.json"
)

const (
	socksVersion      = 5
	socksAuthUserPass = 2
	socksCmdConnect   = 1
)

var (
	errNotRunning = errors.New("node is not running")
	errNeedsLogin = errors.New("sign in with a setup key")
	errAuthFailed = errors.New("socks: authentication failed")
	errBadRequest = errors.New("socks: unsupported request")
)

var (
	mu          sync.Mutex
	generation  int
	client      *embed.Client
	startCancel context.CancelFunc
	state       = "Stopped"
	lastErr     string
	stateDir    string
	socksLn     net.Listener
	socksAddr   string
	socksPass   string
	webViewLn   net.Listener
	webViewAddr string
)

// Start brings the node up and starts the loopback proxies. It returns as soon
// as the node begins connecting: poll StatusJSON for progress.
//
// NetBird has no interactive login, so authentication is a setup key passed in
// authKey. Once a peer has registered, the identity lives in the state directory
// and later Starts can leave authKey empty. interfaces is unused: NetBird's
// Android engine discovers no interfaces and connects through relays.
func Start(dir, hostname, authKey, _ string) error {
	mu.Lock()
	if client != nil {
		mu.Unlock()
		return nil
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		mu.Unlock()
		return err
	}
	stateDir = dir
	configPath := filepath.Join(dir, configFile)
	opts := embed.Options{
		DeviceName: hostname,
		ConfigPath: configPath,
		StatePath:  filepath.Join(dir, stateFile),
		LogOutput:  io.Discard,
		LogLevel:   "error",
	}
	if key := strings.TrimSpace(authKey); key != "" {
		opts.SetupKey = key
	} else if key := savedPrivateKey(configPath); key != "" {
		opts.PrivateKey = key
	} else {
		state, lastErr = "NeedsLogin", "Sign in with a setup key."
		mu.Unlock()
		return errNeedsLogin
	}
	c, err := embed.New(opts)
	if err != nil {
		state, lastErr = "Error", err.Error()
		mu.Unlock()
		return err
	}

	ctx, cancel := context.WithCancel(context.Background())
	generation++
	gen := generation
	startCancel = cancel
	client = c
	state, lastErr = "Starting", ""
	mu.Unlock()

	go func() {
		// Client.Start holds its own lock until it returns, so a concurrent
		// Stop must cancel this context first and only then wait for the lock.
		startErr := c.Start(ctx)
		cancel()

		var socks *socksProxy
		var webLn net.Listener
		if startErr == nil {
			socks, startErr = startSocksProxy(c)
		}
		if startErr == nil {
			webLn, startErr = startHTTPProxy(c)
			if startErr != nil {
				socks.close()
			}
		}
		if startErr == nil {
			mu.Lock()
			if gen == generation {
				socksLn, socksAddr, socksPass = socks.ln, socks.addr, socks.pass
				webViewLn, webViewAddr = webLn, webLn.Addr().String()
				startCancel = nil
				state, lastErr = "Running", ""
				mu.Unlock()
				return
			}
			mu.Unlock()
			// Stop ran while the node was coming up: undo this start.
			socks.close()
			_ = webLn.Close()
			stopClient(c)
			return
		}

		mu.Lock()
		if gen == generation {
			client = nil
			startCancel = nil
			state, lastErr = "Error", startErr.Error()
		}
		mu.Unlock()
		stopClient(c)
	}()
	return nil
}

// Stop shuts the node down but keeps the state directory, so the next Start
// resumes without a setup key.
func Stop() {
	mu.Lock()
	c := detachLocked()
	mu.Unlock()
	stopClient(c)
}

// detachLocked forgets the current run and closes its listeners. The caller
// stops the returned client outside the lock, because Client.Stop can block on
// a Start that is still in flight.
func detachLocked() *embed.Client {
	generation++
	if startCancel != nil {
		startCancel()
		startCancel = nil
	}
	c := client
	client = nil
	if socksLn != nil {
		_ = socksLn.Close()
	}
	if webViewLn != nil {
		_ = webViewLn.Close()
	}
	socksLn, socksAddr, socksPass, webViewLn, webViewAddr = nil, "", "", nil, ""
	state, lastErr = "Stopped", ""
	return c
}

func stopClient(c *embed.Client) {
	if c == nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), stopTimeout)
	defer cancel()
	if err := c.Stop(ctx); err != nil && !errors.Is(err, embed.ErrClientNotStarted) {
		log.Printf("netbird bridge: stop: %v", err)
	}
}

// Logout stops the node and erases its identity so it leaves the network. Only
// this provider's files are removed: the state directory is shared with the
// other overlay network's bridge.
func Logout() error {
	Stop()
	mu.Lock()
	dir := stateDir
	mu.Unlock()
	if dir == "" {
		return errNotRunning
	}
	var errs []error
	for _, name := range []string{configFile, stateFile} {
		if err := os.Remove(filepath.Join(dir, name)); err != nil && !errors.Is(err, os.ErrNotExist) {
			errs = append(errs, err)
		}
	}
	return errors.Join(errs...)
}

// ProxyAddr is the "host:port" of the authenticated loopback SOCKS5 proxy, or
// "" when the node is stopped.
func ProxyAddr() string {
	mu.Lock()
	defer mu.Unlock()
	return socksAddr
}

// ProxyUser is the SOCKS5 user name to authenticate with.
func ProxyUser() string {
	return socksUser
}

// ProxyPassword is the random per-process SOCKS5 password, or "" when stopped.
func ProxyPassword() string {
	mu.Lock()
	defer mu.Unlock()
	return socksPass
}

// WebViewProxyAddr is the "host:port" of the unauthenticated loopback HTTP
// proxy the WebView points at, or "" when the node is stopped.
func WebViewProxyAddr() string {
	mu.Lock()
	defer mu.Unlock()
	return webViewAddr
}

// SetInterfaces exists for the shared provider contract. NetBird's Android
// engine builds its ICE candidates from loopback relays only, so the device's
// interface list has nothing to change.
func SetInterfaces(_ string) {}

// savedPrivateKey reads the identity NetBird persisted in its config file. Once
// a peer is registered its auth key is stored next to the private key, and
// passing the same private key back lets Start resume without a setup key.
func savedPrivateKey(path string) string {
	data, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	var cfg struct{ PrivateKey string }
	if err := json.Unmarshal(data, &cfg); err != nil {
		return ""
	}
	return strings.TrimSpace(cfg.PrivateKey)
}

type status struct {
	// State follows the shared status vocabulary: Stopped, Starting, Running,
	// NeedsLogin or Error.
	State     string   `json:"state"`
	AuthURL   string   `json:"authUrl,omitempty"`
	IPs       []string `json:"ips,omitempty"`
	DNSName   string   `json:"dnsName,omitempty"`
	Tailnet   string   `json:"tailnet,omitempty"`
	LoginName string   `json:"loginName,omitempty"`
	Error     string   `json:"error,omitempty"`
}

// StatusJSON reports the node state as JSON, for the Kotlin side to parse.
func StatusJSON() string {
	mu.Lock()
	c, current, errStr := client, state, lastErr
	mu.Unlock()

	out := status{State: current, Error: errStr}
	if c != nil && current == "Running" {
		if err := c.RunErr(); err != nil {
			out.State, out.Error = "Error", err.Error()
		} else if full, err := c.Status(); err != nil {
			out.Error = err.Error()
		} else {
			if full.LocalPeerState.IP != "" {
				out.IPs = []string{full.LocalPeerState.IP}
			}
			out.Tailnet = networkDomain(full.LocalPeerState.FQDN)
		}
	}
	encoded, err := json.Marshal(out)
	if err != nil {
		return `{"state":"Stopped","error":"cannot encode status"}`
	}
	return string(encoded)
}

// networkDomain returns the network's domain from a fully qualified peer name
// such as "nas.tailnet.netbird.cloud".
func networkDomain(fqdn string) string {
	_, domain, found := strings.Cut(fqdn, ".")
	if !found {
		return ""
	}
	return domain
}

// peerHost returns the device label of a fully qualified peer name.
func peerHost(fqdn string) string {
	host, _, _ := strings.Cut(fqdn, ".")
	return host
}

// PeersJSON reports every peer in the network. It backs the status panel.
func PeersJSON() string {
	mu.Lock()
	c, current := client, state
	mu.Unlock()
	if c == nil || current != "Running" {
		return "[]"
	}
	full, err := c.Status()
	if err != nil {
		return "[]"
	}
	out := make([]map[string]any, 0, len(full.Peers))
	for _, peer := range full.Peers {
		ip := peer.IP
		if ip == "" {
			ip = peer.IPv6
		}
		host := peerHost(peer.FQDN)
		if host == "" {
			host = ip
		}
		out = append(out, map[string]any{
			"hostName": host,
			// NetBird's netstack mode has no working DNS resolver, so peers are
			// addressed by their overlay IP.
			"dnsName": "",
			"ip":      ip,
			"online":  peer.ConnStatus == embed.PeerStatusConnected,
			"os":      "",
		})
	}
	encoded, err := json.Marshal(out)
	if err != nil {
		return "[]"
	}
	return string(encoded)
}

// dialFunc opens a connection through the node.
type dialFunc func(ctx context.Context, network, address string) (net.Conn, error)

// retryingDial keeps short-lived attempts going until the total timeout. Right
// after start, and across network switches, the engine has no path to the peer
// yet and fails immediately; retrying is what gets the first request through.
func retryingDial(dial dialFunc) dialFunc {
	return func(ctx context.Context, network, address string) (net.Conn, error) {
		ctx, cancel := context.WithTimeout(ctx, dialTotalTimeout)
		defer cancel()
		for {
			attempt, cancelAttempt := context.WithTimeout(ctx, dialAttemptTimeout)
			conn, err := dial(attempt, network, address)
			cancelAttempt()
			if err == nil {
				return conn, nil
			}
			select {
			case <-ctx.Done():
				return nil, err
			case <-time.After(dialRetryPause):
			}
		}
	}
}

// socksProxy is the authenticated loopback SOCKS5 server (RFC 1928 with
// RFC 1929 username/password authentication, CONNECT only).
type socksProxy struct {
	ln   net.Listener
	addr string
	pass string
	dial dialFunc
}

func startSocksProxy(c *embed.Client) (*socksProxy, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	pass, err := randomHex(16)
	if err != nil {
		_ = ln.Close()
		return nil, err
	}
	s := &socksProxy{
		ln:   ln,
		addr: ln.Addr().String(),
		pass: pass,
		dial: retryingDial(c.Dial),
	}
	go s.serve()
	return s, nil
}

func (s *socksProxy) close() {
	if s != nil && s.ln != nil {
		_ = s.ln.Close()
	}
}

func (s *socksProxy) serve() {
	for {
		conn, err := s.ln.Accept()
		if err != nil {
			return
		}
		go s.handle(conn)
	}
}

func (s *socksProxy) handle(conn net.Conn) {
	defer conn.Close()
	br := bufio.NewReader(conn)

	var greeting [2]byte
	if _, err := io.ReadFull(br, greeting[:]); err != nil || greeting[0] != socksVersion {
		return
	}
	methods := make([]byte, greeting[1])
	if _, err := io.ReadFull(br, methods); err != nil {
		return
	}
	if !bytes.Contains(methods, []byte{socksAuthUserPass}) {
		_, _ = conn.Write([]byte{socksVersion, 0xFF})
		return
	}
	if _, err := conn.Write([]byte{socksVersion, socksAuthUserPass}); err != nil {
		return
	}
	if err := s.authenticate(br, conn); err != nil {
		return
	}

	var req [4]byte
	if _, err := io.ReadFull(br, req[:]); err != nil || req[0] != socksVersion {
		return
	}
	if req[1] != socksCmdConnect {
		_, _ = conn.Write(socksReply(0x07))
		return
	}
	host, err := readSocksHost(br, req[3])
	if err != nil {
		_, _ = conn.Write(socksReply(0x08))
		return
	}
	var portBytes [2]byte
	if _, err := io.ReadFull(br, portBytes[:]); err != nil {
		return
	}
	target := net.JoinHostPort(host, strconv.Itoa(int(binary.BigEndian.Uint16(portBytes[:]))))
	upstream, err := s.dial(context.Background(), "tcp", target)
	if err != nil {
		_, _ = conn.Write(socksReply(0x05))
		return
	}
	defer upstream.Close()
	if _, err := conn.Write(socksReply(0x00)); err != nil {
		return
	}
	go func() {
		_, _ = io.Copy(upstream, br)
		_ = upstream.Close()
	}()
	_, _ = io.Copy(conn, upstream)
}

func (s *socksProxy) authenticate(br *bufio.Reader, conn net.Conn) error {
	version, err := br.ReadByte()
	if err != nil || version != 0x01 {
		return errAuthFailed
	}
	user, err := readSocksField(br)
	if err != nil {
		return errAuthFailed
	}
	pass, err := readSocksField(br)
	if err != nil {
		return errAuthFailed
	}
	match := subtle.ConstantTimeCompare([]byte(user), []byte(socksUser)) == 1 &&
		subtle.ConstantTimeCompare([]byte(pass), []byte(s.pass)) == 1
	if !match {
		_, _ = conn.Write([]byte{0x01, 0x01})
		return errAuthFailed
	}
	if _, err := conn.Write([]byte{0x01, 0x00}); err != nil {
		return err
	}
	return nil
}

func readSocksField(r *bufio.Reader) (string, error) {
	n, err := r.ReadByte()
	if err != nil {
		return "", err
	}
	buf := make([]byte, n)
	if _, err := io.ReadFull(r, buf); err != nil {
		return "", err
	}
	return string(buf), nil
}

func readSocksHost(r *bufio.Reader, atyp byte) (string, error) {
	switch atyp {
	case 0x01:
		var ip [4]byte
		if _, err := io.ReadFull(r, ip[:]); err != nil {
			return "", err
		}
		return net.IP(ip[:]).String(), nil
	case 0x03:
		return readSocksField(r)
	case 0x04:
		var ip [16]byte
		if _, err := io.ReadFull(r, ip[:]); err != nil {
			return "", err
		}
		return net.IP(ip[:]).String(), nil
	default:
		return "", errBadRequest
	}
}

// socksReply is a success/failure reply with an unspecified bound address.
func socksReply(code byte) []byte {
	return []byte{socksVersion, code, 0x00, 0x01, 0, 0, 0, 0, 0, 0}
}

func randomHex(n int) (string, error) {
	buf := make([]byte, n)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

// httpProxy is a minimal forward proxy whose upstream connections all go
// through the node. It serves the WebView, which cannot authenticate, so it is
// deliberately open to other apps on the device: loopback only, network
// destinations only, alive only while remote access is on.
type httpProxy struct {
	dial dialFunc
	once sync.Once
	rp   *httputil.ReverseProxy
}

// startHTTPProxy serves the forward proxy on an ephemeral loopback port and
// returns its listener.
func startHTTPProxy(c *embed.Client) (net.Listener, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	p := &httpProxy{dial: retryingDial(c.Dial)}
	go func() { _ = http.Serve(ln, p) }()
	return ln, nil
}

func (p *httpProxy) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	// The WebView cannot send credentials, and nothing here should be trusted
	// with any: drop whatever a client claimed.
	r.Header.Del("Proxy-Authorization")
	if r.Method == http.MethodConnect {
		p.connect(w, r)
		return
	}
	if r.URL.Host == "" {
		http.Error(w, "absolute-form request required", http.StatusBadRequest)
		return
	}
	p.once.Do(func() {
		p.rp = &httputil.ReverseProxy{
			Rewrite:       func(pr *httputil.ProxyRequest) { pr.Out.URL = pr.In.URL },
			FlushInterval: -1,
			Transport: &http.Transport{
				DialContext:           p.dial,
				MaxIdleConnsPerHost:   4,
				IdleConnTimeout:       90 * time.Second,
				ResponseHeaderTimeout: 10 * time.Minute,
			},
		}
	})
	p.rp.ServeHTTP(w, r)
}

func (p *httpProxy) connect(w http.ResponseWriter, r *http.Request) {
	upstream, err := p.dial(r.Context(), "tcp", r.Host)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadGateway)
		return
	}
	hijacker, ok := w.(http.Hijacker)
	if !ok {
		upstream.Close()
		http.Error(w, "hijacking unsupported", http.StatusInternalServerError)
		return
	}
	client, buffered, err := hijacker.Hijack()
	if err != nil {
		upstream.Close()
		return
	}
	if _, err := client.Write([]byte("HTTP/1.1 200 Connection established\r\n\r\n")); err != nil {
		client.Close()
		upstream.Close()
		return
	}
	go func() {
		// The client may already have sent TLS bytes that the server buffered.
		if n := buffered.Reader.Buffered(); n > 0 {
			if pending, _ := buffered.Reader.Peek(n); len(pending) > 0 {
				_, _ = upstream.Write(pending)
			}
		}
		_, _ = io.Copy(upstream, client)
		upstream.Close()
	}()
	_, _ = io.Copy(client, upstream)
	client.Close()
}
