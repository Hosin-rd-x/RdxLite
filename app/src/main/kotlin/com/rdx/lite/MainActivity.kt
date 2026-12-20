package com.rdx.lite

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color as AColor
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rdx.lite.data.ProfileCountry
import com.rdx.lite.data.RemoteLayout
import com.rdx.lite.data.VpnProfile
import com.rdx.lite.ui.home.ConnectionState
import com.rdx.lite.ui.home.HomeLocation
import com.rdx.lite.ui.home.PortalHome
import com.rdx.lite.ui.servers.AddDialog
import com.rdx.lite.ui.servers.DeleteDialog
import com.rdx.lite.ui.servers.ExpressivePillBar
import com.rdx.lite.ui.servers.RenameDialog
import com.rdx.lite.ui.servers.ServersActions
import com.rdx.lite.ui.servers.ServersScreen
import com.rdx.lite.ui.servers.ServersUi
import com.rdx.lite.ui.servers.countryName
import com.rdx.lite.ui.servers.singleName
import com.rdx.lite.ui.theme.ZedSecureTheme
import hev.htproxy.TProxyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor

/**
 * RDX VPN Lite main screen (v1.3.0; renamed back from «ریحانه VPN» in 1.3.1): RDX VPN's own Compose UI (Portal home + servers page),
 * driven by the same logic as v1.2.0 (auto best server, personal configs and subscriptions,
 * IKEv2 on Android 11+, saved keys sel/v12/manual/psubs/psubc/names/sub/lastok/ikelink).
 */
class MainActivity : ComponentActivity() {
    companion object {
        const val AUTO = ServersUi.AUTO_ID
        const val REQ_VPN = 7
        const val REQ_IKE = 8
    }

    private val ui = Handler(Looper.getMainLooper())
    /** Parsing, prefs and downloads: one background thread, so nothing heavy runs on the UI thread. */
    private val bg: ExecutorService = Executors.newSingleThreadExecutor()
    private val prefLock = Any()
    private lateinit var sp: SharedPreferences

    private var mine: List<Sub.Item> = emptyList()   // manual + personal subscriptions
    private var rdx: List<Sub.Item> = emptyList()    // RDX subscription
    private var layout: RemoteLayout = RemoteLayout.DEFAULT
    private var selected = AUTO
    private var loaded = false
    private var refreshing = false
    private var ikeOk = false
    private var pendingIke: Sub.Item? = null
    private var pingLeft = 0

    /** Bumped on every change; the Compose tree reads it and redraws from the fields above. */
    private var tick by mutableIntStateOf(0)
    private var tab by mutableIntStateOf(0)
    private var dialog by mutableStateOf<Dlg?>(null)

    private sealed interface Dlg {
        data class Add(val initial: String) : Dlg
        data class Rename(val link: String, val name: String) : Dlg
        data class Delete(val link: String, val name: String, val src: String?) : Dlg
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        sp = getSharedPreferences("rdx", MODE_PRIVATE)
        ikeOk = IkeLink.supported(this)
        // v1.2.0: auto (best server) becomes the default once; a later manual pick is remembered
        if (!sp.contains("v12")) sp.edit().putString("sel", AUTO).putBoolean("v12", true).apply()
        selected = sp.getString("sel", AUTO) ?: AUTO
        RemoteLayout.parse(sp.getString("layout", "") ?: "")?.let { layout = it }

        Svc.listener = Runnable { ui.post(svcChanged) }

        setContent { App() }

        // load saved servers off the UI thread, then download fresh lists
        val cached = sp.getString("sub", "") ?: ""
        bg.execute {
            val r = Sub.parse(cached, false)
            val m = loadMine()
            ui.post {
                if (isFinishing) return@post
                rdx = r
                mine = m
                loaded = true
                dataChanged()
            }
        }
        refreshAll(false)
    }

    override fun onDestroy() {
        Svc.listener = null
        ui.removeCallbacksAndMessages(null)
        bg.shutdown()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        resyncIke()
        bump()
    }

    override fun onPause() {
        ui.removeCallbacks(ikeWatch)
        super.onPause()
    }

    private fun bump() { tick++ }

    private fun toast(s: String, long: Boolean = false) =
        Toast.makeText(this, s, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    // ---------- Compose ----------

    @Composable
    private fun App() {
        ZedSecureTheme {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
                    val t = tick
                    BackHandler(enabled = tab == 1) { tab = 0 }
                    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val pad = PaddingValues(top = top, bottom = navInset + 82.dp)
                    Box(Modifier.fillMaxSize()) {
                        if (tab == 0) HomeTab(pad, t) else ServersTab(pad, t)
                        Box(Modifier.align(Alignment.BottomCenter)) {
                            ExpressivePillBar(current = tab, onSelect = { tab = it })
                        }
                    }
                    Dialogs()
                }
            }
        }
    }

    @Composable
    @Suppress("UNUSED_PARAMETER")
    private fun HomeTab(pad: PaddingValues, t: Int) {
        // read the redraw counter here: Compose skips unused parameters, so passing it alone is not enough
        if (tick < 0 || t < 0) return
        val s = Svc.state
        val state = when (s) {
            Svc.CONNECTED -> ConnectionState.Connected
            Svc.CONNECTING -> ConnectionState.Connecting
            else -> if (!Svc.error.isNullOrEmpty()) ConnectionState.Error else ConnectionState.Idle
        }
        // Elapsed clock and traffic (our own tunnel only; IKEv2 traffic belongs to Android).
        var elapsed by androidx.compose.runtime.remember { mutableIntStateOf(0) }
        var down by androidx.compose.runtime.remember { mutableLongStateOf(0L) }
        var up by androidx.compose.runtime.remember { mutableLongStateOf(0L) }
        var totalDown by androidx.compose.runtime.remember { mutableLongStateOf(0L) }
        var totalUp by androidx.compose.runtime.remember { mutableLongStateOf(0L) }
        val traffic = !Svc.ike
        LaunchedEffect(state, Svc.since, traffic) {
            down = 0; up = 0
            if (state != ConnectionState.Connected) { elapsed = 0; totalDown = 0; totalUp = 0; return@LaunchedEffect }
            var last = stats()
            var lastAt = System.currentTimeMillis()
            while (true) {
                val since = Svc.since
                elapsed = if (since > 0) ((System.currentTimeMillis() - since) / 1000L).toInt() else 0
                delay(1000)
                if (!traffic) continue
                val now = System.currentTimeMillis()
                val cur = stats()
                val secs = ((now - lastAt).coerceAtLeast(1)).toDouble() / 1000.0
                val d = (cur[3] - last[3]).coerceAtLeast(0)
                val u = (cur[1] - last[1]).coerceAtLeast(0)
                totalDown += d
                totalUp += u
                down = (d / secs).toLong()
                up = (u / secs).toLong()
                last = cur
                lastAt = now
            }
        }
        // Fresh ping + exit location of the live connection, through our own core
        // (this app is outside its own tunnel) or direct for Android's IKEv2.
        LaunchedEffect(state, Svc.link) {
            liveExit = null
            if (state != ConnectionState.Connected) return@LaunchedEffect
            val link = Svc.link
            val port = if (Svc.ike) 0 else Svc.PORT
            var first = true
            while (true) {
                val e = withContext(Dispatchers.IO) { Ping.exit(port, first) }
                val prev = liveExit
                if (!first && prev != null) { e.ip = prev.ip; e.city = prev.city; e.cc = prev.cc }
                liveExit = e
                if (e.ms > 0) { Sub.DELAYS[link] = e.ms; Ping.APPROX.remove(link) }
                first = false
                delay(30_000)
            }
        }
        val (name, detail) = ticket()
        val note = when {
            s == Svc.CONNECTING -> Svc.phase.ifEmpty { null }
            s == Svc.IDLE && !Svc.error.isNullOrEmpty() -> Svc.error
            s == Svc.IDLE && (!loaded || (mine.isEmpty() && rdx.isEmpty())) && refreshing -> "در حال دریافت سرورها"
            else -> null
        }
        PortalHome(
            state = state,
            elapsedSeconds = elapsed,
            downloadBps = down,
            uploadBps = up,
            totalDownload = totalDown,
            totalUpload = totalUp,
            showTraffic = traffic,
            note = note,
            noteIsError = s == Svc.IDLE && !Svc.error.isNullOrEmpty(),
            activeConfigName = name,
            activeConfigDetail = detail,
            contentPadding = pad,
            onToggleConnection = { toggle() },
            onBrowseConfigs = { tab = 1 },
            location = homeLocation(s),
        )
    }

    /** The home card: the live exit when connected, otherwise the selected server (or the auto pick once known). */
    private fun homeLocation(s: Int): HomeLocation? {
        val link = when {
            s == Svc.CONNECTED -> Svc.link
            selected == AUTO -> (sp.getString("lastok", "") ?: "").ifEmpty {
                // before the first connect: the server auto would pick from the last ping test
                autoLinks().mapNotNull { x -> Sub.DELAYS[x.link]?.takeIf { it > 0 && Ping.APPROX[x.link] != true }?.let { x.link to it } }
                    .minByOrNull { it.second }?.first.orEmpty()
            }
            else -> selected
        }
        val item = find(link)
        val p = item?.let { profileOf(it) }
        val code = p?.let { ProfileCountry.of(it) }
        val host = p?.address.orEmpty()
        if (s == Svc.CONNECTED) {
            val e = liveExit
            val cc = e?.cc?.takeIf { it.length == 2 } ?: code
            val country = cc?.let { countryName(it) }.orEmpty()
            val city = e?.city.orEmpty()
            val title = when {
                city.isNotBlank() && country.isNotBlank() -> "$city، $country"
                country.isNotBlank() -> country
                else -> p?.let { singleName(it, layout) } ?: "وصل"
            }
            return HomeLocation(
                countryCode = cc,
                title = title,
                address = e?.ip?.takeIf { it.isNotBlank() } ?: host,
                ping = when { e == null -> 0; e.ms > 0 -> e.ms; else -> -1 },
            )
        }
        if (p == null) return null
        return HomeLocation(
            countryCode = code,
            title = code?.let { countryName(it) } ?: singleName(p, layout),
            address = host,
            ping = p.lastPingMs,
            approx = p.pingApprox,
        )
    }

    /** Name and second line of the config ticket on the home page. */
    private fun ticket(): Pair<String, String?> {
        val s = Svc.state
        if (s == Svc.CONNECTED) {
            val n = nameOf(Svc.link)
            val b = when {
                Svc.ike -> "IKEv2 · کلاینت خود اندروید"
                Svc.auto -> "انتخاب خودکار" + if (Svc.delay > 0) " · \u2066${Svc.delay} ms\u2069" else ""
                else -> "انتخاب دستی"
            }
            return (n.ifEmpty { "وصل" }) to b
        }
        if (s == Svc.CONNECTING) {
            return (if (Svc.auto) ServersUi.AUTO_TITLE else nameOf(selected)) to null
        }
        if (selected == AUTO) {
            val last = nameOf(sp.getString("lastok", "") ?: "")
            return ServersUi.AUTO_TITLE to (if (last.isEmpty()) "سریع‌ترین سرور را پیدا می‌کند و وصل می‌شود" else "دفعه قبل: $last")
        }
        val it = find(selected)
        return (if (it != null) nameOf(it.link) else ServersUi.AUTO_TITLE) to null
    }

    @Composable
    @Suppress("UNUSED_PARAMETER")
    private fun ServersTab(pad: PaddingValues, t: Int) {
        // read the redraw counter here: Compose skips unused parameters, so passing it alone is not enough
        if (tick < 0 || t < 0) return
        val autoLive = Svc.state == Svc.CONNECTED && Svc.auto && !Svc.ike
        val autoLine = if (autoLive) "الان: " + nameOf(Svc.link) + (if (Svc.delay > 0) " · \u2066${Svc.delay} ms\u2069" else "")
        else {
            val last = nameOf(sp.getString("lastok", "") ?: "")
            if (last.isEmpty()) "سریع‌ترین سرور، خودکار" else "دفعه قبل: $last"
        }
        val data = ServersUi(
            mine = mine.map { profileOf(it) },
            rdx = rdx.map { profileOf(it) },
            layout = layout,
            activeId = selected,
            autoLine = autoLine,
            autoLive = autoLive,
            loaded = loaded,
            refreshing = refreshing,
            testing = pingLeft > 0,
            fromSub = mine.filter { it.src != null }.map { it.link }.toSet(),
        )
        ServersScreen(
            ui = data,
            actions = serverActions,
            contentPadding = pad,
        )
    }

    private val serverActions = ServersActions(
        onSelect = { select(it) },
        onRefresh = { refreshAll(true) },
        onPing = { pingAll() },
        onStopPing = { stopPing() },
        onAdd = { dialog = Dlg.Add(clip().takeIf { it.contains("://") } ?: "") },
        onRename = { p -> dialog = Dlg.Rename(p.id, p.name) },
        onCopy = { p -> copy(p.id) },
        onDelete = { p -> dialog = Dlg.Delete(p.id, p.name, find(p.id)?.src) },
    )

    @Composable
    private fun Dialogs() {
        when (val d = dialog) {
            is Dlg.Add -> AddDialog(
                initial = d.initial,
                readClipboard = { clip() },
                onAdd = { addText(it) },
                onEmptyClipboard = { toast("کلیپ‌بورد خالی است") },
                onDismiss = { dialog = null },
            )
            is Dlg.Rename -> RenameDialog(
                current = d.name,
                onSave = { rename(d.link, it) },
                onDismiss = { dialog = null },
            )
            is Dlg.Delete -> DeleteDialog(
                message = if (d.src != null) "این اشتراک و همه کانفیگ‌هایش حذف شود؟" else "این کانفیگ حذف شود؟\n" + d.name,
                onDelete = { delete(d.link) },
                onDismiss = { dialog = null },
            )
            null -> Unit
        }
    }

    private fun stats(): LongArray = runCatching {
        if (TProxyService.TProxyIsRunning()) TProxyService.TProxyGetStats() ?: LongArray(4) else LongArray(4)
    }.getOrDefault(LongArray(4)).let { if (it.size >= 4) it else LongArray(4) }

    private val ikeHosts = HashMap<String, String>()
    private var liveExit by mutableStateOf<Ping.Exit?>(null)

    /** One list row as RDX VPN's profile model. */
    private fun profileOf(i: Sub.Item): VpnProfile {
        val hp = runCatching { Sub.hostPort(i.link) }.getOrNull()
        val off = i.kind == Sub.IKE && !ikeOk
        val p = proto(i.link)
        val label = when {
            off -> "IKEv2 · فقط اندروید ۱۱ و بالاتر"
            i.src != null -> "$p · از اشتراک ${host(i.src)}"
            i.manual -> "$p · شخصی"
            else -> p
        }
        val d = Sub.DELAYS[i.link]
        val ikeHost = if (i.kind == Sub.IKE && !i.manual) ikeHosts.getOrPut(i.link) { IkeLink.parse(i.link)?.server.orEmpty() } else ""
        return VpnProfile(
            id = i.link,
            name = i.name,
            protocol = p,
            transportLabel = label,
            address = if (i.manual) "" else if (i.kind == Sub.IKE) ikeHost else hp?.getOrNull(0).orEmpty(),
            port = if (i.manual || i.kind == Sub.IKE) 0 else hp?.getOrNull(1)?.toIntOrNull() ?: 0,
            lastPingMs = d,
            pingApprox = (d ?: 0) > 0 && Ping.APPROX[i.link] == true,
            isCustom = i.manual,
            disabled = off,
        )
    }

    // ---------- stored data ----------

    private fun jobj(key: String): JSONObject =
        runCatching { JSONObject(sp.getString(key, "{}") ?: "{}") }.getOrElse { JSONObject() }

    private fun psubs(): MutableList<String> {
        val out = ArrayList<String>()
        runCatching {
            val a = JSONArray(sp.getString("psubs", "[]") ?: "[]")
            for (i in 0 until a.length()) out.add(a.getString(i))
        }
        return out
    }

    /** The personal list from prefs (any thread): manual links, then cached personal subscriptions. */
    private fun loadMine(): List<Sub.Item> {
        val out = ArrayList<Sub.Item>()
        val nm = jobj("names")
        val seen = HashSet<String>()
        for (i in Sub.parse(sp.getString("manual", "") ?: "", true)) if (seen.add(i.link)) out.add(i)
        val cache = jobj("psubc")
        for (u in psubs()) {
            for (i in Sub.parse(cache.optString(u, ""), true)) {
                if (!seen.add(i.link)) continue
                i.src = u
                out.add(i)
            }
        }
        for (i in out) {
            val n = nm.optString(i.link, "")
            if (n.isNotEmpty()) i.name = n
        }
        return out
    }

    private fun rebuildMine() {
        bg.execute {
            val m = loadMine()
            ui.post {
                if (isFinishing) return@post
                mine = m
                dataChanged()
            }
        }
    }

    private fun find(link: String?): Sub.Item? {
        if (link == null || link == AUTO) return null
        return mine.firstOrNull { it.link == link } ?: rdx.firstOrNull { it.link == link }
    }

    /** Short Persian label for home/auto lines ("سوئد ⟫ VLESS"); personal configs keep their own name. */
    private fun nameOf(link: String?): String = find(link)?.let { com.rdx.lite.ui.servers.singleName(profileOf(it), layout) } ?: ""

    // ---------- UI state ----------

    private val svcChanged = Runnable { listSoon() }

    private var listQueued = false

    /** At most one redraw per 250 ms while delay results stream in. */
    private fun listSoon() {
        if (listQueued) return
        listQueued = true
        ui.postDelayed({
            listQueued = false
            bump()
        }, 250)
    }

    private fun dataChanged() {
        if (selected != AUTO && find(selected) == null && loaded && !(mine.isEmpty() && rdx.isEmpty())) selected = AUTO
        bump()
    }

    // ---------- network ----------

    private fun refreshAll(manual: Boolean) {
        if (refreshing) return
        refreshing = true
        bump()
        val subs = psubs()
        bg.execute {
            var err: String? = null
            var got: List<Sub.Item>? = null
            try {
                val t = Sub.fetch()
                got = Sub.parse(t, false)
                if (got.isEmpty()) err = "سروری در اشتراک RDX پیدا نشد"
                else sp.edit().putString("sub", t).apply()
            } catch (e: Exception) {
                err = "دریافت سرورها نشد؛ اینترنت را چک کن"
            }
            // The list shape (dropdowns, order) from Hossein's server; the last good copy stays on failure.
            val lay = runCatching { Sub.fetch(RemoteLayout.URL) }.getOrNull()
            val parsed = lay?.let { RemoteLayout.parse(it) }
            if (parsed != null) sp.edit().putString("layout", lay).apply()
            var pfail = 0
            for (u in subs) if (!fetchPersonal(u)) pfail++
            val m = loadMine()
            ui.post {
                if (isFinishing) return@post
                refreshing = false
                if (parsed != null) layout = parsed
                val g = got
                if (g != null && g.isNotEmpty()) {
                    rdx = g
                    if (manual) toast("${g.size} سرور RDX")
                } else if (manual || rdx.isEmpty()) {
                    toast(err ?: "دریافت سرورها نشد؛ اینترنت را چک کن", true)
                }
                if (pfail > 0 && manual) toast("$pfail اشتراک شخصی دریافت نشد", true)
                mine = m
                loaded = true
                dataChanged()
            }
        }
    }

    /** Download one personal subscription into the cache (background thread). */
    private fun fetchPersonal(u: String): Boolean = try {
        val t = Sub.fetch(u)
        if (Sub.parse(t, true).isEmpty()) false
        else synchronized(prefLock) {
            if (!psubs().contains(u)) false // removed meanwhile
            else {
                val c = jobj("psubc")
                c.put(u, t)
                sp.edit().putString("psubc", c.toString()).apply()
                true
            }
        }
    } catch (e: Exception) {
        false
    }

    // ---------- personal configs ----------

    private fun clip(): String = try {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
        if (cm != null && cm.hasPrimaryClip()) cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: ""
        else ""
    } catch (e: Exception) {
        ""
    }

    /** Adds links and/or subscription URLs. Returns true if something was accepted. */
    private fun addText(input: String): Boolean {
        val text = input.trim()
        if (text.isEmpty()) return false
        val urls = ArrayList<String>()
        val rest = StringBuilder()
        for (tok in text.split(Regex("\\s+"))) {
            val low = tok.lowercase()
            if (low.startsWith("http://") || low.startsWith("https://")) urls.add(tok) else rest.append(tok).append('\n')
        }
        var tried = 0
        for (l in rest.toString().split("\n")) if (Sub.supported(l.trim())) tried++
        val got = Sub.parse(rest.toString(), true)
        if (tried == 0) tried = got.size // base64 blob of links
        val have = HashSet<String>()
        for (i in mine) have.add(i.link)
        val add = StringBuilder()
        var firstNew: String? = null
        var added = 0
        var dup = 0
        for (i in got) {
            if (!have.add(i.link)) { dup++; continue }
            if (firstNew == null) firstNew = i.link
            add.append(i.link).append('\n')
            added++
        }
        val bad = maxOf(0, tried - got.size)
        if (added > 0) {
            val m = sp.getString("manual", "") ?: ""
            sp.edit().putString("manual", (if (m.isEmpty()) "" else m + "\n") + add.toString().trim()).apply()
        }
        val fresh = ArrayList<String>()
        if (urls.isNotEmpty()) {
            synchronized(prefLock) {
                val cur = psubs()
                for (u in urls) if (!cur.contains(u)) { cur.add(u); fresh.add(u) }
                sp.edit().putString("psubs", JSONArray(cur).toString()).apply()
            }
            if (fresh.isNotEmpty()) fetchNewSubs(fresh)
        }
        if (added == 0 && fresh.isEmpty()) {
            val why = when {
                dup > 0 || urls.isNotEmpty() -> "این مورد قبلاً اضافه شده"
                tried == 0 -> "لینکی پیدا نشد؛ vless، vmess، trojan، ss، ssh، IKEv2 یا لینک اشتراک"
                else -> "این نوع کانفیگ در این برنامه پشتیبانی نمی‌شود"
            }
            toast(why, true)
            return false
        }
        if (firstNew != null) {
            val old = mine.map { it.link }.toHashSet()
            mine = mine + got.filter { it.link !in old && it.link in have }.distinctBy { it.link }
            selected = firstNew
            sp.edit().putString("sel", selected).apply()
        }
        val msg = StringBuilder()
        if (added > 0) msg.append(added).append(" کانفیگ اضافه شد")
        if (fresh.isNotEmpty()) msg.append(if (msg.isNotEmpty()) " · " else "").append("اشتراک در حال دریافت")
        if (bad > 0) msg.append(" · ").append(bad).append(" مورد پشتیبانی نشد")
        if (dup > 0) msg.append(" · ").append(dup).append(" تکراری")
        toast(msg.toString(), true)
        dataChanged()
        rebuildMine() // exact order and names from prefs, in the background
        return true
    }

    private fun fetchNewSubs(urls: List<String>) {
        bg.execute {
            var ok = 0
            var fail = 0
            for (u in urls) if (fetchPersonal(u)) ok++ else fail++
            val m = loadMine()
            ui.post {
                if (isFinishing) return@post
                mine = m
                dataChanged()
                toast(
                    when {
                        fail == 0 -> "اشتراک اضافه شد"
                        ok > 0 -> "بعضی اشتراک‌ها دریافت نشدند"
                        else -> "اشتراک دریافت نشد؛ لینک یا اینترنت را چک کن. با به‌روزرسانی دوباره امتحان می‌شود"
                    },
                    true,
                )
            }
        }
    }

    private fun proto(link: String): String {
        if (Sub.kind(link) == Sub.IKE) return "IKEv2"
        val i = link.indexOf("://")
        return when (val p = if (i > 0) link.substring(0, i).lowercase() else "") {
            "ss" -> "Shadowsocks"
            "ssh" -> "SSH"
            "vless" -> "VLESS"
            "vmess" -> "VMess"
            "trojan" -> "Trojan"
            "" -> "لینک"
            else -> p
        }
    }

    private fun host(u: String?): String = try { java.net.URL(u).host } catch (e: Exception) { u ?: "" }

    private fun copy(l: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("config", l))
            toast("کپی شد")
        } catch (ignored: Exception) { }
    }

    private fun rename(link: String, n: String) {
        val nm = jobj("names")
        runCatching { if (n.isEmpty()) nm.remove(link) else nm.put(link, n) }
        sp.edit().putString("names", nm.toString()).apply()
        if (n.isNotEmpty()) {
            find(link)?.name = n
            dataChanged()
        }
        rebuildMine()
    }

    private fun delete(link: String) {
        val it = find(link) ?: return
        val src = it.src
        if (src != null) {
            synchronized(prefLock) {
                val keep = psubs()
                keep.remove(src)
                val c = jobj("psubc")
                c.remove(src)
                sp.edit().putString("psubs", JSONArray(keep).toString()).putString("psubc", c.toString()).apply()
            }
            mine = mine.filter { i -> src != i.src }
        } else {
            val sb = StringBuilder()
            for (i in mine) if (i.src == null && i.link != link) sb.append(i.link).append('\n')
            val nm = jobj("names")
            nm.remove(link)
            sp.edit().putString("manual", sb.toString().trim()).putString("names", nm.toString()).apply()
            mine = mine.filter { i -> i !== it }
        }
        dataChanged()
    }

    // ---------- ping / connect ----------

    /** RDX VPN's ping for every row (Ping.measure): real delay for Xray, TCP for SSH, IKE_SA_INIT for IKEv2. 4 at a time. */
    private fun pingAll() {
        if (pingLeft > 0) return
        val snap = mine + rdx
        if (snap.isEmpty()) return
        pingLeft = snap.size
        for (i in snap) { Sub.DELAYS[i.link] = 0; Ping.APPROX.remove(i.link) }
        bump()
        for (i in snap) {
            Sub.TEST.execute {
                Ping.measure(i.link)
                ui.post {
                    if (pingLeft > 0) pingLeft--
                    if (pingLeft == 0) bump() else listSoon()
                }
            }
        }
    }

    /** Drops the tests still waiting; the few already running finish on their own. */
    private fun stopPing() {
        (Sub.TEST as? ThreadPoolExecutor)?.queue?.clear()
        for ((k, v) in Sub.DELAYS) if (v == 0) Sub.DELAYS.remove(k)
        pingLeft = 0
        bump()
    }

    private fun toggle() {
        if (Svc.state != Svc.IDLE) {
            Svc.requestStop(this)
            return
        }
        var it = find(selected)
        if (it != null && it.kind == Sub.IKE && !ikeOk) it = null
        if (it == null && autoLinks().isEmpty()) {
            toast(if (loaded) "سروری نیست؛ به‌روزرسانی را بزن" else "سرورها هنوز آماده نیستند")
            return
        }
        if (it != null && it.kind == Sub.IKE) { startIke(it); return }
        val prep = try { VpnService.prepare(this) } catch (e: Exception) { null }
        if (prep != null) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(prep, REQ_VPN)
            } catch (e: Exception) {
                toast("این گوشی اجازه VPN نمی‌دهد", true)
            }
        } else start()
    }

    private fun autoLinks(): List<Sub.Item> = (mine + rdx).filter { it.kind != Sub.IKE }

    /** Start (or switch to) the selected Xray/SSH server, or auto mode. The UI flips to "connecting" at once. */
    private fun start() {
        val it = find(selected)
        val i = Intent(this, Svc::class.java)
        if (it == null) {
            val c = autoLinks()
            if (c.isEmpty()) return
            i.setAction("auto")
                .putExtra("links", c.map { x -> x.link }.toTypedArray())
                .putExtra("names", c.map { x -> x.name }.toTypedArray())
        } else {
            i.putExtra("link", it.link).putExtra("name", it.name)
        }
        Svc.request(this, i)
    }

    private fun startIke(it: Sub.Item) {
        if (!ikeOk) {
            toast("IKEv2 فقط روی اندروید ۱۱ و بالاتر کار می‌کند", true)
            return
        }
        val p = IkeLink.parse(it.link)
        if (p == null) { toast("این کانفیگ IKEv2 خوانده نشد", true); return }
        val consent: Intent? = try {
            Ike.provision(this, p)
        } catch (e: SecurityException) {
            toast("یک VPN همیشه‌روشن دیگر روی گوشی فعال است؛ اول آن را خاموش کن", true)
            return
        } catch (e: Exception) {
            toast("اندروید این پروفایل IKEv2 را نپذیرفت", true)
            return
        }
        if (consent != null) {
            pendingIke = it
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(consent, REQ_IKE)
            } catch (e: Exception) {
                toast("این گوشی اجازه VPN نمی‌دهد", true)
            }
            return
        }
        Svc.requestIke(this, it.link, it.name)
        ui.postDelayed(ikeWatch, 2000)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VPN && requestCode != REQ_IKE) return
        if (resultCode != RESULT_OK) {
            toast("اجازه VPN داده نشد")
            return
        }
        if (requestCode == REQ_IKE) {
            pendingIke?.let {
                Svc.requestIke(this, it.link, it.name)
                ui.postDelayed(ikeWatch, 2000)
            }
            pendingIke = null
        } else start()
    }

    /** IKEv2 lives in the system, not in this app: notice when it is turned off from settings. */
    private val ikeWatch: Runnable = object : Runnable {
        override fun run() {
            if (!Svc.ike || isFinishing) return
            resyncIke()
            ui.postDelayed(this, 2500)
        }
    }

    private fun resyncIke() {
        if (!ikeOk) return
        val st = Ike.state(this)
        if (Svc.ike && Svc.state == Svc.CONNECTED && (st == Ike.DOWN || st == Ike.FAILED)) {
            Svc.ike = false
            Svc.set(Svc.IDLE, "")
        } else if (!Svc.ike && Svc.state == Svc.IDLE && Build.VERSION.SDK_INT >= 33 && st == Ike.UP) {
            // app reopened while the system IKEv2 session is still up
            Svc.ike = true
            Svc.link = sp.getString("ikelink", "") ?: ""
            Svc.state = Svc.CONNECTED
            if (Svc.since == 0L) Svc.since = System.currentTimeMillis()
            ui.postDelayed(ikeWatch, 2500)
        }
        if (Svc.ike) {
            ui.removeCallbacks(ikeWatch)
            ui.postDelayed(ikeWatch, 2500)
        }
    }

    private fun select(link: String) {
        val it = find(link)
        if (it != null && it.kind == Sub.IKE && !ikeOk) {
            toast("IKEv2 فقط روی اندروید ۱۱ و بالاتر کار می‌کند", true)
            return
        }
        val target = it?.link ?: AUTO
        val changed = target != selected
        selected = target
        sp.edit().putString("sel", selected).apply()
        bump()
        if (!changed || Svc.state == Svc.IDLE) return
        // switching while connected: Xray/SSH to Xray/SSH keeps the tunnel and only restarts the core
        if (it != null && it.kind == Sub.IKE) {
            Svc.requestStop(this)
            startIke(it)
        } else if (!Svc.ike) start()
        else toggleAfterIke()
    }

    private fun toggleAfterIke() {
        val prep = try { VpnService.prepare(this) } catch (e: Exception) { null }
        if (prep != null) {
            Svc.requestStop(this)
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(prep, REQ_VPN)
            } catch (ignored: Exception) { }
        } else start()
    }
}
