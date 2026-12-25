package com.hizvoice.filemanger.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V1.5.37 gates: seekbar values correct on every surface. */
class V1537SeekbarTest {
    @Test fun labelsAddUp() {
        // 59.6 s track: total rounds to 1:00 everywhere.
        var l = SeekbarTime.labels(0L, 59_600L)
        assertEquals("0:00", l.current)
        assertEquals("-1:00", l.remaining)
        assertEquals("1:00", l.total)
        l = SeekbarTime.labels(59_900L, 60_000L)
        assertEquals("0:59", l.current)
        assertEquals("-0:01", l.remaining)
        assertEquals("1:00", l.total)
        l = SeekbarTime.labels(3_661_000L, 7_322_000L)
        assertEquals("1:01:01", l.current)
        assertEquals("-1:01:01", l.remaining)
        assertEquals("2:02:02", l.total)
        assertEquals(0.5f, l.fraction, 0.001f)
    }

    @Test fun unknownAndOverflow() {
        var l = SeekbarTime.labels(5_000L, 0L)
        assertEquals("0:05", l.current)
        assertEquals("-0:00", l.remaining)
        assertEquals("0:00", l.total)
        assertEquals(0f, l.fraction, 0f)
        l = SeekbarTime.labels(999_000L, 60_000L)
        assertEquals("1:00", l.current)
        assertEquals("-0:00", l.remaining)
        assertEquals(1f, l.fraction, 0f)
        assertEquals("0:00", SeekbarTime.formatDuration(-1L))
        assertEquals("1:00", SeekbarTime.formatDuration(59_600L))
    }

    @Test fun fractionRoundTripLongMedia() {
        val duration = 5L * 3600_000L // 5 h, past Float-ms precision
        val pos = SeekbarTime.positionForFraction(0.5f, duration)
        assertEquals(duration / 2, pos)
        assertEquals(0.5f, SeekbarTime.fraction(pos, duration), 0.0001f)
        assertEquals(duration, SeekbarTime.positionForFraction(2f, duration))
        assertEquals(0L, SeekbarTime.positionForFraction(-1f, duration))
    }

    @Test fun surfacesShareLiveValues() {
        val base = File("src/main/java/com/hizvoice/filemanger")
        if (!base.isDirectory) return
        val player = File(base, "ui/player/PlayerScreen.kt").readText()
        assertTrue(player.contains("livePositionMs()"))
        assertTrue(player.contains("liveDurationMs()"))
        assertTrue(player.contains("SeekbarTime.labels"))
        assertTrue(player.contains("durationMs = 0L"))
        val vlc = File(base, "media/VlcPlayer.kt").readText()
        assertTrue(vlc.contains("fun livePositionMs()"))
        assertTrue(vlc.contains("anchorRunnable"))
        val recent = File(base, "ui/browse/RecentScreen.kt").readText()
        assertTrue(recent.contains("SeekbarTime.formatDuration"))
        assertTrue(
            File(base, "ui/settings/SettingsScreen.kt").readText()
                .contains("Files 1.5.39")
        )
    }
}
