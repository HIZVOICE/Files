package com.hizvoice.filemanger.media

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.5.8: the false decoder error is gone. There is no
 * error decision to test anymore — nothing auto-skips,
 * nothing stops on an error, no overlay/toast exists for
 * decoder/container failures. What remains: manual
 * Next/Previous move exactly one step, and the only error
 * ever shown is a genuine file-missing/read failure.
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
}
