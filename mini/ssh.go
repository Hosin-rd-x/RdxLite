package mini

// SSH links (same ssh:// format RdxVpn uses):
//   ssh://<user>,<password>,<base64 private key or empty>@host:port#name
// the user-info part may also be base64 of that, fields are percent-encoded.
// TCP goes through SSH "direct-tcpip" channels (dynamic forwarding) behind the
// same local SOCKS5 server, so hev-socks5-tunnel and the VPN path are the same
// as for Xray links. SSH has no UDP: DNS datagrams (port 53) are turned into
// DNS-over-TCP through the tunnel, other UDP is dropped.

import (
	"context"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"io"
	gonet "net"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
)

type sshLink struct {
	addr string
	cfg  *ssh.ClientConfig
}

func isSSH(link string) bool {
	return len(link) > 6 && strings.EqualFold(link[:6], "ssh://")
}

func b64any(s string) ([]byte, error) {
	s = strings.TrimRight(strings.TrimSpace(s), "=")
	s = strings.NewReplacer("-", "+", "_", "/").Replace(s)
	return base64.RawStdEncoding.DecodeString(s)
}

func split3(v string) []string {
	p := strings.Split(v, ",")
	if len(p) < 3 {
		return nil
	}
	return []string{strings.TrimSpace(p[0]), strings.TrimSpace(strings.Join(p[1:len(p)-1], ",")), strings.TrimSpace(p[len(p)-1])}
}

func unesc(s string) string {
	if u, err := url.PathUnescape(s); err == nil {
		return u
	}
	return s
}

func parseSSH(link string) (*sshLink, error) {
	body := strings.TrimSpace(link)[6:]
	if i := strings.Index(body, "#"); i >= 0 {
		body = body[:i]
	}
	at := strings.LastIndex(body, "@")
	if at <= 0 {
		return nil, errors.New("bad ssh link")
	}
	ui, ep := body[:at], body[at+1:]
	var host, ps string
	if strings.HasPrefix(ep, "[") {
		j := strings.Index(ep, "]")
		if j < 0 {
			return nil, errors.New("bad ssh host")
		}
		host = ep[1:j]
		ps = strings.TrimPrefix(ep[j+1:], ":")
	} else if j := strings.LastIndex(ep, ":"); j >= 0 {
		host, ps = ep[:j], ep[j+1:]
	} else {
		host = ep
	}
	port := 22
	if ps != "" {
		p, err := strconv.Atoi(ps)
		if err != nil || p < 1 || p > 65535 {
			return nil, errors.New("bad ssh port")
		}
		port = p
	}
	if host == "" {
		return nil, errors.New("bad ssh host")
	}
	f := split3(ui)
	if f == nil {
		if d, err := b64any(ui); err == nil {
			f = split3(string(d))
		}
	}
	if f == nil {
		f = []string{unesc(ui), "", ""}
	}
	user, pass := unesc(f[0]), unesc(f[1])
	if user == "" {
		return nil, errors.New("ssh user missing")
	}
	var auth []ssh.AuthMethod
	if f[2] != "" {
		if k, err := b64any(f[2]); err == nil && strings.Contains(string(k), "PRIVATE KEY") {
			if signer, err := ssh.ParsePrivateKey(k); err == nil {
				auth = append(auth, ssh.PublicKeys(signer))
			}
		}
	}
	if pass != "" {
		auth = append(auth, ssh.Password(pass), ssh.KeyboardInteractive(func(_, _ string, q []string, _ []bool) ([]string, error) {
			a := make([]string, len(q))
			for i := range a {
				a[i] = pass
			}
			return a, nil
		}))
	}
	if len(auth) == 0 {
		return nil, errors.New("ssh password or key missing")
	}
	return &sshLink{
		addr: gonet.JoinHostPort(host, strconv.Itoa(port)),
		cfg: &ssh.ClientConfig{
			User:            user,
			Auth:            auth,
			HostKeyCallback: ssh.InsecureIgnoreHostKey(), // links carry no host key (same as RdxVpn)
			Timeout:         10 * time.Second,
		},
	}, nil
}

func (l *sshLink) dial(ctx context.Context) (*ssh.Client, error) {
	var d gonet.Dialer
	c, err := d.DialContext(ctx, "tcp", l.addr)
	if err != nil {
		return nil, err
	}
	if dl, ok := ctx.Deadline(); ok {
		c.SetDeadline(dl)
	} else {
		c.SetDeadline(time.Now().Add(l.cfg.Timeout))
	}
	sc, chans, reqs, err := ssh.NewClientConn(c, l.addr, l.cfg)
	if err != nil {
		c.Close()
		return nil, err
	}
	c.SetDeadline(time.Time{})
	return ssh.NewClient(sc, chans, reqs), nil
}

// sshDialer keeps one SSH connection, sends keepalives and reconnects once
// when a channel cannot be opened on a dead connection.
type sshDialer struct {
	link   *sshLink
	mu     sync.Mutex
	cl     *ssh.Client
	closed bool
	stop   chan struct{}
}

func newSSHDialer(link string) (*sshDialer, error) {
	l, err := parseSSH(link)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	cl, err := l.dial(ctx)
	if err != nil {
		return nil, err
	}
	d := &sshDialer{link: l, cl: cl, stop: make(chan struct{})}
	go d.keepalive()
	return d, nil
}

func (d *sshDialer) client() *ssh.Client {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.cl
}

func (d *sshDialer) reconnect(old *ssh.Client) (*ssh.Client, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.closed {
		return nil, errors.New("closed")
	}
	if d.cl != old && d.cl != nil {
		return d.cl, nil // someone else already reconnected
	}
	if old != nil {
		old.Close()
	}
	ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	cl, err := d.link.dial(ctx)
	if err != nil {
		d.cl = nil
		return nil, err
	}
	d.cl = cl
	return cl, nil
}

func (d *sshDialer) Dial(addr string) (gonet.Conn, error) {
	cl := d.client()
	if cl != nil {
		if c, err := cl.Dial("tcp", addr); err == nil {
			return c, nil
		} else if _, ok := err.(*ssh.OpenChannelError); ok {
			return nil, err // server refused this target; the connection is fine
		}
	}
	cl, err := d.reconnect(cl)
	if err != nil {
		return nil, err
	}
	return cl.Dial("tcp", addr)
}

func (d *sshDialer) keepalive() {
	t := time.NewTicker(25 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-d.stop:
			return
		case <-t.C:
			cl := d.client()
			if cl == nil {
				continue
			}
			done := make(chan error, 1)
			go func() { _, _, err := cl.SendRequest("keepalive@openssh.com", true, nil); done <- err }()
			select {
			case err := <-done:
				if err != nil {
					d.reconnect(cl)
				}
			case <-time.After(15 * time.Second):
				d.reconnect(cl)
			case <-d.stop:
				return
			}
		}
	}
}

func (d *sshDialer) Close() {
	d.mu.Lock()
	if d.closed {
		d.mu.Unlock()
		return
	}
	d.closed = true
	close(d.stop)
	cl := d.cl
	d.cl = nil
	d.mu.Unlock()
	if cl != nil {
		cl.Close()
	}
}

// dnsOverTCP sends one DNS query (raw UDP payload) to dst over a TCP stream
// from dial and returns the raw answer.
func dnsOverTCP(dial func(string) (gonet.Conn, error), dst string, q []byte) ([]byte, error) {
	c, err := dial(dst)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(8 * time.Second))
	m := make([]byte, 2+len(q))
	binary.BigEndian.PutUint16(m, uint16(len(q)))
	copy(m[2:], q)
	if _, err := c.Write(m); err != nil {
		return nil, err
	}
	var l [2]byte
	if _, err := io.ReadFull(c, l[:]); err != nil {
		return nil, err
	}
	a := make([]byte, int(binary.BigEndian.Uint16(l[:])))
	if _, err := io.ReadFull(c, a); err != nil {
		return nil, err
	}
	return a, nil
}

// sshDelay: SSH handshake + one HTTP request through a direct-tcpip channel.
// The time includes the SSH handshake (SSH has no lazy connect like Xray).
func sshDelay(link string, timeout time.Duration) int {
	l, err := parseSSH(link)
	if err != nil {
		return -1
	}
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	t0 := time.Now()
	cl, err := l.dial(ctx)
	if err != nil {
		return -1
	}
	defer cl.Close()
	type r struct {
		c   gonet.Conn
		err error
	}
	ch := make(chan r, 1)
	go func() { c, err := cl.Dial("tcp", delayHost+":80"); ch <- r{c, err} }()
	select {
	case <-ctx.Done():
		return -1
	case x := <-ch:
		if x.err != nil {
			return -1
		}
		defer x.c.Close()
		dl, _ := ctx.Deadline()
		return httpProbe(ctx, x.c, dl, t0)
	}
}
