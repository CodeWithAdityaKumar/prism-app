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
    // Bento pastel surface tokens
    val bentoMint: Color,
    val bentoSky: Color,
    val bentoButter: Color,
    val bentoLavender: Color,
    val bentoRose: Color,
    val inkPill: Color,
    val onInkPill: Color,
)

fun accentColorFor(name: String, customHex: String = ""): Color {
    if (name == "custom" && customHex.startsWith("#") && customHex.length == 7) {
        runCatching {
            return Color(android.graphics.Color.parseColor(customHex))
        }
    }
    return when (name) {
        "cyan" -> Color(0xFF2FB6E6)
        "emerald" -> Color(0xFF22B573)
        "amber" -> Color(0xFFE5A422)
        "rose" -> Color(0xFFE85D75)
        "graphite" -> Color(0xFF6B7280)
        else -> Color(0xFF6D5BFF) // prism
    }
}

private fun darkPalette(accent: Color) = PrismPalette(
    isDark = true,
    canvas = Color(0xFF0A0B0F),
    base = Color(0xFF121319),
    raised = Color(0xFF191B23),
    sunken = Color(0xFF101117),
    overlay = Color(0xFF20222D),
    textPrimary = Color(0xFFF3F4F8),
    textSecondary = Color(0xFFA7ACB9),
    textTertiary = Color(0xFF7D8394),
    borderSubtle = Color(0x14FFFFFF),
    borderDefault = Color(0x22FFFFFF),
    track = Color(0x18FFFFFF),
    accent = accent,
    success = Color(0xFF42D68A),
    warning = Color(0xFFF4BD4F),
    danger = Color(0xFFFF7070),
    info = Color(0xFF60C8F2),
    bentoMint = Color(0xFF182A20),
    bentoSky = Color(0xFF152534),
    bentoButter = Color(0xFF2A2413),
    bentoLavender = Color(0xFF201D33),
    bentoRose = Color(0xFF2B1921),
    inkPill = Color(0xFFF2F3F7),
    onInkPill = Color(0xFF111318),
)

private fun lightPalette(accent: Color) = PrismPalette(
    isDark = false,
    canvas = Color(0xFFFBFBFD),
    base = Color(0xFFFFFFFF),
    raised = Color(0xFFF2F3F6),
    sunken = Color(0xFFEBECEF),
    overlay = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF131417),
    textSecondary = Color(0xFF565B68),
    textTertiary = Color(0xFF818796),
    borderSubtle = Color(0x10101428),
    borderDefault = Color(0x1A101428),
    track = Color(0x14101428),
    accent = accent,
    success = Color(0xFF1E9E63),
    warning = Color(0xFFC88312),
    danger = Color(0xFFD94444),
    info = Color(0xFF0E88B8),
    bentoMint = Color(0xFFD5EEC8),
    bentoSky = Color(0xFFBCE4F7),
    bentoButter = Color(0xFFFAE792),
    bentoLavender = Color(0xFFE8E4FC),
    bentoRose = Color(0xFFFCE0E4),
    inkPill = Color(0xFF141518),
    onInkPill = Color(0xFFFFFFFF),
)

val LocalPrismPalette = staticCompositionLocalOf { lightPalette(Color(0xFF6D5BFF)) }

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
