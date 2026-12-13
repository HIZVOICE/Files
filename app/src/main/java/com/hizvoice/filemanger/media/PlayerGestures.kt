package com.hizvoice.filemanger.media

/**
 * V1.5.5 player gesture maths (double-tap seek + swipe track
 * change), kept pure so it is unit-testable without a player.
 * The screen supplies tap side / drag distances / positions and
 * performs the actual seek or QueueNavigation track jump
 * (exactly one track per swipe; nothing is ever skipped
 * automatically).
 */
object PlayerGestures {

    /** One double-tap seeks this far; repeats accumulate. */
    const val DOUBLE_TAP_SEEK_SECONDS = 10

    /** Double-taps within this window keep accumulating. */
    const val ACCUMULATE_WINDOW_MS = 900L

    enum class Swipe { NEXT, PREVIOUS, UP_NEXT, NONE }

    /**
     * Seek target for a double-tap: [direction] -1 = back,
     * +1 = forward, always one [DOUBLE_TAP_SEEK_SECONDS] step
     * per tap (the accumulated total is display only), clamped
     * to [0, duration] when the duration is known.
     */
    fun seekTargetMs(
        positionMs: Long,
        direction: Int,
        durationMs: Long
    ): Long {
        val target = positionMs +
            direction.coerceIn(-1, 1) * DOUBLE_TAP_SEEK_SECONDS * 1000L
        val upper = if (durationMs > 0) durationMs else Long.MAX_VALUE
        return target.coerceIn(0L, upper)
    }

    /**
     * Accumulated overlay total (seconds) after a double-tap:
     * same direction inside the window adds a step (10, 20,
     * 30…); a direction flip or a stale tap restarts at 10.
     */
    fun accumulatedSeconds(
        previousTotalSeconds: Int,
        previousDirection: Int,
        direction: Int,
        elapsedMs: Long
    ): Int =
        if (direction == previousDirection &&
            elapsedMs in 0..ACCUMULATE_WINDOW_MS &&
            previousTotalSeconds > 0
        ) {
            previousTotalSeconds + DOUBLE_TAP_SEEK_SECONDS
        } else {
            DOUBLE_TAP_SEEK_SECONDS
        }

    /**
     * Classify a finished drag. Horizontal must clearly beat
     * vertical (and vice versa for swipe-up = Up next) so a
     * diagonal drag never fires both. Swipe left = next track,
     * swipe right = previous track.
     */
    fun swipeAction(
        totalDxPx: Float,
        totalDyPx: Float,
        thresholdPx: Float
    ): Swipe {
        val adx = kotlin.math.abs(totalDxPx)
        val ady = kotlin.math.abs(totalDyPx)
        return when {
            adx >= thresholdPx && adx > ady * 1.5f ->
                if (totalDxPx < 0) Swipe.NEXT else Swipe.PREVIOUS
            totalDyPx <= -thresholdPx && ady > adx * 1.5f ->
                Swipe.UP_NEXT
            else -> Swipe.NONE
        }
    }
}
