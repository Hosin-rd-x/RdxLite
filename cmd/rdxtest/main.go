// rdxtest: CI check. For each V2Ray line of a subscription, build the config,
// start Xray, fetch generate_204 through its SOCKS port, print name + result.
// Never prints link contents.
package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"

	xnet "github.com/xtls/xray-core/common/net"
	xcore "github.com/xtls/xray-core/core"
	"golang.org/x/net/proxy"
	"rdxlite/rdx"
)

func name(l string) string {
	if i := strings.LastIndex(l, "#"); i >= 0 {
		if n, err := url.PathUnescape(l[i+1:]); err == nil {
			return n
		}
	}
	return l[:strings.Index(l, "://")] + " (no name)"
}

func main() {
	data, _ := io.ReadAll(os.Stdin)
	text := strings.TrimSpace(string(data))
	if !strings.Contains(text, "://") {
		if d, err := base64.StdEncoding.DecodeString(text); err == nil {
			text = string(d)
		}
	}
	ok, bad, skip, httpOK, udpOK := 0, 0, 0, 0, 0
	var links []string
	sshLines, sshOK := 0, 0
	sc := bufio.NewScanner(strings.NewReader(text))
	sc.Buffer(make([]byte, 1<<20), 1<<20)
	port := uint32(20800)
	for sc.Scan() {
		l := strings.TrimSpace(sc.Text())
		i := strings.Index(l, "://")
		if i < 0 {
			continue
		}
		switch strings.ToLower(l[:i]) {
		case "vless", "vmess", "trojan", "ss", "ssh":
		default:
			skip++
			continue
		}
		port++
		links = append(links, l)
		isSSH := strings.EqualFold(l[:i], "ssh")
		if isSSH {
			sshLines++
		}
		if err := rdx.Check(l); err != nil {
			fmt.Printf("BUILD-FAIL %s: %v\n", name(l), err)
			bad++
			continue
		}
		if err := rdx.Start(l, port); err != nil {
			if isSSH { // SSH connects at start: a dead server is a network failure, not a build failure
				fmt.Printf("SSH-NET-FAIL %s: %v\n", name(l), err)
				continue
			}
			fmt.Printf("START-FAIL %s: %v\n", name(l), err)
			bad++
			continue
		}
		d, _ := proxy.SOCKS5("tcp", fmt.Sprintf("127.0.0.1:%d", port), nil, proxy.Direct)
		cl := &http.Client{Timeout: 15 * time.Second, Transport: &http.Transport{DialContext: func(ctx context.Context, n, a string) (net.Conn, error) { return d.Dial(n, a) }}}
		t0 := time.Now()
		resp, err := cl.Get("https://www.gstatic.com/generate_204")
		if err != nil {
			_ = err; fmt.Printf("CONFIG-OK-NET-FAIL %s\n", name(l))
		} else {
			fmt.Printf("OK %s: HTTP %d in %dms\n", name(l), resp.StatusCode, time.Since(t0).Milliseconds())
			resp.Body.Close()
			httpOK++
			if isSSH {
				sshOK++
			}
		}
		if e := udpDNS(port); e != nil {
			fmt.Printf("  UDP-FAIL %s: %v\n", name(l), e)
		} else {
			fmt.Printf("  UDP-OK %s (DNS via SOCKS5 UDP)\n", name(l))
			udpOK++
		}
		rdx.Stop()
		ok++
	}
	fmt.Printf("built+started=%d failed=%d skipped(non-v2ray)=%d http-ok=%d udp-ok=%d\n", ok, bad, skip, httpOK, udpOK)
	fmt.Printf("ssh lines=%d ssh http-ok=%d\n", sshLines, sshOK)
	delayOK := delayTest(links)
	compareTest(links)
	if bad > 0 || httpOK == 0 || udpOK == 0 || !delayOK || (sshLines > 0 && sshOK == 0) {
		os.Exit(1)
	}
}

// udpDNS does a SOCKS5 UDP ASSOCIATE through the local server and resolves
// www.google.com via 1.1.1.1:53.
func udpDNS(port uint32) error {
	c, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 5*time.Second)
	if err != nil {
		return err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(12 * time.Second))
	c.Write([]byte{5, 1, 0})
	b := make([]byte, 512)
	if _, err := io.ReadFull(c, b[:2]); err != nil {
		return err
	}
	c.Write([]byte{5, 3, 0, 1, 0, 0, 0, 0, 0, 0})
	if _, err := io.ReadFull(c, b[:10]); err != nil || b[1] != 0 {
		return fmt.Errorf("associate failed %v %d", err, b[1])
	}
	bnd := &net.UDPAddr{IP: net.IP(append([]byte{}, b[4:8]...)), Port: int(b[8])<<8 | int(b[9])}
	u, err := net.DialUDP("udp", nil, bnd)
	if err != nil {
		return err
	}
	defer u.Close()
	q := []byte{0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 3, 'w', 'w', 'w', 6, 'g', 'o', 'o', 'g', 'l', 'e', 3, 'c', 'o', 'm', 0, 0, 1, 0, 1}
	pkt := append([]byte{0, 0, 0, 1, 1, 1, 1, 1, 0, 53}, q...)
	for try := 0; try < 3; try++ {
		u.SetDeadline(time.Now().Add(3 * time.Second))
		u.Write(pkt)
		n, err := u.Read(b)
		if err != nil {
			continue
		}
		if n > 12 && b[3] == 1 && b[10] == 0x12 && b[11] == 0x34 {
			return nil
		}
	}
	return fmt.Errorf("no DNS reply")
}

// delayTest checks rdx.Delay (the app's auto-select probe): a dead server must
// give -1 within its timeout, and the real servers are probed 4 at a time,
// like the app, while another instance is running. Passes if at least one
// answers. Prints the order the app would try them in.
func delayTest(links []string) bool {
	dead := "trojan://pw@192.0.2.1:443?security=tls&sni=example.com#dead"
	t0 := time.Now()
	if d := rdx.Delay(dead, 2000); d != -1 {
		fmt.Printf("DELAY-FAIL dead server gave %d\n", d)
		return false
	}
	if el := time.Since(t0); el > 3*time.Second {
		fmt.Printf("DELAY-FAIL dead server took %v\n", el)
		return false
	}
	// a running main instance must not disturb the probes
	if len(links) > 0 {
		if err := rdx.Start(links[0], 20799); err == nil {
			defer rdx.Stop()
		}
	}
	res := make([]int, len(links))
	sem := make(chan struct{}, 4)
	var wg sync.WaitGroup
	t1 := time.Now()
	for i, l := range links {
		wg.Add(1)
		go func(i int, l string) {
			defer wg.Done()
			sem <- struct{}{}
			res[i] = rdx.Delay(l, 4000)
			<-sem
		}(i, l)
	}
	wg.Wait()
	good := 0
	best, bestD := -1, 1<<30
	for i, l := range links {
		if res[i] > 0 {
			good++
			if res[i] < bestD {
				best, bestD = i, res[i]
			}
			fmt.Printf("DELAY %s: %dms\n", name(l), res[i])
		} else {
			fmt.Printf("DELAY %s: no answer\n", name(l))
		}
	}
	fmt.Printf("delay probes: %d/%d answered, all done in %dms\n", good, len(links), time.Since(t1).Milliseconds())
	if best >= 0 {
		fmt.Printf("auto would pick: %s (%dms)\n", name(links[best]), bestD)
	}
	return good > 0
}

// rdxMethod is RDX VPN's own probe, copied from AndroidLibXrayLite
// measureInstDelay (what Libv2ray.measureOutboundDelay runs): net/http client
// with keep-alive through a fresh instance, https generate_204 twice, min.
func rdxMethod(link string) int {
	if strings.HasPrefix(strings.ToLower(link), "ssh://") {
		return tcpMethod(link)
	}
	cfg, err := rdx.Config(link, 0)
	if err != nil {
		return -1
	}
	inst, err := xcore.New(cfg)
	if err != nil {
		return -1
	}
	if inst.Start() != nil {
		inst.Close()
		return -1
	}
	defer inst.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	tr := &http.Transport{
		TLSHandshakeTimeout: 6 * time.Second,
		DialContext: func(_ context.Context, network, addr string) (net.Conn, error) {
			h, p, _ := net.SplitHostPort(addr)
			var port int
			fmt.Sscanf(p, "%d", &port)
			return xcore.Dial(ctx, inst, xnetDest(h, port))
		},
	}
	defer tr.CloseIdleConnections()
	cl := &http.Client{Transport: tr}
	best := -1
	for i := 0; i < 2; i++ {
		req, _ := http.NewRequestWithContext(ctx, "GET", "https://www.gstatic.com/generate_204", nil)
		t := time.Now()
		resp, err := cl.Do(req)
		if err != nil {
			continue
		}
		io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
		if resp.StatusCode != 204 && resp.StatusCode != 200 {
			continue
		}
		ms := int(time.Since(t).Milliseconds())
		if best < 0 || ms < best {
			best = ms
		}
	}
	return best
}

// tcpMethod: RDX VPN's ping for SSH (TCP connect to the server, DNS outside the timing).
func tcpMethod(link string) int {
	u, err := url.Parse(link)
	if err != nil {
		return -1
	}
	ips, err := net.LookupHost(u.Hostname())
	if err != nil || len(ips) == 0 {
		return -1
	}
	t := time.Now()
	c, err := net.DialTimeout("tcp", net.JoinHostPort(ips[0], u.Port()), 2500*time.Millisecond)
	if err != nil {
		return -1
	}
	c.Close()
	ms := int(time.Since(t).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms
}

// compareTest: Lite's rdx.Delay next to RDX VPN's method on every live line, one at a time.
func compareTest(links []string) {
	near, n := 0, 0
	for _, l := range links {
		var a int
		if strings.HasPrefix(strings.ToLower(l), "ssh://") {
			a = tcpMethod(l)
		} else {
			a = rdx.Delay(l, 8000)
		}
		b := rdxMethod(l)
		mark := ""
		if a > 0 && b > 0 {
			n++
			d := a - b
			if d < 0 {
				d = -d
			}
			if d <= 30 || d*100 <= b*25 {
				near++
				mark = "close"
			} else {
				mark = "FAR"
			}
		}
		fmt.Printf("CMP %s: lite=%dms rdx=%dms %s\n", name(l), a, b, mark)
	}
	fmt.Printf("CMP summary: %d/%d close (within 30ms or 25%%)\n", near, n)
}

func xnetDest(h string, port int) xnet.Destination {
	return xnet.TCPDestination(xnet.ParseAddress(h), xnet.Port(port))
}
