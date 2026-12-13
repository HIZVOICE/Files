package com.hizvoice.filemanger.media

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.5.9: the false decoder overlay/skip stays gone
 * (nothing auto-skips, no overlay/toast for decoder
 * failures, only a genuine file-missing/read error is
 * shown), and the silent stall behind it is fixed at the
 * decoder lifecycle: every cross-item transition
 * fresh-prepares, rapid Next taps each move one item, and
 * a roll-through decoder failure gets exactly one silent
 * same-item retry.
 */
class QueueNavigationTest {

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
    fun decoderAndContainerErrorsOnReadableFileAreNeverShown() {
        // The V1.5.7 screenshot: a normal, readable MP4 with a
        // decoder-init error must produce no overlay, no skip,
        // no stop. Same for every non-IO error family.
        val notShown = listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException
                .ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_UNSPECIFIED
        )
        for (code in notShown) {
            assertFalse(
                "errorCode $code must not be shown",
                QueueNavigation.isFileReadError(
                    code, fileExists = true, fileCanRead = true
                )
            )
        }
    }

    @Test
    fun genuineFileMissingOrUnreadableIsShown() {
        // File deleted/moved after the queue was built: honest
        // error whatever code the player reports.
        assertTrue(
            QueueNavigation.isFileReadError(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                fileExists = false, fileCanRead = false
            )
        )
        assertTrue(
            QueueNavigation.isFileReadError(
                PlaybackException.ERROR_CODE_UNSPECIFIED,
                fileExists = true, fileCanRead = false
            )
        )
        // IO failures on a present file are genuine read errors.
        val shown = listOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )
        for (code in shown) {
            assertTrue(
                "errorCode $code must be shown",
                QueueNavigation.isFileReadError(
                    code, fileExists = true, fileCanRead = true
                )
            )
        }
    }

    @Test
    fun crossItemSeekAlwaysFreshPrepares() {
        // The V1.5.8 stall: Next onto a normal MP4 with a
        // bare seek. Any different item recreates decoders,
        // whatever the state.
        for (state in listOf(
            Player.STATE_READY, Player.STATE_BUFFERING,
            Player.STATE_IDLE, Player.STATE_ENDED
        )) {
            assertTrue(
                QueueNavigation.shouldFreshPrepare(
                    currentIndex = 5, targetIndex = 6,
                    queueSize = 74, hasError = false,
                    playbackState = state
                )
            )
            assertTrue(
                QueueNavigation.shouldFreshPrepare(
                    currentIndex = 5, targetIndex = 4,
                    queueSize = 74, hasError = false,
                    playbackState = state
                )
            )
        }
        // Out-of-range targets never fresh-prepare.
        assertFalse(
            QueueNavigation.shouldFreshPrepare(
                5, 74, 74, hasError = false,
                playbackState = Player.STATE_READY
            )
        )
        assertFalse(
            QueueNavigation.shouldFreshPrepare(
                5, -1, 74, hasError = true,
                playbackState = Player.STATE_IDLE
            )
        )
    }

    @Test
    fun sameItemOnlyFreshPreparesWhenStalled() {
        // Healthy same-item seek keeps the live decoder.
        assertFalse(
            QueueNavigation.shouldFreshPrepare(
                5, 5, 74, hasError = false,
                playbackState = Player.STATE_READY
            )
        )
        assertFalse(
            QueueNavigation.shouldFreshPrepare(
                5, 5, 74, hasError = false,
                playbackState = Player.STATE_BUFFERING
            )
        )
        // Stalled same item (error / idle / ended): Play or
        // re-select rebuilds the decoder.
        assertTrue(
            QueueNavigation.shouldFreshPrepare(
                5, 5, 74, hasError = true,
                playbackState = Player.STATE_IDLE
            )
        )
        assertTrue(
            QueueNavigation.shouldFreshPrepare(
                5, 5, 74, hasError = false,
                playbackState = Player.STATE_ENDED
            )
        )
    }

    @Test
    fun rapidNextSequenceMovesOneItemPerTap() {
        // Controller index lags at 5 while taps land: each
        // tap bases on the previous tap's pending target.
        var pending: Int? = null
        var landed = 5
        val targets = mutableListOf<Int>()
        repeat(5) {
            val base = QueueNavigation.transitionBaseIndex(
                currentIndex = landed,
                pendingIndex = pending,
                pendingAgeMs = 100,
                queueSize = 74
            )
            val target = QueueNavigation.manualNext(
                74, base, wrap = false
            )!!
            targets.add(target)
            pending = target
            // landed stays 5: controller has not caught up.
        }
        assertEquals(listOf(6, 7, 8, 9, 10), targets)

        // Rapid Previous likewise, one step per tap.
        pending = null
        landed = 10
        val back = mutableListOf<Int>()
        repeat(3) {
            val base = QueueNavigation.transitionBaseIndex(
                landed, pending, pendingAgeMs = 100,
                queueSize = 74
            )
            val target = QueueNavigation.manualPrevious(
                74, base, wrap = false
            )!!
            back.add(target)
            pending = target
        }
        assertEquals(listOf(9, 8, 7), back)

        // Next then Previous mid-flight returns one step
        // from the pending target, not from the lagging
        // landed index.
        val base = QueueNavigation.transitionBaseIndex(
            currentIndex = 5, pendingIndex = 8,
            pendingAgeMs = 100, queueSize = 74
        )
        assertEquals(
            7, QueueNavigation.manualPrevious(74, base, false)
        )
    }

    @Test
    fun staleOrLandedPendingJumpFallsBackToPlayerIndex() {
        // Landed: pending == current.
        assertEquals(
            8, QueueNavigation.transitionBaseIndex(
                8, pendingIndex = 8, pendingAgeMs = 100,
                queueSize = 74
            )
        )
        // Stale: older than the window.
        assertEquals(
            5, QueueNavigation.transitionBaseIndex(
                5, pendingIndex = 8,
                pendingAgeMs =
                    QueueNavigation.PENDING_JUMP_WINDOW_MS + 1,
                queueSize = 74
            )
        )
        // No pending / out of range.
        assertEquals(
            5, QueueNavigation.transitionBaseIndex(
                5, pendingIndex = null, pendingAgeMs = 0,
                queueSize = 74
            )
        )
        assertEquals(
            5, QueueNavigation.transitionBaseIndex(
                5, pendingIndex = 99, pendingAgeMs = 100,
                queueSize = 74
            )
        )
        // Rapid taps at the queue end stop cleanly.
        val base = QueueNavigation.transitionBaseIndex(
            70, pendingIndex = 73, pendingAgeMs = 100,
            queueSize = 74
        )
        assertNull(QueueNavigation.manualNext(74, base, false))
        assertEquals(
            0, QueueNavigation.manualNext(74, base, true)
        )
    }

    @Test
    fun silentRetryIsOnceSameItemNeverForFileErrors() {
        val key = QueueNavigation.retryKey("/sdcard/a.mp4", 0)
        // First decoder failure: one silent retry.
        assertTrue(
            QueueNavigation.shouldSilentRetry(
                isFileReadError = false,
                alreadyRetriedKey = null, thisKey = key
            )
        )
        // Same item, same spot again: no loop.
        assertFalse(
            QueueNavigation.shouldSilentRetry(
                isFileReadError = false,
                alreadyRetriedKey = key,
                thisKey = QueueNavigation.retryKey(
                    "/sdcard/a.mp4", 1500
                )
            )
        )
        // Genuine file error: never retried, message only.
        assertFalse(
            QueueNavigation.shouldSilentRetry(
                isFileReadError = true,
                alreadyRetriedKey = null, thisKey = key
            )
        )
        // A different item (natural roll to the next file)
        // is a new attempt; same item far later likewise.
        assertTrue(
            QueueNavigation.shouldSilentRetry(
                isFileReadError = false,
                alreadyRetriedKey = key,
                thisKey = QueueNavigation.retryKey(
                    "/sdcard/b.mp4", 0
                )
            )
        )
        assertTrue(
            QueueNavigation.shouldSilentRetry(
                isFileReadError = false,
                alreadyRetriedKey = key,
                thisKey = QueueNavigation.retryKey(
                    "/sdcard/a.mp4", 60_000
                )
            )
        )
    }
}
