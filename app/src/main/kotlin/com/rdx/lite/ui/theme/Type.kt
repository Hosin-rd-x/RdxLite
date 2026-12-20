// Ported from RDX VPN (shared/.../ui/theme/Type.kt): only the Persian (Estedad) typography is kept.
// Estedad files are subset to Persian + basic Latin to save space.
package com.rdx.lite.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.rdx.lite.R

val EstedadFamily = FontFamily(
    Font(R.font.estedad_regular, FontWeight.Normal),
    Font(R.font.estedad_medium, FontWeight.Medium),
    Font(R.font.estedad_semibold, FontWeight.SemiBold),
    Font(R.font.estedad_bold, FontWeight.Bold),
)

private val lineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun style(
    family: FontFamily,
    weight: FontWeight,
    size: TextUnit,
    lineHeight: TextUnit,
    tracking: TextUnit = 0.sp,
) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size,
    lineHeight = lineHeight,
    letterSpacing = tracking,
    lineHeightStyle = lineHeightStyle,
)

private fun TextStyle.emphasized(): TextStyle {
    val heavier = when (fontWeight) {
        FontWeight.Normal -> FontWeight.Medium
        FontWeight.Medium -> FontWeight.SemiBold
        FontWeight.SemiBold -> FontWeight.Bold
        else -> FontWeight.Bold
    }
    val tighter = (letterSpacing.value - 0.2f).sp
    return copy(fontWeight = heavier, letterSpacing = tighter)
}

private fun expressiveTypography(
    displayLarge: TextStyle,
    displayMedium: TextStyle,
    displaySmall: TextStyle,
    headlineLarge: TextStyle,
    headlineMedium: TextStyle,
    headlineSmall: TextStyle,
    titleLarge: TextStyle,
    titleMedium: TextStyle,
    titleSmall: TextStyle,
    bodyLarge: TextStyle,
    bodyMedium: TextStyle,
    bodySmall: TextStyle,
    labelLarge: TextStyle,
    labelMedium: TextStyle,
    labelSmall: TextStyle,
) = Typography(
    displayLarge = displayLarge,
    displayMedium = displayMedium,
    displaySmall = displaySmall,
    headlineLarge = headlineLarge,
    headlineMedium = headlineMedium,
    headlineSmall = headlineSmall,
    titleLarge = titleLarge,
    titleMedium = titleMedium,
    titleSmall = titleSmall,
    bodyLarge = bodyLarge,
    bodyMedium = bodyMedium,
    bodySmall = bodySmall,
    labelLarge = labelLarge,
    labelMedium = labelMedium,
    labelSmall = labelSmall,
    displayLargeEmphasized = displayLarge.emphasized(),
    displayMediumEmphasized = displayMedium.emphasized(),
    displaySmallEmphasized = displaySmall.emphasized(),
    headlineLargeEmphasized = headlineLarge.emphasized(),
    headlineMediumEmphasized = headlineMedium.emphasized(),
    headlineSmallEmphasized = headlineSmall.emphasized(),
    titleLargeEmphasized = titleLarge.emphasized(),
    titleMediumEmphasized = titleMedium.emphasized(),
    titleSmallEmphasized = titleSmall.emphasized(),
    bodyLargeEmphasized = bodyLarge.emphasized(),
    bodyMediumEmphasized = bodyMedium.emphasized(),
    bodySmallEmphasized = bodySmall.emphasized(),
    labelLargeEmphasized = labelLarge.emphasized(),
    labelMediumEmphasized = labelMedium.emphasized(),
    labelSmallEmphasized = labelSmall.emphasized(),
)

@Composable
fun persianTypography(f: FontFamily = EstedadFamily): Typography = remember(f) {
    expressiveTypography(
        displayLarge = style(f, FontWeight.Bold, 54.sp, 68.sp),
        displayMedium = style(f, FontWeight.Bold, 43.sp, 56.sp),
        displaySmall = style(f, FontWeight.SemiBold, 35.sp, 46.sp),
        headlineLarge = style(f, FontWeight.SemiBold, 31.sp, 42.sp),
        headlineMedium = style(f, FontWeight.SemiBold, 27.sp, 38.sp),
        headlineSmall = style(f, FontWeight.SemiBold, 23.sp, 34.sp),
        titleLarge = style(f, FontWeight.SemiBold, 21.sp, 30.sp),
        titleMedium = style(f, FontWeight.SemiBold, 16.sp, 26.sp),
        titleSmall = style(f, FontWeight.Medium, 14.sp, 22.sp),
        bodyLarge = style(f, FontWeight.Normal, 16.sp, 28.sp),
        bodyMedium = style(f, FontWeight.Normal, 14.sp, 24.sp),
        bodySmall = style(f, FontWeight.Normal, 12.sp, 20.sp),
        labelLarge = style(f, FontWeight.SemiBold, 14.sp, 22.sp),
        labelMedium = style(f, FontWeight.Medium, 12.sp, 18.sp),
        labelSmall = style(f, FontWeight.Medium, 11.sp, 18.sp),
    )
}
