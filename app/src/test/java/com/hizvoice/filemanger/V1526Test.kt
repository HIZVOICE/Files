package com.hizvoice.filemanger

import com.hizvoice.filemanger.data.ThemeMode
import com.hizvoice.filemanger.ui.theme.ThemeRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V1526Test {
    @Test fun appearanceThemes() {
        assertEquals(2, ThemeRules.appearanceThemes.size)
        assertEquals(ThemeMode.SYSTEM, ThemeRules.appearanceThemes.first())
        assertTrue(ThemeMode.DUAL_PANE in ThemeRules.appearanceThemes)
    }
    @Test fun glassDetection() {
        assertFalse(ThemeRules.isGlass(ThemeMode.DUAL_PANE))
                assertFalse(ThemeRules.isGlass(ThemeMode.SYSTEM))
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
