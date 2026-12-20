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
	"time"

	"golang.org/x/net/proxy"
	"rdxlite/rdx"
)

func name(l string) string {
	if i := strings.LastIndex(l, "#"); i >= 0 {
		if n, err := url.PathUnescape(l[i+1:]); err == nil {
			return n
		}
	}
	return l[:strings.Index(l, "://")] + " (vmess)"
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
		case "vless", "vmess", "trojan", "ss":
		default:
			skip++
			continue
		}
		port++
		if _, err := rdx.Config(l, port); err != nil {
			fmt.Printf("BUILD-FAIL %s: %v\n", name(l), err)
			bad++
			continue
		}
		if err := rdx.Start(l, port); err != nil {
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
	if bad > 0 || httpOK == 0 || udpOK == 0 {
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
