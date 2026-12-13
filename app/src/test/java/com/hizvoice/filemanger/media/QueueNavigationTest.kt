package com.hizvoice.filemanger.media

import com.hizvoice.filemanger.media.QueueNavigation.Arrival
import com.hizvoice.filemanger.media.QueueNavigation.ErrorDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.5.7: the cascade Hizvoice filmed — playing fine, one Next,
 * then normal MP4s skipped one after another with stacking
 * "codec not supported" toasts — must be impossible by
 * construction: manual arrival never skips, every error retries
 * the same item first, auto skips are bounded.
 */
class QueueNavigationTest {

    @Test
    fun firstErrorAlwaysRetriesSameItem() {
        // Manual or auto, candidates or not: retry first, so a
        // transient/stale decoder error never skips a good file.
        assertEquals(
            ErrorDecision.Retry,
            QueueNavigation.decideOnError(
                Arrival.MANUAL, alreadyRetried = false,
                consecutiveAutoSkips = 0, skipCandidates = listOf(6, 7)
            )
        )
        assertEquals(
            ErrorDecision.Retry,
            QueueNavigation.decideOnError(
                Arrival.AUTO, alreadyRetried = false,
                consecutiveAutoSkips = 0, skipCandidates = listOf(6, 7)
            )
        )
    }

    @Test
    fun manualArrivalNeverCascadeSkips() {
        // The filmed bug: Next onto an item that errors must stop
        // on THAT item after its retry, however many playable
        // items follow. One manual action = at most one change.
        assertEquals(
            ErrorDecision.Stop,
            QueueNavigation.decideOnError(
                Arrival.MANUAL, alreadyRetried = true,
                consecutiveAutoSkips = 0,
                skipCandidates = (6..73).toList()
            )
        )
    }

    @Test
    fun autoArrivalSkipsConfirmedBadWithinBound() {
        assertEquals(
            ErrorDecision.SkipTo(6),
            QueueNavigation.decideOnError(
                Arrival.AUTO, alreadyRetried = true,
                consecutiveAutoSkips = 0, skipCandidates = listOf(6, 7)
            )
        )
        assertEquals(
            ErrorDecision.SkipTo(9),
            QueueNavigation.decideOnError(
                Arrival.AUTO, alreadyRetried = true,
                consecutiveAutoSkips =
                    QueueNavigation.MAX_CONSECUTIVE_AUTO_SKIPS - 1,
                skipCandidates = listOf(9)
            )
        )
    }

    @Test
    fun autoChainStopsAtBoundAndAtQueueEnd() {
        // Bound reached: stop with a message, never loop the queue.
        assertEquals(
            ErrorDecision.Stop,
            QueueNavigation.decideOnError(
                Arrival.AUTO, alreadyRetried = true,
                consecutiveAutoSkips =
                    QueueNavigation.MAX_CONSECUTIVE_AUTO_SKIPS,
                skipCandidates = listOf(9, 10)
            )
        )
        // Nothing after this item: stop.
        assertEquals(
            ErrorDecision.Stop,
            QueueNavigation.decideOnError(
                Arrival.AUTO, alreadyRetried = true,
                consecutiveAutoSkips = 0, skipCandidates = emptyList()
            )
        )
    }

    @Test
    fun manualNextIsExactlyOneStep() {
        assertEquals(6, QueueNavigation.manualNext(74, 5, wrap = false))
        assertNull(QueueNavigation.manualNext(74, 73, wrap = false))
        assertEquals(0, QueueNavigation.manualNext(74, 73, wrap = true))
        assertNull(QueueNavigation.manualNext(1, 0, wrap = true))
        assertNull(QueueNavigation.manualNext(0, 0, wrap = false))
    }

    @Test
    fun manualPreviousIsExactlyOneStep() {
        assertEquals(4, QueueNavigation.manualPrevious(74, 5, wrap = false))
        assertNull(QueueNavigation.manualPrevious(74, 0, wrap = false))
        assertEquals(73, QueueNavigation.manualPrevious(74, 0, wrap = true))
        assertNull(QueueNavigation.manualPrevious(1, 0, wrap = true))
    }

    @Test
    fun audioOnlyFailureKeepsVideo() {
        // AC3-style failure: audio mime in the cause chain, video
        // track present -> play video without sound, do not skip.
        assertTrue(
            QueueNavigation.isAudioOnlyFailure(
                causeClassNames = listOf(
                    "androidx.media3.exoplayer.mediacodec." +
                        "MediaCodecRenderer\$DecoderInitializationException"
                ),
                causeMimeTypes = listOf("audio/ac3"),
                hasVideoTrack = true, hasAudioTrack = true
            )
        )
        assertTrue(
            QueueNavigation.isAudioOnlyFailure(
                causeClassNames = listOf(
                    "androidx.media3.exoplayer.audio." +
                        "DefaultAudioSink\$ConfigurationException"
                ),
                causeMimeTypes = emptyList(),
                hasVideoTrack = true, hasAudioTrack = true
            )
        )
        // Video decoder failure is not an audio-only failure.
        assertFalse(
            QueueNavigation.isAudioOnlyFailure(
                causeClassNames = listOf("DecoderInitializationException"),
                causeMimeTypes = listOf("video/hevc"),
                hasVideoTrack = true, hasAudioTrack = true
            )
        )
        // Audio-only file: nothing to keep playing.
        assertFalse(
            QueueNavigation.isAudioOnlyFailure(
                causeClassNames = emptyList(),
                causeMimeTypes = listOf("audio/ac3"),
                hasVideoTrack = false, hasAudioTrack = true
            )
        )
    }
}
