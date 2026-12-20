package rdx

// Minimal SOCKS5 server (no auth, CONNECT + UDP ASSOCIATE) on 127.0.0.1 that
// hands every connection straight to the Xray dispatcher via core.Dial /
// core.DialUDP. Replaces Xray's own inbound stack (app/proxyman/inbound +
// proxy/socks), which links in the Hysteria/QUIC server code and ~6 MB of
// native library for features this app never uses. hev-socks5-tunnel is the
// only client.

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	gonet "net"
	"strconv"
	"sync"
	"time"

	"github.com/xtls/xray-core/common"
	"github.com/xtls/xray-core/common/buf"
	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/session"
	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/features/routing"
)

type socksServer struct {
	ln     gonet.Listener
	inst   *core.Instance
	ssh    *sshDialer // set for ssh:// links instead of inst
	ctx    context.Context
	cancel context.CancelFunc
	wg     sync.WaitGroup
	mu     sync.Mutex
	conns  map[gonet.Conn]struct{}
}

func startSocks(inst *core.Instance, sd *sshDialer, port uint32) (*socksServer, error) {
	ln, err := gonet.Listen("tcp", "127.0.0.1:"+strconv.Itoa(int(port)))
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &socksServer{ln: ln, inst: inst, ssh: sd, ctx: ctx, cancel: cancel, conns: map[gonet.Conn]struct{}{}}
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
	if s.ssh != nil {
		s.ssh.Close() // also ends every open channel
	}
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

// readAddr reads ATYP + address + port.
func readAddr(r io.Reader) (net.Address, uint16, error) {
	var t [1]byte
	if _, err := io.ReadFull(r, t[:]); err != nil {
		return nil, 0, err
	}
	var a net.Address
	switch t[0] {
	case 1:
		b := make([]byte, 4)
		if _, err := io.ReadFull(r, b); err != nil {
			return nil, 0, err
		}
		a = net.IPAddress(b)
	case 4:
		b := make([]byte, 16)
		if _, err := io.ReadFull(r, b); err != nil {
			return nil, 0, err
		}
		a = net.IPAddress(b)
	case 3:
		var l [1]byte
		if _, err := io.ReadFull(r, l[:]); err != nil {
			return nil, 0, err
		}
		b := make([]byte, int(l[0]))
		if _, err := io.ReadFull(r, b); err != nil {
			return nil, 0, err
		}
		a = net.ParseAddress(string(b))
	default:
		return nil, 0, errors.New("bad atyp")
	}
	var p [2]byte
	if _, err := io.ReadFull(r, p[:]); err != nil {
		return nil, 0, err
	}
	return a, binary.BigEndian.Uint16(p[:]), nil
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
	addr, port, err := readAddr(c)
	if err != nil {
		reply(c, 8, nil, 0)
		return
	}
	switch q[1] {
	case 1: // CONNECT
		c.SetDeadline(time.Time{})
		if s.ssh != nil {
			s.sshConnect(c, gonet.JoinHostPort(addr.String(), strconv.Itoa(int(port))))
		} else {
			s.connect(c, net.TCPDestination(addr, net.Port(port)))
		}
	case 3: // UDP ASSOCIATE
		c.SetDeadline(time.Time{})
		if s.ssh != nil {
			s.sshAssociate(c)
		} else {
			s.associate(c)
		}
	default:
		reply(c, 7, nil, 0)
	}
}

func (s *socksServer) sessionCtx(c gonet.Conn) (context.Context, context.CancelFunc) {
	ctx, cancel := context.WithCancel(s.ctx)
	ctx = context.WithValue(ctx, core.XrayKey(1), s.inst) // what core.Dial does internally
	ctx = session.ContextWithInbound(ctx, &session.Inbound{Source: net.DestinationFromAddr(c.RemoteAddr()), Tag: "socks"})
	return ctx, cancel
}

func (s *socksServer) connect(c gonet.Conn, dest net.Destination) {
	ctx, cancel := s.sessionCtx(c)
	defer cancel()
	d, _ := s.inst.GetFeature(routing.DispatcherType()).(routing.Dispatcher)
	if d == nil {
		reply(c, 1, nil, 0)
		return
	}
	link, err := d.Dispatch(ctx, dest)
	if err != nil {
		reply(c, 1, nil, 0)
		return
	}
	reply(c, 0, gonet.IPv4zero, 0)
	reqDone := make(chan struct{})
	go func() {
		// client -> server; on EOF half-close upstream so the response can still arrive
		if err := buf.Copy(buf.NewReader(c), link.Writer); err != nil {
			common.Interrupt(link.Writer)
			common.Interrupt(link.Reader)
		} else {
			common.Close(link.Writer)
		}
		close(reqDone)
	}()
	if err := buf.Copy(link.Reader, buf.NewWriter(c)); err != nil {
		common.Interrupt(link.Reader)
		common.Interrupt(link.Writer)
	}
	c.Close()
	<-reqDone
}

// associate relays SOCKS5 UDP datagrams between the client (hev) and the
// dispatcher for as long as the TCP control connection stays open.
func (s *socksServer) associate(c gonet.Conn) {
	pc, err := gonet.ListenUDP("udp", &gonet.UDPAddr{IP: gonet.IPv4(127, 0, 0, 1)})
	if err != nil {
		reply(c, 1, nil, 0)
		return
	}
	defer pc.Close()
	ctx, cancel := s.sessionCtx(c)
	defer cancel()
	up, err := core.DialUDP(ctx, s.inst)
	if err != nil {
		reply(c, 1, nil, 0)
		return
	}
	defer up.Close()
	la := pc.LocalAddr().(*gonet.UDPAddr)
	reply(c, 0, la.IP, la.Port)

	var client gonet.Addr
	var cmu sync.Mutex
	// remote -> client
	go func() {
		b := make([]byte, 65536)
		for {
			n, from, err := up.ReadFrom(b[262:])
			if err != nil {
				return
			}
			ua, _ := from.(*gonet.UDPAddr)
			if ua == nil || ua.IP == nil {
				continue
			}
			var hdr []byte
			if v4 := ua.IP.To4(); v4 != nil {
				hdr = append([]byte{0, 0, 0, 1}, v4...)
			} else {
				hdr = append([]byte{0, 0, 0, 4}, ua.IP.To16()...)
			}
			hdr = binary.BigEndian.AppendUint16(hdr, uint16(ua.Port))
			start := 262 - len(hdr)
			copy(b[start:], hdr)
			cmu.Lock()
			to := client
			cmu.Unlock()
			if to != nil {
				pc.WriteTo(b[start:262+n], to)
			}
		}
	}()
	// client -> remote
	go func() {
		b := make([]byte, 65536)
		for {
			n, from, err := pc.ReadFrom(b)
			if err != nil {
				return
			}
			if n < 4 || b[2] != 0 { // fragmentation not supported
				continue
			}
			r := &sliceReader{b: b[3:n]}
			a, p, err := readAddr(r)
			if err != nil || !a.Family().IsIP() {
				continue // hev always sends IPs from the tun device
			}
			cmu.Lock()
			client = from
			cmu.Unlock()
			up.WriteTo(b[3+r.off:n], &gonet.UDPAddr{IP: a.IP(), Port: int(p)})
		}
	}()
	// Block until the control connection closes.
	io.Copy(io.Discard, c)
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
			a, p, err := readAddr(r)
			if err != nil || p != 53 || !a.Family().IsIP() {
				continue
			}
			hdr := append([]byte(nil), b[:3+r.off]...)
			q := append([]byte(nil), b[3+r.off:n]...)
			dst := gonet.JoinHostPort(a.IP().String(), "53")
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
