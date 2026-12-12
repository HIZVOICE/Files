package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeTimeTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    private fun rel(diffMs: Long) =
        FileEntry.formatRelativeTime(now - diffMs, now)

    @Test fun justNowBoundaries() {
        assertEquals("Just now", rel(0))
        assertEquals("Just now", rel(59_999))
        assertEquals("Just now", rel(-5 * minute)) // clock skew
        assertEquals("—", FileEntry.formatRelativeTime(0L, now))
    }

    @Test fun minutes() {
        assertEquals("1 min ago", rel(minute))
        assertEquals("5 min ago", rel(5 * minute))
        assertEquals("59 min ago", rel(59 * minute))
    }

    @Test fun hours() {
        assertEquals("1 hour ago", rel(hour))
        assertEquals("2 hours ago", rel(2 * hour))
        assertEquals("23 hours ago", rel(23 * hour))
    }

    @Test fun yesterdayAndDays() {
        assertEquals("Yesterday", rel(day))
        assertEquals("Yesterday", rel(47 * hour))
        assertEquals("2 days ago", rel(2 * day))
        assertEquals("6 days ago", rel(6 * day))
    }

    @Test fun olderFallsBackToDate() {
        val label = rel(30 * day)
        // dd MMM yyyy — contains the year, no relative wording.
        assertEquals(true, label.contains("2026") || label.contains("2027"))
        assertEquals(false, label.contains("ago"))
    }
}
