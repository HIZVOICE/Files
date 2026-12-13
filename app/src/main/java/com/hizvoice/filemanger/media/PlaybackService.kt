package com.hizvoice.filemanger.media

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.hizvoice.filemanger.MainActivity
import com.hizvoice.filemanger.data.Settings
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Per-file resume positions (SharedPreferences), keyed by path hash.
 * Shared by the player screen (resume on open) and the playback
 * service (saves the live position while playing in background).
 */
internal object PlaybackPositions {
    private const val PREFS = "playback_positions"

    fun get(context: Context, file: File): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(file.absolutePath.hashCode().toString(), 0L)

    fun put(context: Context, file: File, positionMs: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(file.absolutePath.hashCode().toString(), positionMs)
            .apply()
    }

    /**
     * Save the live position of [file]. A position within the last
     * 3 seconds counts as finished and is stored as 0, so a track
     * that played to the end restarts from the beginning next time
     * instead of instantly skipping.
     */
    fun saveLive(context: Context, file: File, positionMs: Long, durationMs: Long) {
        val value = if (durationMs > 0 && positionMs > durationMs - 3000) 0L else positionMs
        put(context, file, value)
        PlaybackHistory.record(context, file, positionMs, durationMs)
    }
}

/**
 * Playback history (V1.4.0) for the Smart Cleaner's "Watched
 * movies": how far each file was ever played, when it was last
 * played, and whether it reached the end. Unlike [PlaybackPositions]
 * (resume point, reset to 0 when finished), the furthest position
 * and the finished flag are sticky, so rewatching the start of a
 * finished movie does not erase that it was watched.
 *
 * Stored in SharedPreferences "playback_history", keyed by the
 * SHA-256 of the absolute path; the value is
 * "urlEncodedPath|durationMs|maxPositionMs|lastPlayedMs|finished(0/1)"
 * (URL-encoding keeps paths containing '|' or newlines parseable).
 */
internal object PlaybackHistory {
    private const val PREFS = "playback_history"
    private const val KEEP_ENTRIES = 500
    private const val PRUNE_WHEN_OVER = 550

    data class Entry(
        val path: String,
        val durationMs: Long,
        val maxPositionMs: Long,
        val lastPlayedMs: Long,
        val finished: Boolean
    )

    fun record(context: Context, file: File, positionMs: Long, durationMs: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = keyFor(file.absolutePath)
        val previous = prefs.getString(key, null)
            ?.let { parse(it) }
            ?.takeIf { it.path == file.absolutePath }
        val duration = if (durationMs > 0) durationMs else previous?.durationMs ?: 0L
        val position = positionMs.coerceAtLeast(0L)
        val finishedNow = duration > 0 &&
            (position >= duration - 3000 || position * 100 >= duration * 95)
        val entry = Entry(
            path = file.absolutePath,
            durationMs = duration,
            maxPositionMs = maxOf(previous?.maxPositionMs ?: 0L, position),
            lastPlayedMs = System.currentTimeMillis(),
            finished = (previous?.finished ?: false) || finishedNow
        )
        prefs.edit().putString(key, encode(entry)).apply()

        // Occasional prune: only once the store grows past the cap,
        // drop everything except the newest KEEP_ENTRIES.
        val all = prefs.all
        if (all.size > PRUNE_WHEN_OVER) {
            val byAge = all.entries
                .map { (k, v) -> k to (v as? String)?.let { parse(it) } }
                .sortedByDescending { it.second?.lastPlayedMs ?: Long.MIN_VALUE }
            val editor = prefs.edit()
            byAge.drop(KEEP_ENTRIES).forEach { (k, _) -> editor.remove(k) }
            editor.apply()
        }
    }

    /** All history entries, most recently played first. */
    fun entries(context: Context): List<Entry> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .all.values
            .mapNotNull { (it as? String)?.let { value -> parse(value) } }
            .sortedByDescending { it.lastPlayedMs }

    private fun keyFor(path: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(path.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun encode(entry: Entry): String = listOf(
        URLEncoder.encode(entry.path, "UTF-8"),
        entry.durationMs.toString(),
        entry.maxPositionMs.toString(),
        entry.lastPlayedMs.toString(),
        if (entry.finished) "1" else "0"
    ).joinToString("|")

    private fun parse(value: String): Entry? {
        val parts = value.split('|')
        if (parts.size != 5) return null
        return try {
            Entry(
                path = URLDecoder.decode(parts[0], "UTF-8"),
                durationMs = parts[1].toLong(),
                maxPositionMs = parts[2].toLong(),
                lastPlayedMs = parts[3].toLong(),
                finished = parts[4] == "1"
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Background playback service (V1.0.2).
 *
 * Owns the ExoPlayer inside a Media3 [MediaSessionService], so audio
 * keeps playing when the user leaves the player screen or the app.
 * Media3 posts the media notification (artwork + play/pause/next/
 * previous) and runs the service in the foreground while playing.
 * The player screen connects as a MediaController; the queue,
 * shuffle/repeat and per-file resume behavior from V1.0.1 are
 * preserved because they live on this player.
 *
 * V1.5.0: background play defaults ON for video too; the player
 * screen pauses on leave/app-background only when the user has
 * turned background play off in the player's ⋮ menu.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    // Persist the live position once a second so background playback
    // (or the app being killed) still resumes correctly.
    private val saveRunnable = object : Runnable {
        override fun run() {
            savePosition()
            syncContinuePlay()
            handler.postDelayed(this, 1000)
        }
    }

    /**
     * V1.5.0 continue-play: when OFF, audio pauses at the end
     * of each track instead of auto-advancing (manual Next
     * still works). pauseAtEndOfMediaItems is ExoPlayer-only
     * (not on the Player/MediaController interface), so it is
     * enforced here in the service, re-synced once a second
     * from Settings so the player's ⋮ toggle takes effect
     * without restarting playback. Scoped to audio items only:
     * video queues keep auto-advancing. Note: toggling in the
     * final second of a track may miss that track's end.
     */
    private fun syncContinuePlay() {
        val player = mediaSession?.player as? ExoPlayer ?: return
        val path = player.currentMediaItem?.mediaId ?: return
        val isAudio = File(path).extension.lowercase() in
            setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")
        player.pauseAtEndOfMediaItems = isAudio && !Settings.continuePlay(this)
    }

    override fun onCreate() {
        super.onCreate()
        // V1.0.6: FFmpeg software decoders (NextLib) as extension
        // renderers at normal priority — platform MediaCodec stays
        // first choice; FFmpeg covers tracks it cannot decode
        // (e.g. AC3/DTS audio or H.264/HEVC in AVI containers).
        val renderersFactory = NextRenderersFactory(this)
            .setExtensionRendererMode(
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
        val player = ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) savePosition()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                savePosition()
            }
        })
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
        // MediaSessionService posts the default media notification
        // (artwork + transport controls) and runs in the foreground
        // while playback is ongoing.
        handler.post(saveRunnable)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        handler.removeCallbacks(saveRunnable)
        savePosition()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun savePosition() {
        val player = mediaSession?.player ?: return
        // Media ids carry the file path (set when the queue is built).
        val path = player.currentMediaItem?.mediaId ?: return
        if (path.isEmpty()) return
        // V1.5.6 vault playback: decrypted temps live under
        // files/vault-tmp — never record their paths (which
        // carry the private file name) in resume positions or
        // playback history / Smart Cleaner.
        if ("/vault-tmp/" in path) return
        PlaybackPositions.saveLive(this, File(path), player.currentPosition, player.duration)
    }
}
