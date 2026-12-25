package com.hizvoice.filemanger.media

/**
 * V1.5.37 seekbar values: one consistent set of numbers for
 * every player surface (audio, video, Vault, Dual Pane all
 * share PlayerScreen). Total rounds to the nearest second
 * (a 59.6 s track is 1:00, not 0:59), current floors and is
 * capped at the total, and remaining is total - current in
 * displayed seconds, so current + remaining always equals
 * the total on screen. Unknown duration (<= 0) shows 0:00
 * total/remaining instead of a stale previous-track value.
 */
object SeekbarTime {
    data class Labels(
        val current: String,
        val remaining: String,
        val total: String,
        val fraction: Float
    )

    fun totalSeconds(durationMs: Long): Long =
        if (durationMs <= 0L) 0L else (durationMs + 500L) / 1000L

    fun currentSeconds(positionMs: Long, durationMs: Long): Long {
        val total = totalSeconds(durationMs)
        val current = positionMs.coerceAtLeast(0L) / 1000L
        return if (total > 0L) current.coerceAtMost(total) else current
    }

    fun formatSeconds(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val minutes = (s % 3600L) / 60L
        val seconds = s % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    /** Duration label (Up next, Recent badge): rounded total. */
    fun formatDuration(durationMs: Long): String =
        formatSeconds(totalSeconds(durationMs))

    fun fraction(positionMs: Long, durationMs: Long): Float =
        if (durationMs <= 0L) 0f
        else (positionMs.coerceIn(0L, durationMs).toDouble() /
            durationMs.toDouble()).toFloat().coerceIn(0f, 1f)

    fun positionForFraction(fraction: Float, durationMs: Long): Long =
        if (durationMs <= 0L) 0L
        else (fraction.coerceIn(0f, 1f).toDouble() *
            durationMs.toDouble()).toLong().coerceIn(0L, durationMs)

    fun labels(positionMs: Long, durationMs: Long): Labels {
        val total = totalSeconds(durationMs)
        val current = currentSeconds(positionMs, durationMs)
        val remaining = (total - current).coerceAtLeast(0L)
        return Labels(
            current = formatSeconds(current),
            remaining = "-" + formatSeconds(remaining),
            total = formatSeconds(total),
            fraction = fraction(positionMs, durationMs)
        )
    }
}
