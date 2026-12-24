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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** V1.5.35 AMOLED: true black background/surfaces for
 *  AMOLED screens (pixels off), readable light text. */
private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black, onBackground = Color(0xFFF2F2F7),
    surface = Color.Black, onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF141419),
    onSurfaceVariant = Color(0xFFC6C6D1),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0D),
    surfaceContainer = Color(0xFF101014),
    surfaceContainerHigh = Color(0xFF17171D),
    surfaceContainerHighest = Color(0xFF1F1F27),
    surfaceDim = Color.Black, surfaceBright = Color(0xFF23232D),
    outline = Color(0xFF4A4A57), outlineVariant = Color(0xFF2A2A34)
)

/** V1.5.26 whole-UI theme style, read by shared components. */
data class GlassStyle(
    val glass: Boolean = false,
    val dark: Boolean = false,
    val reduceEffects: Boolean = false,
    val amoled: Boolean = false
)
val LocalGlassStyle = compositionLocalOf { GlassStyle() }

/** Pure theme rules, unit-tested (V1526Test). */
object ThemeRules {
    fun glassAlpha(requested: Float): Float = requested.coerceIn(0.78f, 0.96f)
    // Liquid Glass removed V1.5.31; glass helpers are no-ops.
    fun isGlass(mode: com.hizvoice.filemanger.data.ThemeMode): Boolean = false
    val appearanceThemes: List<com.hizvoice.filemanger.data.ThemeMode> = listOf(
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM,
        com.hizvoice.filemanger.data.ThemeMode.DARK,
        com.hizvoice.filemanger.data.ThemeMode.AMOLED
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

@Composable
fun FilesTheme(
    themeMode: com.hizvoice.filemanger.data.ThemeMode =
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    reduceEffects: Boolean = false,
    content: @Composable () -> Unit
) {
    val amoled =
        themeMode == com.hizvoice.filemanger.data.ThemeMode.AMOLED
    val darkTheme = when (themeMode) {
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM ->
            isSystemInDarkTheme()
        com.hizvoice.filemanger.data.ThemeMode.DARK,
        com.hizvoice.filemanger.data.ThemeMode.AMOLED -> true
    }
    val baseScheme = when {
        amoled -> DarkColors
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    val colorScheme = if (amoled) baseScheme.toAmoled() else baseScheme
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
    val shapes = Shapes()
    CompositionLocalProvider(
        LocalGlassStyle provides GlassStyle(
            glass = false, dark = darkTheme,
            reduceEffects = reduceEffects, amoled = amoled
        )
    ) {
        MaterialTheme(colorScheme = colorScheme, shapes = shapes) {
            content()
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
    // V1.5.33: paint the bar areas themselves. The root
    // background is the light theme colour, so forced white
    // icons were white-on-white in the player (Hizvoice
    // screenshot). Dark surface = black bars + white icons.
    @Suppress("DEPRECATION")
    window.statusBarColor = if (darkBackground) android.graphics.Color.BLACK
        else android.graphics.Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = if (darkBackground) android.graphics.Color.BLACK
        else android.graphics.Color.TRANSPARENT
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
    // Snapshot state so MainActivity repaints the root
    // background behind the status/navigation bars black
    // while a dark surface (player/photo) is open.
    var darkSurfaceActive: Boolean by mutableStateOf(false)
}

/** App-theme darkness outside composition (for bar restore). */
fun isAppDarkTheme(context: android.content.Context): Boolean {
    val systemDark = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    return when (com.hizvoice.filemanger.data.Settings.themeMode(context)) {
        com.hizvoice.filemanger.data.ThemeMode.SYSTEM -> systemDark
        com.hizvoice.filemanger.data.ThemeMode.DARK,
        com.hizvoice.filemanger.data.ThemeMode.AMOLED -> true
    }
}
