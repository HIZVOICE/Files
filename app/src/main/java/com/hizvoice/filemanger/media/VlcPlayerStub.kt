package com.hizvoice.filemanger.media

/**
 * Media playback landed in V1.0 as a Media3 (ExoPlayer) player —
 * see ui/player/PlayerScreen.kt: video + audio in-app, seek bar,
 * fullscreen video, per-file resume positions.
 *
 * This stub remains only as a marker of the original plan (libVLC
 * was considered; Media3 won on licence + size). Background playback
 * via a media service is the remaining piece for a later update.
 */
object VlcPlayerStub {
    /** True since V1.0: playback is handled by PlayerScreen (Media3). */
    fun isAvailable(): Boolean = true
}
