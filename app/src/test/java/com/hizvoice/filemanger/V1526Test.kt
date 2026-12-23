package com.hizvoice.filemanger

import com.hizvoice.filemanger.data.ThemeMode
import com.hizvoice.filemanger.ui.theme.ThemeRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V1526Test {
    @Test fun appearanceThemes() {
        assertEquals(5, ThemeRules.appearanceThemes.size)
        assertEquals(ThemeMode.SYSTEM, ThemeRules.appearanceThemes.first())
        assertTrue(ThemeMode.HYPEROS in ThemeRules.appearanceThemes)
        assertTrue(ThemeMode.PURE_BLACK in ThemeRules.appearanceThemes)
    }
    @Test fun glassDetection() {
        assertTrue(ThemeRules.isGlass(ThemeMode.LIQUID_GLASS_LIGHT))
        assertTrue(ThemeRules.isGlass(ThemeMode.LIQUID_GLASS_DARK))
        assertFalse(ThemeRules.isGlass(ThemeMode.SYSTEM))
        assertFalse(ThemeRules.isGlass(ThemeMode.HYPEROS))
    }
    @Test fun alphaFloorReadability() {
        assertEquals(0.78f, ThemeRules.glassAlpha(0.2f), 0.001f)
        assertEquals(0.84f, ThemeRules.glassAlpha(0.84f), 0.001f)
        assertEquals(0.96f, ThemeRules.glassAlpha(1f), 0.001f)
    }
    @Test fun storedNamesRoundTrip() {
        ThemeMode.entries.forEach {
            assertEquals(it, ThemeMode.entries.firstOrNull { e -> e.name == it.name })
        }
    }
}
