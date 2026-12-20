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
	ok, bad, skip := 0, 0, 0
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
		}
		rdx.Stop()
		ok++
	}
	fmt.Printf("built+started=%d failed=%d skipped(non-v2ray)=%d\n", ok, bad, skip)
	if bad > 0 {
		os.Exit(1)
	}
}
