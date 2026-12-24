package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.33 gates: status icons, labelled sliders, timers. */
class V1533Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun statusBarBlackOnDarkSurfaces() {
        if (!base.isDirectory) return
        val theme = read("ui/theme/Theme.kt")
        val main = read("MainActivity.kt")
        assertTrue(theme.contains("window.statusBarColor"))
        assertTrue(theme.contains("mutableStateOf(false)"))
        assertTrue(main.contains("SystemBarOverride.darkSurfaceActive"))
        assertTrue(main.contains("Color.Black"))
    }

    @Test fun aspectAndSpeedLabels() {
        if (!base.isDirectory) return
        val s = read("ui/player/PlayerScreen.kt")
        for (name in listOf(
            "\"Best fit\", \"Fit\", \"Fill\", \"16:9\"",
            "\"4:3\", \"16:10\", \"Original\""
        )) assertTrue(s.contains(name))
        assertTrue(s.contains("0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f"))
        assertTrue(s.contains("steps = speedPresets.size - 2"))
    }

    @Test fun sleepAndStopSliders() {
        // V1.5.34: Sleep removed, Stop slider visible in sheet.
        if (!base.isDirectory) return
        val s = read("ui/player/PlayerScreen.kt")
        val vlc = read("media/VlcPlayer.kt")
        assertFalse(s.contains("\"Stop after\" ->"))
        assertFalse(s.contains("setSleepTimer"))
        assertTrue(s.contains("setStopAfterTimer(m)"))
        assertTrue(s.contains("Stop at end of this track"))
        assertTrue(vlc.contains("fun setStopAfterTimer"))
        assertTrue(vlc.contains("stopAfterRemainingMinutes"))
    }
}
