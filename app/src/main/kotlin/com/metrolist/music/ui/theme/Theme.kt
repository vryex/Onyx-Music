/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import android.graphics.Bitmap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import com.materialkolor.score.Score

val DefaultThemeColor = Color(0xFFF5F5F7)

val MidnightCanvas = Color(0xFF101012)
val SonetCoral = Color(0xFFF34D72)
val FrostGlow = Color(0xFFF7F7F8)
val MoonMist = Color(0xFFD1D1D6)
val FogVeil = Color(0xFFADADB5)
val GlassEdge = Color(0x18FFFFFF)
val AuthViolet = Color(0xFFF7F7F8)

private val MidnightColors = darkColorScheme(
    primary = FrostGlow,
    onPrimary = MidnightCanvas,
    primaryContainer = Color(0xFF25252B),
    onPrimaryContainer = FrostGlow,
    secondary = Color(0xFFADADB5),
    onSecondary = MidnightCanvas,
    secondaryContainer = Color(0xFF28282D),
    onSecondaryContainer = FrostGlow,
    tertiary = FrostGlow,
    onTertiary = MidnightCanvas,
    tertiaryContainer = Color(0xFF28282D),
    onTertiaryContainer = FrostGlow,
    background = MidnightCanvas,
    onBackground = Color(0xFFF7F7F8),
    surface = MidnightCanvas,
    onSurface = FrostGlow,
    surfaceVariant = Color(0xFF28282D),
    onSurfaceVariant = FogVeil,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = MidnightCanvas,
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF19191D),
    surfaceContainerHigh = Color(0xFF232327),
    surfaceContainerHighest = Color(0xFF28282D),
    inverseSurface = FrostGlow,
    inverseOnSurface = MidnightCanvas,
    inversePrimary = Color(0xFF28282D),
    outline = Color(0xFF636366),
    outlineVariant = Color(0xFF25252B),
)

private val MidnightShapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
)

private val MidnightTypography = androidx.compose.material3.Typography().let { t ->
    val family = FontFamily.Default
    t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = family, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp),
        displayMedium = t.displayMedium.copy(fontFamily = family, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium),
        displaySmall = t.displaySmall.copy(fontFamily = family, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium),
        headlineLarge = t.headlineLarge.copy(fontFamily = family, fontSize = 34.sp, lineHeight = 39.sp, fontWeight = FontWeight.Bold),
        headlineMedium = t.headlineMedium.copy(fontFamily = family, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Medium),
        headlineSmall = t.headlineSmall.copy(fontFamily = family, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontFamily = family, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium),
        titleMedium = t.titleMedium.copy(fontFamily = family, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        titleSmall = t.titleSmall.copy(fontFamily = family, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
        bodyLarge = t.bodyLarge.copy(fontFamily = family, fontSize = 16.sp, lineHeight = 20.sp),
        bodyMedium = t.bodyMedium.copy(fontFamily = family, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = t.bodySmall.copy(fontFamily = family, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = t.labelLarge.copy(fontFamily = family, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        labelMedium = t.labelMedium.copy(fontFamily = family, fontSize = 12.sp, fontWeight = FontWeight.Medium),
        labelSmall = t.labelSmall.copy(fontFamily = family, fontSize = 11.sp, fontWeight = FontWeight.Medium),
    )
}

private val SonetLightColors = lightColorScheme(
    primary = Color(0xFFB91F49),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBE1),
    onPrimaryContainer = Color(0xFF47101F),
    secondary = Color(0xFF5D5D66),
    background = Color(0xFFF8F7F8),
    surface = Color(0xFFF8F7F8),
    surfaceContainerLow = Color(0xFFF0EFF1),
    surfaceContainer = Color(0xFFEAE8EB),
    surfaceContainerHigh = Color(0xFFE4E2E6),
    surfaceContainerHighest = Color(0xFFDDDADF),
    onSurface = Color(0xFF19191D),
    onSurfaceVariant = Color(0xFF55555E),
    outline = Color(0xFF777780),
    outlineVariant = Color(0xFFD7D5DA),
    surfaceTint = Color.Transparent,
)

@Composable
fun MetrolistTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = false,
    themeColor: Color = DefaultThemeColor,
    content: @Composable () -> Unit,
) {
    val base = if (darkTheme) MidnightColors.pureBlack(pureBlack) else SonetLightColors
    val colors = remember(base, themeColor) {
        if (themeColor == DefaultThemeColor) base else {
            val accent = if (darkTheme) readableArtworkAccent(themeColor) else
                Color(androidx.core.graphics.ColorUtils.blendARGB(themeColor.toArgb(), Color.Black.toArgb(), 0.58f))
            base.copy(primary = accent, onPrimary = if (darkTheme) MidnightCanvas else Color.White)
        }
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = MidnightShapes,
        typography = MidnightTypography,
        content = content,
    )
}

fun Bitmap.extractThemeColor(): Color = Color(
    Palette.from(this)
        .maximumColorCount(8)
        .generate()
        .rankedColors(1, DefaultThemeColor.toArgb())
        .first()
)

internal fun Palette.rankedColors(
    desiredColorCount: Int,
    fallbackColor: Int,
): List<Int> = Score.score(
    swatches.associate { it.rgb to it.population },
    desiredColorCount,
    fallbackColor,
    true,
)

fun ColorScheme.pureBlack(apply: Boolean) =
    if (apply) copy(
        surfaceContainerLowest = Color.Black,
        surface = Color.Black,
        background = Color.Black
    ) else this

val ColorSaver = object : Saver<Color, Int> {
    override fun restore(value: Int): Color = Color(value)
    override fun SaverScope.save(value: Color): Int = value.toArgb()
}
