package com.rdx.lite.data

/**
 * The slice of RDX VPN's VpnProfile that the ported list UI reads.
 * [id] is the config link itself (Lite keys everything by link).
 */
data class VpnProfile(
    val id: String,
    val name: String,
    /** "VLESS", "VMess", "Trojan", "Shadowsocks", "SSH", "IKEv2" */
    val protocol: String,
    val transportLabel: String,
    val address: String,
    val port: Int,
    /** null: not tested, 0: testing, -1: failed, >0: ms */
    val lastPingMs: Int? = null,
    val pingApprox: Boolean = false,
    val isCustom: Boolean = false,
    val countryCode: String? = null,
    val isFoxy: Boolean = false,
    /** IKEv2 on Android 10 or lower: shown greyed out, cannot be picked. */
    val disabled: Boolean = false,
)

/** From RDX VPN data/net/PingQuality.kt. */
object RdxNames {
    private const val SEP = '⟫'

    /** The part after "⟫" (the protocol, e.g. "Reality", "Gaming"); the whole name when there is none. */
    fun protocolPart(name: String): String {
        if (SEP !in name) return name.trim()
        return name.substringAfterLast(SEP).trim().ifBlank { name.trim() }
    }

    /** Hossein's gaming WireGuard ("⟫ Gaming") gets its own lime tag. */
    fun isGaming(name: String): Boolean = protocolPart(name).equals("Gaming", ignoreCase = true)
}
