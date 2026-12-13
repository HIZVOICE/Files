package com.hizvoice.filemanger.media

/**
 * V1.5.7 queue error state machine (pure logic, unit-tested).
 *
 * The V1.5.3 design auto-skipped on EVERY player error, including
 * errors on items the user had just manually selected with Next.
 * One transient decoder failure (e.g. a codec instance not yet
 * released from the previous item, or an error delivered after a
 * rapid Next had already moved the index) therefore cascaded:
 * each following item was marked bad and skipped in turn, with a
 * toast per item and the track number jumping — even though the
 * files themselves played fine when selected manually.
 *
 * Rules now (enforced by PlaybackService, which owns the player,
 * so the main queue, vault queue, background playback and the
 * notification next/previous all share them):
 * - Every error gets ONE fresh-prepare retry of the same item
 *   before the item may be declared unplayable. A stale/transient
 *   error recovers on the retry and nothing is skipped or marked.
 * - Manual arrival (Next/Previous/swipe/Up-next tap/notification
 *   next-previous/opening a file): if the item still fails after
 *   the retry, STOP on it with an honest error. One manual action
 *   moves at most one item; it never cascade-skips.
 * - Auto arrival (natural completion rolled into this item, or
 *   an auto-skip landed here): a confirmed-unplayable item may be
 *   skipped, but only a bounded number of times in a row; then
 *   playback stops with a message instead of looping the queue.
 * - Manual Next/Previous move exactly one step and never skip
 *   over "known bad" items — the user asked for that item, and a
 *   fresh prepare may well play it now.
 */
object QueueNavigation {

    /** Max confirmed-unplayable items skipped in one auto chain. */
    const val MAX_CONSECUTIVE_AUTO_SKIPS = 3

    /** How playback arrived at the item that just errored. */
    enum class Arrival {
        /** User explicitly chose this item (or opened the queue). */
        MANUAL,

        /** Natural completion / auto-skip rolled into this item. */
        AUTO
    }

    sealed interface ErrorDecision {
        /** Fresh-prepare the same item once more. */
        data object Retry : ErrorDecision

        /** Stop on this item and show the honest error. */
        data object Stop : ErrorDecision

        /** Skip to [index] (auto chain only, bounded). */
        data class SkipTo(val index: Int) : ErrorDecision
    }

    /**
     * Decide what an error on the current item means.
     *
     * [alreadyRetried] — this item already had its fresh-prepare
     * retry since arriving here. [consecutiveAutoSkips] — items
     * already skipped in this auto chain. [skipCandidates] —
     * upcoming indices in playback order, already filtered to
     * items not confirmed bad in this chain.
     */
    fun decideOnError(
        arrival: Arrival,
        alreadyRetried: Boolean,
        consecutiveAutoSkips: Int,
        skipCandidates: List<Int>
    ): ErrorDecision {
        if (!alreadyRetried) return ErrorDecision.Retry
        if (arrival == Arrival.MANUAL) return ErrorDecision.Stop
        if (consecutiveAutoSkips >= MAX_CONSECUTIVE_AUTO_SKIPS) {
            return ErrorDecision.Stop
        }
        val target = skipCandidates.firstOrNull()
            ?: return ErrorDecision.Stop
        return ErrorDecision.SkipTo(target)
    }

    /**
     * Manual Next target: exactly one step forward, wrapping only
     * on Repeat All. Null at the queue end (caller tells the user;
     * playback stays where it is). Never skips known-bad items.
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
     * True when a confirmed error was caused by the AUDIO track
     * while a video track is present: the video must keep playing
     * (without sound, with an honest note) instead of the whole
     * item being skipped for its audio codec.
     *
     * [causeClassNames] / [causeMimeTypes] come from walking the
     * PlaybackException cause chain (DecoderInitializationException
     * carries the failing mime type; AudioSink failures name the
     * sink in their class). [hasVideoTrack] / [hasAudioTrack] come
     * from the player's current tracks.
     */
    fun isAudioOnlyFailure(
        causeClassNames: List<String>,
        causeMimeTypes: List<String>,
        hasVideoTrack: Boolean,
        hasAudioTrack: Boolean
    ): Boolean {
        if (!hasVideoTrack || !hasAudioTrack) return false
        if (causeMimeTypes.any { it.startsWith("audio/") }) return true
        if (causeMimeTypes.any { it.startsWith("video/") }) return false
        return causeClassNames.any {
            it.contains("AudioSink") || it.contains("AudioTrack")
        }
    }
}
