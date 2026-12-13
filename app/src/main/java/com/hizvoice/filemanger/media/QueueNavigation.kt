package com.hizvoice.filemanger.media

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * Queue navigation + decoder-transition lifecycle (V1.5.9).
 *
 * History, so this is not re-added: a decoder-error overlay
 * and auto-skip were added when AVI did not play, before the
 * NextLib FFmpeg decoders landed (V1.0.6) and AC3/EAC3/DTS/
 * TrueHD were forced to FFmpeg (V1.5.7, kept — see
 * FilesRenderersFactory). The leftover handling then fired on
 * normal MP4s: V1.5.6 auto-skipped good files in a cascade,
 * and V1.5.7 showed a decoder-init error overlay over a
 * playing file and stopped it. V1.5.8 removed that handling
 * entirely — and the phone then showed the real underlying
 * fault with nothing masking it: after Next, a normal MP4
 * paused and never played (decoder init failed silently).
 *
 * Root cause (V1.5.9): a bare seekTo(index) across video
 * items asks ExoPlayer to reuse/reset the existing
 * MediaCodec decoder and its surface binding for the new
 * item. On camellia that reconfiguration fails decoder
 * init. Manual selection from a list always worked because
 * setMediaItems + prepare builds fresh decoders. V1.5.6's
 * cascade, V1.5.7's advancing-position-under-overlay (its
 * stop+seek+prepare had actually recreated the decoder;
 * the stale overlay then stopped it) and V1.5.8's silent
 * stall are the same fault with three masks.
 *
 * Fix: every item-changing transition recreates the
 * decoders — stop() (renderers reset, codecs released,
 * surface retained by the player) -> seekTo(target) ->
 * prepare() (fresh codecs bind to the retained surface) —
 * enforced in PlaybackService's ForwardingPlayer, the one
 * choke point for main queue, vault queue, background,
 * notification next/previous, swipe, Up-next tap, manual
 * selection, Delete/Vault advance and Undo re-insert.
 * Natural roll-through cannot be intercepted before the
 * fact, so a decoder failure there gets ONE silent
 * fresh-prepare of the same item ([shouldSilentRetry]):
 * no overlay, no skip, no toast, never a loop, and a
 * genuine file-missing/read failure is still the only
 * error ever shown ([isFileReadError]).
 */
object QueueNavigation {

    /** How long a tapped-but-not-yet-landed jump stays the
     *  base for the next rapid Next/Previous tap. */
    const val PENDING_JUMP_WINDOW_MS = 1500L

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
     * Base index for a Next/Previous tap. The screen talks to
     * the service through a MediaController, whose reported
     * index can lag a tap or two behind during a rapid Next
     * sequence; basing every tap on the lagging index would
     * re-target the same item and swallow taps. A recent
     * pending jump (tapped, not yet landed) is the base
     * instead, so N rapid taps move exactly N items and the
     * final fresh-prepare wins. A stale, landed or
     * out-of-range pending jump falls back to the player's
     * own index.
     */
    fun transitionBaseIndex(
        currentIndex: Int,
        pendingIndex: Int?,
        pendingAgeMs: Long,
        queueSize: Int
    ): Int {
        if (pendingIndex != null &&
            pendingIndex in 0 until queueSize &&
            pendingIndex != currentIndex &&
            pendingAgeMs in 0..PENDING_JUMP_WINDOW_MS
        ) {
            return pendingIndex
        }
        return currentIndex
    }

    /**
     * True when a seek to [targetIndex] must recreate the
     * decoders (stop -> seek -> prepare) instead of a bare
     * seek: any different item, or the same item while the
     * player carries an error / sits idle or ended (the
     * V1.5.8 silent stall — Play/re-select must rebuild the
     * decoder, prepare() alone after an error was not
     * enough on the phone). An in-item seek (scrub,
     * double-tap, restart) never goes through here.
     */
    fun shouldFreshPrepare(
        currentIndex: Int,
        targetIndex: Int,
        queueSize: Int,
        hasError: Boolean,
        playbackState: Int
    ): Boolean {
        if (targetIndex !in 0 until queueSize) return false
        if (targetIndex != currentIndex) return true
        return hasError ||
            playbackState == Player.STATE_IDLE ||
            playbackState == Player.STATE_ENDED
    }

    /**
     * Identity of one silent-retry attempt: same item failing
     * at (about) the same spot is the same attempt and must
     * not loop; the same item failing much later, after real
     * progress, is a new attempt.
     */
    fun retryKey(mediaId: String, positionMs: Long): String =
        "$mediaId@${positionMs.coerceAtLeast(0L) / 2000L}"

    /**
     * One silent fresh-prepare of the SAME item after a
     * decoder/renderer failure (natural roll-through, or any
     * residual init failure): never for a genuine
     * file-missing/read error (that message stays honest and
     * final), never twice for the same [retryKey], never a
     * skip to another item, never a message.
     */
    fun shouldSilentRetry(
        isFileReadError: Boolean,
        alreadyRetriedKey: String?,
        thisKey: String
    ): Boolean = !isFileReadError && alreadyRetriedKey != thisKey

    /**
     * True only for a genuine file-missing/read failure: the
     * file is gone or unreadable, or the player reported an
     * IO error for it. Every other error (decoder, container,
     * audio-track, unspecified, …) on a readable file is NOT
     * shown and never skips or stops the queue — the built-in
     * player (Media3 + NextLib FFmpeg) plays these files, and
     * the old overlay was a leftover that fired falsely. In
     * V1.5.9 such an error instead triggers the one silent
     * decoder recreation above.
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
