package com.rdx.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final int LIME = 0xFFC7F24E, BG = 0xFF0E0F12, CARD = 0xFF1A1C21, TXT = 0xFFF2F3F5, MUTED = 0xFF8A8F98;

    final Handler ui = new Handler(Looper.getMainLooper());
    final List<Sub.Item> items = new ArrayList<Sub.Item>();
    SharedPreferences sp;
    String selected = "";
    TextView status;
    Button connect;
    Adapter adapter;
    float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences("rdx", MODE_PRIVATE);
        selected = sp.getString("sel", "");
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int p = px(16);
        root.setPadding(p, p, p, p);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("RDX VPN™ Lite");
        title.setTextColor(LIME);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(small("افزودن لینک", new View.OnClickListener() { public void onClick(View v) { paste(); } }));
        View gap = new View(this);
        top.addView(gap, new LinearLayout.LayoutParams(px(8), 1));
        top.addView(small("بروزرسانی", new View.OnClickListener() { public void onClick(View v) { refresh(true); } }));
        root.addView(top);

        connect = new Button(this);
        connect.setAllCaps(false);
        connect.setTextSize(20);
        connect.setTypeface(Typeface.DEFAULT_BOLD);
        connect.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggle(); } });
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(px(170), px(170));
        cl.gravity = Gravity.CENTER_HORIZONTAL;
        cl.topMargin = px(22);
        root.addView(connect, cl);

        status = new TextView(this);
        status.setTextColor(MUTED);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(14);
        status.setPadding(0, px(10), 0, px(10));
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView lt = new TextView(this);
        lt.setText("سرورها");
        lt.setTextColor(TXT);
        lt.setTextSize(16);
        bar.addView(lt, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(small("تست پینگ", new View.OnClickListener() { public void onClick(View v) { pingAll(); } }));
        root.addView(bar);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(px(6));
        list.setSelector(android.R.color.transparent);
        adapter = new Adapter();
        list.setAdapter(adapter);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, 0, 1);
        ll.topMargin = px(8);
        root.addView(list, ll);
        setContentView(root);

        items.addAll(Sub.parse(sp.getString("manual", ""), true));
        items.addAll(Sub.parse(sp.getString("sub", ""), false));
        adapter.notifyDataSetChanged();
        Svc.listener = new Runnable() { public void run() { ui.post(new Runnable() { public void run() { render(); } }); } };
        render();
        refresh(false);
    }

    @Override
    protected void onDestroy() {
        Svc.listener = null;
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    int px(int v) { return (int) (v * dp + 0.5f); }

    GradientDrawable round(int color, float r, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        if (stroke != 0) g.setStroke(px(1), stroke);
        return g;
    }

    TextView small(String t, View.OnClickListener l) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(LIME);
        v.setTextSize(13);
        v.setPadding(px(12), px(7), px(12), px(7));
        v.setBackground(round(CARD, px(16), 0x55C7F24E));
        v.setOnClickListener(l);
        return v;
    }

    void render() {
        int s = Svc.state;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        if (s == Svc.CONNECTED) {
            circle.setColor(LIME);
            connect.setTextColor(BG);
            connect.setText("قطع");
        } else {
            circle.setColor(CARD);
            circle.setStroke(px(3), LIME);
            connect.setTextColor(LIME);
            connect.setText(s == Svc.CONNECTING ? "…" : "اتصال");
        }
        connect.setBackground(circle);
        String st;
        if (s == Svc.CONNECTED) st = "وصل شد ✓  " + nameOf(Svc.link);
        else if (s == Svc.CONNECTING) st = "در حال اتصال…";
        else if (!TextUtils.isEmpty(Svc.error)) st = Svc.error;
        else st = items.isEmpty() ? "در حال دریافت سرورها…" : "یک سرور انتخاب کن و اتصال را بزن";
        status.setText(st);
        adapter.notifyDataSetChanged();
    }

    String nameOf(String link) {
        for (Sub.Item i : items) if (i.link.equals(link)) return i.name;
        return "";
    }

    void refresh(final boolean manual) {
        if (manual) Toast.makeText(this, "در حال بروزرسانی…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                List<Sub.Item> got = null;
                try {
                    String t = Sub.fetch();
                    got = Sub.parse(t, false);
                    if (got.isEmpty()) err = "سروری در اشتراک پیدا نشد";
                    else sp.edit().putString("sub", t).apply();
                } catch (Exception e) {
                    err = "دریافت اشتراک نشد؛ اینترنت را چک کن";
                }
                final String fe = err;
                final List<Sub.Item> fg = got;
                ui.post(new Runnable() {
                    public void run() {
                        if (fg != null && !fg.isEmpty()) {
                            List<Sub.Item> keep = new ArrayList<Sub.Item>();
                            for (Sub.Item i : items) if (i.manual) keep.add(i);
                            items.clear();
                            items.addAll(keep);
                            items.addAll(fg);
                            if (manual) Toast.makeText(MainActivity.this, fg.size() + " سرور", Toast.LENGTH_SHORT).show();
                        } else if (manual || items.isEmpty()) {
                            Toast.makeText(MainActivity.this, fe, Toast.LENGTH_LONG).show();
                        }
                        render();
                    }
                });
            }
        }).start();
    }

    void paste() {
        final EditText e = new EditText(this);
        e.setHint("vless:// vmess:// trojan:// ss://");
        e.setTextColor(TXT);
        e.setHintTextColor(MUTED);
        e.setSingleLine(false);
        e.setMaxLines(4);
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip()) {
                CharSequence c = cm.getPrimaryClip().getItemAt(0).getText();
                if (c != null && Sub.v2ray(c.toString().trim())) e.setText(c.toString().trim());
            }
        } catch (Exception ignored) { }
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("افزودن لینک")
                .setView(e)
                .setPositiveButton("افزودن", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String l = e.getText().toString().trim();
                        List<Sub.Item> got = Sub.parse(l, true);
                        if (got.isEmpty()) {
                            String why = Sub.v2ray(l) ? Core.check(l) : "فقط vless / vmess / trojan / ss";
                            Toast.makeText(MainActivity.this, "لینک قبول نشد: " + why, Toast.LENGTH_LONG).show();
                            return;
                        }
                        String m = sp.getString("manual", "");
                        sp.edit().putString("manual", (m.isEmpty() ? "" : m + "\n") + l).apply();
                        items.add(0, got.get(0));
                        selected = got.get(0).link;
                        sp.edit().putString("sel", selected).apply();
                        render();
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    void remove(final Sub.Item it) {
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setMessage("این لینک دستی حذف شود؟\n" + it.name)
                .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        items.remove(it);
                        StringBuilder sb = new StringBuilder();
                        for (Sub.Item i : items) if (i.manual) sb.append(i.link).append('\n');
                        sp.edit().putString("manual", sb.toString().trim()).apply();
                        render();
                    }
                })
                .setNegativeButton("لغو", null).show();
    }

    void pingAll() {
        final List<Sub.Item> snap = new ArrayList<Sub.Item>(items);
        for (Sub.Item i : snap) i.ping = 0;
        adapter.notifyDataSetChanged();
        for (int k = 0; k < 4; k++) {
            final int start = k;
            new Thread(new Runnable() {
                public void run() {
                    for (int j = start; j < snap.size(); j += 4) {
                        Sub.Item i = snap.get(j);
                        i.ping = Sub.ping(i.link);
                        ui.post(new Runnable() { public void run() { adapter.notifyDataSetChanged(); } });
                    }
                }
            }).start();
        }
    }

    void toggle() {
        if (Svc.state != Svc.IDLE) {
            startService(new Intent(this, Svc.class).setAction("stop"));
            return;
        }
        if (TextUtils.isEmpty(selected) || nameOf(selected).isEmpty() && !hasLink(selected)) {
            if (items.isEmpty()) { Toast.makeText(this, "سروری نیست؛ بروزرسانی را بزن", Toast.LENGTH_SHORT).show(); return; }
            selected = items.get(0).link;
        }
        Intent prep = VpnService.prepare(this);
        if (prep != null) startActivityForResult(prep, 7);
        else onActivityResult(7, RESULT_OK, null);
    }

    boolean hasLink(String l) {
        for (Sub.Item i : items) if (i.link.equals(l)) return true;
        return false;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != 7) return;
        if (res != RESULT_OK) {
            Toast.makeText(this, "اجازه VPN داده نشد", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, Svc.class).putExtra("link", selected);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    void select(Sub.Item it) {
        boolean changed = !it.link.equals(selected);
        selected = it.link;
        sp.edit().putString("sel", selected).apply();
        render();
        if (changed && Svc.state == Svc.CONNECTED) onActivityResult(7, RESULT_OK, null);
    }

    class Adapter extends BaseAdapter {
        public int getCount() { return items.size(); }
        public Object getItem(int i) { return items.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int pos, View v, ViewGroup parent) {
            LinearLayout row;
            TextView name, ping;
            if (v == null) {
                row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(14), px(12), px(14), px(12));
                name = new TextView(MainActivity.this);
                name.setTextSize(15);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
                ping = new TextView(MainActivity.this);
                ping.setTextSize(13);
                ping.setPadding(px(10), 0, 0, 0);
                row.addView(ping);
                row.setTag(new TextView[]{name, ping});
            } else {
                row = (LinearLayout) v;
                TextView[] t = (TextView[]) row.getTag();
                name = t[0];
                ping = t[1];
            }
            final Sub.Item it = items.get(pos);
            boolean sel = it.link.equals(selected);
            row.setBackground(round(CARD, px(12), sel ? LIME : 0));
            name.setText(it.name);
            name.setTextColor(sel ? LIME : TXT);
            if (it.ping == -2) ping.setText("");
            else if (it.ping == 0) ping.setText("…");
            else if (it.ping < 0) ping.setText("✕");
            else ping.setText(it.ping + "ms");
            ping.setTextColor(it.ping < 0 && it.ping != -2 ? 0xFFFF6B6B : MUTED);
            row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { select(it); } });
            row.setOnLongClickListener(it.manual ? new View.OnLongClickListener() {
                public boolean onLongClick(View x) { remove(it); return true; }
            } : null);
            return row;
        }
    }
}
