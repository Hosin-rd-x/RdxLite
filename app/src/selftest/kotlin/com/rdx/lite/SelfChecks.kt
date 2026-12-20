package com.rdx.lite

import com.rdx.lite.data.LayoutEntry
import com.rdx.lite.data.LayoutPlanner
import com.rdx.lite.data.ProfileCountry
import com.rdx.lite.data.RemoteLayout
import com.rdx.lite.data.VpnProfile
import com.rdx.lite.ui.theme.pingTier

/** v1.3.0 checks: country grouping (RDX VPN planner) and the ping color thresholds. */
object SelfChecks {
    private fun p(name: String, proto: String = "VLESS") =
        VpnProfile(id = "x://$name", name = name, protocol = proto, transportLabel = proto, address = "h", port = 1)

    /** "" when everything passes, otherwise what failed. */
    @JvmStatic
    fun run(): String {
        val bad = StringBuilder()
        fun expect(ok: Boolean, what: String) { if (!ok) bad.append(what).append(' ') }

        // ping tiers: green < 200, orange 200..399, red >= 400 or failed
        expect(pingTier(1) == 0 && pingTier(199) == 0, "tier-green")
        expect(pingTier(200) == 1 && pingTier(399) == 1, "tier-orange")
        expect(pingTier(400) == 2 && pingTier(5000) == 2 && pingTier(-1) == 2 && pingTier(0) == 2, "tier-red")

        // country from our config names
        expect(ProfileCountry.fromName("❖ RDX ❖ France ⟫ Reality") == "FR", "fr")
        expect(ProfileCountry.fromName("❖ RDX ❖ CF ⟫ Trojan") == "SE", "cf")
        expect(ProfileCountry.fromName("❖ RDX ❖ Turkey 2 ⟫ Reality") == "TR", "tr2")
        expect(ProfileCountry.fromName("my own config") == null, "none")
        expect(ProfileCountry.fromFlag("\uD83C\uDDE9\uD83C\uDDEA Berlin") == "DE", "flag")

        // grouping, with the live layout's protocol order
        val layout = RemoteLayout.parse(
            """{"version":1,"groupMinProtocols":2,"protocolOrder":["Reality","VLESS","Trojan","VMess","gRPC","Shadowsocks","AWG","WG","Gaming","IKEv2","SSH"]}""",
        ) ?: return "layout-parse"
        expect(RemoteLayout.parse("""{"version":99}""") == null, "layout-version")
        val list = listOf(
            p("❖ RDX ❖ USA ⟫ Shadowsocks", "Shadowsocks"),
            p("❖ RDX ❖ CF ⟫ Trojan", "Trojan"),
            p("❖ RDX ❖ Sweden ⟫ SSH", "SSH"),
            p("❖ RDX ❖ Sweden ⟫ VLESS 443"),
            p("❖ RDX ❖ France ⟫ Trojan", "Trojan"),
            p("❖ RDX ❖ France ⟫ Reality"),
            p("❖ RDX ❖ Turkey 2 ⟫ Reality"),
            p("❖ RDX ❖ Turkey 2 ⟫ Gaming"),
        )
        val plan = LayoutPlanner.plan(list, layout)
        val groups = plan.filterIsInstance<LayoutEntry.Group>()
        val singles = plan.filterIsInstance<LayoutEntry.Single>()
        val se = groups.firstOrNull { it.code == "SE" }
        val fr = groups.firstOrNull { it.code == "FR" }
        val tr = groups.firstOrNull { it.code == "TR" }
        expect(se != null && se.members.size == 3, "se-group")
        expect(se != null && se.members.first().name.endsWith("VLESS 443") && se.members.last().name.endsWith("SSH"), "se-order")
        expect(fr != null && fr.members.first().name.endsWith("Reality"), "fr-order")
        expect(tr != null && tr.suffix == "2" && tr.key == "TR-2", "tr-suffix")
        expect(singles.size == 1 && singles[0].profile.name.contains("USA"), "us-single")
        expect(plan.sumOf { e -> when (e) { is LayoutEntry.Group -> e.members.size; is LayoutEntry.Single -> 1; is LayoutEntry.Section -> e.members.size } } == list.size, "count")

        // best ping of a group ignores untested/failed members
        val pinged = LayoutPlanner.plan(
            listOf(
                p("❖ RDX ❖ France ⟫ Reality").copy(lastPingMs = 350),
                p("❖ RDX ❖ France ⟫ Trojan", "Trojan").copy(lastPingMs = 180),
                p("❖ RDX ❖ France ⟫ VMess", "VMess").copy(lastPingMs = -1),
            ),
            layout,
        ).filterIsInstance<LayoutEntry.Group>().firstOrNull()
        expect(pinged?.bestPing == 180, "best-ping")
        return bad.toString().trim()
    }
}
