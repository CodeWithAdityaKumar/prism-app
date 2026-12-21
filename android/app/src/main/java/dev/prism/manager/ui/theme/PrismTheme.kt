package dev.prism.manager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object PrismSpectrum {
    val Violet = Color(0xFF8B7BFF)
    val Indigo = Color(0xFF6A8CFF)
    val Blue = Color(0xFF46A8FF)
    val Cyan = Color(0xFF2FCBE6)
    val Teal = Color(0xFF2ED3A9)
    val Green = Color(0xFF7AD66A)
    val Amber = Color(0xFFF2C14E)
    val Rose = Color(0xFFFF7F8F)

    val Colors = listOf(Violet, Indigo, Blue, Cyan, Teal, Green, Amber, Rose)

    val Gradient = Brush.horizontalGradient(
        colors = listOf(Violet, Indigo, Blue, Cyan, Green, Amber)
    )
}

data class PrismPalette(
    val isDark: Boolean,
    val canvas: Color,
    val base: Color,
    val raised: Color,
    val sunken: Color,
    val overlay: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val borderSubtle: Color,
    val borderDefault: Color,
    val track: Color,
    val accent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
)

fun accentColorFor(name: String, customHex: String = ""): Color {
    if (name == "custom" && customHex.startsWith("#") && customHex.length == 7) {
        runCatching {
            return Color(android.graphics.Color.parseColor(customHex))
        }
    }
    return when (name) {
        "cyan" -> Color(0xFF2FCBE6)
        "emerald" -> Color(0xFF2ED3A9)
        "amber" -> Color(0xFFF5B544)
        "rose" -> Color(0xFFFF7F8F)
        "graphite" -> Color(0xFF888DA1)
        else -> Color(0xFF7C6BFF) // prism
    }
}

private fun darkPalette(accent: Color) = PrismPalette(
    isDark = true,
    canvas = Color(0xFF07080B),
    base = Color(0xFF0D0E13),
    raised = Color(0xFF14151C),
    sunken = Color(0xFF090A0E),
    overlay = Color(0xFF1A1B23),
    textPrimary = Color(0xFFECEEF4),
    textSecondary = Color(0xFFA3A7B5),
    textTertiary = Color(0xFF888DA1),
    borderSubtle = Color(0x14FFFFFF),
    borderDefault = Color(0x1FFFFFFF),
    track = Color(0x14FFFFFF),
    accent = accent,
    success = Color(0xFF3DD68C),
    warning = Color(0xFFF5B544),
    danger = Color(0xFFFF6B6B),
    info = Color(0xFF5CC8F0),
)

private fun lightPalette(accent: Color) = PrismPalette(
    isDark = false,
    canvas = Color(0xFFE6E8EE),
    base = Color(0xFFFBFBFD),
    raised = Color(0xFFFFFFFF),
    sunken = Color(0xFFF0F1F5),
    overlay = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF111318),
    textSecondary = Color(0xFF4A4F5C),
    textTertiary = Color(0xFF5E6373),
    borderSubtle = Color(0x12101428),
    borderDefault = Color(0x1F101428),
    track = Color(0x14101428),
    accent = accent,
    success = Color(0xFF189E5C),
    warning = Color(0xFFC47F11),
    danger = Color(0xFFD93E3E),
    info = Color(0xFF0E88B8),
)

val LocalPrismPalette = staticCompositionLocalOf { darkPalette(Color(0xFF7C6BFF)) }

@Composable
fun PrismTheme(
    themePref: String = "system",
    accentName: String = "prism",
    customAccent: String = "",
    content: @Composable () -> Unit,
) {
    val dark = when (themePref) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val accent = accentColorFor(accentName, customAccent)
    val palette = if (dark) darkPalette(accent) else lightPalette(accent)
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = PrismSpectrum.Cyan,
            background = palette.canvas,
            surface = palette.base,
            surfaceVariant = palette.raised,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderDefault,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = PrismSpectrum.Blue,
            background = palette.canvas,
            surface = palette.base,
            surfaceVariant = palette.raised,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderDefault,
            error = palette.danger,
        )
    }
    CompositionLocalProvider(LocalPrismPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
