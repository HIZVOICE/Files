package com.hizvoice.filemanger.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Material 3 Expressive — main UI style for Files.
// All theming lives here in Kotlin. NO XML themes, NO XML layouts.
// Expressive = big rounded shapes, bold colour, dynamic colour on Android 12+.

private val LightColors = lightColorScheme(
    primary = Color(0xFF4C5ED9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE2FF),
    secondary = Color(0xFF5A5D72),
    tertiary = Color(0xFF7A4D9E),
    background = Color(0xFFF6F5FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFE6E3EF)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB7C2FF),
    onPrimary = Color(0xFF1B2A7A),
    primaryContainer = Color(0xFF33409E),
    secondary = Color(0xFFC5C6D6),
    tertiary = Color(0xFFD9B8F0),
    background = Color(0xFF131318),
    surface = Color(0xFF1D1D24),
    surfaceVariant = Color(0xFF2C2C38)
)

/** V0.1.5: AMOLED pure-black overrides — true black background, near-black
 *  surfaces, readable on-surface text. Accents (dynamic or brand) survive. */
private fun ColorScheme.toPureBlack(): ColorScheme = copy(
    background = Color.Black,
    onBackground = Color(0xFFE8E8EC),
    surface = Color(0xFF0A0A0A),
    onSurface = Color(0xFFE8E8EC),
    surfaceVariant = Color(0xFF1A1A1A),
    onSurfaceVariant = Color(0xFFC9C9D1),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1A1A1A),
    surfaceContainerHighest = Color(0xFF222228),
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF1E1E24),
    outline = Color(0xFF3A3A42),
    outlineVariant = Color(0xFF2A2A32)
)

@Composable
fun FilesTheme(
    themeMode: com.hizvoice.filemanger.data.ThemeMode =
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    // Settings picks System / Light / Dark / Pure black; SYSTEM follows
    // the phone. Pure black (V0.1.5) is a dark variant with true-black
    // backgrounds for AMOLED screens.
    val pureBlack =
        themeMode == com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK
    val darkTheme = when (themeMode) {
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        com.hizvoice.filemanger.data.ThemeMode.LIGHT -> false
        com.hizvoice.filemanger.data.ThemeMode.DARK -> true
        com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK -> true
    }
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    // Dynamic colour may still supply accents, but pure-black backgrounds win.
    val colorScheme = if (pureBlack) baseScheme.toPureBlack() else baseScheme
    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
