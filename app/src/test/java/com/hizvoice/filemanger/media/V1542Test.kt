package com.hizvoice.filemanger.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V1.5.42 gates: fresh-start seekbar loop (video from
 *  scratch loops, resumed video clean — phone video
 *  2026-12-28). Clock starts only on Playing, stale
 *  Stopped cannot unload a new load, anchor monotonic. */
class V1542Test {
    private val dur = 62_000L

    @Test fun freshStartClockParkedUntilPlaying() {
        // load(): parked at pending, not extrapolating.
        var clock = SeekbarClock.reset(0L, 0L, false, 1f)
        assertEquals(0L, SeekbarClock.positionAt(clock, 9_000L, dur))
        // Playing at wall 9 s anchors fresh start there.
        clock = SeekbarClock.reset(0L, 9_000L, true, 1f)
        assertEquals(0L, SeekbarClock.positionAt(clock, 9_000L, dur))
        assertEquals(10_000L, SeekbarClock.positionAt(clock, 19_000L, dur))
        // Cycling engine reports never loop it back.
        clock = SeekbarClock.anchor(clock, 0L, 19_000L, dur)
        assertEquals(10_000L, SeekbarClock.positionAt(clock, 19_000L, dur))
        clock = SeekbarClock.anchor(clock, 2_000L, 20_000L, dur)
        assertEquals(11_000L, SeekbarClock.positionAt(clock, 20_000L, dur))
    }

    @Test fun resumedStartStillClean() {
        var clock = SeekbarClock.reset(30_000L, 0L, false, 1f)
        assertEquals(30_000L, SeekbarClock.positionAt(clock, 5_000L, dur))
        clock = SeekbarClock.reset(30_000L, 5_000L, true, 1f)
        assertEquals(35_000L, SeekbarClock.positionAt(clock, 10_000L, dur))
    }

    @Test fun monotonicAnchorAndExceptions() {
        var clock = SeekbarClock.reset(0L, 0L, true, 1f)
        // Any backward report while playing rejected.
        clock = SeekbarClock.anchor(clock, 9_900L, 10_000L, dur)
        assertEquals(10_000L, SeekbarClock.positionAt(clock, 10_000L, dur))
        // Forward report anchors.
        clock = SeekbarClock.anchor(clock, 10_500L, 10_000L, dur)
        assertEquals(10_500L, SeekbarClock.positionAt(clock, 10_000L, dur))
        // Explicit seek back wins via reset.
        clock = SeekbarClock.reset(3_000L, 11_000L, true, 1f)
        assertEquals(3_000L, SeekbarClock.positionAt(clock, 11_000L, dur))
        // Repeat near real end accepted.
        clock = SeekbarClock.reset(61_000L, 0L, true, 1f)
        clock = SeekbarClock.anchor(clock, 0L, 1_500L, dur)
        assertEquals(0L, SeekbarClock.positionAt(clock, 1_500L, dur))
        // Paused anchor accepts (seek while paused).
        clock = SeekbarClock.reset(20_000L, 0L, false, 1f)
        clock = SeekbarClock.anchor(clock, 5_000L, 1_000L, dur)
        assertEquals(5_000L, SeekbarClock.positionAt(clock, 2_000L, dur))
    }

    @Test fun wiringAndVersion() {
        val base = File("src/main/java/com/hizvoice/filemanger")
        if (!base.isDirectory) return
        val vlc = File(base, "media/VlcPlayer.kt").readText()
        // Fresh-start anchoring + stale-event guard wiring.
        assertTrue(vlc.contains("awaitingPlaying"))
        assertTrue(vlc.contains("loadGeneration"))
        assertTrue(vlc.contains("if (awaitingPlaying) return@setEventListener"))
        assertTrue(vlc.contains("pendingPositionMs, nowMs(), false, rateValue"))
        assertTrue(!vlc.contains("recoverOrStop"))
        assertTrue(
            File(base, "ui/settings/SettingsScreen.kt").readText()
                .contains("Files 1.5.47")
        )
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("versionCode = 72"))
        assertTrue(gradle.contains("versionName = \"1.5.47\""))
    }
}
