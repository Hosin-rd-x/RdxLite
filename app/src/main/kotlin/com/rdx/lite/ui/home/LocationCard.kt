// Ported from RDX VPN (shared/.../ui/home/ConnectionInfoPill.kt), collapsed form only:
// flag, location line, IP/host, ping and a chevron. Lite drops the details panel and the
// IP-health rows; the chevron opens the servers tab. Ping colors follow Lite's rule
// (green < 200, orange 200..399, red >= 400 or no answer).
package com.rdx.lite.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rdx.lite.R
import com.rdx.lite.ui.components.FlagBadge
import com.rdx.lite.ui.theme.pingColor

/** What the home card shows. ping: null = not measured (nothing shown), 0 = measuring, -1 = no answer, >0 = ms. */
data class HomeLocation(
    val countryCode: String?,
    val title: String,
    val address: String,
    val ping: Int?,
    val approx: Boolean = false,
)

@Composable
internal fun LocationCard(info: HomeLocation, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = container,
        tonalElevation = 3.dp,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlagBadge(countryCode = info.countryCode, size = 24.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = info.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (info.address.isNotBlank()) {
                    Text(
                        text = ltrIsolate(info.address),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when (val p = info.ping) {
                null -> Unit
                0 -> Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                else -> Text(
                    text = ltrIsolate(if (p < 0) "\u2014" else if (info.approx) "~$p ms" else "$p ms"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = pingColor(p, container),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                // auto-mirrored: points toward the start in RTL
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
