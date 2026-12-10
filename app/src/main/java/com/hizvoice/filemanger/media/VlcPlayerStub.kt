package com.hizvoice.filemanger.media

import java.io.File

/**
 * TODO V1 — VLC player (NOT implemented yet).
 *
 * Plan, from the locked spec:
 * - Use libVLC (VLC-Android, LGPL) via the official VLC Android library,
 *   or Media3 (Apache-2.0) as the player with VLC codecs where needed.
 * - Support: continue / resume playback, background audio/video,
 *   media notification with playback controls, Dynamic Island / Now Bar
 *   where the OEM supports it (there is no single Dynamic Island API).
 * - Do NOT invent a custom codec here: reuse the VLC codec set.
 *
 * This stub exists so the UI can call it without crashing. It does nothing yet.
 */
object VlcPlayerStub {
    /** Returns true when a real player is wired in. Currently always false. */
    fun isAvailable(): Boolean = false

    fun play(file: File) {
        // TODO V1: open libVLC / Media3 player with `file`, resume from last position.
        throw UnsupportedOperationException("VLC player is a V1 TODO — see README roadmap")
    }

    fun lastPositionMillis(file: File): Long = 0L // TODO V1: persist per-file resume position
}
