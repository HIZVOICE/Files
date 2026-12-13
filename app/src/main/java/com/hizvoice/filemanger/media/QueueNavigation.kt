package com.hizvoice.filemanger.media

import androidx.media3.common.PlaybackException

/**
 * Queue navigation + the one honest playback error (V1.5.8).
 *
 * History, so this is not re-added: a decoder-error overlay
 * and auto-skip were added when AVI did not play, before the
 * NextLib FFmpeg decoders landed (V1.0.6) and AC3/EAC3/DTS/
 * TrueHD were forced to FFmpeg (V1.5.7, kept — see
 * FilesRenderersFactory). The leftover handling then fired on
 * normal MP4s: V1.5.6 auto-skipped good files in a cascade,
 * and V1.5.7's stop+seek+prepare retry showed a decoder-init
 * error overlay over a playing file and stopped it.
 *
 * V1.5.8 removes that handling entirely, on every surface
 * (main queue, vault queue, background, notification
 * next/previous, swipe, Up-next): no error overlay, no
 * auto-skip, no stop-on-error, no skip toast. Manual
 * Next/Previous move exactly one step. The ONLY playback
 * error shown is a genuine file-missing/read failure
 * ([isFileReadError]).
 */
object QueueNavigation {

    /**
     * Manual Next target: exactly one step forward, wrapping
     * only on Repeat All. Null at the queue end (caller tells
     * the user; playback stays where it is).
     */
    fun manualNext(size: Int, current: Int, wrap: Boolean): Int? {
        if (size <= 0 || current !in 0 until size) return null
        if (current + 1 < size) return current + 1
        return if (wrap && size > 1) 0 else null
    }

    /** Manual Previous target: exactly one step back. */
    fun manualPrevious(size: Int, current: Int, wrap: Boolean): Int? {
        if (size <= 0 || current !in 0 until size) return null
        if (current - 1 >= 0) return current - 1
        return if (wrap && size > 1) size - 1 else null
    }

    /**
     * True only for a genuine file-missing/read failure: the
     * file is gone or unreadable, or the player reported an
     * IO error for it. Every other error (decoder, container,
     * audio-track, unspecified, …) on a readable file is NOT
     * shown and never skips or stops the queue — the built-in
     * player (Media3 + NextLib FFmpeg) plays these files, and
     * the old overlay was a leftover that fired falsely.
     */
    fun isFileReadError(
        errorCode: Int,
        fileExists: Boolean,
        fileCanRead: Boolean
    ): Boolean {
        if (!fileExists || !fileCanRead) return true
        return errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ||
            errorCode ==
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
            errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
    }
}
