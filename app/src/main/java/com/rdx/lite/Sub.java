package com.rdx.lite;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

/** Subscription download/parse and quick TCP ping. */
final class Sub {
    static final String URL_SUB = "https://shop.hosinrdx.ir/rdx-server.txt";

    static final class Item {
        final String link;
        String name;
        final boolean manual;
        String src; // personal subscription URL this item came from, or null
        volatile int ping = -2; // -2 not tested, -1 failed
        Item(String link, String name, boolean manual) { this.link = link; this.name = name; this.manual = manual; }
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

    static boolean v2ray(String l) {
        int i = l.indexOf("://");
        if (i <= 0) return false;
        String s = l.substring(0, i).toLowerCase();
        return s.equals("vless") || s.equals("vmess") || s.equals("trojan") || s.equals("ss");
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
            if (!v2ray(l)) continue;
            String err;
            try { err = Core.check(l); } catch (Throwable t) { err = "x"; }
            if (!err.isEmpty()) continue;
            out.add(new Item(l, name(l), manual));
        }
        return out;
    }

    static String name(String l) {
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

    static int ping(String l) {
        String[] hp = hostPort(l);
        if (hp == null || hp[0] == null) return -1;
        Socket s = new Socket();
        try {
            long t = System.nanoTime();
            s.connect(new InetSocketAddress(hp[0], Integer.parseInt(hp[1])), 4000);
            return (int) ((System.nanoTime() - t) / 1000000);
        } catch (Exception e) {
            return -1;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }
}
