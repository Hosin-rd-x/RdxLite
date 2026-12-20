// Package mini is the core of the "Mini" builds (RDX VPN Lite Mini /
// ریحانه VPN Mini): the same SSH path as package rdx (ssh:// → local SOCKS5 →
// hev-socks5-tunnel), with Xray removed entirely to keep the APK under 10 MB.
// IKEv2 runs through Android itself (Java side), so it needs nothing here.
// Every other link kind (vless/vmess/trojan/ss/awg/ovpn) fails Check, so the
// app skips it silently, exactly like the full build skips unsupported lines.
package mini

import (
	"bufio"
	"context"
	"errors"
	gonet "net"
	"strings"
	"sync"
	"time"
)

var errNoXray = errors.New("only ssh in the Mini build")

var (
	mu  sync.Mutex
	srv *socksServer
)

// Check validates a link without any network.
func Check(link string) error {
	if !isSSH(link) {
		return errNoXray
	}
	_, err := parseSSH(link)
	return err
}

// Start connects the SSH link and runs the local SOCKS5 server, stopping any previous one.
func Start(link string, socksPort uint32) error {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	if !isSSH(link) {
		return errNoXray
	}
	d, err := newSSHDialer(link)
	if err != nil {
		return err
	}
	s, err := startSocks(d, socksPort)
	if err != nil {
		d.Close()
		return err
	}
	srv = s
	return nil
}

func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

func stopLocked() {
	if srv != nil {
		srv.close()
		srv = nil
	}
}

// Delay: SSH handshake + one HTTP request through the tunnel (used by auto
// select to prove the server really forwards); -1 for anything else.
func Delay(link string, timeoutMs int) int {
	if timeoutMs <= 0 {
		timeoutMs = 8000
	}
	if !isSSH(link) {
		return -1
	}
	return sshDelay(link, time.Duration(timeoutMs)*time.Millisecond)
}

const delayHost = "www.gstatic.com"

// httpProbe sends GET /generate_204 on c and returns ms since t0 when a 204/200
// status line arrives, or -1. Closes c on timeout. (Same as package rdx.)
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
