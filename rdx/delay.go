package rdx

// Real delay test: a throwaway Xray instance for one link (no SOCKS server,
// no tunnel), one plain HTTP/1.1 request to generate_204 dialed through the
// proxy outbound. Independent of the running instance, so it can run in
// parallel and while connected. Raw request on the conn: no net/http client.

import (
	"bufio"
	"context"
	gonet "net"
	"strings"
	"time"

	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/core"
)

const delayHost = "www.gstatic.com"

// Delay returns the time in ms from dialing to the first response line of
// GET http://www.gstatic.com/generate_204 through the link, or -1.
func Delay(link string, timeoutMs int) int {
	if timeoutMs <= 0 {
		timeoutMs = 5000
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
	c, err := core.Dial(ctx, in, net.TCPDestination(net.DomainAddress(delayHost), net.Port(80)))
	if err != nil {
		return -1
	}
	defer c.Close()
	return httpProbe(ctx, c, deadline, t0)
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
