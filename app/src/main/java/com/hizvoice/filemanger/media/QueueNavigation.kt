package com.hizvoice.filemanger.media

/**
 * V1.5.3 queue navigation around unplayable tracks (decoder /
 * container errors, e.g. ERROR_CODE_DECODER_INIT_FAILED on a
 * codec the built-in player cannot decode).
 *
 * Pure index logic so it is unit-testable without a player:
 * the player supplies candidate indices in playback order
 * (timeline order when shuffling, linear order otherwise) and
 * the set of indices already known bad this session.
 */
object QueueNavigation {

    /** First candidate not known bad, or null when all are bad. */
    fun firstPlayable(candidates: List<Int>, bad: Set<Int>): Int? =
        candidates.firstOrNull { it !in bad }

    /**
     * Forward candidate order after [current] in a queue of
     * [size]. With [wrap] the search continues from the start
     * (full cycle, [current] itself excluded) — used by
     * auto-skip so one bad track at the end still lands on a
     * playable earlier track instead of stopping. Without wrap
     * it stops at the queue end — manual Next behaviour.
     */
    fun forwardOrder(size: Int, current: Int, wrap: Boolean): List<Int> {
        if (size <= 1 || current !in 0 until size) return emptyList()
        val after = (current + 1 until size).toList()
        return if (wrap) after + (0 until current).toList() else after
    }

    /** Backward candidate order before [current] (manual Previous). */
    fun backwardOrder(size: Int, current: Int, wrap: Boolean): List<Int> {
        if (size <= 1 || current !in 0 until size) return emptyList()
        val before = (current - 1 downTo 0).toList()
        return if (wrap) {
            before + (size - 1 downTo current + 1).toList()
        } else {
            before
        }
    }

    /**
     * Auto-skip target after [current] fails: next playable in
     * a full forward cycle. Null means every other track is
     * known bad (or the queue has one track) — the caller must
     * stop and show the error instead of looping.
     */
    fun autoSkipTarget(size: Int, current: Int, bad: Set<Int>): Int? =
        firstPlayable(forwardOrder(size, current, wrap = true), bad)
}
