package com.rdx.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final String AUTO = "auto";
    static final int REQ_VPN = 7, REQ_IKE = 8;

    final Handler ui = new Handler(Looper.getMainLooper());
    /** Parsing, prefs and downloads: one background thread, so nothing heavy runs on the UI thread. */
    final ExecutorService bg = Executors.newSingleThreadExecutor();
    final List<Sub.Item> mine = new ArrayList<Sub.Item>();   // manual + personal subscriptions
    final List<Sub.Item> rdx = new ArrayList<Sub.Item>();    // RDX subscription
    final List<Object> rows = new ArrayList<Object>();       // Header | String hint | Sub.Item
    final Object prefLock = new Object();
    final Sub.Item autoItem = new Sub.Item(AUTO, "بهترین سرور (خودکار)", false);
    SharedPreferences sp;
    String selected = AUTO;
    ConnectView connect;
    TextView line1, line2;
    ImageView refresh;
    Adapter adapter;
    float dp;
    boolean loaded, pinging, refreshing, ikeOk;
    Sub.Item pendingIke;

    static final class Header {
        final String title, action;
        final Runnable run;
        Header(String title, String action, Runnable run) { this.title = title; this.action = action; this.run = run; }
    }

    // ---------- lifecycle ----------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences("rdx", MODE_PRIVATE);
        ikeOk = IkeLink.supported(this);
        // v1.2.0: auto (best server) becomes the default once; a later manual pick is remembered
        if (!sp.contains("v12")) sp.edit().putString("sel", AUTO).putBoolean("v12", true).apply();
        selected = sp.getString("sel", AUTO);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        boolean small = getResources().getDisplayMetrics().heightPixels / dp < 700;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(px(16), px(8), px(16), 0);

        // brand row: mark + name, refresh at the far end
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_stat);
        mark.setImageTintList(ColorStateList.valueOf(Ui.ACCENT));
        top.addView(mark, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Ui.TEXT);
        title.setTextSize(18);
        title.setTypeface(Ui.MEDIUM);
        title.setPadding(px(8), 0, px(8), 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        refresh = new ImageView(this);
        refresh.setImageResource(R.drawable.ic_refresh);
        refresh.setImageTintList(ColorStateList.valueOf(Ui.TEXT2));
        refresh.setScaleType(ImageView.ScaleType.CENTER);
        refresh.setContentDescription("بروزرسانی سرورها");
        refresh.setBackground(borderless());
        refresh.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { refreshAll(true); } });
        top.addView(refresh, new LinearLayout.LayoutParams(px(48), px(48)));
        root.addView(top, new LinearLayout.LayoutParams(-1, px(52)));

        // the connect control, with the chosen server right under it
        int size = px(small ? 132 : 168);
        connect = new ConnectView(this);
        connect.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggle(); } });
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(size, size);
        cl.gravity = Gravity.CENTER_HORIZONTAL;
        cl.topMargin = px(small ? 4 : 20);
        root.addView(connect, cl);

        line1 = new TextView(this);
        line1.setGravity(Gravity.CENTER);
        line1.setTextColor(Ui.TEXT);
        line1.setTextSize(16);
        line1.setTypeface(Ui.MEDIUM);
        line1.setSingleLine(true);
        line1.setEllipsize(TextUtils.TruncateAt.END);
        line1.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(-1, -2);
        l1.topMargin = px(small ? 10 : 20);
        root.addView(line1, l1);
        line2 = new TextView(this);
        line2.setGravity(Gravity.CENTER);
        line2.setTextSize(13);
        line2.setMaxLines(2);
        line2.setEllipsize(TextUtils.TruncateAt.END);
        line2.setPadding(px(8), px(4), px(8), 0);
        root.addView(line2, new LinearLayout.LayoutParams(-1, -2));

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, px(4), 0, px(16));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        list.setAdapter(adapter);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, 0, 1);
        ll.topMargin = px(small ? 6 : 20);
        root.addView(list, ll);
        setContentView(root);

        Svc.listener = new Runnable() { public void run() { ui.post(svcChanged); } };
        renderState();
        rebuildRows();

        // load the native core and saved servers off the UI thread, then download fresh lists
        final String cached = sp.getString("sub", "");
        bg.execute(new Runnable() {
            public void run() {
                final List<Sub.Item> r = Sub.parse(cached, false);
                final List<Sub.Item> m = loadMine();
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        rdx.clear();
                        rdx.addAll(r);
                        mine.clear();
                        mine.addAll(m);
                        loaded = true;
                        dataChanged();
                    }
                });
            }
        });
        refreshAll(false);
    }

    @Override
    protected void onDestroy() {
        Svc.listener = null;
        ui.removeCallbacksAndMessages(null);
        bg.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resyncIke();
        renderState();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(ikeWatch);
        super.onPause();
    }

    // ---------- small helpers ----------

    int px(int v) { return (int) (v * dp + 0.5f); }

    GradientDrawable round(int color, float r, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        if (stroke != 0) g.setStroke(px(1), stroke);
        return g;
    }

    Drawable borderless() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        return getDrawable(tv.resourceId);
    }

    /** Row background: surface card with a ripple, 2dp transparent inset top and bottom (4dp gap between rows). */
    Drawable rowBg(boolean sel) {
        GradientDrawable shape = round(sel ? Ui.SURFACE2 : Ui.SURFACE, px(12), sel ? Ui.ACCENT_DIM : 0);
        GradientDrawable mask = round(0xFFFFFFFF, px(12), 0);
        return new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(0x1FFFFFFF), shape, mask), 0, px(2), 0, px(2));
    }

    Drawable radio(boolean on) {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0);
        ring.setStroke(px(2), on ? Ui.ACCENT : Ui.LINE_STRONG);
        if (!on) return ring;
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Ui.ACCENT);
        return new LayerDrawable(new Drawable[]{ring, new InsetDrawable(dot, px(5))});
    }

    /** System dialogs keep their dark theme; only the buttons take the accent. */
    AlertDialog accent(final AlertDialog d) {
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface di) { tintButtons(d); }
        });
        return d;
    }

    void tintButtons(AlertDialog d) {
        for (int w : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            TextView b = d.getButton(w);
            if (b != null) b.setTextColor(w == AlertDialog.BUTTON_POSITIVE ? Ui.ACCENT : Ui.TEXT2);
        }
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

    /** The personal list from prefs (any thread): manual links, then cached personal subscriptions. */
    List<Sub.Item> loadMine() {
        List<Sub.Item> out = new ArrayList<Sub.Item>();
        JSONObject nm = jobj("names");
        Set<String> seen = new HashSet<String>();
        for (Sub.Item i : Sub.parse(sp.getString("manual", ""), true)) if (seen.add(i.link)) out.add(i);
        JSONObject cache = jobj("psubc");
        for (String u : psubs()) {
            for (Sub.Item i : Sub.parse(cache.optString(u, ""), true)) {
                if (!seen.add(i.link)) continue;
                i.src = u;
                out.add(i);
            }
        }
        for (Sub.Item i : out) {
            String n = nm.optString(i.link, "");
            if (!n.isEmpty()) i.name = n;
        }
        return out;
    }

    void rebuildMine() {
        bg.execute(new Runnable() {
            public void run() {
                final List<Sub.Item> m = loadMine();
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        mine.clear();
                        mine.addAll(m);
                        dataChanged();
                    }
                });
            }
        });
    }

    Sub.Item find(String link) {
        if (link == null) return null;
        if (link.equals(AUTO)) return autoItem;
        for (Sub.Item i : mine) if (i.link.equals(link)) return i;
        for (Sub.Item i : rdx) if (i.link.equals(link)) return i;
        return null;
    }

    String nameOf(String link) {
        Sub.Item i = find(link);
        return i != null ? i.name : "";
    }

    // ---------- UI state ----------

    /** Service state changed: only the connect control and the two lines, plus a throttled list refresh for delays. */
    final Runnable svcChanged = new Runnable() {
        public void run() {
            renderState();
            listSoon();
        }
    };

    final Runnable listNow = new Runnable() {
        public void run() { adapter.notifyDataSetChanged(); }
    };
    boolean listQueued;

    /** At most one list redraw per 250 ms while delay results stream in. */
    void listSoon() {
        if (listQueued) return;
        listQueued = true;
        ui.postDelayed(new Runnable() {
            public void run() {
                listQueued = false;
                adapter.notifyDataSetChanged();
            }
        }, 250);
    }

    void dataChanged() {
        if (!AUTO.equals(selected) && find(selected) == null && loaded && !(mine.isEmpty() && rdx.isEmpty())) selected = AUTO;
        rebuildRows();
        renderState();
    }

    void renderState() {
        int s = Svc.state;
        connect.setState(s);
        String a, b = "";
        int bc = Ui.TEXT2;
        boolean autoSel = AUTO.equals(selected);
        if (s == Svc.CONNECTED) {
            String n = nameOf(Svc.link);
            a = n.isEmpty() ? "وصل" : n;
            if (Svc.ike) b = "IKEv2 · کلاینت خود اندروید";
            else if (Svc.auto) b = "انتخاب خودکار" + (Svc.delay > 0 ? " · \u200E" + Svc.delay + " ms" : "");
            else b = "انتخاب دستی";
        } else if (s == Svc.CONNECTING) {
            a = Svc.auto ? autoItem.name : nameOf(selected);
            b = Svc.phase.isEmpty() ? "در حال اتصال" : Svc.phase;
        } else {
            if (autoSel) {
                a = autoItem.name;
                String last = nameOf(sp.getString("lastok", ""));
                b = last.isEmpty() ? "سریع‌ترین سرور را پیدا می‌کند و وصل می‌شود" : "دفعه قبل: " + last;
            } else {
                Sub.Item it = find(selected);
                a = it != null ? it.name : "";
                b = it != null ? proto(it.link) : "";
            }
            if (!loaded || (mine.isEmpty() && rdx.isEmpty())) b = refreshing ? "در حال دریافت سرورها" : b;
            if (!TextUtils.isEmpty(Svc.error)) { b = Svc.error; bc = Ui.ERR; }
        }
        line1.setText(a);
        line2.setText(b);
        line2.setTextColor(bc);
    }

    void rebuildRows() {
        rows.clear();
        rows.add(new Header("انتخاب سرور", pinging ? "در حال تست" : "تست پینگ", new Runnable() { public void run() { pingAll(); } }));
        rows.add(autoItem);
        rows.add(new Header("کانفیگ‌های من", "افزودن", new Runnable() { public void run() { addDialog(); } }));
        if (mine.isEmpty() && loaded) rows.add("هنوز کانفیگی نداری. با «افزودن» لینک یا اشتراک خودت را بگذار");
        rows.addAll(mine);
        rows.add(new Header("سرورهای RDX", null, null));
        if (rdx.isEmpty()) rows.add(refreshing || !loaded ? "در حال دریافت" : "سروری نیامد؛ بروزرسانی را بزن");
        rows.addAll(rdx);
        adapter.notifyDataSetChanged();
    }

    // ---------- network ----------

    void refreshAll(final boolean manual) {
        if (refreshing) return;
        refreshing = true;
        refresh.setEnabled(false);
        refresh.animate().alpha(0.4f).setDuration(120).start();
        if (manual) renderState();
        final List<String> subs = psubs();
        bg.execute(new Runnable() {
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
                final List<Sub.Item> m = loadMine();
                final String fe = err;
                final List<Sub.Item> fg = got;
                final int fpf = pfail;
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        refreshing = false;
                        refresh.setEnabled(true);
                        refresh.animate().alpha(1f).setDuration(120).start();
                        if (fg != null && !fg.isEmpty()) {
                            rdx.clear();
                            rdx.addAll(fg);
                            if (manual) Toast.makeText(MainActivity.this, fg.size() + " سرور RDX", Toast.LENGTH_SHORT).show();
                        } else if (manual || rdx.isEmpty()) {
                            Toast.makeText(MainActivity.this, fe, Toast.LENGTH_LONG).show();
                        }
                        if (fpf > 0 && manual) Toast.makeText(MainActivity.this, fpf + " اشتراک شخصی دریافت نشد", Toast.LENGTH_LONG).show();
                        mine.clear();
                        mine.addAll(m);
                        loaded = true;
                        dataChanged();
                    }
                });
            }
        });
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
        help.setText("یک یا چند لینک، هر کدام در یک خط، یا لینک اشتراک https");
        help.setTextColor(Ui.TEXT2);
        help.setTextSize(13);
        box.addView(help);
        final EditText e = new EditText(this);
        e.setHint("vless  vmess  trojan  ss  ssh  IKEv2  https");
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.TEXT3);
        e.setTextSize(13);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setMinLines(3);
        e.setMaxLines(6);
        e.setGravity(Gravity.TOP | Gravity.LEFT);
        e.setTextDirection(View.TEXT_DIRECTION_LTR);
        e.setBackground(round(Ui.SURFACE, px(12), Ui.LINE_STRONG));
        e.setPadding(px(12), px(8), px(12), px(8));
        String c = clip();
        if (c.contains("://")) e.setText(c);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.topMargin = px(8);
        box.addView(e, el);

        final AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("افزودن کانفیگ شخصی")
                .setView(box)
                .setPositiveButton("افزودن", null)
                .setNeutralButton("چسباندن", null)
                .setNegativeButton("لغو", null)
                .create();
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface di) {
                tintButtons(d);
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
        for (String l : rest.toString().split("\n")) if (Sub.supported(l.trim())) tried++;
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
            else if (tried == 0) why = "لینکی پیدا نشد؛ vless، vmess، trojan، ss، ssh، IKEv2 یا لینک اشتراک";
            else why = "این نوع کانفیگ در این برنامه پشتیبانی نمی‌شود";
            Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            return false;
        }
        mine.addAll(newItems(got, have, firstNew));
        if (firstNew != null) {
            selected = firstNew;
            sp.edit().putString("sel", selected).apply();
        }
        StringBuilder msg = new StringBuilder();
        if (added > 0) msg.append(added).append(" کانفیگ اضافه شد");
        if (!fresh.isEmpty()) msg.append(msg.length() > 0 ? " · " : "").append("اشتراک در حال دریافت");
        if (bad > 0) msg.append(" · ").append(bad).append(" مورد پشتیبانی نشد");
        if (dup > 0) msg.append(" · ").append(dup).append(" تکراری");
        Toast.makeText(this, msg.toString(), Toast.LENGTH_LONG).show();
        dataChanged();
        rebuildMine(); // exact order and names from prefs, in the background
        return true;
    }

    /** Items just added, so the list shows them at once (rebuildMine replaces them moments later). */
    List<Sub.Item> newItems(List<Sub.Item> got, Set<String> have, String firstNew) {
        List<Sub.Item> out = new ArrayList<Sub.Item>();
        if (firstNew == null) return out;
        Set<String> old = new HashSet<String>();
        for (Sub.Item i : mine) old.add(i.link);
        for (Sub.Item i : got) if (!old.contains(i.link) && have.contains(i.link)) { out.add(i); old.add(i.link); }
        return out;
    }

    void fetchNewSubs(final List<String> urls) {
        bg.execute(new Runnable() {
            public void run() {
                int ok = 0, fail = 0;
                for (String u : urls) if (fetchPersonal(u)) ok++; else fail++;
                final int fo = ok, ff = fail;
                final List<Sub.Item> m = loadMine();
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        mine.clear();
                        mine.addAll(m);
                        dataChanged();
                        Toast.makeText(MainActivity.this, ff == 0 ? "اشتراک اضافه شد"
                                : (fo > 0 ? "بعضی اشتراک‌ها دریافت نشدند" : "اشتراک دریافت نشد؛ لینک یا اینترنت را چک کن. با بروزرسانی دوباره امتحان می‌شود"),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    static String proto(String link) {
        if (Sub.kind(link) == Sub.IKE) return "IKEv2";
        int i = link.indexOf("://");
        String p = i > 0 ? link.substring(0, i).toLowerCase() : "";
        if (p.equals("ss")) return "Shadowsocks";
        if (p.equals("ssh")) return "SSH";
        if (p.equals("vless")) return "VLESS";
        if (p.equals("vmess")) return "VMess";
        if (p.equals("trojan")) return "Trojan";
        return p.isEmpty() ? "لینک" : p;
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
        e.setTextColor(Ui.TEXT);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(px(20), px(8), px(20), 0);
        f.addView(e);
        accent(new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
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
                        if (!n.isEmpty()) { it.name = n; dataChanged(); }
                        rebuildMine();
                    }
                })
                .setNegativeButton("لغو", null).create()).show();
    }

    void confirmDelete(final Sub.Item it) {
        final boolean fromSub = it.src != null;
        accent(new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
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
                            List<Sub.Item> keep = new ArrayList<Sub.Item>();
                            for (Sub.Item i : mine) if (!it.src.equals(i.src)) keep.add(i);
                            mine.clear();
                            mine.addAll(keep);
                        } else {
                            StringBuilder sb = new StringBuilder();
                            for (Sub.Item i : mine) if (i.src == null && !i.link.equals(it.link)) sb.append(i.link).append('\n');
                            JSONObject nm = jobj("names");
                            nm.remove(it.link);
                            sp.edit().putString("manual", sb.toString().trim()).putString("names", nm.toString()).apply();
                            mine.remove(it);
                        }
                        dataChanged();
                    }
                })
                .setNegativeButton("لغو", null).create()).show();
    }

    // ---------- ping / connect ----------

    /** Real delay test through each Xray/SSH server, 4 at a time. IKEv2 runs in Android's own client and is not tested. */
    void pingAll() {
        if (pinging) return;
        final List<Sub.Item> snap = new ArrayList<Sub.Item>();
        for (Sub.Item i : mine) if (i.kind != Sub.IKE) snap.add(i);
        for (Sub.Item i : rdx) if (i.kind != Sub.IKE) snap.add(i);
        if (snap.isEmpty()) return;
        pinging = true;
        for (Sub.Item i : snap) Sub.DELAYS.put(i.link, 0);
        rebuildRows();
        final int[] left = {snap.size()};
        for (final Sub.Item i : snap) {
            Sub.TEST.execute(new Runnable() {
                public void run() {
                    Sub.delay(i.link, 5000);
                    ui.post(new Runnable() {
                        public void run() {
                            if (--left[0] == 0) { pinging = false; rebuildRows(); }
                            else listSoon();
                        }
                    });
                }
            });
        }
    }

    void toggle() {
        if (Svc.state != Svc.IDLE) {
            Svc.requestStop(this);
            return;
        }
        Sub.Item it = find(selected);
        if (it == null || (it != autoItem && it.kind == Sub.IKE && !ikeOk)) it = autoItem;
        if (it == autoItem && autoLinks().isEmpty()) {
            Toast.makeText(this, loaded ? "سروری نیست؛ بروزرسانی را بزن" : "سرورها هنوز آماده نیستند", Toast.LENGTH_SHORT).show();
            return;
        }
        if (it.kind == Sub.IKE) { startIke(it); return; }
        Intent prep;
        try { prep = VpnService.prepare(this); } catch (Exception e) { prep = null; }
        if (prep != null) {
            try { startActivityForResult(prep, REQ_VPN); }
            catch (Exception e) { Toast.makeText(this, "این گوشی اجازه VPN نمی‌دهد", Toast.LENGTH_LONG).show(); }
        } else start();
    }

    List<Sub.Item> autoLinks() {
        List<Sub.Item> out = new ArrayList<Sub.Item>();
        for (Sub.Item i : mine) if (i.kind != Sub.IKE) out.add(i);
        for (Sub.Item i : rdx) if (i.kind != Sub.IKE) out.add(i);
        return out;
    }

    /** Start (or switch to) the selected Xray/SSH server, or auto mode. The UI flips to "connecting" at once. */
    void start() {
        Sub.Item it = find(selected);
        if (it == null) it = autoItem;
        Intent i = new Intent(this, Svc.class);
        if (it == autoItem) {
            List<Sub.Item> c = autoLinks();
            if (c.isEmpty()) return;
            String[] links = new String[c.size()], names = new String[c.size()];
            for (int k = 0; k < c.size(); k++) { links[k] = c.get(k).link; names[k] = c.get(k).name; }
            i.setAction("auto").putExtra("links", links).putExtra("names", names);
        } else {
            i.putExtra("link", it.link).putExtra("name", it.name);
        }
        Svc.request(this, i);
    }

    void startIke(final Sub.Item it) {
        if (!ikeOk) {
            Toast.makeText(this, "IKEv2 فقط روی اندروید ۱۱ و بالاتر کار می‌کند", Toast.LENGTH_LONG).show();
            return;
        }
        IkeLink.Profile p = IkeLink.parse(it.link);
        if (p == null) { Toast.makeText(this, "این کانفیگ IKEv2 خوانده نشد", Toast.LENGTH_LONG).show(); return; }
        Intent consent;
        try {
            consent = Ike.provision(this, p);
        } catch (SecurityException e) {
            Toast.makeText(this, "یک VPN همیشه‌روشن دیگر روی گوشی فعال است؛ اول آن را خاموش کن", Toast.LENGTH_LONG).show();
            return;
        } catch (Exception e) {
            Toast.makeText(this, "اندروید این پروفایل IKEv2 را نپذیرفت", Toast.LENGTH_LONG).show();
            return;
        }
        if (consent != null) {
            pendingIke = it;
            try { startActivityForResult(consent, REQ_IKE); }
            catch (Exception e) { Toast.makeText(this, "این گوشی اجازه VPN نمی‌دهد", Toast.LENGTH_LONG).show(); }
            return;
        }
        Svc.requestIke(this, it.link, it.name);
        ui.postDelayed(ikeWatch, 2000);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_VPN && req != REQ_IKE) return;
        if (res != RESULT_OK) {
            Toast.makeText(this, "اجازه VPN داده نشد", Toast.LENGTH_SHORT).show();
            return;
        }
        if (req == REQ_IKE) {
            if (pendingIke != null) {
                Svc.requestIke(this, pendingIke.link, pendingIke.name);
                ui.postDelayed(ikeWatch, 2000);
            }
            pendingIke = null;
        } else start();
    }

    /** IKEv2 lives in the system, not in this app: notice when it is turned off from settings. */
    final Runnable ikeWatch = new Runnable() {
        public void run() {
            if (!Svc.ike || isFinishing()) return;
            resyncIke();
            ui.postDelayed(this, 2500);
        }
    };

    void resyncIke() {
        if (!ikeOk) return;
        int st = Ike.state(this);
        if (Svc.ike && Svc.state == Svc.CONNECTED && (st == Ike.DOWN || st == Ike.FAILED)) {
            Svc.ike = false;
            Svc.set(Svc.IDLE, "");
        } else if (!Svc.ike && Svc.state == Svc.IDLE && Build.VERSION.SDK_INT >= 33 && st == Ike.UP) {
            // app reopened while the system IKEv2 session is still up
            Svc.ike = true;
            Svc.link = sp.getString("ikelink", "");
            Svc.state = Svc.CONNECTED;
            ui.postDelayed(ikeWatch, 2500);
        }
        if (Svc.ike) { ui.removeCallbacks(ikeWatch); ui.postDelayed(ikeWatch, 2500); }
    }

    void select(Sub.Item it) {
        if (it != autoItem && it.kind == Sub.IKE && !ikeOk) {
            Toast.makeText(this, "IKEv2 فقط روی اندروید ۱۱ و بالاتر کار می‌کند", Toast.LENGTH_LONG).show();
            return;
        }
        boolean changed = !it.link.equals(selected);
        selected = it.link;
        sp.edit().putString("sel", selected).apply();
        adapter.notifyDataSetChanged();
        renderState();
        if (!changed || Svc.state == Svc.IDLE) return;
        // switching while connected: Xray/SSH to Xray/SSH keeps the tunnel and only restarts the core
        if (it.kind == Sub.IKE) { Svc.requestStop(this); startIke(it); }
        else if (!Svc.ike) start();
        else toggleAfterIke();
    }

    void toggleAfterIke() {
        Intent prep;
        try { prep = VpnService.prepare(this); } catch (Exception e) { prep = null; }
        if (prep != null) {
            Svc.requestStop(this);
            try { startActivityForResult(prep, REQ_VPN); } catch (Exception ignored) { }
        } else start();
    }

    // ---------- list ----------

    class Adapter extends BaseAdapter {
        public int getCount() { return rows.size(); }
        public Object getItem(int i) { return rows.get(i); }
        public long getItemId(int i) { return i; }
        public int getViewTypeCount() { return 3; }
        public int getItemViewType(int i) {
            Object o = rows.get(i);
            return o instanceof Header ? 0 : (o instanceof String ? 1 : 2);
        }
        public boolean areAllItemsEnabled() { return false; }
        public boolean isEnabled(int i) { return getItemViewType(i) == 2; }

        public View getView(int pos, View v, ViewGroup parent) {
            Object o = rows.get(pos);
            if (o instanceof Header) return header((Header) o, v);
            if (o instanceof String) {
                TextView h = v != null ? (TextView) v : new TextView(MainActivity.this);
                h.setText((String) o);
                h.setTextColor(Ui.TEXT3);
                h.setTextSize(13);
                h.setPadding(px(4), px(8), px(4), px(8));
                return h;
            }
            return item((Sub.Item) o, v);
        }

        View header(final Header hd, View v) {
            LinearLayout row;
            TextView t, act;
            if (v != null) {
                row = (LinearLayout) v;
                TextView[] k = (TextView[]) row.getTag();
                t = k[0]; act = k[1];
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(4), px(12), 0, px(2));
                t = new TextView(MainActivity.this);
                t.setTextColor(Ui.TEXT2);
                t.setTextSize(13);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                act = new TextView(MainActivity.this);
                act.setTextColor(Ui.ACCENT);
                act.setTextSize(14);
                act.setTypeface(Ui.MEDIUM);
                act.setGravity(Gravity.CENTER);
                act.setPadding(px(12), 0, px(12), 0);
                act.setMinWidth(px(48));
                act.setBackground(borderless());
                row.addView(act, new LinearLayout.LayoutParams(-2, px(40)));
                row.setTag(new TextView[]{t, act});
            }
            t.setText(hd.title);
            if (hd.action == null) {
                act.setVisibility(View.INVISIBLE);
                act.setOnClickListener(null);
            } else {
                act.setVisibility(View.VISIBLE);
                act.setText(hd.action);
                act.setEnabled(!pinging || !"در حال تست".equals(hd.action));
                act.setTextColor(act.isEnabled() ? Ui.ACCENT : Ui.TEXT3);
                act.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { hd.run.run(); } });
            }
            return row;
        }

        View item(final Sub.Item it, View v) {
            LinearLayout row;
            View dot;
            TextView name, sub, ping, more;
            Drawable[] bgs;
            if (v != null) {
                row = (LinearLayout) v;
                Object[] t = (Object[]) row.getTag();
                dot = (View) t[0]; name = (TextView) t[1]; sub = (TextView) t[2]; ping = (TextView) t[3]; more = (TextView) t[4];
                bgs = (Drawable[]) t[5];
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(px(14), px(12), px(14), px(12));
                row.setMinimumHeight(px(60));
                dot = new View(MainActivity.this);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(px(18), px(18));
                dl.setMarginEnd(px(12));
                row.addView(dot, dl);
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
                sub.setTextColor(Ui.TEXT2);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(sub);
                row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
                ping = new TextView(MainActivity.this);
                ping.setTextSize(13);
                ping.setTextDirection(View.TEXT_DIRECTION_LTR);
                if (Build.VERSION.SDK_INT >= 21) ping.setFontFeatureSettings("tnum");
                ping.setPadding(px(8), 0, 0, 0);
                row.addView(ping);
                more = new TextView(MainActivity.this);
                more.setText("\u22EE"); // vertical ellipsis glyph
                more.setTextSize(20);
                more.setTextColor(Ui.TEXT2);
                more.setGravity(Gravity.CENTER);
                more.setFocusable(false);
                more.setContentDescription("گزینه‌ها");
                more.setBackground(borderless());
                row.addView(more, new LinearLayout.LayoutParams(px(40), px(44)));
                bgs = new Drawable[]{rowBg(false), rowBg(true), radio(false), radio(true)};
                row.setTag(new Object[]{dot, name, sub, ping, more, bgs});
            }
            boolean sel = it.link.equals(selected);
            boolean off = it.kind == Sub.IKE && !ikeOk;
            row.setBackground(sel ? bgs[1] : bgs[0]);
            dot.setBackground(sel ? bgs[3] : bgs[2]);
            name.setText(it.name);
            name.setTextColor(off ? Ui.TEXT3 : Ui.TEXT);
            name.setTypeface(sel ? Ui.MEDIUM : android.graphics.Typeface.DEFAULT);
            String s;
            if (it == autoItem) {
                if (Svc.state == Svc.CONNECTED && Svc.auto && !Svc.ike) s = "الان: " + nameOf(Svc.link);
                else {
                    String last = nameOf(sp.getString("lastok", ""));
                    s = last.isEmpty() ? "سریع‌ترین سرور، خودکار" : "دفعه قبل: " + last;
                }
            } else if (off) s = "IKEv2 · فقط اندروید ۱۱ و بالاتر";
            else if (it.src != null) s = proto(it.link) + " · از اشتراک " + host(it.src);
            else if (it.manual) s = proto(it.link) + " · شخصی";
            else s = proto(it.link);
            sub.setText(s);
            Integer d = it == autoItem || it.kind == Sub.IKE ? null : Sub.DELAYS.get(it.link);
            if (d == null) ping.setText("");
            else if (d == 0) ping.setText("…");
            else if (d < 0) ping.setText("ناموفق");
            else ping.setText(d + " ms");
            ping.setTextColor(d != null && d < 0 ? Ui.ERR : Ui.TEXT2);
            if (it.manual) {
                more.setVisibility(View.VISIBLE);
                more.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { itemMenu(it); } });
                row.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { itemMenu(it); return true; } });
            } else {
                more.setVisibility(View.GONE);
                more.setOnClickListener(null);
                row.setOnLongClickListener(null);
                row.setLongClickable(false);
            }
            row.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { select(it); } });
            return row;
        }
    }

    static String host(String u) {
        try { return new java.net.URL(u).getHost(); } catch (Exception e) { return u; }
    }
}
