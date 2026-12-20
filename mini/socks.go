package mini

// Minimal SOCKS5 server (no auth, CONNECT + UDP ASSOCIATE) on 127.0.0.1 for
// hev-socks5-tunnel, SSH only: the package rdx server without the Xray
// dispatcher half. CONNECT → SSH direct-tcpip; UDP ASSOCIATE → DNS (port 53)
// as DNS-over-TCP through SSH, other datagrams dropped (SSH has no UDP).

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	gonet "net"
	"strconv"
	"sync"
	"time"
)

type socksServer struct {
	ln     gonet.Listener
	ssh    *sshDialer
	ctx    context.Context
	cancel context.CancelFunc
	wg     sync.WaitGroup
	mu     sync.Mutex
	conns  map[gonet.Conn]struct{}
}

func startSocks(sd *sshDialer, port uint32) (*socksServer, error) {
	ln, err := gonet.Listen("tcp", "127.0.0.1:"+strconv.Itoa(int(port)))
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &socksServer{ln: ln, ssh: sd, ctx: ctx, cancel: cancel, conns: map[gonet.Conn]struct{}{}}
	s.wg.Add(1)
	go s.serve()
	return s, nil
}

func (s *socksServer) track(c gonet.Conn, add bool) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if add {
		if s.conns == nil {
			return false
		}
		s.conns[c] = struct{}{}
	} else if s.conns != nil {
		delete(s.conns, c)
	}
	return true
}

func (s *socksServer) close() {
	s.cancel()
	s.ln.Close()
	s.mu.Lock()
	for c := range s.conns {
		c.Close()
	}
	s.conns = nil
	s.mu.Unlock()
	s.ssh.Close() // also ends every open channel
	s.wg.Wait()
}

func (s *socksServer) serve() {
	defer s.wg.Done()
	for {
		c, err := s.ln.Accept()
		if err != nil {
			return
		}
		if !s.track(c, true) {
			c.Close()
			return
		}
		s.wg.Add(1)
		go func() {
			defer s.wg.Done()
			defer s.track(c, false)
			defer c.Close()
			s.handle(c)
		}()
	}
}

// readAddr reads ATYP + address + port; ip is set for IPv4/IPv6, host otherwise.
func readAddr(r io.Reader) (host string, ip gonet.IP, port uint16, err error) {
	var t [1]byte
	if _, err = io.ReadFull(r, t[:]); err != nil {
		return
	}
	switch t[0] {
	case 1, 4:
		b := make([]byte, 4)
		if t[0] == 4 {
			b = make([]byte, 16)
		}
		if _, err = io.ReadFull(r, b); err != nil {
			return
		}
		ip = gonet.IP(b)
		host = ip.String()
	case 3:
		var l [1]byte
		if _, err = io.ReadFull(r, l[:]); err != nil {
			return
		}
		b := make([]byte, int(l[0]))
		if _, err = io.ReadFull(r, b); err != nil {
			return
		}
		host = string(b)
	default:
		err = errors.New("bad atyp")
		return
	}
	var p [2]byte
	if _, err = io.ReadFull(r, p[:]); err != nil {
		return
	}
	port = binary.BigEndian.Uint16(p[:])
	return
}

func reply(c gonet.Conn, code byte, ip gonet.IP, port int) {
	b := []byte{5, code, 0, 1, 0, 0, 0, 0, 0, 0}
	if v4 := ip.To4(); v4 != nil {
		copy(b[4:8], v4)
	}
	binary.BigEndian.PutUint16(b[8:], uint16(port))
	c.Write(b)
}

func (s *socksServer) handle(c gonet.Conn) {
	c.SetDeadline(time.Now().Add(15 * time.Second))
	var h [2]byte
	if _, err := io.ReadFull(c, h[:]); err != nil || h[0] != 5 {
		return
	}
	m := make([]byte, int(h[1]))
	if _, err := io.ReadFull(c, m); err != nil {
		return
	}
	if _, err := c.Write([]byte{5, 0}); err != nil {
		return
	}
	var q [3]byte
	if _, err := io.ReadFull(c, q[:]); err != nil || q[0] != 5 {
		return
	}
	host, _, port, err := readAddr(c)
	if err != nil {
		reply(c, 8, nil, 0)
		return
	}
	switch q[1] {
	case 1: // CONNECT
		c.SetDeadline(time.Time{})
		s.sshConnect(c, gonet.JoinHostPort(host, strconv.Itoa(int(port))))
	case 3: // UDP ASSOCIATE
		c.SetDeadline(time.Time{})
		s.sshAssociate(c)
	default:
		reply(c, 7, nil, 0)
	}
}

// sshConnect relays one CONNECT through an SSH direct-tcpip channel.
func (s *socksServer) sshConnect(c gonet.Conn, addr string) {
	up, err := s.ssh.Dial(addr)
	if err != nil {
		reply(c, 5, nil, 0)
		return
	}
	defer up.Close()
	if !s.track(up, true) {
		return
	}
	defer s.track(up, false)
	reply(c, 0, gonet.IPv4zero, 0)
	done := make(chan struct{})
	go func() {
		io.Copy(up, c)
		if cw, ok := up.(interface{ CloseWrite() error }); ok {
			cw.CloseWrite()
		}
		close(done)
	}()
	io.Copy(c, up)
	c.Close()
	<-done
}

// sshAssociate: SSH carries no UDP, so DNS datagrams (port 53) are answered
// with DNS-over-TCP through the tunnel; other datagrams are dropped (apps fall
// back to TCP, as QUIC does).
func (s *socksServer) sshAssociate(c gonet.Conn) {
	pc, err := gonet.ListenUDP("udp", &gonet.UDPAddr{IP: gonet.IPv4(127, 0, 0, 1)})
	if err != nil {
		reply(c, 1, nil, 0)
		return
	}
	defer pc.Close()
	la := pc.LocalAddr().(*gonet.UDPAddr)
	reply(c, 0, la.IP, la.Port)
	go func() {
		b := make([]byte, 65536)
		for {
			n, from, err := pc.ReadFrom(b)
			if err != nil {
				return
			}
			if n < 4 || b[2] != 0 {
				continue
			}
			r := &sliceReader{b: b[3:n]}
			_, ip, p, err := readAddr(r)
			if err != nil || p != 53 || ip == nil {
				continue
			}
			hdr := append([]byte(nil), b[:3+r.off]...)
			q := append([]byte(nil), b[3+r.off:n]...)
			dst := gonet.JoinHostPort(ip.String(), "53")
			go func() {
				ans, err := dnsOverTCP(s.ssh.Dial, dst, q)
				if err != nil {
					return
				}
				pc.WriteTo(append(hdr, ans...), from)
			}()
		}
	}()
	io.Copy(io.Discard, c)
}

type sliceReader struct {
	b   []byte
	off int
}

func (r *sliceReader) Read(p []byte) (int, error) {
	if r.off >= len(r.b) {
		return 0, io.EOF
	}
	n := copy(p, r.b[r.off:])
	r.off += n
	return n, nil
}
