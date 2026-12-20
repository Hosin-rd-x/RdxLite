package com.rdx.lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import hev.htproxy.TProxyService;

public class Svc extends VpnService {
    static final int PORT = 10808;
    static final int IDLE = 0, CONNECTING = 1, CONNECTED = 2;
    static volatile int state = IDLE;
    static volatile String error = "";
    static volatile String link = "";      // connected link
    static volatile String phase = "";     // what CONNECTING is doing right now
    static volatile int delay = 0;         // measured delay of the connected link (auto), ms
    static volatile boolean auto;          // current/last connect was auto mode
    static volatile boolean ike;           // current session is Android's own IKEv2 client, not this service
    private static volatile boolean running; // a service instance exists
    static volatile Runnable listener;
    /** Bumped on every new request and on stop; older jobs notice and give up. */
    static volatile int gen;

    // All start/stop work runs here, one job at a time and in request order,
    // off the main thread (the cores are process-global).
    static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static ParcelFileDescriptor tun;
    private static boolean hevUp;

    /** When the current session became CONNECTED (ms), 0 when not connected. Drives the elapsed clock. */
    static volatile long since;

    static void set(int s, String e) {
        if (s == CONNECTED && state != CONNECTED) since = System.currentTimeMillis();
        else if (s != CONNECTED) since = 0;
        state = s;
        error = e == null ? "" : e;
        if (s != CONNECTING) phase = "";
        notifyUi();
    }

    static void notifyUi() {
        Runnable l = listener;
        if (l != null) l.run();
    }

    /** Called by the UI on tap: the state flips at once, the work follows. */
    static void request(Context c, Intent i) {
        gen++;
        if (ike) {
            final Context a = c.getApplicationContext();
            ike = false;
            WORK.execute(new Runnable() { public void run() { Ike.stop(a); } });
        }
        state = CONNECTING;
        since = 0;
        error = "";
        phase = "";
        auto = "auto".equals(i.getAction());
        notifyUi();
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    static void requestStop(Context c) {
        gen++;
        if (ike) {
            final Context a = c.getApplicationContext();
            ike = false;
            set(IDLE, "");
            WORK.execute(new Runnable() { public void run() { Ike.stop(a); } });
            return;
        }
        set(IDLE, "");
        c.startService(new Intent(c, Svc.class).setAction("stop"));
    }

    /**
     * IKEv2 through Android's own client (call only on Android 11+, after the
     * profile was provisioned and consent given). This service's tunnel, if
     * up, is closed first so the two VPNs never fight.
     */
    static void requestIke(Context c, final String l, final String name) {
        final int g = ++gen;
        final Context a = c.getApplicationContext();
        ike = true;
        auto = false;
        state = CONNECTING;
        since = 0;
        error = "";
        phase = "اتصال IKEv2 با کلاینت خود اندروید";
        notifyUi();
        WORK.execute(new Runnable() {
            public void run() {
                if (g != gen) return;
                if (tun != null || hevUp) {
                    down();
                    if (running) a.startService(new Intent(a, Svc.class).setAction("quiet"));
                }
                try {
                    Ike.start(a);
                } catch (Throwable t) {
                    if (g != gen) return;
                    ike = false;
                    set(IDLE, "IKEv2 شروع نشد: " + t.getMessage());
                    return;
                }
                long end = System.currentTimeMillis() + 30000;
                while (System.currentTimeMillis() < end) {
                    try { Thread.sleep(400); } catch (InterruptedException e) { return; }
                    if (g != gen) return;
                    int st = Ike.state(a);
                    if (st == Ike.UP) {
                        link = l;
                        delay = 0;
                        a.getSharedPreferences("rdx", MODE_PRIVATE).edit().putString("ikelink", l).apply();
                        set(CONNECTED, "");
                        return;
                    }
                    if (st == Ike.FAILED) break;
                }
                if (g != gen) return;
                Ike.stop(a);
                ike = false;
                set(IDLE, "IKEv2 وصل نشد؛ سرور جواب نداد یا اینترنت این خط IKEv2 را می‌بندد");
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }
        if ("quiet".equals(intent.getAction())) { // tunnel already closed for IKEv2; just go away
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        final int g = gen;
        foreground("در حال اتصال");
        if ("auto".equals(intent.getAction())) {
            final String[] links = intent.getStringArrayExtra("links");
            final String[] names = intent.getStringArrayExtra("names");
            if (links == null || links.length == 0) { failSoon(g, "سروری برای انتخاب نیست"); return START_NOT_STICKY; }
            WORK.execute(new Runnable() { public void run() { if (g == gen) autoUp(g, links, names); } });
            return START_NOT_STICKY;
        }
        final String l = intent.getStringExtra("link");
        final String n = intent.getStringExtra("name");
        if (l == null) { failSoon(g, "سروری انتخاب نشده"); return START_NOT_STICKY; }
        WORK.execute(new Runnable() {
            public void run() {
                if (g != gen) return;
                phase = n == null || n.isEmpty() ? "" : "اتصال به " + n;
                notifyUi();
                String e = up(l);
                if (g != gen) return;
                if (e == null) connected(l, n, 0);
                else fail(e);
            }
        });
        return START_NOT_STICKY;
    }

    private void failSoon(final int g, final String e) {
        WORK.execute(new Runnable() { public void run() { if (g == gen) fail(e); } });
    }

    private void connected(String l, String name, int d) {
        link = l;
        delay = d;
        getSharedPreferences("rdx", MODE_PRIVATE).edit().putString("lastok", l).apply();
        set(CONNECTED, "");
        foreground(name == null || name.isEmpty() ? "وصل" : "وصل به " + name);
    }

    // ---------- auto ----------

    private void autoUp(final int g, String[] links, String[] names) {
        List<String> all = Arrays.asList(links);
        Map<String, String> nm = new HashMap<String, String>();
        for (int i = 0; i < links.length; i++) nm.put(links[i], names != null && i < names.length ? names[i] : "");
        String last = getSharedPreferences("rdx", MODE_PRIVATE).getString("lastok", "");
        List<String> order = new ArrayList<String>(Pick.testOrder(all, last, new HashMap<String, Integer>(Sub.DELAYS)));

        // 1) the server that worked last time: one quick check, connect if it answers
        if (!last.isEmpty() && all.contains(last)) {
            phase = "بررسی سرور قبلی";
            notifyUi();
            int d = Sub.delay(last, 2500);
            if (g != gen) return;
            if (d > 0) {
                phase = "اتصال به " + nm.get(last);
                notifyUi();
                if (up(last) == null) {
                    if (g != gen) return;
                    connected(last, nm.get(last), d);
                    return;
                }
                if (g != gen) return;
            }
            order.remove(last);
        }
        if (order.isEmpty()) { fail("سرور قبلی جواب نداد و سرور دیگری نیست"); return; }

        // 2) delay-test the rest in parallel (pool of 4), stop shortly after the first answers
        final Map<String, Integer> res = new HashMap<String, Integer>();
        final Object lock = new Object();
        final long t0 = System.currentTimeMillis();
        final long[] firstOk = {-1};
        final int total = order.size();
        phase = "پیدا کردن بهترین سرور";
        notifyUi();
        for (final String l : order) {
            Sub.TEST.execute(new Runnable() {
                public void run() {
                    int d = -1;
                    if (g == gen) d = Sub.delay(l, Pick.TEST_TIMEOUT);
                    synchronized (lock) {
                        res.put(l, d);
                        if (d > 0 && firstOk[0] < 0) firstOk[0] = System.currentTimeMillis() - t0;
                        lock.notifyAll();
                    }
                    notifyUi();
                }
            });
        }
        Map<String, Integer> snap;
        synchronized (lock) {
            while (true) {
                if (g != gen) return;
                long now = System.currentTimeMillis() - t0;
                if (res.size() >= total) break;
                if (now >= Pick.SEARCH_DEADLINE) break;
                if (firstOk[0] >= 0 && now >= Pick.stopAt(firstOk[0])) break;
                try { lock.wait(100); } catch (InterruptedException e) { return; }
            }
            snap = new HashMap<String, Integer>(res);
        }
        // Servers still queued finish in the background and only update the list.
        List<String> rank = Pick.ranking(snap);
        if (rank.isEmpty()) { fail("هیچ سروری جواب نداد؛ اینترنت را چک کن یا «بروزرسانی» را بزن"); return; }

        // 3) connect to the best; if that fails, the next best (at most MAX_TRIES)
        String lastErr = null;
        for (String l : rank) {
            if (g != gen) return;
            phase = "اتصال به " + nm.get(l);
            notifyUi();
            lastErr = up(l);
            if (g != gen) return;
            if (lastErr == null) { connected(l, nm.get(l), snap.get(l)); return; }
        }
        fail(lastErr);
    }

    // ---------- core + tunnel ----------

    /**
     * Start Xray for the link and make sure the tunnel is up. If the tunnel is
     * already running (switching server while connected) only Xray restarts,
     * on the same port, so the VPN never drops. Returns null or the error.
     */
    private String up(String l) {
        long t0 = android.os.SystemClock.elapsedRealtime();
        String r = upInner(l);
        android.util.Log.i("RDXTIME", "up " + (r == null ? "ok" : "fail") + " " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms");
        return r;
    }

    private String upInner(String l) {
        try { Core.stop(); } catch (Throwable ignored) { }
        String err = Core.start(l, PORT);
        if (!err.isEmpty()) return "هسته شروع نشد: " + err;
        if (tun != null && hevUp) return null;
        tunDown();
        try {
            Builder b = new Builder()
                    .setSession(getString(R.string.app_name))
                    .setMtu(1500)
                    .addAddress("172.19.0.1", 30)
                    .addRoute("0.0.0.0", 0)
                    .addAddress("fc00::1", 126)
                    .addRoute("::", 0)
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("8.8.8.8");
            b.addDisallowedApplication(getPackageName());
            tun = b.establish();
            if (tun == null) return "اجازه VPN داده نشد";
            File f = new File(getFilesDir(), "tun.yml");
            FileOutputStream o = new FileOutputStream(f);
            try {
                o.write(("tunnel:\n  mtu: 1500\n  ipv4: 172.19.0.1\n  ipv6: 'fc00::1'\n"
                    + "socks5:\n  port: " + PORT + "\n  address: 127.0.0.1\n  udp: 'udp'\n"
                    + "misc:\n  task-stack-size: 24576\n  tcp-buffer-size: 16384\n"
                    + "  udp-recv-buffer-size: 131072\n  connect-timeout: 10000\n").getBytes("UTF-8"));
            } finally {
                o.close();
            }
            if (!TProxyService.TProxyStartService(f.getAbsolutePath(), tun.getFd())) return "تونل شروع نشد";
            hevUp = true;
            return null;
        } catch (Throwable t) {
            return "خطا: " + t.getMessage();
        }
    }

    private static void tunDown() {
        if (hevUp) {
            try { TProxyService.TProxyStopService(); } catch (Throwable ignored) { }
            hevUp = false;
        }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
    }

    /** Tunnel first (traffic is back on the phone's own network at once), then Xray. */
    private static void down() {
        long t0 = android.os.SystemClock.elapsedRealtime();
        tunDown();
        try { Core.stop(); } catch (Throwable ignored) { }
        android.util.Log.i("RDXTIME", "down " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms");
    }

    private void fail(String e) {
        down();
        set(IDLE, e);
        stopForeground(true);
        stopSelf();
    }

    private void shutdown() {
        WORK.execute(new Runnable() {
            public void run() {
                down();
                if (state != IDLE && !ike) set(IDLE, "");
            }
        });
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public void onRevoke() {
        if (!ike) {
            gen++;
            set(IDLE, "");
        }
        shutdown();
    }

    @Override
    public void onDestroy() {
        // never block the main thread on native shutdown
        WORK.execute(new Runnable() {
            public void run() {
                if (state == CONNECTING || ike) return; // a newer request is already starting
                down();
                if (state != IDLE) set(IDLE, "");
            }
        });
        running = false;
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void foreground(String text) {
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm.getNotificationChannel("vpn") == null)
                nm.createNotificationChannel(new NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW));
            nb = new Notification.Builder(this, "vpn");
        } else {
            nb = new Notification.Builder(this);
        }
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), pf);
        nb.setSmallIcon(R.drawable.ic_stat).setContentTitle(getString(R.string.app_name)).setContentText(text)
                .setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true);
        startForeground(1, nb.build());
    }
}
