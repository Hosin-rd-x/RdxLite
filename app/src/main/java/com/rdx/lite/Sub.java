package com.rdx.lite;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** Subscription download/parse, check cache and the shared delay-test pool. */
final class Sub {
    static final String URL_SUB = "https://shop.hosinrdx.ir/rdx-server.txt";

    /** Last real delay per link: absent = not tested, 0 = testing, -1 = failed, >0 = ms. */
    static final Map<String, Integer> DELAYS = new ConcurrentHashMap<String, Integer>();

    /** Delay tests: at most 4 at once (weak phones), daemon threads, low priority. */
    static final ExecutorService TEST = Executors.newFixedThreadPool(4, new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "rdx-test");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        }
    });

    private static final Map<String, Boolean> CHECKED = new HashMap<String, Boolean>();

    /** Core.check with a cache: a link is only built once per process. */
    static boolean ok(String l) {
        synchronized (CHECKED) {
            Boolean b = CHECKED.get(l);
            if (b != null) return b;
        }
        boolean r;
        if (IkeLink.isIke(l)) r = IkeLink.parse(l) != null; // checked in Java, Android's own IKEv2 client runs it
        else try { r = Core.check(l).isEmpty(); } catch (Throwable t) { r = false; }
        synchronized (CHECKED) { CHECKED.put(l, r); }
        return r;
    }

    static final int XRAY = 0, SSH = 1, IKE = 2;

    static int kind(String l) {
        if (IkeLink.isIke(l)) return IKE;
        if (l.regionMatches(true, 0, "ssh://", 0, 6)) return SSH;
        return XRAY;
    }

    static final class Item {
        final String link;
        String name;
        final boolean manual;
        final int kind;
        String src; // personal subscription URL this item came from, or null
        Item(String link, String name, boolean manual) { this.link = link; this.name = name; this.manual = manual; this.kind = kind(link); }
    }

    static String fetch() throws Exception { return fetch(URL_SUB); }

    static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "RdxLite");
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            try {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    o.write(b, 0, n);
                    if (o.size() > (2 << 20)) break; // a subscription is never this big
                }
                return o.toString("UTF-8");
            } finally {
                in.close();
            }
        } finally {
            c.disconnect();
        }
    }

    /** Line kinds this app can run: Xray (vless, vmess, trojan, ss), SSH, and IKEv2 (zedsecure:// ikev2). */
    static boolean supported(String l) {
        int i = l.indexOf("://");
        if (i <= 0) return false;
        String s = l.substring(0, i).toLowerCase();
        return s.equals("vless") || s.equals("vmess") || s.equals("trojan") || s.equals("ss") || s.equals("ssh") || s.equals("zedsecure");
    }

    static List<Item> parse(String text, boolean manual) {
        List<Item> out = new ArrayList<Item>();
        if (text == null) return out;
        text = text.trim();
        if (!text.contains("://")) {
            try { text = new String(Base64.decode(text, Base64.DEFAULT), "UTF-8"); } catch (Exception ignored) { }
        }
        for (String raw : text.split("\\r?\\n")) {
            String l = raw.trim();
            if (!supported(l)) continue;
            if (!ok(l)) continue;
            out.add(new Item(l, name(l), manual));
        }
        return out;
    }

    static String name(String l) {
        if (IkeLink.isIke(l)) {
            IkeLink.Profile p = IkeLink.parse(l);
            return p != null ? p.name : "IKEv2";
        }
        if (l.startsWith("vmess://")) {
            try {
                String b = l.substring(8);
                int h = b.indexOf('#');
                if (h >= 0) b = b.substring(0, h);
                JSONObject j = new JSONObject(new String(Base64.decode(b, Base64.DEFAULT | Base64.URL_SAFE), "UTF-8"));
                String ps = j.optString("ps", "");
                if (!ps.isEmpty()) return ps;
            } catch (Exception ignored) { }
        }
        int h = l.lastIndexOf('#');
        if (h >= 0 && h < l.length() - 1) {
            try { return URLDecoder.decode(l.substring(h + 1).replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return l.substring(h + 1); }
        }
        return hostPort(l) == null ? l.substring(0, Math.min(30, l.length())) : hostPort(l)[0];
    }

    /** {host, port} or null. */
    static String[] hostPort(String l) {
        try {
            if (l.startsWith("vmess://")) {
                String b = l.substring(8);
                int h = b.indexOf('#');
                if (h >= 0) b = b.substring(0, h);
                JSONObject j = new JSONObject(new String(Base64.decode(b, Base64.DEFAULT | Base64.URL_SAFE), "UTF-8"));
                return new String[]{j.getString("add"), j.optString("port")};
            }
            String body = l.substring(l.indexOf("://") + 3);
            int h = body.indexOf('#');
            if (h >= 0) body = body.substring(0, h);
            int q = body.indexOf('?');
            if (q >= 0) body = body.substring(0, q);
            if (body.endsWith("/")) body = body.substring(0, body.length() - 1);
            int at = body.lastIndexOf('@');
            if (at < 0) {
                body = new String(Base64.decode(body, Base64.DEFAULT | Base64.URL_SAFE), "UTF-8");
                at = body.lastIndexOf('@');
            }
            String hp = body.substring(at + 1);
            URI u = new URI("x://" + hp);
            return new String[]{u.getHost(), String.valueOf(u.getPort())};
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Auto-select probe (blocking): Xray real delay (RDX VPN's method), SSH a full
     * handshake so a server that refuses us is never picked. The number stored and
     * returned for SSH is RDX VPN's TCP ping, so list and auto agree. Updates DELAYS.
     */
    static int delay(String l, int timeoutMs) {
        int d;
        try { d = Core.delay(l, timeoutMs); } catch (Throwable t) { d = -1; }
        if (d > 0 && kind(l) == SSH) {
            String[] hp = hostPort(l);
            int tcp = hp == null ? -1 : Ping.tcp(hp[0], Ping.parsePort(hp[1]), 2500);
            if (tcp > 0) d = tcp;
        }
        DELAYS.put(l, d > 0 ? d : -1);
        if (d > 0) Ping.APPROX.remove(l);
        return d;
    }
}
