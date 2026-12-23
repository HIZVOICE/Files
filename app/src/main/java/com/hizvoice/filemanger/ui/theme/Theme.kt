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
import android.app.Activity
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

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
    surface = Color(0xFF1E2433).copy(alpha = 0.82f),
    onSurface = Color(0xFFF2F4FF),
    surfaceVariant = Color(0xFF2A3247).copy(alpha = 0.85f),
    onSurfaceVariant = Color(0xFFD6DDF2),
    surfaceContainerLowest = Color(0xFF141926).copy(alpha = 0.85f),
    surfaceContainerLow = Color(0xFF1A2130).copy(alpha = 0.88f),
    surfaceContainer = Color(0xFF202839).copy(alpha = 0.84f),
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
    surface = Color.White.copy(alpha = 0.82f),
    onSurface = Color(0xFF141824),
    surfaceVariant = Color(0xFFE8ECF7).copy(alpha = 0.85f),
    onSurfaceVariant = Color(0xFF39415C),
    surfaceContainerLowest = Color.White.copy(alpha = 0.85f),
    surfaceContainerLow = Color.White.copy(alpha = 0.88f),
    surfaceContainer = Color.White.copy(alpha = 0.84f),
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


/** V1.5.26 whole-UI theme style, read by shared components. */
data class GlassStyle(
    val glass: Boolean = false,
    val dark: Boolean = false,
    val reduceEffects: Boolean = false,
    val hyperOs: Boolean = false,
    val amoled: Boolean = false
)
val LocalGlassStyle = compositionLocalOf { GlassStyle() }

/** Pure theme rules, unit-tested (V1526Test). */
object ThemeRules {
    fun glassAlpha(requested: Float): Float = requested.coerceIn(0.78f, 0.96f)
    fun isGlass(mode: com.hizvoice.filemanger.data.ThemeMode): Boolean =
        mode.name.startsWith("LIQUID_GLASS")
    val appearanceThemes: List<com.hizvoice.filemanger.data.ThemeMode> = listOf(
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM,
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_LIGHT,
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_DARK,
        com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK,
        com.hizvoice.filemanger.data.ThemeMode.HYPEROS
    )
}

/** Specular top edge + refraction hairline + soft shadow. Classic = no-op. */
@Composable
fun Modifier.glassEdge(shape: Shape): Modifier {
    val g = LocalGlassStyle.current
    if (!g.glass) return this
    val edge = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (g.dark) 0.55f else 0.95f),
            Color.White.copy(alpha = 0.08f),
            Color.White.copy(alpha = if (g.dark) 0.28f else 0.55f)
        )
    )
    return this
        .shadow(if (g.reduceEffects) 2.dp else 10.dp, shape, clip = false)
        .clip(shape)
        .border(1.dp, edge, shape)
}

/** Frosted fill for bars/sheets/cards. Alpha floor = readability guard. */
@Composable
fun glassContainerColor(alpha: Float = 0.84f): Color {
    val g = LocalGlassStyle.current
    val base = MaterialTheme.colorScheme.surfaceContainer
    if (!g.glass) return base
    return base.copy(alpha = ThemeRules.glassAlpha(alpha))
}

private fun ColorScheme.toHyperOs(dark: Boolean): ColorScheme = if (dark) copy(
    background = Color(0xFF101014), surface = Color(0xFF1B1B21),
    surfaceVariant = Color(0xFF26262E), surfaceContainerLow = Color(0xFF17171D),
    surfaceContainer = Color(0xFF1E1E26), surfaceContainerHigh = Color(0xFF26262F),
    surfaceContainerHighest = Color(0xFF2E2E38),
    outline = Color(0xFF3C3C48), outlineVariant = Color(0xFF2C2C36)
) else copy(
    background = Color(0xFFF2F2F6), surface = Color.White,
    surfaceVariant = Color(0xFFE9E9F0), surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF2F2F7),
    surfaceContainerHighest = Color(0xFFECECF2),
    outline = Color(0xFFC9C9D4), outlineVariant = Color(0xFFE2E2EA)
)

@Composable
private fun AuroraBackdrop(dark: Boolean, reduce: Boolean) {
    Box(Modifier.fillMaxSize().background(liquidGlassBackdrop(dark))) {
        val blob = Modifier.size(340.dp)
            .then(if (!reduce && Build.VERSION.SDK_INT >= 31) Modifier.blur(70.dp) else Modifier)
        Box(blob.offset(x = (-90).dp, y = (-70).dp)
            .background(Color(0xFF5B8CFF).copy(alpha = if (dark) 0.50f else 0.42f), RoundedCornerShape(50)))
        Box(blob.offset(x = 190.dp, y = 150.dp)
            .background(Color(0xFFB46BFF).copy(alpha = if (dark) 0.42f else 0.34f), RoundedCornerShape(50)))
        Box(blob.offset(x = (-60).dp, y = 520.dp)
            .background(Color(0xFF2ED3B7).copy(alpha = if (dark) 0.34f else 0.30f), RoundedCornerShape(50)))
        Box(blob.offset(x = 230.dp, y = 680.dp)
            .background(Color(0xFFFF7AB6).copy(alpha = if (dark) 0.30f else 0.26f), RoundedCornerShape(50)))
    }
}

@Composable
fun FilesTheme(
    themeMode: com.hizvoice.filemanger.data.ThemeMode =
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    reduceEffects: Boolean = false,
    content: @Composable () -> Unit
) {
    // Settings picks System / Light / Dark / Pure black; SYSTEM follows
    // the phone. Pure black (V0.1.5) is a dark variant with true-black
    // backgrounds for AMOLED screens.
    val pureBlack =
        themeMode == com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK
    val hyperOs = themeMode == com.hizvoice.filemanger.data.ThemeMode.HYPEROS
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
        com.hizvoice.filemanger.data.ThemeMode.HYPEROS -> isSystemInDarkTheme()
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
        hyperOs -> baseScheme.toHyperOs(darkTheme)
        else -> baseScheme
    }
    // V1.5.6 status-bar root cause: enableEdgeToEdge() picks
    // status/navigation icon colour from the SYSTEM light/dark
    // setting, but Files has its own theme (Dark / Pure black /
    // Liquid Glass Dark on a light-mode phone, or vice versa).
    // Dark icons on the player's black background were simply
    // invisible — the bar looked hidden even though V1.5.5
    // explicitly showed it. Icon appearance now follows the
    // APP theme everywhere; the player/photo viewer additionally
    // force white icons over their black surfaces (see
    // forceShowSystemBarsOnDark) and restore this on exit.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { window ->
                applySystemBarAppearance(
                    window,
                    darkBackground = darkTheme ||
                        SystemBarOverride.darkSurfaceActive
                )
            }
        }
    }
    val shapes = if (liquidGlass || hyperOs) Shapes(
        extraSmall = RoundedCornerShape(12.dp),
        small = RoundedCornerShape(16.dp),
        medium = RoundedCornerShape(22.dp),
        large = RoundedCornerShape(28.dp),
        extraLarge = RoundedCornerShape(34.dp)
    ) else Shapes()
    CompositionLocalProvider(
        LocalGlassStyle provides GlassStyle(
            glass = liquidGlass, dark = darkTheme,
            reduceEffects = reduceEffects, hyperOs = hyperOs,
            amoled = pureBlack
        )
    ) {
        MaterialTheme(colorScheme = colorScheme, shapes = shapes) {
            if (liquidGlass) {
                Box(Modifier.fillMaxSize()) {
                    AuroraBackdrop(darkTheme, reduceEffects)
                    content()
                }
            } else {
                content()
            }
        }
    }
}

/**
 * Show the system bars and set icon appearance for the surface
 * behind them: [darkBackground] = white icons, light background
 * = dark icons. Also clears every legacy fullscreen flag that
 * could keep the bars hidden (FLAG_FULLSCREEN from any earlier
 * immersive code, layout-no-limits) and keeps edge-to-edge
 * (decorFitsSystemWindows=false, matching enableEdgeToEdge and
 * targetSdk 35) so insets padding — not bar hiding — is what
 * keeps content clear of the bars.
 */
fun applySystemBarAppearance(window: Window, darkBackground: Boolean) {
    @Suppress("DEPRECATION")
    window.clearFlags(
        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
            android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    )
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = !darkBackground
    controller.isAppearanceLightNavigationBars = !darkBackground
    controller.show(WindowInsetsCompat.Type.systemBars())
}

/**
 * Player/photo surfaces are always black, whatever the app
 * theme: force the bars visible with white icons. Callers
 * restore the theme appearance on exit via
 * [applySystemBarAppearance] with the app theme's darkness.
 */
fun forceShowSystemBarsOnDark(window: Window) =
    applySystemBarAppearance(window, darkBackground = true)

/**
 * While a black surface (player / photo viewer) is open, the
 * theme SideEffect above must not repaint dark icons over it
 * on an unrelated recomposition. The surface sets this on
 * entry and clears it (restoring theme appearance) on exit.
 */
object SystemBarOverride {
    var darkSurfaceActive: Boolean = false
}

/** App-theme darkness outside composition (for bar restore). */
fun isAppDarkTheme(context: android.content.Context): Boolean {
    val systemDark = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    return when (com.hizvoice.filemanger.data.Settings.themeMode(context)) {
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM -> systemDark
        com.hizvoice.filemanger.data.ThemeMode.LIGHT -> false
        com.hizvoice.filemanger.data.ThemeMode.DARK -> true
        com.hizvoice.filemanger.data.ThemeMode.PURE_BLACK -> true
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS -> systemDark
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_LIGHT -> false
        com.hizvoice.filemanger.data.ThemeMode.LIQUID_GLASS_DARK -> true
        com.hizvoice.filemanger.data.ThemeMode.HYPEROS -> systemDark
    }
}
