package com.hizvoice.filemanger.media

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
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
 *
 * V1.5.7: the queue error state machine lives HERE, not in the
 * player screen, so every surface shares it — main queue, vault
 * queue, background playback, notification next/previous (which
 * seek the session player directly and bypass the screen),
 * swipe gestures and Up-next taps (which arrive as seeks).
 * Rules are in [QueueNavigation]: retry the same item once with
 * a fresh prepare before declaring it unplayable; manual arrival
 * stops on a confirmed failure instead of cascade-skipping;
 * auto arrival may skip confirmed-unplayable items, bounded;
 * an audio-codec failure on a video item retries video-only
 * with an honest note instead of skipping the whole video.
 * One toast at a time, always replacing the previous.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    // ---- V1.5.7 error state machine state ----
    /** How playback arrived at the current item. */
    private var arrival = QueueNavigation.Arrival.MANUAL
    /** Arrival to apply to the next transition (our own seeks). */
    private var pendingArrival: QueueNavigation.Arrival? = null
    /** Media id that already used its fresh-prepare retry. */
    private var retriedMediaId: String? = null
    /** Position the retried item errored at (progress clears it). */
    private var retriedAtPositionMs = 0L
    /** Confirmed-unplayable skips in the current auto chain. */
    private var consecutiveAutoSkips = 0
    /** Media ids confirmed unplayable in the current auto chain. */
    private val badMediaIds = mutableSetOf<String>()
    /** Media id currently playing with its audio track disabled. */
    private var audioDisabledMediaId: String? = null
    /** Re-entry guard while an error decision is being applied. */
    private var handlingError = false
    /** The one live toast; a new message replaces it, never stacks. */
    private var liveToast: Toast? = null
    // Last known item/position, so a transition saves the item
    // being LEFT (saving the new item at ~0 would erase its
    // resume position before the screen reads it).
    private var lastMediaId: String? = null
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L

    // Persist the live position once a second so background playback
    // (or the app being killed) still resumes correctly.
    private val saveRunnable = object : Runnable {
        override fun run() {
            savePosition()
            syncContinuePlay()
            clearRetryOnProgress()
            handler.postDelayed(this, 1000)
        }
    }

    /**
     * An item that recovered and then played well past the point
     * it errored at earns a fresh retry if it ever errors again;
     * an item that errors, retries, and errors again at the same
     * spot does not loop.
     */
    private fun clearRetryOnProgress() {
        val player = mediaSession?.player ?: return
        val mediaId = player.currentMediaItem?.mediaId ?: return
        if (retriedMediaId == mediaId && player.isPlaying &&
            player.currentPosition > retriedAtPositionMs + 5000
        ) {
            retriedMediaId = null
            consecutiveAutoSkips = 0
            badMediaIds.clear()
        }
    }

    /** Single replacing toast — messages never stack or queue. */
    private fun showToast(message: String) {
        liveToast?.cancel()
        liveToast = Toast.makeText(this, message, Toast.LENGTH_LONG)
            .also { it.show() }
    }

    /** Display name for messages; vault items stay generic. */
    private fun displayName(player: Player): String {
        val item = player.currentMediaItem
        val title = item?.mediaMetadata?.title?.toString()
        if (!title.isNullOrBlank()) return title
        val path = item?.mediaId.orEmpty()
        return if ("/vault-tmp/" in path) {
            "Vault item"
        } else {
            File(path).name.ifBlank { "This file" }
        }
    }

    /**
     * Fresh prepare of [index] at [positionMs]: stop() first so
     * the previous item's decoders are fully released before the
     * next item initialises its own (a half-released codec is
     * how one bad item poisoned the items after it), then seek,
     * prepare, and play if playback was intended.
     */
    private fun freshPrepare(
        player: Player,
        index: Int,
        positionMs: Long,
        play: Boolean
    ) {
        player.stop()
        player.seekTo(index, positionMs.coerceAtLeast(0L))
        player.prepare()
        if (play) player.play()
    }

    /** Resume position for a skip target, honouring the toggle. */
    private fun resumePositionFor(player: Player, index: Int): Long {
        val path = player.getMediaItemAt(index).mediaId
        if (path.isEmpty() || "/vault-tmp/" in path) return 0L
        return if (Settings.resumePosition(this)) {
            PlaybackPositions.get(this, File(path))
        } else {
            0L
        }
    }

    /** Upcoming indices in playback order, minus confirmed-bad. */
    private fun skipCandidates(player: Player): List<Int> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val result = mutableListOf<Int>()
        var next = timeline.getNextWindowIndex(
            player.currentMediaItemIndex,
            player.repeatMode,
            player.shuffleModeEnabled
        )
        var steps = 0
        while (next != C.INDEX_UNSET && steps < player.mediaItemCount) {
            val mediaId = player.getMediaItemAt(next).mediaId
            if (mediaId !in badMediaIds &&
                next != player.currentMediaItemIndex
            ) {
                result.add(next)
            }
            next = timeline.getNextWindowIndex(
                next, player.repeatMode, player.shuffleModeEnabled
            )
            steps++
        }
        return result
    }

    private fun onPlayerError(player: Player, error: PlaybackException) {
        if (handlingError) return
        val failedIndex = player.currentMediaItemIndex
        val mediaId = player.currentMediaItem?.mediaId ?: return
        val name = displayName(player)
        val wasPlayWhenReady = player.playWhenReady
        val errorPositionMs = player.currentPosition.coerceAtLeast(0L)
        handlingError = true
        try {
            val decision = QueueNavigation.decideOnError(
                arrival = arrival,
                alreadyRetried = retriedMediaId == mediaId,
                consecutiveAutoSkips = consecutiveAutoSkips,
                skipCandidates = skipCandidates(player)
            )
            when (decision) {
                QueueNavigation.ErrorDecision.Retry -> {
                    // Fresh prepare of the SAME item. A transient
                    // or stale decoder error (the cascade trigger)
                    // recovers here; nothing is marked or skipped.
                    retriedMediaId = mediaId
                    retriedAtPositionMs = errorPositionMs
                    pendingArrival = arrival
                    freshPrepare(
                        player, failedIndex,
                        if (errorPositionMs < 2000) 0L else errorPositionMs,
                        wasPlayWhenReady
                    )
                }
                QueueNavigation.ErrorDecision.Stop -> {
                    if (!tryVideoOnlyFallback(
                            player, error, failedIndex, mediaId,
                            errorPositionMs, wasPlayWhenReady, name
                        )
                    ) {
                        badMediaIds.add(mediaId)
                        player.pause()
                        showToast(
                            if (arrival ==
                                QueueNavigation.Arrival.AUTO &&
                                consecutiveAutoSkips > 0
                            ) {
                                "Stopped — several files in a row " +
                                    "could not be played"
                            } else {
                                "Could not play $name — codec not " +
                                    "supported by the built-in player"
                            }
                        )
                    }
                }
                is QueueNavigation.ErrorDecision.SkipTo -> {
                    if (!tryVideoOnlyFallback(
                            player, error, failedIndex, mediaId,
                            errorPositionMs, wasPlayWhenReady, name
                        )
                    ) {
                        badMediaIds.add(mediaId)
                        consecutiveAutoSkips++
                        pendingArrival = QueueNavigation.Arrival.AUTO
                        showToast(
                            "Skipped $name — codec not supported " +
                                "by the built-in player"
                        )
                        freshPrepare(
                            player, decision.index,
                            resumePositionFor(player, decision.index),
                            wasPlayWhenReady
                        )
                    }
                }
            }
        } finally {
            handlingError = false
        }
    }

    /**
     * Never skip a whole video for its audio codec: if the
     * confirmed failure came from the audio track and a video
     * track exists, disable audio for this item and fresh-prepare
     * it video-only, with an honest note. Returns true when the
     * fallback was applied (the caller must not skip/stop).
     * The audio track is re-enabled on the next item transition.
     */
    private fun tryVideoOnlyFallback(
        player: Player,
        error: PlaybackException,
        failedIndex: Int,
        mediaId: String,
        errorPositionMs: Long,
        wasPlayWhenReady: Boolean,
        name: String
    ): Boolean {
        if (audioDisabledMediaId == mediaId) return false
        val causeClassNames = mutableListOf<String>()
        val causeMimeTypes = mutableListOf<String>()
        var cause: Throwable? = error
        while (cause != null) {
            causeClassNames.add(cause.javaClass.name)
            if (cause is MediaCodecRenderer
                .DecoderInitializationException
            ) {
                cause.mimeType?.let { causeMimeTypes.add(it) }
            }
            cause = cause.cause
        }
        val tracks = player.currentTracks
        val audioOnly = QueueNavigation.isAudioOnlyFailure(
            causeClassNames = causeClassNames,
            causeMimeTypes = causeMimeTypes,
            hasVideoTrack = tracks.groups.any {
                it.type == C.TRACK_TYPE_VIDEO
            },
            hasAudioTrack = tracks.groups.any {
                it.type == C.TRACK_TYPE_AUDIO
            }
        )
        if (!audioOnly) return false
        audioDisabledMediaId = mediaId
        player.trackSelectionParameters =
            player.trackSelectionParameters.buildUpon()
                .setDisabledTrackTypes(setOf(C.TRACK_TYPE_AUDIO))
                .build()
        pendingArrival = arrival
        showToast(
            "Audio codec not supported in $name — " +
                "playing video without sound"
        )
        freshPrepare(
            player, failedIndex,
            if (errorPositionMs < 2000) 0L else errorPositionMs,
            wasPlayWhenReady
        )
        return true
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
        // V1.5.7: FilesRenderersFactory — FFmpeg software
        // decoders (NextLib, since V1.0.6) with AC3/EAC3/DTS/
        // TrueHD forced to FFmpeg (the platform stack claims
        // them and then fails), stereo downmix for 5.1/7.1
        // audio, and MediaCodec decoder fallback. See that file.
        val player = ExoPlayer.Builder(this)
            .setRenderersFactory(FilesRenderersFactory(this))
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) savePosition()
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                // Save the item being left, not the new item at 0.
                saveLastKnownPosition()
                val newMediaId = mediaItem?.mediaId
                // Our own retry/skip seeks carry their arrival;
                // every other seek (Next/Previous buttons, swipe,
                // Up-next tap, notification next/previous, opening
                // a queue, Delete/Vault advance) is a manual
                // selection and must never cascade-skip. Natural
                // completion is the only auto arrival.
                arrival = pendingArrival ?: when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ->
                        QueueNavigation.Arrival.AUTO
                    else -> QueueNavigation.Arrival.MANUAL
                }
                pendingArrival = null
                if (newMediaId != null &&
                    newMediaId != audioDisabledMediaId &&
                    audioDisabledMediaId != null
                ) {
                    // Video-only fallback was for the previous
                    // item only; the next item gets its audio back.
                    audioDisabledMediaId = null
                    player.trackSelectionParameters =
                        player.trackSelectionParameters.buildUpon()
                            .setDisabledTrackTypes(emptySet())
                            .build()
                }
                if (arrival == QueueNavigation.Arrival.MANUAL) {
                    // Manual selection clears all error/skip state:
                    // the chosen item gets a clean attempt.
                    consecutiveAutoSkips = 0
                    badMediaIds.clear()
                    if (retriedMediaId != newMediaId) {
                        retriedMediaId = null
                    }
                }
                lastMediaId = newMediaId
                lastPositionMs = player.currentPosition.coerceAtLeast(0L)
                lastDurationMs = player.duration
                // Resume position for the new item (auto-advance,
                // notification next, Delete advance — manual jumps
                // already seeked there, seeking again to the same
                // spot is harmless). Done here, not in the screen,
                // so the seek carries its arrival with it instead
                // of looking like a manual scrub. Guarded against
                // seeking to/past the end, which would instantly
                // complete and roll into the next item — one of
                // the ways track numbers jumped in the cascade.
                if (reason !=
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
                    newMediaId != null &&
                    "/vault-tmp/" !in newMediaId &&
                    Settings.resumePosition(this@PlaybackService)
                ) {
                    val saved = PlaybackPositions.get(
                        this@PlaybackService, File(newMediaId)
                    )
                    val duration = player.duration
                    if (saved > 1500 &&
                        (duration <= 0 || saved < duration - 3000) &&
                        player.currentPosition < 1500
                    ) {
                        pendingArrival = arrival
                        player.seekTo(saved)
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                // A manual seek inside the same item (scrub, or
                // pressing Play again on a stopped error item via
                // the screen's fresh prepare) also clears the
                // retry mark — but our own retry/skip seeks must
                // not, or the retry would loop forever.
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                if (oldPosition.mediaItemIndex !=
                    newPosition.mediaItemIndex
                ) {
                    return
                }
                val pending = pendingArrival
                if (pending != null) {
                    // Our own same-item retry / video-only seek:
                    // consume the pending arrival here (no media
                    // item transition fires for the same item) and
                    // keep the retry mark, or it would loop.
                    arrival = pending
                    pendingArrival = null
                } else {
                    arrival = QueueNavigation.Arrival.MANUAL
                    consecutiveAutoSkips = 0
                    badMediaIds.clear()
                    retriedMediaId = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onPlayerError(player, error)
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
        lastMediaId = path
        lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        lastDurationMs = player.duration
        // V1.5.6 vault playback: decrypted temps live under
        // files/vault-tmp — never record their paths (which
        // carry the private file name) in resume positions or
        // playback history / Smart Cleaner.
        if ("/vault-tmp/" in path) return
        PlaybackPositions.saveLive(this, File(path), player.currentPosition, player.duration)
    }

    /** Save the item being left on a transition (see lastMediaId). */
    private fun saveLastKnownPosition() {
        val path = lastMediaId ?: return
        if (path.isEmpty() || "/vault-tmp/" in path) return
        PlaybackPositions.saveLive(
            this, File(path), lastPositionMs, lastDurationMs
        )
    }
}
