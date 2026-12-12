package com.hizvoice.filemanger.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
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


/**
 * V1.2.0 Liquid Glass (Hizvoice request): frosted translucent surfaces
 * over an aurora gradient backdrop, specular edge highlights via bright
 * outline colours. Performance-safe by design: NO live backdrop blur
 * (Compose has no stable backdrop-blur API; a blur library would cost
 * frame time in lists on 4 GB phones) — frosted near-opaque surfaces + gradient +
 * edge light gives the glass read with zero list jank. Follows system
 * light/dark. Accents keep dynamic colour when enabled.
 */
private fun ColorScheme.toLiquidGlass(dark: Boolean): ColorScheme = if (dark) copy(
    // V1.4.1 readability (phone evidence): sheets/menus/dialogs are
    // surfaceContainerHigh — frosted ~92% opaque, no text bleed-through.
    // Cards (surface/container) stay glassier but >=85% so labels hold
    // contrast over the aurora in both modes.
    background = Color.Transparent,
    onBackground = Color(0xFFF2F4FF),
    surface = Color(0xFF1E2433).copy(alpha = 0.88f),
    onSurface = Color(0xFFF2F4FF),
    surfaceVariant = Color(0xFF2A3247).copy(alpha = 0.85f),
    onSurfaceVariant = Color(0xFFD6DDF2),
    surfaceContainerLowest = Color(0xFF141926).copy(alpha = 0.85f),
    surfaceContainerLow = Color(0xFF1A2130).copy(alpha = 0.88f),
    surfaceContainer = Color(0xFF202839).copy(alpha = 0.90f),
    surfaceContainerHigh = Color(0xFF273146).copy(alpha = 0.94f),
    surfaceContainerHighest = Color(0xFF2F3A54).copy(alpha = 0.95f),
    surfaceDim = Color(0xFF121722).copy(alpha = 0.88f),
    surfaceBright = Color(0xFF35415E).copy(alpha = 0.92f),
    // Specular edge: bright hairline catching the light.
    outline = Color.White.copy(alpha = 0.45f),
    outlineVariant = Color.White.copy(alpha = 0.22f)
) else copy(
    background = Color.Transparent,
    onBackground = Color(0xFF141824),
    surface = Color.White.copy(alpha = 0.88f),
    onSurface = Color(0xFF141824),
    surfaceVariant = Color(0xFFE8ECF7).copy(alpha = 0.85f),
    onSurfaceVariant = Color(0xFF39415C),
    surfaceContainerLowest = Color.White.copy(alpha = 0.85f),
    surfaceContainerLow = Color.White.copy(alpha = 0.88f),
    surfaceContainer = Color.White.copy(alpha = 0.90f),
    surfaceContainerHigh = Color.White.copy(alpha = 0.94f),
    surfaceContainerHighest = Color.White.copy(alpha = 0.95f),
    surfaceDim = Color(0xFFDDE3F2).copy(alpha = 0.88f),
    surfaceBright = Color.White.copy(alpha = 0.94f),
    outline = Color.White.copy(alpha = 0.85f),
    outlineVariant = Color(0xFF9AA6C8).copy(alpha = 0.40f)
)

private fun liquidGlassBackdrop(dark: Boolean): Brush = if (dark) {
    Brush.verticalGradient(
        listOf(Color(0xFF0B1026), Color(0xFF14213D), Color(0xFF1D2A4A), Color(0xFF10182E))
    )
} else {
    Brush.verticalGradient(
        listOf(Color(0xFFDCE9FF), Color(0xFFE9E4FF), Color(0xFFDFF3EE), Color(0xFFF2E9FF))
    )
}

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
    val liquidGlass = themeMode in setOf(
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS,
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_LIGHT,
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_DARK
    )
    val darkTheme = when (themeMode) {
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        com.hizvoice.filemanger.data.ThemeMode.LIGHT -> false
        com.hizvoice.filemanger.data.ThemeMode.DARK -> true
        com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK -> true
        // Liquid Glass: plain follows the phone; Light/Dark pin it.
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS -> isSystemInDarkTheme()
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_LIGHT -> false
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_DARK -> true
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
    val colorScheme = when {
        pureBlack -> baseScheme.toPureBlack()
        liquidGlass -> baseScheme.toLiquidGlass(darkTheme)
        else -> baseScheme
    }
    MaterialTheme(colorScheme = colorScheme) {
        if (liquidGlass) {
            // Aurora backdrop the frosted surfaces float over.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(liquidGlassBackdrop(darkTheme))
            ) { content() }
        } else {
            content()
        }
    }
}
