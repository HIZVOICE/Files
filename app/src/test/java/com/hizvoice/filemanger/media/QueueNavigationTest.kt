package com.hizvoice.filemanger.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueNavigationTest {

    @Test
    fun autoSkipLandsOnNextPlayable() {
        // Track 5 (index 5, "6/74") bad: skip to 6.
        assertEquals(6, QueueNavigation.autoSkipTarget(74, 5, setOf(5)))
    }

    @Test
    fun autoSkipSkipsConsecutiveBad() {
        assertEquals(
            8,
            QueueNavigation.autoSkipTarget(74, 5, setOf(5, 6, 7))
        )
    }

    @Test
    fun autoSkipWrapsFullCycle() {
        // Bad track at the end wraps to the first playable.
        assertEquals(
            0,
            QueueNavigation.autoSkipTarget(4, 3, setOf(3))
        )
        assertEquals(
            1,
            QueueNavigation.autoSkipTarget(4, 3, setOf(3, 0))
        )
    }

    @Test
    fun autoSkipStopsWhenAllBad() {
        assertNull(
            QueueNavigation.autoSkipTarget(3, 1, setOf(0, 1, 2))
        )
        assertNull(QueueNavigation.autoSkipTarget(1, 0, setOf(0)))
    }

    @Test
    fun manualNextDoesNotWrapUnlessRepeat() {
        assertEquals(
            listOf(3),
            QueueNavigation.forwardOrder(4, 2, wrap = false)
        )
        assertEquals(
            emptyList<Int>(),
            QueueNavigation.forwardOrder(4, 3, wrap = false)
        )
        assertEquals(
            listOf(0, 1, 2),
            QueueNavigation.forwardOrder(4, 3, wrap = true)
        )
    }

    @Test
    fun manualPreviousSkipsBad() {
        val order = QueueNavigation.backwardOrder(74, 10, wrap = false)
        assertEquals(
            7,
            QueueNavigation.firstPlayable(order, setOf(9, 8))
        )
        assertNull(
            QueueNavigation.firstPlayable(
                QueueNavigation.backwardOrder(2, 0, wrap = false),
                emptySet()
            )
        )
    }
}
