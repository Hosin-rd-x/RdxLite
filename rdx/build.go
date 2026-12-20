// Package rdx turns one share link (vless/vmess/trojan/ss) into an Xray
// protobuf config, without Xray's JSON loader (infra/conf), which alone adds
// ~11 MB to the native library.
package rdx

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/url"
	"strconv"
	"strings"
	"sync"

	"github.com/xtls/xray-core/app/dispatcher"
	"github.com/xtls/xray-core/app/proxyman"
	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/protocol"
	"github.com/xtls/xray-core/common/serial"
	"github.com/xtls/xray-core/common/uuid"
	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/proxy/freedom"
	"github.com/xtls/xray-core/proxy/shadowsocks"
	"github.com/xtls/xray-core/proxy/shadowsocks_2022"
	"github.com/xtls/xray-core/proxy/trojan"
	"github.com/xtls/xray-core/proxy/vless"
	vlessout "github.com/xtls/xray-core/proxy/vless/outbound"
	"github.com/xtls/xray-core/proxy/vmess"
	vmessout "github.com/xtls/xray-core/proxy/vmess/outbound"
	"github.com/xtls/xray-core/transport/internet"
	"github.com/xtls/xray-core/transport/internet/httpupgrade"
	"github.com/xtls/xray-core/transport/internet/reality"
	"github.com/xtls/xray-core/transport/internet/tcp"
	"github.com/xtls/xray-core/transport/internet/tls"
	"github.com/xtls/xray-core/transport/internet/websocket"
	"google.golang.org/protobuf/proto"

	_ "github.com/xtls/xray-core/app/proxyman/outbound"
	_ "github.com/xtls/xray-core/transport/internet/udp"
)

// stream holds the transport/security options shared by all link kinds.
type stream struct {
	network, security          string
	sni, fp, alpn, host, path  string
	pbk, sid, spx, pqv         string
	pcs, vcn, headerType, mode string
}

func b64(s string) ([]byte, error) {
	s = strings.TrimSpace(s)
	s = strings.TrimRight(s, "=")
	if b, err := base64.RawURLEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	return base64.RawStdEncoding.DecodeString(s)
}

func addr(host string) *net.IPOrDomain {
	host = strings.TrimSuffix(strings.TrimPrefix(host, "["), "]")
	return net.NewIPOrDomain(net.ParseAddress(host))
}

func (s *stream) build(address string) (*internet.StreamConfig, error) {
	sc := &internet.StreamConfig{ProtocolName: "tcp"}
	switch strings.ToLower(s.network) {
	case "", "tcp", "raw":
		if s.headerType != "" && s.headerType != "none" {
			return nil, errors.New("tcp header " + s.headerType + " not supported")
		}
		sc.TransportSettings = append(sc.TransportSettings, &internet.TransportConfig{
			ProtocolName: "tcp", Settings: serial.ToTypedMessage(&tcp.Config{})})
	case "ws", "websocket":
		path, ed := splitEd(s.path)
		sc.ProtocolName = "websocket"
		sc.TransportSettings = append(sc.TransportSettings, &internet.TransportConfig{
			ProtocolName: "websocket", Settings: serial.ToTypedMessage(&websocket.Config{Path: path, Host: s.host, Ed: ed})})
	case "httpupgrade":
		path, ed := splitEd(s.path)
		sc.ProtocolName = "httpupgrade"
		sc.TransportSettings = append(sc.TransportSettings, &internet.TransportConfig{
			ProtocolName: "httpupgrade", Settings: serial.ToTypedMessage(&httpupgrade.Config{Path: path, Host: s.host, Ed: ed})})
	default:
		return nil, errors.New("transport " + s.network + " not supported in Lite")
	}
	fp := strings.ToLower(s.fp)
	if fp == "" {
		fp = "chrome"
	}
	var sec proto.Message
	switch strings.ToLower(s.security) {
	case "", "none":
	case "tls":
		t := &tls.Config{ServerName: s.sni, Fingerprint: fp}
		if t.ServerName == "" {
			if s.host != "" {
				t.ServerName = s.host
			} else if net.ParseAddress(address).Family().IsDomain() {
				t.ServerName = address
			}
		}
		if s.alpn != "" {
			for _, a := range strings.Split(s.alpn, ",") {
				if a = strings.TrimSpace(a); a != "" {
					t.NextProtocol = append(t.NextProtocol, a)
				}
			}
		}
		if tls.GetFingerprint(fp) == nil {
			t.Fingerprint = "chrome"
		}
		for _, v := range strings.Split(s.pcs, ",") {
			if v = strings.TrimSpace(v); v != "" {
				h, err := hex.DecodeString(strings.ReplaceAll(v, ":", ""))
				if err != nil || len(h) != 32 {
					return nil, errors.New("bad pcs")
				}
				t.PinnedPeerCertSha256 = append(t.PinnedPeerCertSha256, h)
			}
		}
		for _, v := range strings.Split(s.vcn, ",") {
			if v = strings.TrimSpace(v); v != "" {
				t.VerifyPeerCertByName = append(t.VerifyPeerCertByName, v)
			}
		}
		sec = t
	case "reality":
		if sc.ProtocolName != "tcp" {
			return nil, errors.New("reality needs tcp")
		}
		if tls.GetFingerprint(fp) == nil {
			fp = "chrome"
		}
		pk, err := b64(s.pbk)
		if err != nil || len(pk) != 32 {
			return nil, errors.New("bad reality pbk")
		}
		if len(s.sid) > 16 {
			return nil, errors.New("bad reality sid")
		}
		sid := make([]byte, 8)
		if _, err := hex.Decode(sid, []byte(s.sid)); err != nil {
			return nil, errors.New("bad reality sid")
		}
		r := &reality.Config{Fingerprint: fp, ServerName: s.sni, PublicKey: pk, ShortId: sid, SpiderY: make([]int64, 10)}
		spx := s.spx
		if spx == "" || spx[0] != '/' {
			spx = "/"
		}
		r.SpiderX = spx
		if s.pqv != "" {
			if v, err := b64(s.pqv); err == nil && len(v) == 1952 {
				r.Mldsa65Verify = v
			}
		}
		sec = r
	default:
		return nil, errors.New("security " + s.security + " not supported")
	}
	if sec != nil {
		tm := serial.ToTypedMessage(sec)
		sc.SecuritySettings = append(sc.SecuritySettings, tm)
		sc.SecurityType = tm.Type
	}
	return sc, nil
}

func splitEd(path string) (string, uint32) {
	if path == "" {
		path = "/"
	}
	u, err := url.Parse(path)
	if err != nil {
		return path, 0
	}
	q := u.Query()
	if q.Get("ed") == "" {
		return path, 0
	}
	ed, _ := strconv.Atoi(q.Get("ed"))
	q.Del("ed")
	u.RawQuery = q.Encode()
	return u.String(), uint32(ed)
}

func port(p string) (uint32, error) {
	n, err := strconv.Atoi(p)
	if err != nil || n <= 0 || n > 65535 {
		return 0, errors.New("bad port")
	}
	return uint32(n), nil
}

func streamFromQuery(q url.Values) *stream {
	return &stream{
		network: q.Get("type"), security: q.Get("security"), sni: q.Get("sni"),
		fp: q.Get("fp"), alpn: q.Get("alpn"), host: q.Get("host"), path: q.Get("path"),
		pbk: q.Get("pbk"), sid: q.Get("sid"), spx: q.Get("spx"), pqv: q.Get("pqv"),
		pcs: q.Get("pcs"), vcn: q.Get("vcn"), headerType: q.Get("headerType"), mode: q.Get("mode"),
	}
}

// Outbound builds the proxy settings and stream settings for one link.
func Outbound(link string) (proto.Message, *internet.StreamConfig, error) {
	link = strings.TrimSpace(link)
	i := strings.Index(link, "://")
	if i < 0 {
		return nil, nil, errors.New("not a link")
	}
	switch strings.ToLower(link[:i]) {
	case "vless":
		return parseVless(link)
	case "trojan":
		return parseTrojan(link)
	case "vmess":
		return parseVmess(link[i+3:])
	case "ss":
		return parseSS(link)
	}
	return nil, nil, errors.New("unsupported scheme")
}

func parseVless(link string) (proto.Message, *internet.StreamConfig, error) {
	u, err := url.Parse(link)
	if err != nil {
		return nil, nil, err
	}
	p, err := port(u.Port())
	if err != nil {
		return nil, nil, err
	}
	id, err := uuid.ParseString(u.User.Username())
	if err != nil {
		return nil, nil, err
	}
	q := u.Query()
	enc := q.Get("encryption")
	if enc == "" {
		enc = "none"
	}
	if enc != "none" {
		return nil, nil, errors.New("vless encryption not supported in Lite")
	}
	flow := q.Get("flow")
	switch flow {
	case "", vless.XRV, vless.XRV + "-udp443":
	default:
		return nil, nil, errors.New("flow not supported")
	}
	st := streamFromQuery(q)
	sc, err := st.build(u.Hostname())
	if err != nil {
		return nil, nil, err
	}
	if sc.SecurityType == "" && !privateHost(u.Hostname()) {
		return nil, nil, errors.New("vless without tls")
	}
	acc := &vless.Account{Id: id.String(), Flow: flow, Encryption: "none"}
	return &vlessout.Config{Vnext: &protocol.ServerEndpoint{Address: addr(u.Hostname()), Port: p,
		User: &protocol.User{Account: serial.ToTypedMessage(acc)}}}, sc, nil
}

func privateHost(h string) bool {
	a := net.ParseAddress(h)
	if !a.Family().IsIP() {
		return false
	}
	ip := a.IP()
	return ip.IsPrivate() || ip.IsLoopback()
}

func parseTrojan(link string) (proto.Message, *internet.StreamConfig, error) {
	u, err := url.Parse(link)
	if err != nil {
		return nil, nil, err
	}
	p, err := port(u.Port())
	if err != nil {
		return nil, nil, err
	}
	q := u.Query()
	st := streamFromQuery(q)
	if st.security == "" {
		st.security = "tls"
	}
	sc, err := st.build(u.Hostname())
	if err != nil {
		return nil, nil, err
	}
	pass := u.User.Username()
	if pass == "" {
		return nil, nil, errors.New("empty password")
	}
	return &trojan.ClientConfig{Server: &protocol.ServerEndpoint{Address: addr(u.Hostname()), Port: p,
		User: &protocol.User{Account: serial.ToTypedMessage(&trojan.Account{Password: pass})}}}, sc, nil
}

func parseVmess(body string) (proto.Message, *internet.StreamConfig, error) {
	if j := strings.Index(body, "#"); j >= 0 {
		body = body[:j]
	}
	raw, err := b64(body)
	if err != nil {
		return nil, nil, err
	}
	var m map[string]any
	if err := json.Unmarshal(raw, &m); err != nil {
		return nil, nil, err
	}
	get := func(k string) string {
		switch v := m[k].(type) {
		case string:
			return v
		case float64:
			return strconv.Itoa(int(v))
		}
		return ""
	}
	p, err := port(get("port"))
	if err != nil {
		return nil, nil, err
	}
	id, err := uuid.ParseString(get("id"))
	if err != nil {
		return nil, nil, err
	}
	st := &stream{network: get("net"), security: get("tls"), sni: get("sni"), fp: get("fp"),
		alpn: get("alpn"), host: get("host"), path: get("path"), headerType: get("type")}
	if st.network == "tcp" || st.network == "" {
		if st.headerType == "none" {
			st.headerType = ""
		}
	} else {
		st.headerType = ""
	}
	sc, err := st.build(get("add"))
	if err != nil {
		return nil, nil, err
	}
	stype := protocol.SecurityType_AUTO
	switch strings.ToLower(get("scy")) {
	case "aes-128-gcm":
		stype = protocol.SecurityType_AES128_GCM
	case "chacha20-poly1305":
		stype = protocol.SecurityType_CHACHA20_POLY1305
	}
	acc := &vmess.Account{Id: id.String(), SecuritySettings: &protocol.SecurityConfig{Type: stype}}
	return &vmessout.Config{Receiver: &protocol.ServerEndpoint{Address: addr(get("add")), Port: p,
		User: &protocol.User{Account: serial.ToTypedMessage(acc)}}}, sc, nil
}

func parseSS(link string) (proto.Message, *internet.StreamConfig, error) {
	body := link[5:]
	if j := strings.Index(body, "#"); j >= 0 {
		body = body[:j]
	}
	if j := strings.Index(body, "?"); j >= 0 {
		if strings.Contains(body[j:], "plugin=") {
			return nil, nil, errors.New("ss plugin not supported")
		}
		body = body[:j]
	}
	body = strings.TrimSuffix(body, "/")
	var userinfo, hostport string
	if at := strings.LastIndex(body, "@"); at >= 0 {
		userinfo, hostport = body[:at], body[at+1:]
		if dec, err := b64(userinfo); err == nil && strings.Contains(string(dec), ":") {
			userinfo = string(dec)
		} else if un, err := url.PathUnescape(userinfo); err == nil {
			userinfo = un
		}
	} else {
		dec, err := b64(body)
		if err != nil {
			return nil, nil, err
		}
		s := string(dec)
		at := strings.LastIndex(s, "@")
		if at < 0 {
			return nil, nil, errors.New("bad ss link")
		}
		userinfo, hostport = s[:at], s[at+1:]
	}
	c := strings.Index(userinfo, ":")
	if c < 0 {
		return nil, nil, errors.New("bad ss userinfo")
	}
	method, pass := strings.ToLower(userinfo[:c]), userinfo[c+1:]
	host, ps, err := net.SplitHostPort(hostport)
	if err != nil {
		return nil, nil, err
	}
	p, err := port(ps)
	if err != nil {
		return nil, nil, err
	}
	sc := &internet.StreamConfig{ProtocolName: "tcp"}
	if _, err := shadowsocks_2022.GetCipherMethod(method); err == nil {
		return &shadowsocks_2022.ClientConfig{Address: addr(host), Port: p, Method: method, Key: pass}, sc, nil
	}
	var ct shadowsocks.CipherType
	switch method {
	case "aes-128-gcm":
		ct = shadowsocks.CipherType_AES_128_GCM
	case "aes-256-gcm":
		ct = shadowsocks.CipherType_AES_256_GCM
	case "chacha20-poly1305", "chacha20-ietf-poly1305":
		ct = shadowsocks.CipherType_CHACHA20_POLY1305
	case "xchacha20-poly1305", "xchacha20-ietf-poly1305":
		ct = shadowsocks.CipherType_XCHACHA20_POLY1305
	default:
		return nil, nil, errors.New("ss method " + method + " not supported")
	}
	return &shadowsocks.ClientConfig{Server: &protocol.ServerEndpoint{Address: addr(host), Port: p,
		User: &protocol.User{Account: serial.ToTypedMessage(&shadowsocks.Account{Password: pass, CipherType: ct})}}}, sc, nil
}

// Config builds the Xray config: no inbounds (our own SOCKS5 server in
// socks.go feeds the dispatcher), the link's proxy outbound first (default).
// socksPort is unused here and kept for API compatibility.
func Config(link string, socksPort uint32) (*core.Config, error) {
	ob, sc, err := Outbound(link)
	if err != nil {
		return nil, err
	}
	return &core.Config{
		App: []*serial.TypedMessage{
			serial.ToTypedMessage(&dispatcher.Config{}),
			serial.ToTypedMessage(&proxyman.OutboundConfig{}),
		},
		Outbound: []*core.OutboundHandlerConfig{
			{Tag: "proxy", SenderSettings: serial.ToTypedMessage(&proxyman.SenderConfig{StreamSettings: sc}), ProxySettings: serial.ToTypedMessage(ob)},
			{Tag: "direct", ProxySettings: serial.ToTypedMessage(&freedom.Config{})},
		},
	}, nil
}

var (
	mu   sync.Mutex
	inst *core.Instance
	srv  *socksServer
)

// Check validates a link without starting anything (no network for ssh).
func Check(link string) error {
	if isSSH(link) {
		_, err := parseSSH(link)
		return err
	}
	_, err := Config(link, 0)
	return err
}

// Start runs a new instance plus the local SOCKS5 server, stopping any previous one.
func Start(link string, socksPort uint32) error {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	if isSSH(link) {
		d, err := newSSHDialer(link)
		if err != nil {
			return err
		}
		s, err := startSocks(nil, d, socksPort)
		if err != nil {
			d.Close()
			return err
		}
		srv = s
		return nil
	}
	cfg, err := Config(link, socksPort)
	if err != nil {
		return err
	}
	in, err := core.New(cfg)
	if err != nil {
		return err
	}
	if err := in.Start(); err != nil {
		in.Close()
		return err
	}
	s, err := startSocks(in, nil, socksPort)
	if err != nil {
		in.Close()
		return err
	}
	inst, srv = in, s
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
	if inst != nil {
		inst.Close()
		inst = nil
	}
}
