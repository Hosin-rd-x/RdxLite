// Ported from RDX VPN (shared/.../ui/components/ProtocolGlyph.kt), slimmed to the protocols
// Lite runs (Xray set, SSH, IKEv2). The logo marks (WireGuard, Firefox, Tor, OpenVPN, WARP)
// are dropped because Lite has none of those protocols.
package com.rdx.lite.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rdx.lite.data.RdxNames
import com.rdx.lite.data.VpnProfile

enum class ProtocolMark(val badge: String) {
    Reality("RE"), Vless("VL"), Vmess("VM"), Trojan("TR"), Shadowsocks("SS"), Grpc("gRPC"),
    Ikev2("IKE"), Ssh("SSH"), Auto("AUTO"), Other("VPN"),
}

object ProtocolMarks {
    fun of(profile: VpnProfile): ProtocolMark {
        // Our own configs say the protocol in the name: "❖ RDX ❖ Turkey ⟫ Reality".
        if ('⟫' in profile.name) {
            val label = RdxNames.protocolPart(profile.name).trim().lowercase()
            if (label.isNotEmpty()) fromLabel(label)?.let { return it }
        }
        return fromProtocol(profile) ?: fromLabel(profile.protocol.lowercase()) ?: ProtocolMark.Other
    }

    private fun fromProtocol(p: VpnProfile): ProtocolMark? {
        val t = p.transportLabel.lowercase()
        return when (p.protocol.lowercase()) {
            "vless" -> if ("reality" in t) ProtocolMark.Reality else ProtocolMark.Vless
            "vmess" -> ProtocolMark.Vmess
            "trojan" -> if ("reality" in t) ProtocolMark.Reality else ProtocolMark.Trojan
            "shadowsocks" -> ProtocolMark.Shadowsocks
            "ssh" -> ProtocolMark.Ssh
            "ikev2" -> ProtocolMark.Ikev2
            else -> null
        }
    }

    fun fromLabel(label: String): ProtocolMark? = when {
        label.startsWith("reality") -> ProtocolMark.Reality
        label.startsWith("vless") -> ProtocolMark.Vless
        label.startsWith("vmess") -> ProtocolMark.Vmess
        label.startsWith("trojan") -> ProtocolMark.Trojan
        label.startsWith("shadowsocks") || label == "ss" -> ProtocolMark.Shadowsocks
        label.startsWith("grpc") -> ProtocolMark.Grpc
        label.startsWith("ikev2") || label == "ike" -> ProtocolMark.Ikev2
        label.startsWith("ssh") -> ProtocolMark.Ssh
        else -> null
    }
}

@Composable
fun ProtocolGlyph(mark: ProtocolMark, color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val text = mark.badge
    Box(
        modifier
            .height(size + 2.dp)
            .widthIn(min = size + 2.dp)
            .border(1.2.dp, color, RoundedCornerShape(4.dp))
            .padding(horizontal = 2.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = color,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            style = TextStyle(
                fontSize = if (text.length >= 4) 7.sp else 8.5.sp,
                lineHeight = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.SansSerif,
                letterSpacing = 0.sp,
            ),
        )
    }
}
