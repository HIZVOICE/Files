package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.32 gates: player cleanup + white Dual Pane UI. */
class V1532Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun player() =
        File(base, "ui/player/PlayerScreen.kt").readText()

    @Test fun aspectSpeedSlidersNoVolumeBrightness() {
        if (!base.isDirectory) return
        val s = player()
        assertTrue(s.contains("setVideoScaleMode(mode)"))
        assertTrue(s.contains("setSpeed(v)"))
        assertFalse(s.contains("setStreamVolume"))
        assertFalse(s.contains("screenBrightness = v"))
        assertFalse(s.contains("\"Volume\""))
        assertFalse(s.contains("\"Brightness\""))
    }

    @Test fun topRightIconsNoMenuDuplicates() {
        if (!base.isDirectory) return
        val s = player()
        for (label in listOf("Info", "Share", "Playlist", "Cast"))
            assertTrue(s.contains("contentDescription = \"$label\""))
        assertFalse(s.contains("Text(\"Playback mode\""))
        assertFalse(s.contains("SheetPill("))
        assertFalse(s.contains("TogglePill("))
        assertTrue(s.contains("GridItem(Icons.Filled.GraphicEq, \"Equalizer\")"))
        assertTrue(s.contains("GridItem(Icons.Filled.Timer, \"Sleep timer\")"))
        assertTrue(s.contains("\"Stop after\""))
        assertTrue(s.contains("if (!vaultMode) IconButton"))
    }

    @Test fun transportTransparentButtonsOnly() {
        if (!base.isDirectory) return
        val s = player()
        assertTrue(s.contains("offset(y = (-14).dp)"))
        assertFalse(s.contains("Color.White.copy(alpha = 0.14f)"))
        assertFalse(s.contains("Color.White.copy(alpha = 0.28f)"))
    }

    @Test fun dualPaneWhiteAcrossApp() {
        if (!base.isDirectory) return
        val theme = File(base, "ui/theme/Theme.kt").readText()
        assertTrue(theme.contains("background = Color.White"))
        assertTrue(theme.contains("surface = Color.White"))
        assertTrue(theme.contains("if (dualPane) false"))
        assertTrue(theme.contains("DUAL_PANE -> false"))
        assertFalse(theme.contains("background = Color(0xFF101418)"))
    }
}
