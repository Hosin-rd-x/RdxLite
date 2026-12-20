package com.rdx.lite;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

import hev.htproxy.TProxyService;

/** CI-only (selftest build type, R8 like release): loads both native libs through
 *  the same Java classes the app uses and logs PASS/FAIL. Not in release APKs. */
public class SelfTest extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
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
        try {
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
        Log.i("RDXSELFTEST", (ok ? "PASS " : "FAIL ") + r);
        finish();
    }
}
