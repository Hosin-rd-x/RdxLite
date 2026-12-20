// minitest: CI check for the Mini core (package mini, no Xray). Every ssh://
// line of the subscription: Check, Start, HTTPS generate_204 + UDP DNS through
// the local SOCKS5, Delay; every other link kind must be rejected by Check.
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
	"rdxlite/mini"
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
	sc := bufio.NewScanner(strings.NewReader(text))
	sc.Buffer(make([]byte, 1<<20), 1<<20)
	port := uint32(20900)
	sshLines, httpOK, dnsOK, delayOK, rejected, wrongly := 0, 0, 0, 0, 0, 0
	for sc.Scan() {
		l := strings.TrimSpace(sc.Text())
		i := strings.Index(l, "://")
		if i < 0 {
			continue
		}
		if !strings.EqualFold(l[:i], "ssh") {
			if mini.Check(l) == nil {
				fmt.Printf("NOT-REJECTED %s\n", name(l))
				wrongly++
			} else {
				rejected++
			}
			continue
		}
		sshLines++
		port++
		if err := mini.Check(l); err != nil {
			fmt.Printf("PARSE-FAIL %s: %v\n", name(l), err)
			continue
		}
		t0 := time.Now()
		if err := mini.Start(l, port); err != nil {
			fmt.Printf("SSH-NET-FAIL %s: %v\n", name(l), err)
			continue
		}
		fmt.Printf("SSH up %s in %dms\n", name(l), time.Since(t0).Milliseconds())
		d, _ := proxy.SOCKS5("tcp", fmt.Sprintf("127.0.0.1:%d", port), nil, proxy.Direct)
		cl := &http.Client{Timeout: 15 * time.Second, Transport: &http.Transport{DialContext: func(ctx context.Context, n, a string) (net.Conn, error) { return d.Dial(n, a) }}}
		t1 := time.Now()
		if resp, err := cl.Get("https://www.gstatic.com/generate_204"); err != nil {
			fmt.Printf("  HTTP-FAIL %s: %v\n", name(l), err)
		} else {
			fmt.Printf("  OK %s: HTTP %d in %dms\n", name(l), resp.StatusCode, time.Since(t1).Milliseconds())
			if resp.StatusCode == 204 {
				httpOK++
			}
			resp.Body.Close()
		}
		if resp, err := cl.Get("http://ipwho.is/?fields=ip,country,city"); err == nil {
			b, _ := io.ReadAll(io.LimitReader(resp.Body, 400))
			resp.Body.Close()
			fmt.Printf("  exit: %s\n", strings.TrimSpace(string(b)))
		}
		if e := udpDNS(port); e != nil {
			fmt.Printf("  DNS-FAIL %s: %v\n", name(l), e)
		} else {
			fmt.Printf("  DNS-OK %s (UDP 53 → DNS-over-TCP through SSH)\n", name(l))
			dnsOK++
		}
		mini.Stop()
		if ms := mini.Delay(l, 8000); ms > 0 {
			fmt.Printf("  delay %s: %dms\n", name(l), ms)
			delayOK++
		} else {
			fmt.Printf("  DELAY-FAIL %s\n", name(l))
		}
	}
	t0 := time.Now()
	dead := mini.Delay("ssh://u,p,@192.0.2.1:22#dead", 1500)
	el := time.Since(t0)
	fmt.Printf("ssh lines=%d http204=%d dns=%d delay=%d | non-ssh rejected=%d not-rejected=%d | dead server delay=%d in %dms\n",
		sshLines, httpOK, dnsOK, delayOK, rejected, wrongly, dead, el.Milliseconds())
	if sshLines == 0 || httpOK == 0 || dnsOK == 0 || wrongly > 0 || dead != -1 || el > 4*time.Second {
		os.Exit(1)
	}
}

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
