// Ported from RDX VPN (shared/.../ui/components/FlagBadge.kt). RDX VPN draws the flag-icons
// SVGs through coil-svg; Lite bundles the same flags (flag-icons, MIT, see NOTICE) as small
// pre-rendered PNGs for the countries our names use, so no image library is needed.
// Unknown countries fall back to RDX VPN's own code badge.
package com.rdx.lite.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rdx.lite.R

private val FLAGS: Map<String, Int> = mapOf(
        "AE" to R.drawable.flag_ae,
        "AL" to R.drawable.flag_al,
        "AM" to R.drawable.flag_am,
        "AT" to R.drawable.flag_at,
        "AU" to R.drawable.flag_au,
        "BG" to R.drawable.flag_bg,
        "BR" to R.drawable.flag_br,
        "CA" to R.drawable.flag_ca,
        "CH" to R.drawable.flag_ch,
        "CZ" to R.drawable.flag_cz,
        "DE" to R.drawable.flag_de,
        "DK" to R.drawable.flag_dk,
        "EE" to R.drawable.flag_ee,
        "ES" to R.drawable.flag_es,
        "FI" to R.drawable.flag_fi,
        "FR" to R.drawable.flag_fr,
        "GB" to R.drawable.flag_gb,
        "GR" to R.drawable.flag_gr,
        "HK" to R.drawable.flag_hk,
        "HU" to R.drawable.flag_hu,
        "IE" to R.drawable.flag_ie,
        "IN" to R.drawable.flag_in,
        "IT" to R.drawable.flag_it,
        "JP" to R.drawable.flag_jp,
        "KR" to R.drawable.flag_kr,
        "LT" to R.drawable.flag_lt,
        "LV" to R.drawable.flag_lv,
        "NL" to R.drawable.flag_nl,
        "NO" to R.drawable.flag_no,
        "PL" to R.drawable.flag_pl,
        "RO" to R.drawable.flag_ro,
        "RU" to R.drawable.flag_ru,
        "SE" to R.drawable.flag_se,
        "SG" to R.drawable.flag_sg,
        "TH" to R.drawable.flag_th,
        "TR" to R.drawable.flag_tr,
        "US" to R.drawable.flag_us
)

fun hasFlag(code: String?): Boolean = code != null && FLAGS.containsKey(code.uppercase())

@Composable
fun FlagBadge(
    countryCode: String?,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    val code = countryCode?.uppercase()
    val shape = RoundedCornerShape(6.dp)
    val res = code?.let { FLAGS[it] }
    when {
        res != null -> Image(
            painter = painterResource(res),
            contentDescription = code,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(width = size * 1.4f, height = size)
                .clip(shape),
        )
        code != null -> CodeBadge(code, modifier, size, shape)
        else -> CodeBadge("··", modifier, size, shape)
    }
}

@Composable
private fun CodeBadge(
    text: String,
    modifier: Modifier,
    size: Dp,
    shape: androidx.compose.ui.graphics.Shape,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = shape,
        modifier = modifier.size(width = size * 1.4f, height = size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
