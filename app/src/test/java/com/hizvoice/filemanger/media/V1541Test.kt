package com.hizvoice.filemanger.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V1.5.41 gates: seekbar reset loop (1:02 picture video,
 *  audio advancing, seekbar 0:00-0:02) fixed on every
 *  surface — all read position through VlcPlayer's
 *  SeekbarClock (PlayerScreen, session/notification,
 *  resume saving). */
class V1541Test {
    private val dur = 62_000L

    @Test fun backwardResetRejectedWhilePlaying() {
        // Playing from 0; at wall 10 s engine reports 2 s
        // (the cycle), then 0, then 1 s — shown position
        // must keep advancing with the audio.
        var clock = SeekbarClock.reset(0L, 0L, true, 1f)
        clock = SeekbarClock.anchor(clock, 2_000L, 10_000L, dur)
        assertEquals(10_000L, SeekbarClock.positionAt(clock, 10_000L, dur))
        clock = SeekbarClock.anchor(clock, 0L, 11_000L, dur)
        assertEquals(11_000L, SeekbarClock.positionAt(clock, 11_000L, dur))
        clock = SeekbarClock.anchor(clock, 1_000L, 12_000L, dur)
        assertEquals(12_000L, SeekbarClock.positionAt(clock, 12_000L, dur))
    }

    @Test fun normalEngineReportsAnchor() {
        var clock = SeekbarClock.reset(0L, 0L, true, 1f)
        clock = SeekbarClock.anchor(clock, 5_100L, 5_000L, dur)
        assertEquals(5_100L, SeekbarClock.positionAt(clock, 5_000L, dur))
        assertEquals(6_100L, SeekbarClock.positionAt(clock, 6_000L, dur))
        // V1.5.42: even small backward jitter is rejected
        // while playing (strictly monotonic shown position).
        clock = SeekbarClock.anchor(clock, 5_900L, 6_000L, dur)
        assertEquals(6_100L, SeekbarClock.positionAt(clock, 6_000L, dur))
    }

    @Test fun seekAndRepeatResetWin() {
        var clock = SeekbarClock.reset(30_000L, 0L, true, 1f)
        // Explicit seek back to 5 s: reset always wins.
        clock = SeekbarClock.reset(5_000L, 1_000L, true, 1f)
        assertEquals(5_000L, SeekbarClock.positionAt(clock, 1_000L, dur))
        // Engine reset near the real end (repeat) accepted.
        clock = SeekbarClock.reset(61_000L, 0L, true, 1f)
        clock = SeekbarClock.anchor(clock, 0L, 1_500L, dur)
        assertEquals(0L, SeekbarClock.positionAt(clock, 1_500L, dur))
    }

    @Test fun pauseFreezesAndRateScales() {
        var clock = SeekbarClock.reset(0L, 0L, true, 1f)
        clock = SeekbarClock.setPlaying(clock, false, 4_000L, dur)
        assertEquals(4_000L, SeekbarClock.positionAt(clock, 9_000L, dur))
        clock = SeekbarClock.setPlaying(clock, true, 9_000L, dur)
        clock = SeekbarClock.setRate(clock, 2f, 9_000L, dur)
        assertEquals(6_000L, SeekbarClock.positionAt(clock, 10_000L, dur))
        // Clamped at duration, never past it.
        assertEquals(dur, SeekbarClock.positionAt(clock, 999_000L, dur))
    }

    @Test fun wiringAndVersion() {
        val base = File("src/main/java/com/hizvoice/filemanger")
        if (!base.isDirectory) return
        val vlc = File(base, "media/VlcPlayer.kt").readText()
        // Event-driven like VLC Android PlayerController.
        assertTrue(vlc.contains("MediaPlayer.Event.TimeChanged"))
        assertTrue(vlc.contains("MediaPlayer.Event.PositionChanged"))
        assertTrue(vlc.contains("SeekbarClock.anchor"))
        assertTrue(vlc.contains("SeekbarClock.positionAt"))
        // No decoder-recovery loop: audio was playing.
        assertTrue(!vlc.contains("recoverOrStop"))
        assertTrue(
            File(base, "ui/settings/SettingsScreen.kt").readText()
                .contains("Files 1.5.46")
        )
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("versionCode = 71"))
        assertTrue(gradle.contains("versionName = \"1.5.46\""))
    }
}
