package com.hizvoice.filemanger.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerGesturesTest {

    @Test
    fun doubleTapSeeksTenSecondsClamped() {
        assertEquals(40_000L, PlayerGestures.seekTargetMs(30_000, 1, 90_000))
        assertEquals(20_000L, PlayerGestures.seekTargetMs(30_000, -1, 90_000))
        // Clamped at both ends; unknown duration only clamps low.
        assertEquals(90_000L, PlayerGestures.seekTargetMs(85_000, 1, 90_000))
        assertEquals(0L, PlayerGestures.seekTargetMs(5_000, -1, 90_000))
        assertEquals(40_000L, PlayerGestures.seekTargetMs(30_000, 1, 0))
    }

    @Test
    fun repeatedDoubleTapsAccumulate() {
        assertEquals(10, PlayerGestures.accumulatedSeconds(0, 0, 1, 0))
        assertEquals(20, PlayerGestures.accumulatedSeconds(10, 1, 1, 300))
        assertEquals(30, PlayerGestures.accumulatedSeconds(20, 1, 1, 899))
        // Direction flip or stale tap restarts the total.
        assertEquals(10, PlayerGestures.accumulatedSeconds(30, 1, -1, 100))
        assertEquals(10, PlayerGestures.accumulatedSeconds(30, 1, 1, 5_000))
    }

    @Test
    fun swipeDirectionAndDiagonalGuard() {
        val t = 120f
        assertEquals(
            PlayerGestures.Swipe.NEXT,
            PlayerGestures.swipeAction(-200f, 10f, t)
        )
        assertEquals(
            PlayerGestures.Swipe.PREVIOUS,
            PlayerGestures.swipeAction(200f, -10f, t)
        )
        assertEquals(
            PlayerGestures.Swipe.UP_NEXT,
            PlayerGestures.swipeAction(10f, -200f, t)
        )
        // Too short, diagonal, and swipe-down do nothing.
        assertEquals(
            PlayerGestures.Swipe.NONE,
            PlayerGestures.swipeAction(-60f, 0f, t)
        )
        assertEquals(
            PlayerGestures.Swipe.NONE,
            PlayerGestures.swipeAction(-200f, -180f, t)
        )
        assertEquals(
            PlayerGestures.Swipe.NONE,
            PlayerGestures.swipeAction(0f, 200f, t)
        )
    }
}
