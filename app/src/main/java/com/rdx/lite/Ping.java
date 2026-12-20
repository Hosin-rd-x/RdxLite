package com.rdx.lite;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Pings exactly the way RDX VPN 3.8.27 does (PingService.measureAny):
 * Xray = real delay through the core (two HTTPS generate_204 on one connection, min);
 * SSH = TCP connect to its server; IKEv2 = the IKE daemon's own answer to IKE_SA_INIT
 * on UDP 500. When the exact probe gets nothing but the host answers TCP, the number
 * is an estimate and is marked so ("~"), like RDX VPN. -1 = nothing answered.
 */
final class Ping {
    private Ping() { }

    static final String HOST = "www.gstatic.com";
    /** Links whose last value is only an estimate. */
    static final Map<String, Boolean> APPROX = new ConcurrentHashMap<String, Boolean>();

    private static final int[] APPROX_PORTS = {443, 80, 22, 8443, 2053};

    /** List ping for any line; updates Sub.DELAYS and APPROX. Blocking. */
    static int measure(String link) {
        int ms = -1;
        boolean approx = false;
        try {
            int k = Sub.kind(link);
            if (k == Sub.IKE) {
                IkeLink.Profile p = IkeLink.parse(link);
                String h = p == null ? null : p.server;
                ms = ike(h, 500, 1500);
                if (ms <= 0) { ms = approxHost(h, 443); approx = ms > 0; }
            } else {
                String[] hp = Sub.hostPort(link);
                String h = hp == null ? null : hp[0];
                int port = hp == null ? -1 : parsePort(hp[1]);
                if (k == Sub.SSH) {
                    ms = tcp(h, port, 2500);
                    if (ms <= 0) { ms = approxHost(h, -1); approx = ms > 0; }
                } else {
                    ms = real(link, h, port);
                    if (ms <= 0) { ms = approxHost(h, port); approx = ms > 0; }
                }
            }
        } catch (Throwable t) {
            ms = -1;
        }
        Sub.DELAYS.put(link, ms > 0 ? ms : -1);
        if (ms > 0 && approx) APPROX.put(link, true); else APPROX.remove(link);
        return ms;
    }

    /** Real delay through Xray: TCP precheck, then the core probe; one retry after a quick failure. */
    static int real(String link, String host, int port) {
        if (host != null && port > 0 && tcp(host, port, 2500) < 0) return -1;
        long t0 = System.currentTimeMillis();
        int d;
        try { d = Core.delay(link, 8000); } catch (Throwable t) { d = -1; }
        if (d > 0 || System.currentTimeMillis() - t0 > 3000) return d;
        try { d = Core.delay(link, 8000); } catch (Throwable t) { d = -1; }
        return d;
    }

    static int parsePort(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return -1; }
    }

    /** TCP connect time; the DNS lookup is outside the timed window (as RDX VPN). */
    static int tcp(String host, int port, int timeoutMs) {
        if (host == null || host.isEmpty() || port <= 0 || port > 65535) return -1;
        InetAddress a;
        try { a = InetAddress.getByName(host); } catch (Exception e) { return -1; }
        Socket s = new Socket();
        long t0 = System.nanoTime();
        try {
            s.connect(new InetSocketAddress(a, port), timeoutMs);
            return (int) Math.max(1, (System.nanoTime() - t0) / 1000000L);
        } catch (Exception e) {
            return -1;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    /** Rough distance to a host: the given port first, then common open ports. */
    static int approxHost(String host, int preferred) {
        if (host == null || host.isEmpty()) return -1;
        if (preferred > 0) {
            int ms = tcp(host, preferred, 1800);
            if (ms > 0) return ms;
        }
        for (int p : APPROX_PORTS) {
            if (p == preferred) continue;
            int ms = tcp(host, p, 1800);
            if (ms > 0) return ms;
        }
        return -1;
    }

    /** IKE_SA_INIT round trip on UDP: two tries, each waiting timeoutMs. */
    static int ike(String host, int port, int timeoutMs) {
        if (host == null || host.isEmpty()) return -1;
        InetAddress a;
        try { a = InetAddress.getByName(host); } catch (Exception e) { return -1; }
        SecureRandom rnd = new SecureRandom();
        DatagramSocket s = null;
        try {
            s = new DatagramSocket();
            s.setSoTimeout(Math.max(300, Math.min(timeoutMs, 10000)));
            byte[] buf = new byte[4096];
            for (int i = 0; i < 2; i++) {
                byte[] spi = new byte[8];
                rnd.nextBytes(spi);
                byte[] pkt = saInit(spi, rnd);
                long t0 = System.nanoTime();
                s.send(new DatagramPacket(pkt, pkt.length, new InetSocketAddress(a, port)));
                long end = t0 + timeoutMs * 1000000L;
                while (System.nanoTime() < end) {
                    DatagramPacket r = new DatagramPacket(buf, buf.length);
                    try { s.receive(r); } catch (Exception e) { break; }
                    if (r.getLength() >= 28 && Arrays.equals(Arrays.copyOfRange(buf, 0, 8), spi) && buf[18] == 34) {
                        return (int) Math.max(1, (System.nanoTime() - t0) / 1000000L);
                    }
                }
            }
        } catch (Exception e) {
            return -1;
        } finally {
            if (s != null) s.close();
        }
        return -1;
    }

    /** IKE_SA_INIT: SA (AES-CBC-256, PRF-HMAC-SHA2-256, HMAC-SHA2-256-128, MODP-2048), KE, Nonce. Same bytes as RDX VPN. */
    static byte[] saInit(byte[] spi, SecureRandom rnd) {
        byte[] keyLen = ByteBuffer.allocate(4).putShort((short) 0x800e).putShort((short) 256).array();
        byte[] tr = cat(cat(transform(false, 1, 12, keyLen), transform(false, 2, 5, new byte[0])),
                cat(transform(false, 3, 12, new byte[0]), transform(true, 4, 14, new byte[0])));
        byte[] prop = ByteBuffer.allocate(8 + tr.length).put((byte) 0).put((byte) 0).putShort((short) (8 + tr.length))
                .put((byte) 1).put((byte) 1).put((byte) 0).put((byte) 4).put(tr).array();
        byte[] sa = ByteBuffer.allocate(4 + prop.length).put((byte) 34).put((byte) 0).putShort((short) (4 + prop.length)).put(prop).array();
        byte[] keData = new byte[256];
        rnd.nextBytes(keData);
        byte[] ke = ByteBuffer.allocate(8 + 256).put((byte) 40).put((byte) 0).putShort((short) (8 + 256))
                .putShort((short) 14).putShort((short) 0).put(keData).array();
        byte[] nonceData = new byte[32];
        rnd.nextBytes(nonceData);
        byte[] nonce = ByteBuffer.allocate(4 + 32).put((byte) 0).put((byte) 0).putShort((short) 36).put(nonceData).array();
        byte[] body = cat(cat(sa, ke), nonce);
        byte[] head = ByteBuffer.allocate(28).put(spi).put(new byte[8])
                .put((byte) 33).put((byte) 0x20).put((byte) 34).put((byte) 0x08)
                .putInt(0).putInt(28 + body.length).array();
        return cat(head, body);
    }

    private static byte[] transform(boolean last, int type, int id, byte[] attr) {
        return ByteBuffer.allocate(8 + attr.length).put((byte) (last ? 0 : 3)).put((byte) 0)
                .putShort((short) (8 + attr.length)).put((byte) type).put((byte) 0).putShort((short) id).put(attr).array();
    }

    private static byte[] cat(byte[] a, byte[] b) {
        byte[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    // ---------- through the live connection (home card) ----------

    /** Exit info of the live connection: ping ms (-1 = no answer), IP, city, country code. */
    static final class Exit {
        int ms = -1;
        String ip = "", city = "", cc = "";
    }

    /**
     * Ping and exit location of the connection that is up. socksPort > 0 sends both
     * through our own core (this app is outside its own tunnel); 0 goes direct, which
     * for IKEv2 is Android's own VPN.
     */
    static Exit exit(int socksPort, boolean geo) {
        Exit e = new Exit();
        Socket s = null;
        try {
            s = open(HOST, socksPort, 8000);
            long t0 = System.nanoTime();
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            int best = -1;
            for (int i = 0; i < 2; i++) {
                if (i == 1) t0 = System.nanoTime();
                out.write(("GET /generate_204 HTTP/1.1\r\nHost: " + HOST + "\r\nUser-Agent: RdxLite\r\n\r\n").getBytes("US-ASCII"));
                out.flush();
                int[] st = new int[1];
                boolean keep = readResp(in, st, null);
                if (st[0] != 204 && st[0] != 200) break;
                int ms = (int) Math.max(1, (System.nanoTime() - t0) / 1000000L);
                if (best < 0 || ms < best) best = ms;
                if (!keep) break;
            }
            e.ms = best;
        } catch (Exception ignored) {
        } finally {
            try { if (s != null) s.close(); } catch (Exception ignored) { }
        }
        if (!geo) return e;
        // where the traffic exits (same service RDX VPN asks first)
        try {
            s = open("ipwho.is", socksPort, 8000);
            s.getOutputStream().write("GET / HTTP/1.1\r\nHost: ipwho.is\r\nUser-Agent: RdxLite\r\nConnection: close\r\n\r\n".getBytes("US-ASCII"));
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            int[] st = new int[1];
            readResp(s.getInputStream(), st, body);
            if (st[0] == 200) {
                JSONObject j = new JSONObject(body.toString("UTF-8"));
                if (j.optBoolean("success", true)) {
                    e.ip = j.optString("ip", "");
                    e.city = j.optString("city", "");
                    e.cc = j.optString("country_code", "").toUpperCase();
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (s != null) s.close(); } catch (Exception ignored) { }
        }
        return e;
    }

    /** TLS socket to host:443, through our SOCKS5 port (domain sent to the proxy) or direct. */
    private static Socket open(String host, int socksPort, int timeoutMs) throws Exception {
        Socket raw = new Socket();
        raw.setSoTimeout(timeoutMs);
        if (socksPort > 0) {
            raw.connect(new InetSocketAddress("127.0.0.1", socksPort), timeoutMs);
            OutputStream o = raw.getOutputStream();
            InputStream i = raw.getInputStream();
            o.write(new byte[]{5, 1, 0});
            o.flush();
            byte[] r = new byte[2];
            readFully(i, r);
            if (r[0] != 5 || r[1] != 0) throw new Exception("socks auth");
            byte[] h = host.getBytes("US-ASCII");
            ByteBuffer req = ByteBuffer.allocate(7 + h.length).put((byte) 5).put((byte) 1).put((byte) 0).put((byte) 3)
                    .put((byte) h.length).put(h).putShort((short) 443);
            o.write(req.array());
            o.flush();
            byte[] rep = new byte[4];
            readFully(i, rep);
            if (rep[1] != 0) throw new Exception("socks connect " + rep[1]);
            int skip = rep[3] == 1 ? 6 : rep[3] == 4 ? 18 : -1;
            if (skip < 0) { int n = i.read(); skip = n + 2; }
            readFully(i, new byte[skip]);
        } else {
            raw.connect(new InetSocketAddress(InetAddress.getByName(host), 443), timeoutMs);
        }
        SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, 443, true);
        s.setSoTimeout(timeoutMs);
        s.startHandshake();
        return s;
    }

    private static void readFully(InputStream in, byte[] b) throws Exception {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new Exception("eof");
            off += n;
        }
    }

    private static String line(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new Exception("line");
        }
        if (c < 0 && sb.length() == 0) throw new Exception("eof");
        return sb.toString();
    }

    /** Reads one HTTP/1.1 response; status into st[0], body into body (if given). Returns keep-alive. */
    private static boolean readResp(InputStream in, int[] st, ByteArrayOutputStream body) throws Exception {
        String[] f = line(in).split(" ");
        st[0] = f.length > 1 && f[0].startsWith("HTTP/1.") ? parsePort(f[1]) : -1;
        int len = -1;
        boolean chunked = false, keep = true;
        String h;
        while (!(h = line(in)).isEmpty()) {
            int c = h.indexOf(':');
            if (c < 0) continue;
            String k = h.substring(0, c).trim().toLowerCase(), v = h.substring(c + 1).trim().toLowerCase();
            if (k.equals("content-length")) len = parsePort(v);
            else if (k.equals("transfer-encoding") && v.contains("chunked")) chunked = true;
            else if (k.equals("connection") && v.equals("close")) keep = false;
        }
        if (st[0] == 204 || st[0] == 304) return keep;
        if (chunked) {
            while (true) {
                String sz = line(in);
                int semi = sz.indexOf(';');
                int n = Integer.parseInt((semi >= 0 ? sz.substring(0, semi) : sz).trim(), 16);
                if (n == 0) { line(in); return keep; }
                byte[] b = new byte[n];
                readFully(in, b);
                if (body != null && body.size() < 65536) body.write(b);
                line(in);
            }
        }
        if (len >= 0) {
            byte[] b = new byte[Math.min(len, 65536)];
            readFully(in, b);
            if (body != null) body.write(b);
            return keep && len <= 65536;
        }
        if (body != null) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0 && body.size() < 65536) body.write(b, 0, n);
        }
        return false;
    }
}
