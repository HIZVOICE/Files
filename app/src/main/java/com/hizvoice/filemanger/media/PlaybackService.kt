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
import java.io.File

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
 * Video keeps foreground behavior: the player screen pauses video
 * when it leaves the screen or the app goes to background.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    // Persist the live position once a second so background playback
    // (or the app being killed) still resumes correctly.
    private val saveRunnable = object : Runnable {
        override fun run() {
            savePosition()
            handler.postDelayed(this, 1000)
        }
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
        PlaybackPositions.saveLive(this, File(path), player.currentPosition, player.duration)
    }
}
