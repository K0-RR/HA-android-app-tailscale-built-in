package tailscale

import (
	"net"
	"strings"
	"testing"
)

func TestParseInterfaces(t *testing.T) {
	desc := strings.Join([]string{
		"wlan0 3 1500 true true false false false | 192.168.1.5/24 fe80::1%wlan0/64",
		"",
		"lo 1 65536 true false true false false | 127.0.0.1/8",
		"garbage line without a pipe",
	}, "\n")

	got := parseInterfaces(desc)
	if len(got) != 2 {
		t.Fatalf("want 2 interfaces, got %d", len(got))
	}

	// The zoned link-local address must still parse, so the head claims two.
	wlan := got[0]
	if wlan.Interface == nil || wlan.Name != "wlan0" || wlan.Index != 3 || wlan.MTU != 1500 {
		t.Fatalf("wlan0 head parsed wrong: %+v", wlan.Interface)
	}
	if wlan.Flags&net.FlagUp == 0 || wlan.Flags&net.FlagBroadcast == 0 {
		t.Errorf("wlan0 missing up/broadcast flags: %v", wlan.Flags)
	}
	if wlan.Flags&net.FlagLoopback != 0 {
		t.Errorf("wlan0 must not be loopback: %v", wlan.Flags)
	}
	if len(wlan.AltAddrs) != 2 {
		t.Fatalf("want 2 addresses (v4 + zoned v6), got %d", len(wlan.AltAddrs))
	}
	ipnet, ok := wlan.AltAddrs[0].(*net.IPNet)
	if !ok || ipnet.IP.String() != "192.168.1.5" {
		t.Errorf("first address = %v, want the host 192.168.1.5", wlan.AltAddrs[0])
	}

	if got[1].Flags&net.FlagLoopback == 0 {
		t.Errorf("loopback interface missing the loopback flag: %v", got[1].Flags)
	}
}
