// Package tailnet embeds a userspace Tailscale node into the Home Assistant
// Android app and exposes it through a gomobile-friendly API.
//
// The node runs entirely in userspace (tsnet): it never creates a TUN device
// and never touches VpnService, so the Android VPN slot stays free and no
// second app is needed. The app reaches tailnet hosts through two loopback
// proxies:
//
//   - a SOCKS5 proxy that tsnet serves itself, authenticating with a random
//     per-process password. Loopback ports are reachable by every app on the
//     device, so an unauthenticated proxy would hand the tailnet to any other
//     app. The app's own HTTP stacks use this one.
//   - a plain HTTP forward proxy (CONNECT and absolute-form requests) that does
//     not authenticate. The WebView cannot send proxy credentials, and the
//     frontend runs in a WebView, so this is the only way to reach it. It dials
//     only through the node, so it can only reach tailnet hosts, and it exists
//     only while the user has remote access switched on.
//
// Android denies apps the netlink socket that Go's net.Interfaces uses, so the
// device's interface list is handed in from java.net.NetworkInterface instead.
package tailscale

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"os"
	"strings"
	"sync"
	"time"

	"tailscale.com/envknob"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

// socksUser is the SOCKS5 user name tsnet's loopback proxy expects.
const socksUser = "tsnet"

const (
	statusTimeout      = 5 * time.Second
	logoutTimeout      = 15 * time.Second
	dialAttemptTimeout = 4 * time.Second
	dialRetryPause     = 250 * time.Millisecond
	dialTotalTimeout   = 30 * time.Second
)

var errNotRunning = errors.New("node is not running")

var (
	mu          sync.Mutex
	server      *tsnet.Server
	proxyAddr   string
	proxyPass   string
	webViewLn   net.Listener
	webViewAddr string
	lastErr     string
)

// Start brings the node up and starts the loopback proxies. It returns as soon
// as the node begins connecting: poll StatusJSON for progress and for the
// interactive login URL. authKey may be empty when the node is already logged
// in from a previous run. interfaces is the description built by the Kotlin
// side's NetworkInterfaces.
func Start(stateDir, hostname, authKey, interfaces string) error {
	mu.Lock()
	defer mu.Unlock()
	if server != nil {
		return nil
	}
	if err := os.MkdirAll(stateDir, 0o700); err != nil {
		return err
	}
	// Android apps have no HOME or TMPDIR, and parts of Tailscale expect them.
	os.Setenv("HOME", stateDir)
	os.Setenv("TMPDIR", stateDir)
	// Log uploads to log.tailscale.com cannot resolve on Android (Go has no
	// resolv.conf there) and are not wanted for a personal build.
	envknob.SetNoLogsNoSupport()

	// Register the interfaces before the node starts: netmon asks for them
	// while initialising, and the netlink socket it would otherwise use is
	// denied on Android.
	registerInterfaces(parseInterfaces(interfaces))

	srv := &tsnet.Server{
		Dir:      stateDir,
		Hostname: hostname,
		AuthKey:  authKey,
		Logf:     log.Printf,
		UserLogf: log.Printf,
	}
	if err := srv.Start(); err != nil {
		lastErr = err.Error()
		return err
	}
	addr, proxyCred, _, err := srv.Loopback()
	if err != nil {
		srv.Close()
		lastErr = err.Error()
		return err
	}
	webLn, err := startHTTPProxy(srv)
	if err != nil {
		srv.Close()
		lastErr = err.Error()
		return err
	}
	server, proxyAddr, proxyPass = srv, addr, proxyCred
	webViewLn, webViewAddr, lastErr = webLn, webLn.Addr().String(), ""
	return nil
}

// Stop shuts the node down but keeps its state directory, so the next Start
// resumes without another login.
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

func stopLocked() {
	if webViewLn != nil {
		_ = webViewLn.Close()
		webViewLn = nil
	}
	if server != nil {
		_ = server.Close()
		server = nil
	}
	proxyAddr, proxyPass, webViewAddr = "", "", ""
}

// Logout removes the node from the tailnet and stops it.
func Logout() error {
	mu.Lock()
	defer mu.Unlock()
	if server == nil {
		return errNotRunning
	}
	lc, err := server.LocalClient()
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.Background(), logoutTimeout)
	defer cancel()
	err = lc.Logout(ctx)
	stopLocked()
	return err
}

// ProxyAddr is the "host:port" of the authenticated loopback SOCKS5 proxy, or
// "" when the node is stopped.
func ProxyAddr() string {
	mu.Lock()
	defer mu.Unlock()
	return proxyAddr
}

// ProxyUser is the SOCKS5 user name to authenticate with.
func ProxyUser() string {
	return socksUser
}

// ProxyPassword is the random per-process SOCKS5 password, or "" when stopped.
func ProxyPassword() string {
	mu.Lock()
	defer mu.Unlock()
	return proxyPass
}

// WebViewProxyAddr is the "host:port" of the unauthenticated loopback HTTP
// proxy the WebView points at, or "" when the node is stopped.
func WebViewProxyAddr() string {
	mu.Lock()
	defer mu.Unlock()
	return webViewAddr
}

// SetInterfaces updates the interface list from the Kotlin side and asks the
// running node to re-evaluate the network now. Without the nudge netmon only
// polls every ten minutes, which is far too slow for a phone that switches
// between Wi-Fi and cellular.
func SetInterfaces(desc string) {
	parsed := parseInterfaces(desc)
	mu.Lock()
	srv := server
	mu.Unlock()
	registerInterfaces(parsed)
	log.Printf("tsbridge: setInterfaces %d", len(parsed))
	if srv == nil {
		return
	}
	if nm, ok := srv.Sys().NetMon.GetOK(); ok {
		nm.InjectEvent()
	}
}

// registerInterfaces hands a fixed interface list to netmon. The getter closes
// over its own snapshot rather than reading shared state, so it can never be
// called while mu is held.
func registerInterfaces(ifaces []netmon.Interface) {
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) { return ifaces, nil })
}

// parseInterfaces turns the Kotlin side's interface description into netmon
// interfaces. One line per interface:
//
//	name index mtu up broadcast loopback pointToPoint multicast | addr/prefix ...
func parseInterfaces(desc string) []netmon.Interface {
	var out []netmon.Interface
	for _, raw := range strings.Split(desc, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" {
			continue
		}
		head, addrPart, _ := strings.Cut(line, "|")
		var (
			name                                    string
			index, mtu                              int
			up, broadcast, loopback, p2p, multicast bool
		)
		if _, err := fmt.Sscan(head, &name, &index, &mtu, &up, &broadcast, &loopback, &p2p, &multicast); err != nil {
			continue
		}
		var flags net.Flags
		if up {
			flags |= net.FlagUp | net.FlagRunning
		}
		if broadcast {
			flags |= net.FlagBroadcast
		}
		if loopback {
			flags |= net.FlagLoopback
		}
		if p2p {
			flags |= net.FlagPointToPoint
		}
		if multicast {
			flags |= net.FlagMulticast
		}
		// AltAddrs must never be nil: netmon would then fall back to
		// net.Interface.Addrs, which needs the netlink socket Android denies.
		addrs := make([]net.Addr, 0, 4)
		for _, field := range strings.Fields(addrPart) {
			host, bits, hasBits := strings.Cut(field, "/")
			if !hasBits {
				continue
			}
			// Android reports link-local IPv6 as fe80::1%wlan0, which
			// net.ParseCIDR rejects; the zone is meaningless here.
			if zone := strings.IndexByte(host, '%'); zone >= 0 {
				host = host[:zone]
			}
			ip, network, err := net.ParseCIDR(host + "/" + bits)
			if err != nil {
				continue
			}
			network.IP = ip
			addrs = append(addrs, network)
		}
		out = append(out, netmon.Interface{
			Interface: &net.Interface{Index: index, MTU: mtu, Name: name, Flags: flags},
			AltAddrs:  addrs,
		})
	}
	return out
}

// httpProxy is a minimal forward proxy whose upstream connections all go
// through the node. It serves the WebView, which cannot authenticate, so it is
// deliberately open to other apps on the device: loopback only, tailnet
// destinations only, alive only while remote access is on.
type httpProxy struct {
	node *tsnet.Server
	once sync.Once
	rp   *httputil.ReverseProxy
}

// startHTTPProxy serves the forward proxy on an ephemeral loopback port and
// returns its listener.
func startHTTPProxy(srv *tsnet.Server) (net.Listener, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	p := &httpProxy{node: srv}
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

// dial opens a connection through the node, retrying short-lived attempts until
// the total timeout. Right after start the node works from a cached netmap
// without peers, and a dial begun then never recovers once the peers arrive;
// the same happens across network switches, so retrying is what gets through.
func (p *httpProxy) dial(ctx context.Context, network, addr string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(ctx, dialTotalTimeout)
	defer cancel()
	for {
		attempt, cancelAttempt := context.WithTimeout(ctx, dialAttemptTimeout)
		conn, err := p.node.Dial(attempt, network, addr)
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

type status struct {
	// State is the Tailscale backend state: Stopped, NoState, NeedsLogin,
	// NeedsMachineAuth, Starting or Running.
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
	srv, errStr := server, lastErr
	mu.Unlock()

	st := status{State: "Stopped", Error: errStr}
	if srv != nil {
		readStatus(srv, &st)
	}
	out, err := json.Marshal(st)
	if err != nil {
		return `{"state":"Stopped","error":"cannot encode status"}`
	}
	return string(out)
}

func readStatus(srv *tsnet.Server, st *status) {
	lc, err := srv.LocalClient()
	if err != nil {
		st.Error = err.Error()
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), statusTimeout)
	defer cancel()
	netStatus, err := lc.StatusWithoutPeers(ctx)
	if err != nil {
		st.Error = err.Error()
		return
	}
	st.State = netStatus.BackendState
	st.AuthURL = netStatus.AuthURL
	for _, ip := range netStatus.TailscaleIPs {
		st.IPs = append(st.IPs, ip.String())
	}
	if netStatus.Self != nil {
		st.DNSName = strings.TrimSuffix(netStatus.Self.DNSName, ".")
	}
	if netStatus.CurrentTailnet != nil {
		st.Tailnet = netStatus.CurrentTailnet.Name
	}
	if netStatus.Self != nil {
		if user, ok := netStatus.User[netStatus.Self.UserID]; ok {
			st.LoginName = user.LoginName
		}
	}
}

// PeersJSON reports every peer in the tailnet. It backs the status panel.
func PeersJSON() string {
	mu.Lock()
	srv := server
	mu.Unlock()
	if srv == nil {
		return "[]"
	}
	lc, err := srv.LocalClient()
	if err != nil {
		return "[]"
	}
	ctx, cancel := context.WithTimeout(context.Background(), statusTimeout)
	defer cancel()
	st, err := lc.Status(ctx)
	if err != nil {
		return "[]"
	}
	out := make([]map[string]any, 0, len(st.Peer))
	for _, peer := range st.Peer {
		ip := ""
		if len(peer.TailscaleIPs) > 0 {
			ip = peer.TailscaleIPs[0].String()
		}
		out = append(out, map[string]any{
			"hostName": peer.HostName,
			"dnsName":  strings.TrimSuffix(peer.DNSName, "."),
			"ip":       ip,
			"online":   peer.Online,
			"os":       peer.OS,
		})
	}
	encoded, err := json.Marshal(out)
	if err != nil {
		return "[]"
	}
	return string(encoded)
}
