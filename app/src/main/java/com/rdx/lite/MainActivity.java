package com.rdx.lite;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    // Soft rose + lavender on deep plum. Text colours >= 4.5:1 on BG and CARD.
    static final int BG = 0xFF1B1420, CARD = 0xFF281E2E, CARD_SEL = 0xFF34263B,
            ROSE = 0xFFF4A7C3, LAV = 0xFFC9B8FF, TXT = 0xFFF8EEF4, MUTED = 0xFFBDAEC2,
            ERR = 0xFFFF9AAB, ON_ROSE = 0xFF2A1420, LINE = 0x44F4A7C3;
    static final String NAME = "ریحانه VPN";

    final Handler ui = new Handler(Looper.getMainLooper());
    final List<Sub.Item> mine = new ArrayList<Sub.Item>();   // manual + personal subscriptions
    final List<Sub.Item> rdx = new ArrayList<Sub.Item>();    // RDX subscription
    final List<Object> rows = new ArrayList<Object>();       // String header | Boolean hint | Sub.Item
    final Object prefLock = new Object();
    SharedPreferences sp;
    String selected = "";
    TextView status, connect;
    View ring;
    ObjectAnimator pulse;
    Adapter adapter;
    float dp;
    int lastState = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences("rdx", MODE_PRIVATE);
        selected = sp.getString("sel", "");
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        boolean shortScreen = getResources().getDisplayMetrics().heightPixels / dp < 620;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(px(16), px(14), px(16), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(NAME);
        title.setTextColor(ROSE);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(pill("بروزرسانی", false, new View.OnClickListener() { public void onClick(View v) { refreshAll(true); } }));
        root.addView(top);

        // Connect button; a thin ring behind it pulses while connecting.
        int size = px(shortScreen ? 140 : 168);
        FrameLayout stage = new FrameLayout(this);
        ring = new View(this);
        GradientDrawable rg = new GradientDrawable();
        rg.setShape(GradientDrawable.OVAL);
        rg.setColor(0x00000000);
        rg.setStroke(px(2), ROSE);
        ring.setBackground(rg);
        ring.setAlpha(0f);
        stage.addView(ring, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        connect = new TextView(this);
        connect.setGravity(Gravity.CENTER);
        connect.setTextSize(19);
        connect.setTypeface(Typeface.DEFAULT_BOLD);
        connect.setClickable(true);
        connect.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggle(); } });
        stage.addView(connect, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, size + px(36));
        sl.topMargin = px(shortScreen ? 4 : 14);
        root.addView(stage, sl);

        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(14);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setPadding(0, 0, 0, px(12));
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        TextView add = pill("+  افزودن کانفیگ شخصی", true, new View.OnClickListener() { public void onClick(View v) { addDialog(); } });
        add.setGravity(Gravity.CENTER);
        acts.addView(add, new LinearLayout.LayoutParams(0, -2, 1));
        acts.addView(new View(this), new LinearLayout.LayoutParams(px(8), 1));
        acts.addView(pill("تست پینگ", false, new View.OnClickListener() { public void onClick(View v) { pingAll(); } }));
        root.addView(acts);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, px(6), 0, px(16));
        list.setVerticalScrollBarEnabled(false);
        adapter = new Adapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        rdx.addAll(Sub.parse(sp.getString("sub", ""), false));
        rebuildMine();
        Svc.listener = new Runnable() { public void run() { ui.post(new Runnable() { public void run() { render(); } }); } };
        render();
        refreshAll(false);
    }

    @Override
    protected void onDestroy() {
        Svc.listener = null;
        if (pulse != null) pulse.cancel();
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

    TextView pill(String t, boolean primary, View.OnClickListener l) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(14);
        v.setSingleLine(true);
        v.setPadding(px(14), px(11), px(14), px(11));
        if (primary) {
            v.setTextColor(ON_ROSE);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setBackground(round(ROSE, px(22), 0));
        } else {
            v.setTextColor(ROSE);
            v.setBackground(round(CARD, px(22), 0x66F4A7C3));
        }
        v.setClickable(true);
        v.setOnClickListener(l);
        return v;
    }

    // ---------- stored data ----------

    JSONObject jobj(String key) {
        try { return new JSONObject(sp.getString(key, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    List<String> psubs() {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray a = new JSONArray(sp.getString("psubs", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }

    /** Rebuild the personal list from prefs: manual links, then cached personal subscriptions. */
    void rebuildMine() {
        mine.clear();
        JSONObject nm = jobj("names");
        Set<String> seen = new HashSet<String>();
        for (Sub.Item i : Sub.parse(sp.getString("manual", ""), true)) if (seen.add(i.link)) mine.add(i);
        JSONObject cache = jobj("psubc");
        for (String u : psubs()) {
            for (Sub.Item i : Sub.parse(cache.optString(u, ""), true)) {
                if (!seen.add(i.link)) continue;
                i.src = u;
                mine.add(i);
            }
        }
        for (Sub.Item i : mine) {
            String n = nm.optString(i.link, "");
            if (!n.isEmpty()) i.name = n;
        }
    }

    Sub.Item find(String link) {
        if (link == null) return null;
        for (Sub.Item i : mine) if (i.link.equals(link)) return i;
        for (Sub.Item i : rdx) if (i.link.equals(link)) return i;
        return null;
    }

    // ---------- UI state ----------

    void render() {
        int s = Svc.state;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        if (s == Svc.CONNECTED) {
            circle.setOrientation(GradientDrawable.Orientation.TL_BR);
            circle.setColors(new int[]{ROSE, LAV});
            connect.setTextColor(ON_ROSE);
            connect.setText("قطع اتصال");
        } else if (s == Svc.CONNECTING) {
            circle.setColor(CARD);
            circle.setStroke(px(3), LAV);
            connect.setTextColor(LAV);
            connect.setText("در حال اتصال");
        } else {
            circle.setColor(CARD);
            circle.setStroke(px(3), ROSE);
            connect.setTextColor(ROSE);
            connect.setText("اتصال");
        }
        connect.setBackground(circle);
        if (s != lastState) ringFor(s);
        lastState = s;

        String st;
        Sub.Item cur = find(Svc.link);
        if (s == Svc.CONNECTED) st = "وصل هستی" + (cur != null ? " · " + cur.name : "");
        else if (s == Svc.CONNECTING) st = "چند لحظه صبر کن…";
        else if (!TextUtils.isEmpty(Svc.error)) st = Svc.error;
        else if (mine.isEmpty() && rdx.isEmpty()) st = "در حال دریافت سرورها…";
        else st = "یک سرور انتخاب کن و اتصال را بزن";
        status.setText(st);
        status.setTextColor(s == Svc.IDLE && !TextUtils.isEmpty(Svc.error) ? ERR : MUTED);

        rows.clear();
        rows.add("کانفیگ‌های من");
        if (mine.isEmpty()) rows.add(Boolean.TRUE);
        rows.addAll(mine);
        rows.add("سرورهای RDX");
        if (rdx.isEmpty()) rows.add(Boolean.FALSE);
        rows.addAll(rdx);
        adapter.notifyDataSetChanged();
    }

    void ringFor(int s) {
        if (pulse != null) { pulse.cancel(); pulse = null; }
        ring.setScaleX(1f);
        ring.setScaleY(1f);
        if (s == Svc.CONNECTING) {
            pulse = ObjectAnimator.ofPropertyValuesHolder(ring,
                    PropertyValuesHolder.ofFloat("scaleX", 1f, 1.18f),
                    PropertyValuesHolder.ofFloat("scaleY", 1f, 1.18f),
                    PropertyValuesHolder.ofFloat("alpha", 0.7f, 0f));
            pulse.setDuration(1200);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.start();
        } else if (s == Svc.CONNECTED) {
            ring.setScaleX(1.1f);
            ring.setScaleY(1.1f);
            ring.setAlpha(0.35f);
        } else {
            ring.setAlpha(0f);
        }
    }

    // ---------- network ----------

    void refreshAll(final boolean manual) {
        if (manual) Toast.makeText(this, "در حال بروزرسانی…", Toast.LENGTH_SHORT).show();
        final List<String> subs = psubs();
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                List<Sub.Item> got = null;
                try {
                    String t = Sub.fetch();
                    got = Sub.parse(t, false);
                    if (got.isEmpty()) err = "سروری در اشتراک RDX پیدا نشد";
                    else sp.edit().putString("sub", t).apply();
                } catch (Exception e) {
                    err = "دریافت سرورها نشد؛ اینترنت را چک کن";
                }
                int pfail = 0;
                for (String u : subs) if (!fetchPersonal(u)) pfail++;
                final String fe = err;
                final List<Sub.Item> fg = got;
                final int fpf = pfail;
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (fg != null && !fg.isEmpty()) {
                            rdx.clear();
                            rdx.addAll(fg);
                            if (manual) Toast.makeText(MainActivity.this, fg.size() + " سرور RDX", Toast.LENGTH_SHORT).show();
                        } else if (manual || rdx.isEmpty()) {
                            Toast.makeText(MainActivity.this, fe, Toast.LENGTH_LONG).show();
                        }
                        if (fpf > 0 && manual) Toast.makeText(MainActivity.this, fpf + " اشتراک شخصی دریافت نشد", Toast.LENGTH_LONG).show();
                        rebuildMine();
                        render();
                    }
                });
            }
        }).start();
    }

    /** Download one personal subscription into the cache (background thread). */
    boolean fetchPersonal(String u) {
        try {
            String t = Sub.fetch(u);
            if (Sub.parse(t, true).isEmpty()) return false;
            synchronized (prefLock) {
                if (!psubs().contains(u)) return false; // removed meanwhile
                JSONObject c = jobj("psubc");
                c.put(u, t);
                sp.edit().putString("psubc", c.toString()).apply();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- personal configs ----------

    String clip() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                CharSequence c = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (c != null) return c.toString().trim();
            }
        } catch (Exception ignored) { }
        return "";
    }

    void addDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(8), px(20), 0);
        TextView help = new TextView(this);
        help.setText("یک یا چند لینک (هر کدام در یک خط) یا لینک اشتراک https را اینجا بگذار.");
        help.setTextColor(MUTED);
        help.setTextSize(13);
        box.addView(help);
        final EditText e = new EditText(this);
        e.setHint("vless://  vmess://  trojan://  ss://  https://");
        e.setTextColor(TXT);
        e.setHintTextColor(MUTED);
        e.setTextSize(13);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setMinLines(3);
        e.setMaxLines(6);
        e.setGravity(Gravity.TOP | Gravity.LEFT);
        e.setTextDirection(View.TEXT_DIRECTION_LTR);
        e.setBackground(round(CARD, px(10), LINE));
        e.setPadding(px(10), px(8), px(10), px(8));
        String c = clip();
        if (c.contains("://")) e.setText(c);
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));

        final AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("افزودن کانفیگ شخصی")
                .setView(box)
                .setPositiveButton("افزودن", null)
                .setNeutralButton("چسباندن", null)
                .setNegativeButton("لغو", null)
                .create();
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface di) {
                d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        String t = clip();
                        if (t.isEmpty()) Toast.makeText(MainActivity.this, "کلیپ‌بورد خالی است", Toast.LENGTH_SHORT).show();
                        else {
                            String cur = e.getText().toString().trim();
                            e.setText(cur.isEmpty() || cur.equals(t.trim()) ? t : cur + "\n" + t);
                            e.setSelection(e.getText().length());
                        }
                    }
                });
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (addText(e.getText().toString())) d.dismiss();
                    }
                });
            }
        });
        d.show();
    }

    /** Adds links and/or subscription URLs. Returns true if something was accepted. */
    boolean addText(String text) {
        text = text.trim();
        if (text.isEmpty()) return false;
        List<String> urls = new ArrayList<String>();
        StringBuilder rest = new StringBuilder();
        for (String tok : text.split("\\s+")) {
            String low = tok.toLowerCase();
            if (low.startsWith("http://") || low.startsWith("https://")) urls.add(tok);
            else rest.append(tok).append('\n');
        }
        int tried = 0;
        for (String l : rest.toString().split("\n")) if (Sub.v2ray(l.trim())) tried++;
        List<Sub.Item> got = Sub.parse(rest.toString(), true);
        if (tried == 0) tried = got.size(); // base64 blob of links
        Set<String> have = new HashSet<String>();
        for (Sub.Item i : mine) have.add(i.link);
        StringBuilder add = new StringBuilder();
        String firstNew = null;
        int added = 0, dup = 0;
        for (Sub.Item i : got) {
            if (!have.add(i.link)) { dup++; continue; }
            if (firstNew == null) firstNew = i.link;
            add.append(i.link).append('\n');
            added++;
        }
        int bad = Math.max(0, tried - got.size());
        if (added > 0) {
            String m = sp.getString("manual", "");
            sp.edit().putString("manual", (m.isEmpty() ? "" : m + "\n") + add.toString().trim()).apply();
        }
        List<String> fresh = new ArrayList<String>();
        if (!urls.isEmpty()) {
            synchronized (prefLock) {
                List<String> cur = psubs();
                for (String u : urls) if (!cur.contains(u)) { cur.add(u); fresh.add(u); }
                sp.edit().putString("psubs", new JSONArray(cur).toString()).apply();
            }
            if (!fresh.isEmpty()) fetchNewSubs(fresh);
        }
        if (added == 0 && fresh.isEmpty()) {
            String why;
            if (dup > 0 || !urls.isEmpty()) why = "این مورد قبلاً اضافه شده";
            else if (tried == 0) why = "لینکی پیدا نشد؛ فقط vless / vmess / trojan / ss یا لینک اشتراک";
            else why = "این نوع کانفیگ در نسخه سبک پشتیبانی نمی‌شود";
            Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            return false;
        }
        rebuildMine();
        if (firstNew != null) {
            selected = firstNew;
            sp.edit().putString("sel", selected).apply();
        }
        StringBuilder msg = new StringBuilder();
        if (added > 0) msg.append(added).append(" کانفیگ اضافه شد");
        if (!fresh.isEmpty()) msg.append(msg.length() > 0 ? " · " : "").append("اشتراک در حال دریافت…");
        if (bad > 0) msg.append(" · ").append(bad).append(" مورد پشتیبانی نشد");
        if (dup > 0) msg.append(" · ").append(dup).append(" تکراری");
        Toast.makeText(this, msg.toString(), Toast.LENGTH_LONG).show();
        render();
        return true;
    }

    void fetchNewSubs(final List<String> urls) {
        new Thread(new Runnable() {
            public void run() {
                int ok = 0, fail = 0;
                for (String u : urls) if (fetchPersonal(u)) ok++; else fail++;
                final int fo = ok, ff = fail;
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        rebuildMine();
                        render();
                        Toast.makeText(MainActivity.this, ff == 0 ? "اشتراک اضافه شد"
                                : (fo > 0 ? "بعضی اشتراک‌ها دریافت نشدند" : "اشتراک دریافت نشد؛ لینک یا اینترنت را چک کن. با «بروزرسانی» دوباره امتحان می‌شود."),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    static String proto(String link) {
        int i = link.indexOf("://");
        String p = i > 0 ? link.substring(0, i).toLowerCase() : "";
        if (p.equals("ss")) return "Shadowsocks";
        if (p.equals("hysteria2") || p.equals("hy2")) return "Hysteria2";
        return p.isEmpty() ? "لینک" : (Character.toUpperCase(p.charAt(0)) + p.substring(1)).replace("Vless", "VLESS").replace("Vmess", "VMess");
    }

    void itemMenu(final Sub.Item it) {
        final boolean fromSub = it.src != null;
        String[] opts = {"تغییر نام", "کپی لینک", fromSub ? "حذف کل این اشتراک" : "حذف"};
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(it.name)
                .setItems(opts, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) rename(it);
                        else if (w == 1) copy(it.link);
                        else confirmDelete(it);
                    }
                }).show();
    }

    void copy(String l) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("config", l));
            Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { }
    }

    void rename(final Sub.Item it) {
        final EditText e = new EditText(this);
        e.setText(it.name);
        e.setTextColor(TXT);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(px(20), px(8), px(20), 0);
        f.addView(e);
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("تغییر نام")
                .setView(f)
                .setPositiveButton("ذخیره", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String n = e.getText().toString().trim();
                        JSONObject nm = jobj("names");
                        try {
                            if (n.isEmpty()) nm.remove(it.link); else nm.put(it.link, n);
                        } catch (Exception ignored) { }
                        sp.edit().putString("names", nm.toString()).apply();
                        rebuildMine();
                        render();
                    }
                })
                .setNegativeButton("لغو", null).show();
    }

    void confirmDelete(final Sub.Item it) {
        final boolean fromSub = it.src != null;
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setMessage(fromSub ? "این اشتراک و همه کانفیگ‌هایش حذف شود؟" : "این کانفیگ حذف شود؟\n" + it.name)
                .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (fromSub) {
                            synchronized (prefLock) {
                                List<String> keep = psubs();
                                keep.remove(it.src);
                                JSONObject c = jobj("psubc");
                                c.remove(it.src);
                                sp.edit().putString("psubs", new JSONArray(keep).toString()).putString("psubc", c.toString()).apply();
                            }
                        } else {
                            StringBuilder sb = new StringBuilder();
                            for (Sub.Item i : mine) if (i.src == null && !i.link.equals(it.link)) sb.append(i.link).append('\n');
                            JSONObject nm = jobj("names");
                            nm.remove(it.link);
                            sp.edit().putString("manual", sb.toString().trim()).putString("names", nm.toString()).apply();
                        }
                        rebuildMine();
                        render();
                    }
                })
                .setNegativeButton("لغو", null).show();
    }

    // ---------- ping / connect ----------

    void pingAll() {
        final List<Sub.Item> snap = new ArrayList<Sub.Item>(mine);
        snap.addAll(rdx);
        if (snap.isEmpty()) return;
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
        if (find(selected) == null) {
            Sub.Item first = !mine.isEmpty() ? mine.get(0) : (!rdx.isEmpty() ? rdx.get(0) : null);
            if (first == null) { Toast.makeText(this, "سروری نیست؛ بروزرسانی را بزن", Toast.LENGTH_SHORT).show(); return; }
            selected = first.link;
        }
        Intent prep;
        try { prep = VpnService.prepare(this); } catch (Exception e) { prep = null; }
        if (prep != null) {
            try { startActivityForResult(prep, 7); }
            catch (Exception e) { Toast.makeText(this, "این گوشی اجازه VPN نمی‌دهد", Toast.LENGTH_LONG).show(); }
        } else onActivityResult(7, RESULT_OK, null);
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

    // ---------- list ----------

    class Adapter extends BaseAdapter {
        public int getCount() { return rows.size(); }
        public Object getItem(int i) { return rows.get(i); }
        public long getItemId(int i) { return i; }
        public int getViewTypeCount() { return 3; }
        public int getItemViewType(int i) {
            Object o = rows.get(i);
            return o instanceof String ? 0 : (o instanceof Boolean ? 1 : 2);
        }
        public boolean areAllItemsEnabled() { return false; }
        public boolean isEnabled(int i) { return getItemViewType(i) == 2; }

        public View getView(int pos, View v, ViewGroup parent) {
            Object o = rows.get(pos);
            if (o instanceof String) {
                TextView h = v != null ? (TextView) v : new TextView(MainActivity.this);
                h.setText((String) o);
                h.setTextColor(LAV);
                h.setTextSize(14);
                h.setTypeface(Typeface.DEFAULT_BOLD);
                h.setPadding(px(4), px(14), px(4), px(6));
                return h;
            }
            if (o instanceof Boolean) {
                TextView h = v != null ? (TextView) v : new TextView(MainActivity.this);
                h.setText((Boolean) o ? "هنوز کانفیگی اضافه نکردی. با «افزودن کانفیگ شخصی» لینک یا اشتراک خودت را بگذار."
                        : "در حال دریافت…");
                h.setTextColor(MUTED);
                h.setTextSize(13);
                h.setBackground(round(0x00000000, px(14), LINE));
                h.setPadding(px(14), px(12), px(14), px(12));
                return h;
            }
            LinearLayout row;
            TextView name, sub, ping, more;
            if (v != null) {
                row = (LinearLayout) v;
                TextView[] t = (TextView[]) row.getTag();
                name = t[0]; sub = t[1]; ping = t[2]; more = t[3];
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(14), px(15), px(14), px(15));
                row.setMinimumHeight(px(52));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                name = new TextView(MainActivity.this);
                name.setTextSize(15);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                col.addView(name);
                sub = new TextView(MainActivity.this);
                sub.setTextSize(12);
                sub.setTextColor(MUTED);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(sub);
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
                ping = new TextView(MainActivity.this);
                ping.setTextSize(13);
                ping.setPadding(px(10), 0, 0, 0);
                row.addView(ping);
                more = new TextView(MainActivity.this);
                more.setText("\u22EE"); // vertical ellipsis glyph, not an emoji
                more.setTextSize(20);
                more.setTextColor(MUTED);
                more.setGravity(Gravity.CENTER);
                more.setFocusable(false);
                more.setContentDescription("گزینه‌ها");
                row.addView(more, new LinearLayout.LayoutParams(px(36), px(40)));
                row.setTag(new TextView[]{name, sub, ping, more});
            }
            final Sub.Item it = (Sub.Item) o;
            boolean sel = it.link.equals(selected);
            // 3dp inset top/bottom gives the gap between cards without a divider
            row.setBackground(new InsetDrawable(round(sel ? CARD_SEL : CARD, px(14), sel ? ROSE : 0), 0, px(3), 0, px(3)));
            name.setText(it.name);
            name.setTextColor(sel ? ROSE : TXT);
            if (it.src != null) {
                sub.setVisibility(View.VISIBLE);
                sub.setText("از اشتراک: " + host(it.src));
            } else if (it.manual) {
                sub.setVisibility(View.VISIBLE);
                sub.setText(proto(it.link) + " · شخصی");
            } else sub.setVisibility(View.GONE);
            if (it.manual) {
                more.setVisibility(View.VISIBLE);
                more.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View x) { itemMenu(it); }
                });
            } else {
                more.setVisibility(View.GONE);
                more.setOnClickListener(null);
            }
            if (it.ping == -2) ping.setText("");
            else if (it.ping == 0) ping.setText("…");
            else if (it.ping < 0) ping.setText("✕");
            else ping.setText(it.ping + "ms");
            ping.setTextColor(it.ping == -1 ? ERR : MUTED);
            row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { select(it); } });
            if (it.manual) {
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    public boolean onLongClick(View x) { itemMenu(it); return true; }
                });
            } else {
                row.setOnLongClickListener(null);
                row.setLongClickable(false);
            }
            return row;
        }
    }

    static String host(String u) {
        try { return new java.net.URL(u).getHost(); } catch (Exception e) { return u; }
    }
}
