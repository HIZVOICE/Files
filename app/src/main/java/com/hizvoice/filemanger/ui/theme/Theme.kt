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
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.hizvoice.filemanger.R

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

// TEST variant (1.5.14-test-misans): MiSans Latin across UI typography.
// Font files are fetched at CI build time from Xiaomi's official
// MiSans download into res/font (never committed to this public repo:
// MiSans licence allows embedding in apps with credit, but not
// redistributing the font software itself). Monospace surfaces
// (code/hex/terminal) keep FontFamily.Monospace explicitly.
private val MiSansFamily = FontFamily(
    Font(R.font.misans_regular, FontWeight.Normal),
    Font(R.font.misans_medium, FontWeight.Medium),
    Font(R.font.misans_semibold, FontWeight.SemiBold),
    Font(R.font.misans_bold, FontWeight.Bold)
)

private val FilesTypography: Typography = Typography().let { d ->
    Typography(
        displayLarge = d.displayLarge.copy(fontFamily = MiSansFamily),
        displayMedium = d.displayMedium.copy(fontFamily = MiSansFamily),
        displaySmall = d.displaySmall.copy(fontFamily = MiSansFamily),
        headlineLarge = d.headlineLarge.copy(fontFamily = MiSansFamily),
        headlineMedium = d.headlineMedium.copy(fontFamily = MiSansFamily),
        headlineSmall = d.headlineSmall.copy(fontFamily = MiSansFamily),
        titleLarge = d.titleLarge.copy(fontFamily = MiSansFamily),
        titleMedium = d.titleMedium.copy(fontFamily = MiSansFamily),
        titleSmall = d.titleSmall.copy(fontFamily = MiSansFamily),
        bodyLarge = d.bodyLarge.copy(fontFamily = MiSansFamily),
        bodyMedium = d.bodyMedium.copy(fontFamily = MiSansFamily),
        bodySmall = d.bodySmall.copy(fontFamily = MiSansFamily),
        labelLarge = d.labelLarge.copy(fontFamily = MiSansFamily),
        labelMedium = d.labelMedium.copy(fontFamily = MiSansFamily),
        labelSmall = d.labelSmall.copy(fontFamily = MiSansFamily)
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
    MaterialTheme(colorScheme = colorScheme, typography = FilesTypography) {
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
    }
}
