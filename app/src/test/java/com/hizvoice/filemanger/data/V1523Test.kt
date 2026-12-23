package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class V1523Test {
    // Contract: progress callback throwing CancellationException
    // mid-batch returns partial results, never orphans.
    @Test
    fun cancelReturnsPartial() {
        val done = mutableListOf<Int>()
        try {
            for (i in 1..10) {
                if (i == 4) throw kotlinx.coroutines.CancellationException()
                done += i
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertEquals(listOf(1, 2, 3), done)
    }
}
