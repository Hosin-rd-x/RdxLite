// Ported from RDX VPN (shared/.../ui/theme/Theme.kt, Shape.kt, Color.kt, Personalization.kt),
// slimmed to its one default look: dark, accent preset 0 ("Iris"), ZedSecure color style,
// standard contrast, Persian typography. Settings, other themes and AMOLED are removed.
// Original: ZedSecure, Copyright (C) 2026 CluvexStudio, AGPL-3.0 (see LICENSE, COPYRIGHT).
package com.rdx.lite.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec

val BrandIris = Color(0xFF5646D6)
val BrandIrisLight = Color(0xFFC7BFFF)
val BrandTeal = Color(0xFF00897E)
val BrandRose = Color(0xFFC4326B)

val ZedLime = Color(0xFFC7F24E)
val ZedOnLime = Color(0xFF1A2200)

val ZedShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    largeIncreased = RoundedCornerShape(32.dp),
    extraLarge = RoundedCornerShape(36.dp),
    extraLargeIncreased = RoundedCornerShape(44.dp),
    extraExtraLarge = RoundedCornerShape(52.dp),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZedSecureTheme(content: @Composable () -> Unit) {
    val scheme = remember { zedColorScheme() }
    val typography = persianTypography()
    val motionScheme = remember { MotionScheme.expressive() }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = motionScheme,
        shapes = ZedShapes,
        typography = typography,
        content = content,
    )
}

/** RDX VPN's default scheme: seed = Iris (light tone), teal secondary, rose tertiary, dark. */
fun zedColorScheme(): ColorScheme = dynamicColorScheme(
    seedColor = BrandIrisLight,
    isDark = true,
    primary = BrandIrisLight,
    secondary = BrandTeal,
    tertiary = BrandRose,
    style = PaletteStyle.TonalSpot,
    contrastLevel = 0.0,
    specVersion = ColorSpec.SpecVersion.SPEC_2025,
)

fun Color.readableOn(): Color = if (luminance() > 0.5f) Color(0xFF10131A) else Color.White

fun goodPingColor(container: Color): Color =
    if (container.luminance() > 0.5f) Color(0xFF1B7A3C) else ZedLime

fun fairPingColor(container: Color): Color =
    if (container.luminance() > 0.5f) Color(0xFF8A5A00) else Color(0xFFFFC46B)

/**
 * Ping quality tier: 0 good (< 200 ms), 1 fair (200–399 ms), 2 bad (>= 400 ms or failed).
 * RDX VPN draws the line at 500 ms; Lite uses 400 ms as decided for v1.3.0.
 */
fun pingTier(ping: Int): Int = when {
    ping <= 0 -> 2
    ping < 200 -> 0
    ping < 400 -> 1
    else -> 2
}

fun pingColor(ping: Int, container: Color, error: Color = Color(0xFFD1453B)): Color = when (pingTier(ping)) {
    0 -> goodPingColor(container)
    1 -> fairPingColor(container)
    else -> error
}
