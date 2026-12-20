// Ported from RDX VPN (shared/.../data/config/RemoteLayout.kt). Same rules; parsed with
// org.json instead of kotlinx.serialization so Lite does not ship that library.
package com.rdx.lite.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The shape of the server list, fetched from Hossein's own server
 * (`https://shop.hosinrdx.ir/rdx-layout.json`) so it can change with no app update.
 * A failed fetch, invalid JSON or an unknown version leaves the last good copy
 * (or the built-in default) in place. Unknown fields are ignored.
 */
data class RemoteLayout(
    val version: Int = 1,
    /** A country becomes a dropdown only when its configs use at least this many different protocols. */
    val groupMinProtocols: Int = 2,
    val sections: List<Section> = emptyList(),
    val foxySection: Boolean = true,
    val foxyTitle: String = "فاکسی",
    val order: List<String> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val expanded: List<String> = emptyList(),
    val collapsed: List<String> = emptyList(),
    val hide: List<String> = emptyList(),
    val rename: List<Rename> = emptyList(),
    val protocolOrder: List<String> = emptyList(),
) {
    data class Section(
        val id: String,
        val title: String = "",
        val match: String = "",
        val protocols: List<String> = emptyList(),
        val country: String? = null,
        val flat: Boolean = false,
    )

    data class Rename(val match: String, val to: String)

    companion object {
        const val SUPPORTED_VERSION = 1
        const val KEY_SINGLES = "singles"
        const val KEY_OTHER = "other"
        const val KEY_FOXY = "foxy"
        const val URL = "https://shop.hosinrdx.ir/rdx-layout.json"

        val DEFAULT = RemoteLayout()

        private const val MAX_BYTES = 64_000

        private fun JSONArray?.strings(): List<String> {
            if (this == null) return emptyList()
            val out = ArrayList<String>(length())
            for (i in 0 until length()) optString(i, null)?.let { out += it }
            return out
        }

        fun parse(raw: String): RemoteLayout? {
            if (raw.isBlank() || raw.length > MAX_BYTES) return null
            return runCatching {
                val j = JSONObject(raw)
                val version = j.optInt("version", 1)
                if (version > SUPPORTED_VERSION) return null
                val sections = ArrayList<Section>()
                j.optJSONArray("sections")?.let { a ->
                    for (i in 0 until a.length()) {
                        val s = a.optJSONObject(i) ?: continue
                        val id = s.optString("id", "")
                        if (id.isEmpty()) continue
                        sections += Section(
                            id = id,
                            title = s.optString("title", ""),
                            match = s.optString("match", ""),
                            protocols = s.optJSONArray("protocols").strings(),
                            country = s.optString("country", "").ifBlank { null },
                            flat = s.optBoolean("flat", false),
                        )
                    }
                }
                val labels = HashMap<String, String>()
                j.optJSONObject("labels")?.let { o -> o.keys().forEach { k -> labels[k] = o.optString(k, "") } }
                val renames = ArrayList<Rename>()
                j.optJSONArray("rename")?.let { a ->
                    for (i in 0 until a.length()) {
                        val r = a.optJSONObject(i) ?: continue
                        renames += Rename(r.optString("match", ""), r.optString("to", ""))
                    }
                }
                RemoteLayout(
                    version = version,
                    groupMinProtocols = j.optInt("groupMinProtocols", 2),
                    sections = sections,
                    foxySection = j.optBoolean("foxySection", true),
                    foxyTitle = j.optString("foxyTitle", "فاکسی"),
                    order = j.optJSONArray("order").strings(),
                    labels = labels,
                    expanded = j.optJSONArray("expanded").strings(),
                    collapsed = j.optJSONArray("collapsed").strings(),
                    hide = j.optJSONArray("hide").strings(),
                    rename = renames,
                    protocolOrder = j.optJSONArray("protocolOrder").strings(),
                )
            }.getOrNull()
        }
    }
}

/** One entry of the server list in the location view. */
sealed interface LayoutEntry {
    val key: String

    /** A dropdown (a country or a custom collection). [code] is its country, when it has one. */
    data class Group(
        override val key: String,
        val title: String?,
        val code: String?,
        val members: List<VpnProfile>,
        /** "2" for "Turkey 2": a second server in the same country gets its own dropdown. */
        val suffix: String? = null,
    ) : LayoutEntry {
        val bestPing: Int? get() = members.mapNotNull { it.lastPingMs?.takeIf { ms -> ms > 0 } }.minOrNull()
        val anyApproxBest: Boolean
            get() = members.filter { (it.lastPingMs ?: -1) > 0 }.minByOrNull { it.lastPingMs!! }?.pingApprox == true
    }

    /** A titled block that is always open. */
    data class Section(override val key: String, val title: String, val members: List<VpnProfile>) : LayoutEntry

    /** A config shown on its own, with its full name and flag. */
    data class Single(override val key: String, val profile: VpnProfile) : LayoutEntry
}

object LayoutPlanner {
    private val regexCache = HashMap<String, Regex?>()

    private fun regex(pattern: String): Regex? = synchronized(regexCache) {
        regexCache.getOrPut(pattern) { runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull() }
    }

    fun isHidden(name: String, layout: RemoteLayout): Boolean =
        layout.hide.any { p -> regex(p)?.containsMatchIn(name) == true }

    /** The name to show for a config (renames applied); the stored name never changes. */
    fun displayName(name: String, layout: RemoteLayout): String {
        var out = name
        layout.rename.forEach { r ->
            val re = regex(r.match) ?: return@forEach
            out = runCatching { re.replace(out, r.to) }.getOrDefault(out)
        }
        return out.ifBlank { name }
    }

    fun visible(profiles: List<VpnProfile>, layout: RemoteLayout): List<VpnProfile> =
        if (layout.hide.isEmpty()) profiles else profiles.filterNot { isHidden(it.name, layout) }

    private fun protocolOf(p: VpnProfile): String = RdxNames.protocolPart(p.name).lowercase().ifBlank { p.protocol.lowercase() }

    /** Country used for grouping. */
    fun groupCountry(p: VpnProfile): String? =
        if (p.isFoxy) null
        else ProfileCountry.fromName(p.name)
            ?: p.countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 }
            ?: ProfileCountry.fromFlag(p.name)

    private val RDX_LABEL = Regex("""❖\s*RDX\s*❖\s*([^⟫»|]+?)\s*(?:⟫|»|\||$)""", RegexOption.IGNORE_CASE)
    private val LABEL_NUMBER = Regex("""\s(\d+)$""")

    /** Number after the location word ("Turkey 2" gives "2"), so each server keeps its own dropdown. */
    fun serverSuffix(name: String): String? =
        RDX_LABEL.find(name)?.groupValues?.get(1)?.trim()?.let { LABEL_NUMBER.find(it)?.groupValues?.get(1) }

    private fun sectionOf(p: VpnProfile, layout: RemoteLayout): RemoteLayout.Section? = layout.sections.firstOrNull { s ->
        val byName = s.match.isBlank() || regex(s.match)?.containsMatchIn(p.name) == true
        val byProtocol = s.protocols.isEmpty() || s.protocols.any { it.equals(RdxNames.protocolPart(p.name), ignoreCase = true) }
        val byCountry = s.country.isNullOrBlank() || s.country.equals(groupCountry(p), ignoreCase = true)
        val hasRule = s.match.isNotBlank() || s.protocols.isNotEmpty() || !s.country.isNullOrBlank()
        hasRule && byName && byProtocol && byCountry
    }

    /** Builds the location view from [profiles]. Every visible config appears exactly once. */
    fun plan(profiles: List<VpnProfile>, layout: RemoteLayout = RemoteLayout.DEFAULT): List<LayoutEntry> {
        data class Bucket(val key: String, val kind: Int, val title: String?, val code: String?, val members: MutableList<VpnProfile>, val suffix: String? = null)
        val buckets = LinkedHashMap<String, Bucket>()
        visible(profiles, layout).forEach { p ->
            val section = sectionOf(p, layout)
            val bucket = when {
                section != null -> buckets.getOrPut("s:" + section.id) {
                    Bucket(section.id, if (section.flat) KIND_SECTION else KIND_GROUP, section.title.ifBlank { null }, section.country?.uppercase(), mutableListOf())
                }
                p.isFoxy && layout.foxySection -> buckets.getOrPut("s:" + RemoteLayout.KEY_FOXY) {
                    Bucket(RemoteLayout.KEY_FOXY, KIND_SECTION, layout.foxyTitle, null, mutableListOf())
                }
                else -> {
                    val code = groupCountry(p)
                    val suffix = if (code != null) serverSuffix(p.name) else null
                    val key = (code ?: RemoteLayout.KEY_OTHER) + (suffix?.let { "-$it" } ?: "")
                    buckets.getOrPut("c:$key") {
                        Bucket(key, KIND_COUNTRY, null, code, mutableListOf(), suffix)
                    }
                }
            }
            bucket.members += p
        }

        val entries = ArrayList<LayoutEntry>()
        buckets.values.forEach { b ->
            val title = layout.labels[b.key] ?: b.title
            when (b.kind) {
                KIND_SECTION -> entries += LayoutEntry.Section(b.key, title ?: b.key, b.members)
                KIND_GROUP -> entries += LayoutEntry.Group(b.key, title, b.code, sortInside(b.members, layout))
                else -> {
                    val protocols = b.members.map(::protocolOf).distinct().size
                    if (b.code != null && protocols >= layout.groupMinProtocols.coerceAtLeast(1) && b.members.size >= 2) {
                        entries += LayoutEntry.Group(b.key, title, b.code, sortInside(b.members, layout), b.suffix)
                    } else {
                        b.members.forEach { entries += LayoutEntry.Single(it.id, it) }
                    }
                }
            }
        }
        return order(entries, layout)
    }

    private fun sortInside(members: List<VpnProfile>, layout: RemoteLayout): List<VpnProfile> {
        if (layout.protocolOrder.isEmpty()) return members
        val rank = layout.protocolOrder.mapIndexed { i, s -> s.lowercase() to i }.toMap()
        return members.withIndex()
            .sortedWith(compareBy<IndexedValue<VpnProfile>>({ protocolOf(it.value).let { pr -> rank[pr] ?: rank[pr.substringBefore(' ')] } ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }

    /** Keys named in [RemoteLayout.order] first, in that order; the rest keep their order; "other" last. */
    private fun order(entries: List<LayoutEntry>, layout: RemoteLayout): List<LayoutEntry> {
        val wanted = layout.order.map { it.trim().lowercase() }
        fun keyOf(e: LayoutEntry) = if (e is LayoutEntry.Single) RemoteLayout.KEY_SINGLES else e.key.lowercase()
        return entries.withIndex().sortedWith(
            compareBy<IndexedValue<LayoutEntry>>(
                { wanted.indexOf(keyOf(it.value)).let { i -> if (i < 0) Int.MAX_VALUE else i } },
                { keyOf(it.value) == RemoteLayout.KEY_OTHER },
                { it.index },
            ),
        ).map { it.value }
    }

    private const val KIND_COUNTRY = 0
    private const val KIND_GROUP = 1
    private const val KIND_SECTION = 2
}
