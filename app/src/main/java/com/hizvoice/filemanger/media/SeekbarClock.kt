package com.hizvoice.filemanger.media

/**
 * V1.5.41 seekbar reset fix (phone video 2026-12-27:
 * 1:02 picture video, audio playing and advancing, seekbar
 * looping 0:00-0:02). Playback itself was fine — the
 * position *reporting* cycled near zero. Polling
 * LibVLC getTime() faithfully reproduced that cycle.
 *
 * Cross-reference: VLC for Android (videolan/vlc-android,
 * PlayerController.kt) never polls getTime() for its
 * seekbar; it is event-driven — TimeChanged (throttled to
 * >950 ms deltas) and PositionChanged feed a cached
 * progress value. This clock follows that model and adds
 * the guard VLC's cache implies: while playing, the shown
 * position is anchored to the last accepted engine time
 * plus wall-clock elapsed x rate, and an engine report
 * that jumps backwards mid-track is rejected instead of
 * snapping the seekbar to zero. Seeks, loads and track
 * transitions reset the anchor explicitly, so legitimate
 * backward movement still shows instantly.
 *
 * V1.5.42: fresh-start loop remained (resumed video was
 * clean). load() started extrapolating before the engine
 * Playing event, and a stale Stopped event could unload
 * the new load and invite a reload-from-zero cycle.
 * VlcPlayer now starts the clock only on Playing, guards
 * stale events by load generation, and anchor() below is
 * strictly monotonic while playing.
 *
 * Pure state + decisions, unit-tested (V1541/V1542Test). Every
 * surface reads through VlcPlayer (PlayerScreen seekbar,
 * MediaSession/notification, resume-position saving), so
 * fixing the clock fixes all of them at once.
 */
object SeekbarClock {

    data class State(
        val basePositionMs: Long = 0L,
        val baseWallMs: Long = 0L,
        val playing: Boolean = false,
        val rate: Float = 1f
    )

    /** Backward engine jump larger than this is a reset. */
    const val BACKWARD_TOLERANCE_MS = 1_500L

    fun reset(
        positionMs: Long,
        wallMs: Long,
        playing: Boolean,
        rate: Float
    ): State = State(
        basePositionMs = positionMs.coerceAtLeast(0L),
        baseWallMs = wallMs,
        playing = playing,
        rate = rate.coerceIn(0.25f, 4f)
    )

    /** Shown position at [wallMs], clamped to the duration. */
    fun positionAt(state: State, wallMs: Long, durationMs: Long): Long {
        val raw = if (state.playing) {
            val elapsed = (wallMs - state.baseWallMs).coerceAtLeast(0L)
            state.basePositionMs +
                (elapsed.toDouble() * state.rate.toDouble()).toLong()
        } else {
            state.basePositionMs
        }
        val floor = raw.coerceAtLeast(0L)
        return if (durationMs > 0L) floor.coerceAtMost(durationMs)
        else floor
    }

    /**
     * Accept an engine time report (TimeChanged event,
     * PositionChanged fraction x duration, or a getTime()
     * poll) as the new anchor — unless it jumps backwards
     * mid-track while playing, which is the reporting
     * cycle from the phone video, not a real seek. A reset
     * near the real end (repeat) is accepted; explicit
     * seeks/loads use [reset] and always win.
     */
    fun anchor(
        state: State,
        engineMs: Long,
        wallMs: Long,
        durationMs: Long
    ): State {
        if (engineMs < 0L) return state
        val shown = positionAt(state, wallMs, durationMs)
        val nearEnd = durationMs > 0L &&
            shown >= durationMs - 5_000L
        // V1.5.42 strictly monotonic while playing: shown
        // position never moves backward on an engine report
        // (explicit seek/load/repeat use reset(), repeat at
        // the real end is the nearEnd exception). A cycling
        // engine report can therefore never loop the bar.
        if (state.playing && engineMs < shown && !nearEnd) {
            return state // keep extrapolating; audio is truth
        }
        return state.copy(
            basePositionMs = engineMs.coerceAtLeast(0L),
            baseWallMs = wallMs
        )
    }

    fun setPlaying(
        state: State,
        playing: Boolean,
        wallMs: Long,
        durationMs: Long
    ): State {
        if (state.playing == playing) {
            return if (playing) state
            else state.copy(baseWallMs = wallMs)
        }
        return state.copy(
            basePositionMs = positionAt(state, wallMs, durationMs),
            baseWallMs = wallMs,
            playing = playing
        )
    }

    fun setRate(
        state: State,
        rate: Float,
        wallMs: Long,
        durationMs: Long
    ): State = state.copy(
        basePositionMs = positionAt(state, wallMs, durationMs),
        baseWallMs = wallMs,
        rate = rate.coerceIn(0.25f, 4f)
    )
}
