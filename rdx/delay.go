package rdx

// Real delay test: a throwaway Xray instance for one link (no SOCKS server,
// no tunnel), RDX VPN's method (two HTTPS requests on one connection, min). Independent of the running instance, so it can run in
// parallel and while connected. Raw request on the conn: no net/http client.

import (
	"bufio"
	"context"
	"crypto/tls"
	gonet "net"
	"strconv"
	"strings"
	"time"

	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/core"
)

const delayHost = "www.gstatic.com"

// Delay is RDX VPN's "Real delay" (AndroidLibXrayLite MeasureOutboundDelay):
// a throwaway instance, GET https://www.gstatic.com/generate_204 twice on one
// keep-alive connection, the faster of the two. The first request carries the
// proxy + TLS handshakes, the second is the pure round trip, so the result is
// the same number RDX VPN shows. -1 when nothing answered in time.
func Delay(link string, timeoutMs int) int {
	if timeoutMs <= 0 {
		timeoutMs = 8000
	}
	if isSSH(link) {
		return sshDelay(link, time.Duration(timeoutMs)*time.Millisecond)
	}
	cfg, err := Config(link, 0)
	if err != nil {
		return -1
	}
	in, err := core.New(cfg)
	if err != nil {
		return -1
	}
	if err := in.Start(); err != nil {
		in.Close()
		return -1
	}
	defer in.Close()
	deadline := time.Now().Add(time.Duration(timeoutMs) * time.Millisecond)
	ctx, cancel := context.WithDeadline(context.Background(), deadline)
	defer cancel()
	t0 := time.Now()
	c, err := core.Dial(ctx, in, net.TCPDestination(net.DomainAddress(delayHost), net.Port(443)))
	if err != nil {
		return -1
	}
	defer c.Close()
	return keepAliveProbe(ctx, tls.Client(c, &tls.Config{ServerName: delayHost, NextProtos: []string{"http/1.1"}}), deadline, t0)
}

// keepAliveProbe: two GET /generate_204 on c (already dialed at t0); returns
// the smaller time, -1 if neither answered 204/200.
func keepAliveProbe(ctx context.Context, c gonet.Conn, deadline time.Time, t0 time.Time) int {
	c.SetDeadline(deadline)
	done := make(chan int, 1)
	go func() {
		r := bufio.NewReaderSize(c, 2048)
		best := -1
		start := t0
		for i := 0; i < 2; i++ {
			if i == 1 {
				start = time.Now()
			}
			if _, err := c.Write([]byte("GET /generate_204 HTTP/1.1\r\nHost: " + delayHost + "\r\nUser-Agent: RdxLite\r\n\r\n")); err != nil {
				break
			}
			ok, keep := readResp(r)
			if !ok {
				break
			}
			ms := int(time.Since(start) / time.Millisecond)
			if ms < 1 {
				ms = 1
			}
			if best < 0 || ms < best {
				best = ms
			}
			if !keep {
				break
			}
		}
		done <- best
	}()
	select {
	case r := <-done:
		return r
	case <-ctx.Done():
		c.Close()
		return -1
	}
}

// readResp reads one response; ok = 204/200, keep = the connection can carry another request.
func readResp(r *bufio.Reader) (ok bool, keep bool) {
	line, err := r.ReadString('\n')
	if err != nil || !strings.HasPrefix(line, "HTTP/1.") {
		return false, false
	}
	f := strings.Fields(line)
	if len(f) < 2 || (f[1] != "204" && f[1] != "200") {
		return false, false
	}
	keep = true
	n := 0
	if f[1] == "200" {
		n = -1
	}
	for {
		h, err := r.ReadString('\n')
		if err != nil {
			return true, false
		}
		h = strings.TrimSpace(h)
		if h == "" {
			break
		}
		k, v, _ := strings.Cut(h, ":")
		k, v = strings.ToLower(strings.TrimSpace(k)), strings.ToLower(strings.TrimSpace(v))
		switch k {
		case "content-length":
			n, _ = strconv.Atoi(v)
		case "connection":
			if v == "close" {
				keep = false
			}
		case "transfer-encoding":
			keep = false
		}
	}
	if n < 0 || n > 65536 {
		return true, false
	}
	if n > 0 {
		if _, err := r.Discard(n); err != nil {
			return true, false
		}
	}
	return true, keep
}

// httpProbe sends GET /generate_204 on c and returns ms since t0 when a 204/200
// status line arrives, or -1. Closes c on timeout.
func httpProbe(ctx context.Context, c gonet.Conn, deadline time.Time, t0 time.Time) int {
	c.SetDeadline(deadline)
	done := make(chan int, 1)
	go func() {
		if _, err := c.Write([]byte("GET /generate_204 HTTP/1.1\r\nHost: " + delayHost + "\r\nUser-Agent: RdxLite\r\nConnection: close\r\n\r\n")); err != nil {
			done <- -1
			return
		}
		line, err := bufio.NewReaderSize(c, 512).ReadString('\n')
		if err != nil || !strings.HasPrefix(line, "HTTP/1.") {
			done <- -1
			return
		}
		f := strings.Fields(line)
		if len(f) < 2 || (f[1] != "204" && f[1] != "200") {
			done <- -1
			return
		}
		ms := int(time.Since(t0) / time.Millisecond)
		if ms < 1 {
			ms = 1
		}
		done <- ms
	}()
	select {
	case r := <-done:
		return r
	case <-ctx.Done():
		c.Close()
		return -1
	}
}
