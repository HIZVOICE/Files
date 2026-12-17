package com.hizvoice.filemanger.media

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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
 * V1.5.8 removed the false decoder overlay/auto-skip
 * entirely; the phone then exposed the real fault it had
 * masked: after Next a normal MP4 paused and never played.
 * V1.5.9 root-cause fix (see QueueNavigation): a bare
 * seekTo(index) reuses/resets the old MediaCodec decoder +
 * surface binding and decoder init fails on camellia, so
 * EVERY item-changing transition now recreates the
 * decoders (stop -> seek -> prepare; the player retains
 * the video surface across stop, fresh codecs rebind to
 * it on prepare). Enforced in the ForwardingPlayer below,
 * the one choke point for main queue, vault queue,
 * background, notification next/previous, swipe, Up-next
 * tap, manual selection, Delete/Vault advance and Undo
 * re-insert. Natural roll-through gets one silent
 * fresh-prepare of the same item if decoder init fails
 * there. Still NO overlay, NO auto-skip, NO skip toast:
 * the only error shown is a genuine file-missing/read
 * failure (QueueNavigation.isFileReadError), and manual
 * Next/Previous move exactly one step.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    companion object {
        // V1.5.12: media-notification tap must reopen the player
        // on the CURRENT queue item. The session-activity intent
        // carries this action/extra; MainActivity routes it to
        // FilesApp, which rebuilds the player from [snapshot]
        // (the service queue is adopted, never restarted).
        const val ACTION_OPEN_PLAYER =
            "com.hizvoice.filemanger.OPEN_PLAYER"
        const val EXTRA_OPEN_PLAYER = "open_player"

        /** Live service queue: paths in order + current path. */
        data class Snapshot(
            val queuePaths: List<String>,
            val currentPath: String
        )

        @Volatile
        private var snapshot: Snapshot? = null

        /**
         * Current queue snapshot, or null when nothing is loaded
         * (process killed / queue empty / Vault playback — Vault
         * temps must never reopen outside the Vault, so a vault
         * queue reads as no snapshot and the tap lands home).
         */
        fun currentSnapshot(): Snapshot? =
            snapshot?.takeIf { snap ->
                snap.queuePaths.isNotEmpty() &&
                    snap.currentPath in snap.queuePaths &&
                    snap.queuePaths.none { "/vault-tmp/" in it }
            }
    }

    /** Refresh the companion snapshot from the live player. */
    private fun publishSnapshot() {
        val player = exoPlayer
        if (player == null || player.mediaItemCount == 0) {
            snapshot = null
            return
        }
        val paths = (0 until player.mediaItemCount).map {
            player.getMediaItemAt(it).mediaId
        }
        val current = player.currentMediaItem?.mediaId
        snapshot = if (current.isNullOrEmpty() || paths.any { it.isEmpty() }) {
            null
        } else {
            Snapshot(paths, current)
        }
    }

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    /** The one live toast; a new message replaces it, never stacks. */
    private var liveToast: Toast? = null
    // Last known item/position, so a transition saves the item
    // being LEFT (saving the new item at ~0 would erase its
    // resume position before the screen reads it).
    private var lastMediaId: String? = null
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    // V1.5.9 silent decoder-recreation guard: the retryKey
    // already fresh-prepared once, and where. Cleared by a
    // manual transition or by 5s of real progress past it,
    // so it can never loop and never blocks a user tap.
    private var silentRetryKey: String? = null
    private var silentRetryPositionMs = 0L

    // Persist the live position once a second so background playback
    // (or the app being killed) still resumes correctly.
    private val saveRunnable = object : Runnable {
        override fun run() {
            publishSnapshot()
            savePosition()
            syncContinuePlay()
            clearSilentRetryOnProgress()
            handler.postDelayed(this, 1000)
        }
    }

    /** A retried item that then plays 5s past the failure
     *  point has recovered; a later failure is a new attempt. */
    private fun clearSilentRetryOnProgress() {
        if (silentRetryKey == null) return
        val player = exoPlayer ?: return
        if (player.isPlaying &&
            player.currentPosition > silentRetryPositionMs + 5000
        ) {
            silentRetryKey = null
        }
    }

    /**
     * Recreate the decoders for [index] at [positionMs]:
     * stop() resets every renderer and releases its codec
     * (the player keeps the video surface), seekTo parks on
     * the target, prepare() builds fresh codecs bound to
     * that surface. This — not a bare cross-item seek — is
     * how every queue transition moves (see class doc).
     * Runs synchronously on the main thread per command, so
     * a rapid Next sequence simply stops/re-prepares again
     * and the final target wins; nothing queues stale.
     */
    private fun freshPrepare(index: Int, positionMs: Long, play: Boolean) {
        val player = exoPlayer ?: return
        if (index !in 0 until player.mediaItemCount) return
        player.stop()
        player.seekTo(index, positionMs.coerceAtLeast(0L))
        player.prepare()
        if (play) player.play()
    }

    /** Resume position for a transition target (vault temps
     *  and the Resume toggle honoured, as on the screen). */
    private fun resumePositionFor(index: Int): Long {
        val player = exoPlayer ?: return 0L
        if (index !in 0 until player.mediaItemCount) return 0L
        val path = player.getMediaItemAt(index).mediaId
        if (path.isEmpty() || "/vault-tmp/" in path) return 0L
        return if (Settings.resumePosition(this)) {
            PlaybackPositions.get(this, File(path))
        } else {
            0L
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
     * The only playback error ever shown: the file is missing
     * or unreadable (honest toast, no retry, no skip).
     * Every other error — decoder init on a natural
     * roll-through above all — gets ONE silent fresh-prepare
     * of the same item with recreated decoders: no overlay,
     * no skip, no toast, and the retryKey guard means the
     * same failure can never loop. If the fresh decoders
     * still fail, playback stalls on that item exactly as
     * V1.5.8 left it; Play/Next remain one manual tap.
     */
    private fun onPlayerError(player: Player, error: PlaybackException) {
        val path = player.currentMediaItem?.mediaId ?: return
        val file = File(path)
        if (QueueNavigation.isFileReadError(
                error.errorCode, file.exists(), file.canRead()
            )
        ) {
            showToast(
                if (file.exists()) {
                    "Could not read ${displayName(player)}"
                } else {
                    "File not found: ${displayName(player)}"
                }
            )
            return
        }
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val key = QueueNavigation.retryKey(path, positionMs)
        if (!QueueNavigation.shouldSilentRetry(
                isFileReadError = false,
                alreadyRetriedKey = silentRetryKey,
                thisKey = key
            )
        ) {
            return
        }
        silentRetryKey = key
        silentRetryPositionMs = positionMs
        freshPrepare(
            player.currentMediaItemIndex,
            positionMs,
            play = player.playWhenReady
        )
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
        val player = exoPlayer ?: return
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
        exoPlayer = player
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishSnapshot()
                if (!isPlaying) savePosition()
            }

            override fun onTimelineChanged(
                timeline: androidx.media3.common.Timeline,
                reason: Int
            ) {
                publishSnapshot()
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                // Save the item being left, not the new item at 0.
                saveLastKnownPosition()
                publishSnapshot()
                val newMediaId = mediaItem?.mediaId
                lastMediaId = newMediaId
                lastPositionMs = player.currentPosition.coerceAtLeast(0L)
                lastDurationMs = player.duration
                // Resume position for the new item on NATURAL
                // roll-through only: every manual surface
                // (screen jump, notification next/previous,
                // Delete/Vault advance, Undo) already seeks to
                // the resume position inside its fresh-prepare,
                // and a second seek during fresh decoder init
                // is exactly the reconfiguration this build
                // removes. Guarded against seeking to/past the
                // end, which would instantly complete and roll
                // into the next item.
                if (reason ==
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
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
                        player.seekTo(saved)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onPlayerError(player, error)
            }
        })
        // V1.5.9 decoder lifecycle, enforced here so EVERY
        // surface gets it identically: screen Next/Previous,
        // swipe and Up-next tap (seekTo(index, pos) via the
        // MediaController), adopt-queue and manual selection
        // (seekTo / setMediaItems), Delete/Vault advance and
        // Undo re-insert (seekTo after remove/add),
        // notification + background next/previous
        // (seekToNext/Previous, which bypass the screen),
        // vault queue (same screen paths on temp files).
        // Each item change is stop -> seek -> prepare on the
        // real ExoPlayer (freshPrepare): renderers reset,
        // old codecs released, fresh codecs bind to the
        // retained video surface. In-item seeks (scrub,
        // double-tap, restart-past-3s) are NOT intercepted —
        // they keep the live decoder, as they should.
        // No overlay/skip/toast is reintroduced anywhere.
        val sessionPlayer = object : ForwardingPlayer(player) {

            override fun play() {
                // Play after a stall rebuilds the decoder for
                // the same item instead of prepare()-only.
                if (playerError != null) {
                    silentRetryKey = null
                    freshPrepare(
                        currentMediaItemIndex,
                        currentPosition.coerceAtLeast(0L),
                        play = true
                    )
                } else {
                    super.play()
                }
            }

            override fun prepare() {
                if (playerError != null) {
                    silentRetryKey = null
                    freshPrepare(
                        currentMediaItemIndex,
                        currentPosition.coerceAtLeast(0L),
                        play = playWhenReady
                    )
                } else {
                    super.prepare()
                }
            }

            override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
                if (QueueNavigation.shouldFreshPrepare(
                        currentIndex = currentMediaItemIndex,
                        targetIndex = mediaItemIndex,
                        queueSize = mediaItemCount,
                        hasError = playerError != null,
                        playbackState = playbackState
                    )
                ) {
                    // A manual tap is a new attempt: it also
                    // re-arms the one silent retry.
                    silentRetryKey = null
                    freshPrepare(
                        mediaItemIndex, positionMs,
                        play = playWhenReady
                    )
                } else {
                    super.seekTo(mediaItemIndex, positionMs)
                }
            }

            override fun seekToDefaultPosition() {
                seekToDefaultPosition(currentMediaItemIndex)
            }

            override fun seekToDefaultPosition(mediaItemIndex: Int) {
                silentRetryKey = null
                freshPrepare(
                    mediaItemIndex, 0L, play = playWhenReady
                )
            }

            private fun transitionToWindow(next: Boolean) {
                val timeline = currentTimeline
                if (timeline.isEmpty) return
                val target = if (next) {
                    timeline.getNextWindowIndex(
                        currentMediaItemIndex, repeatMode,
                        shuffleModeEnabled
                    )
                } else {
                    timeline.getPreviousWindowIndex(
                        currentMediaItemIndex, repeatMode,
                        shuffleModeEnabled
                    )
                }
                // Queue end: no target, no stop — playback
                // stays exactly where it is.
                if (target == C.INDEX_UNSET) return
                silentRetryKey = null
                freshPrepare(
                    target, resumePositionFor(target),
                    play = playWhenReady
                )
            }

            override fun seekToNextMediaItem() =
                transitionToWindow(next = true)

            override fun seekToNext() =
                transitionToWindow(next = true)

            override fun seekToPreviousMediaItem() =
                transitionToWindow(next = false)

            override fun seekToPrevious() {
                // Standard transport semantics: past 3s,
                // Previous restarts this item (in-item seek,
                // live decoder kept); otherwise one item back
                // with recreated decoders.
                if (currentPosition > 3000) {
                    super.seekTo(0L)
                } else {
                    transitionToWindow(next = false)
                }
            }

            // A new queue (manual selection / vault queue)
            // also starts from released decoders: stop first,
            // then the screen's prepare()+play() builds fresh
            // codecs for the chosen item.
            override fun setMediaItem(mediaItem: MediaItem) {
                silentRetryKey = null
                player.stop()
                super.setMediaItem(mediaItem)
            }

            override fun setMediaItem(
                mediaItem: MediaItem,
                startPositionMs: Long
            ) {
                silentRetryKey = null
                player.stop()
                super.setMediaItem(mediaItem, startPositionMs)
            }

            override fun setMediaItems(mediaItems: List<MediaItem>) {
                silentRetryKey = null
                player.stop()
                super.setMediaItems(mediaItems)
            }

            override fun setMediaItems(
                mediaItems: List<MediaItem>,
                resetPosition: Boolean
            ) {
                silentRetryKey = null
                player.stop()
                super.setMediaItems(mediaItems, resetPosition)
            }

            override fun setMediaItems(
                mediaItems: List<MediaItem>,
                startIndex: Int,
                startPositionMs: Long
            ) {
                silentRetryKey = null
                player.stop()
                super.setMediaItems(
                    mediaItems, startIndex, startPositionMs
                )
            }
        }
        // V1.5.12: unique action + extra + request code, so the
        // notification tap is distinguishable from a plain app
        // launch and always routes to the current player.
        val sessionActivity = PendingIntent.getActivity(
            this,
            1512,
            Intent(this, MainActivity::class.java).apply {
                action = ACTION_OPEN_PLAYER
                putExtra(EXTRA_OPEN_PLAYER, true)
                addFlags(
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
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
        snapshot = null
        handler.removeCallbacks(saveRunnable)
        savePosition()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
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
