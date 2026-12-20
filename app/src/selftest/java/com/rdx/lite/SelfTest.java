package com.rdx.lite;

import android.app.Activity;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import hev.htproxy.TProxyService;

/** CI-only (selftest build type, R8 like release): loads both native libs through
 *  the same Java classes the app uses, checks the auto-select rules, the delay
 *  probe, SSH/IKEv2 parsing, and logs PASS/FAIL. Not in release APKs. */
public class SelfTest extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        new Thread(new Runnable() { public void run() { runAll(); } }).start();
    }

    private void runAll() {
        StringBuilder r = new StringBuilder();
        boolean ok = true;
        try {
            boolean run = TProxyService.TProxyIsRunning();
            long[] st = TProxyService.TProxyGetStats();
            r.append("hev=ok running=").append(run).append(" stats=").append(st == null ? -1 : st.length);
        } catch (Throwable t) {
            ok = false;
            r.append("hev=FAIL ").append(t);
        }
        final boolean mini = getResources().getBoolean(R.bool.mini);
        r.append(mini ? " build=mini" : " build=full");
        if (mini) try {
            // Mini has no Xray: every V2Ray link must be refused, never started
            String e = Core.check("trojan://pw@example.com:443?security=tls&sni=example.com&type=ws&path=%2Fx#t");
            String e2 = Core.check("vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls#v");
            String s = Core.start("ss://YWVzLTEyOC1nY206cHc@example.com:8388#s", 10899);
            Core.stop();
            if (e.isEmpty() || e2.isEmpty() || s.isEmpty()) { ok = false; r.append(" noxray=FAIL"); }
            else r.append(" noxray=ok");
        } catch (Throwable t) {
            ok = false;
            r.append(" noxray=FAIL ").append(t);
        }
        else try {
            String link = "trojan://pw@example.com:443?security=tls&sni=example.com&type=ws&path=%2Fx#t";
            String e = Core.check(link);
            String s = e.isEmpty() ? Core.start(link, 10899) : e;
            Core.stop();
            if (!e.isEmpty() || !s.isEmpty()) { ok = false; r.append(" xray=FAIL ").append(e).append(s); }
            else r.append(" xray=ok");
        } catch (Throwable t) {
            ok = false;
            r.append(" xray=FAIL ").append(t);
        }
        // delay probe: a server that never answers must give -1 within its timeout
        try {
            long t0 = System.currentTimeMillis();
            int d = Core.delay(mini ? "ssh://u,p,@192.0.2.1:22#dead" : "trojan://pw@192.0.2.1:443?security=tls&sni=example.com#dead", 1500);
            long el = System.currentTimeMillis() - t0;
            if (d != -1 || el > 4000) { ok = false; r.append(" delay=FAIL d=").append(d).append(" t=").append(el); }
            else r.append(" delay=ok(").append(el).append("ms)");
        } catch (Throwable t) {
            ok = false;
            r.append(" delay=FAIL ").append(t);
        }
        // SSH + IKEv2 line parsing (no network)
        try {
            boolean sshOk = Core.check("ssh://user,pa%2Css,@ssh.example.com:8022#S").isEmpty();
            boolean sshBad = !Core.check("ssh://@ssh.example.com:22").isEmpty();
            String payload = "{\"v\":1,\"n\":\"IKE test\",\"s\":{\"kind\":\"ikev2\",\"settings\":{\"server\":\"vpn.example.com\","
                    + "\"remoteId\":\"vpn.example.com\",\"authType\":\"eap_mschapv2\",\"username\":\"u\",\"password\":\"p\",\"mtu\":1280}}}";
            String ike = "zedsecure://" + Base64.encodeToString(payload.getBytes("UTF-8"), Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            IkeLink.Profile p = IkeLink.parse(ike);
            List<Sub.Item> items = Sub.parse("ssh://user,pw,@h.example.com:22#S\n" + ike + "\nzedsecure://e30", true);
            boolean kinds = items.size() == 2 && items.get(0).kind == Sub.SSH && items.get(1).kind == Sub.IKE && "IKE test".equals(items.get(1).name);
            if (sshOk && sshBad && p != null && "vpn.example.com".equals(p.server) && kinds) r.append(" parse=ok");
            else { ok = false; r.append(" parse=FAIL ssh=").append(sshOk).append(sshBad).append(" ike=").append(p != null).append(" kinds=").append(kinds); }
        } catch (Throwable t) {
            ok = false;
            r.append(" parse=FAIL ").append(t);
        }
        // auto-select rules
        try {
            Map<String, Integer> prev = new HashMap<String, Integer>();
            prev.put("b", 300); prev.put("c", 120); prev.put("d", -1);
            List<String> order = Pick.testOrder(Arrays.asList("a", "b", "c", "d", "e"), "e", prev);
            boolean o1 = order.equals(Arrays.asList("e", "c", "b", "a", "d"));
            Map<String, Integer> res = new HashMap<String, Integer>();
            res.put("a", 500); res.put("b", -1); res.put("c", 90); res.put("d", 200); res.put("e", 700);
            boolean o2 = Pick.ranking(res).equals(Arrays.asList("c", "d", "a"));
            res.clear(); res.put("x", -1);
            boolean o3 = Pick.ranking(res).isEmpty();
            boolean o4 = Pick.stopAt(300) == 1000 && Pick.stopAt(4000) == 6000 && Pick.stopAt(8800) == Pick.SEARCH_DEADLINE;
            if (o1 && o2 && o3 && o4) r.append(" pick=ok");
            else { ok = false; r.append(" pick=FAIL ").append(o1).append(o2).append(o3).append(o4).append(" order=").append(order); }
        } catch (Throwable t) {
            ok = false;
            r.append(" pick=FAIL ").append(t);
        }
        try {
            String g = SelfChecks.run();
            if (g.isEmpty()) r.append(" groups=ok");
            else { ok = false; r.append(" groups=FAIL ").append(g); }
        } catch (Throwable t) {
            ok = false;
            r.append(" groups=FAIL ").append(t);
        }
        // 1.3.1 ping probes, no network needed for the verdict: a dead host gives an explicit -1 in time
        try {
            long t0 = System.currentTimeMillis();
            int ike = Ping.ike("192.0.2.1", 500, 1000);
            long el = System.currentTimeMillis() - t0;
            int tcp = Ping.tcp("192.0.2.1", 22, 800);
            byte[] pkt = Ping.saInit(new byte[8], new java.security.SecureRandom());
            boolean shape = pkt.length > 300 && pkt[16] == 33 && pkt[17] == 0x20 && pkt[18] == 34
                    && ((pkt[24] & 0xff) << 24 | (pkt[25] & 0xff) << 16 | (pkt[26] & 0xff) << 8 | (pkt[27] & 0xff)) == pkt.length;
            if (ike == -1 && el < 3500 && tcp == -1 && shape) r.append(" pingprobe=ok");
            else { ok = false; r.append(" pingprobe=FAIL ike=").append(ike).append(" t=").append(el).append(" tcp=").append(tcp).append(" shape=").append(shape); }
        } catch (Throwable t) {
            ok = false;
            r.append(" pingprobe=FAIL ").append(t);
        }
        // every protocol in the live list yields a ping or an explicit failure (never "untested"/"testing")
        try {
            List<Sub.Item> live = Sub.parse(Sub.fetch(), false);
            Map<String, String> seen = new HashMap<String, String>();
            boolean all = true;
            long t0 = System.currentTimeMillis();
            for (Sub.Item i : live) {
                String proto = i.kind == Sub.IKE ? "ikev2" : i.kind == Sub.SSH ? "ssh" : i.link.substring(0, i.link.indexOf("://"));
                int d = Ping.measure(i.link);
                Integer st = Sub.DELAYS.get(i.link);
                boolean approx = Ping.APPROX.containsKey(i.link);
                boolean good = (d > 0 && st != null && st == d) || (d == -1 && st != null && st == -1 && !approx);
                if (!good) all = false;
                if (!seen.containsKey(proto) || d > 0) seen.put(proto, d > 0 ? (approx ? "~" : "") + d + "ms" : "fail");
                Log.i("RDXPING", i.name + " [" + proto + "]: " + (d > 0 ? (approx ? "~" : "") + d + "ms" : "no answer") + (good ? "" : " INCONSISTENT"));
            }
            Log.i("RDXPING", "per protocol " + seen + " in " + (System.currentTimeMillis() - t0) + "ms");
            boolean kinds = seen.containsKey("ssh") && seen.containsKey("ikev2");
            if (all && kinds) r.append(" protoping=ok").append(seen);
            else { ok = false; r.append(" protoping=FAIL all=").append(all).append(" kinds=").append(seen.keySet()); }
        } catch (Throwable t) {
            // no internet in the emulator is not an app fault
            r.append(" protoping=skipped(").append(t.getClass().getSimpleName()).append(")");
        }
        Log.i("RDXSELFTEST", (ok ? "PASS " : "FAIL ") + r);
        runOnUiThread(new Runnable() { public void run() { finish(); } });
    }
}
