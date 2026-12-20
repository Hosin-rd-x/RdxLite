package com.rdx.lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import hev.htproxy.TProxyService;

public class Svc extends VpnService {
    static final int PORT = 10808;
    static final int IDLE = 0, CONNECTING = 1, CONNECTED = 2;
    static volatile int state = IDLE;
    static volatile String error = "";
    static volatile String link = "";
    static volatile Runnable listener;

    // All start/stop work runs here, one job at a time and in the order it was
    // requested, off the main thread (the cores are process-global).
    static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static ParcelFileDescriptor tun;

    static void set(int s, String e) {
        state = s;
        error = e == null ? "" : e;
        Runnable l = listener;
        if (l != null) l.run();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            shutdown();
            return START_NOT_STICKY;
        }
        final String l = intent.getStringExtra("link");
        if (l == null) return START_NOT_STICKY;
        foreground();
        set(CONNECTING, "");
        WORK.execute(new Runnable() {
            public void run() { up(l); }
        });
        return START_NOT_STICKY;
    }

    private void up(String l) {
        down();
        String err = Core.start(l, PORT);
        if (!err.isEmpty()) {
            fail("هسته شروع نشد: " + err);
            return;
        }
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
            if (tun == null) {
                fail("اجازه VPN داده نشد");
                return;
            }
            File f = new File(getFilesDir(), "tun.yml");
            FileOutputStream o = new FileOutputStream(f);
            o.write(("tunnel:\n  mtu: 1500\n  ipv4: 172.19.0.1\n  ipv6: 'fc00::1'\n"
                    + "socks5:\n  port: " + PORT + "\n  address: 127.0.0.1\n  udp: 'udp'\n"
                    + "misc:\n  task-stack-size: 24576\n  tcp-buffer-size: 16384\n"
                    + "  udp-recv-buffer-size: 131072\n  connect-timeout: 10000\n").getBytes("UTF-8"));
            o.close();
            if (!TProxyService.TProxyStartService(f.getAbsolutePath(), tun.getFd())) {
                fail("تونل شروع نشد");
                return;
            }
            link = l;
            set(CONNECTED, "");
        } catch (Throwable t) {
            fail("خطا: " + t.getMessage());
        }
    }

    private void fail(String e) {
        down();
        set(IDLE, e);
        stopForeground(true);
        stopSelf();
    }

    private static void down() {
        try { TProxyService.TProxyStopService(); } catch (Throwable ignored) { }
        try { Core.stop(); } catch (Throwable ignored) { }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
    }

    private void shutdown() {
        WORK.execute(new Runnable() {
            public void run() {
                down();
                set(IDLE, "");
            }
        });
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onRevoke() { shutdown(); }

    @Override
    public void onDestroy() {
        // never block the main thread on native shutdown
        WORK.execute(new Runnable() {
            public void run() {
                down();
                if (state != IDLE) set(IDLE, "");
            }
        });
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void foreground() {
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW));
            nb = new Notification.Builder(this, "vpn");
        } else {
            nb = new Notification.Builder(this);
        }
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), pf);
        nb.setSmallIcon(R.drawable.ic_stat).setContentTitle(getString(R.string.app_name)).setContentText("وصل هستی")
                .setContentIntent(pi).setOngoing(true);
        startForeground(1, nb.build());
    }
}
