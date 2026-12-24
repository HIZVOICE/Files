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
        assertTrue(s.contains("setSpeed(speedLevel)"))
        assertTrue(s.contains("PlayerGestures.Zone.VOLUME"))
        assertTrue(s.contains("PlayerGestures.Zone.BRIGHTNESS"))
    }

    @Test fun topRightIconsNoMenuDuplicates() {
        if (!base.isDirectory) return
        val s = player()
        for (label in listOf("Share", "Cast")) // Playlist hidden V1.5.35
            assertTrue(s.contains("contentDescription = \"$label\""))
        assertFalse(s.contains("Text(\"Playback mode\""))
        assertFalse(s.contains("SheetPill("))
        assertFalse(s.contains("TogglePill("))
        assertTrue(s.contains("GridItem(Icons.Filled.GraphicEq, \"Equalizer\")"))
        assertFalse(s.contains("GridItem(\n                        Icons.Filled.Timer, \"Sleep timer\""))
        assertTrue(s.contains("\"Stop timer: Off\""))
        assertTrue(s.contains("if (!vaultMode) IconButton"))
    }

    @Test fun transportTransparentButtonsOnly() {
        if (!base.isDirectory) return
        val s = player()
        assertTrue(s.contains("offset(y = (-14).dp)"))
        assertFalse(s.contains("Color.White.copy(alpha = 0.14f)"))
        assertFalse(s.contains("Color.White.copy(alpha = 0.28f)"))
    }

    @Test fun darkAmoledThemes() {
        if (!base.isDirectory) return
        val theme = File(base, "ui/theme/Theme.kt").readText()
        // V1.5.35 supersedes Dual Pane white theme.
        assertTrue(theme.contains("background = Color.Black"))
        assertTrue(theme.contains("surface = Color.Black"))
        assertTrue(theme.contains("ThemeMode.AMOLED -> true"))
        assertFalse(theme.contains("DUAL_PANE"))
    }
}
