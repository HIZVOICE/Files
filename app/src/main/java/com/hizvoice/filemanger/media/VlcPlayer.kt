package com.hizvoice.filemanger.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia

/**
 * V1.5.20 official: LibVLC engine behind a
 * Media3 [SimpleBasePlayer], so the existing PlayerScreen
 * transport, queue, MediaSession notification and background
 * service keep working unchanged while decoding/demuxing is
 * done by LibVLC instead of Media3 + NextLib FFmpeg.
 */
@UnstableApi
class VlcPlayer(context: Context) : SimpleBasePlayer(Looper.getMainLooper()) {

    interface Callback {
        fun onTransition()
        fun onPlayingChanged(isPlaying: Boolean)
        fun onError(error: PlaybackException)
        /** Natural end: return resume position for next item. */
        fun resumePositionFor(index: Int): Long
        fun pauseAtEndOfCurrent(): Boolean
    }

    var callback: Callback? = null

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val libVlc = LibVLC(appContext, arrayListOf("--aout=opensles", "--audio-time-stretch"))
    private val vlc = MediaPlayer(libVlc)

    private var items: List<MediaItem> = emptyList()
    private var durationsMs = mutableListOf<Long>()
    private var currentIndex = 0
    private var playWhenReadyState = false
    private var playbackStateValue = Player.STATE_IDLE
    private var repeatModeValue = Player.REPEAT_MODE_OFF
    private var shuffleValue = false
    private var loadedIndex = -1
    private var pendingPositionMs = 0L
    private var playerErrorValue: PlaybackException? = null
    private var surfaceView: SurfaceView? = null
    private var released = false
    private var cachedPositionMs = 0L
    // V1.5.41: monotonic seekbar clock (see SeekbarClock).
    // Engine time reports anchor it; backward mid-track
    // resets are rejected while audio keeps playing.
    private var clock = SeekbarClock.State()
    // V1.5.42 fresh-start guard: a load does not start the
    // clock extrapolating until its Playing event, and
    // events from the previous media (stale Stopped from
    // handleSetMediaItems' vlc.stop()) must not unload the
    // new load. loadGeneration increments on every load /
    // stop / queue reset; awaitingPlaying is true only
    // between load() and that load's Playing event.
    private var loadGeneration = 0
    private var awaitingPlaying = false
    private fun nowMs() = System.currentTimeMillis()
    // V1.5.37: durations learned per media id survive a
    // queue reset, so reopening never flashes 0:00 total.
    private val durationById = mutableMapOf<String, Long>()
    // V1.5.37: while playing, re-anchor the MediaSession
    // state once a second to the real LibVLC position.
    // Without it the MediaController extrapolates from the
    // last event and the seekbar runs ahead during
    // buffering/speed changes, then snaps back.
    private val anchorRunnable = object : Runnable {
        override fun run() {
            if (released) return
            invalidateState()
            handler.postDelayed(this, 1000L)
        }
    }
    private fun startAnchor() {
        handler.removeCallbacks(anchorRunnable)
        handler.postDelayed(anchorRunnable, 1000L)
    }
    private fun stopAnchor() {
        handler.removeCallbacks(anchorRunnable)
    }

    /** Live LibVLC position (same process; no controller
     *  extrapolation). -1 when nothing is loaded. */
    fun livePositionMs(): Long {
        if (released || loadedIndex != currentIndex) return -1L
        // Anchor from a getTime() poll as well as events;
        // SeekbarClock rejects backward mid-track resets.
        try {
            val t = vlc.time
            if (t >= 0L) {
                clock = SeekbarClock.anchor(
                    clock, t, nowMs(), liveDurationMs()
                )
            }
        } catch (_: Exception) { }
        val pos = SeekbarClock.positionAt(
            clock, nowMs(), liveDurationMs()
        )
        cachedPositionMs = pos
        return pos
    }

    /** Live LibVLC duration, or the learned duration for
     *  the current item; 0 when still unknown. */
    fun liveDurationMs(): Long {
        if (!released && loadedIndex == currentIndex) {
            try {
                val len = vlc.length
                if (len > 0L) {
                    if (currentIndex in durationsMs.indices) {
                        durationsMs[currentIndex] = len
                    }
                    items.getOrNull(currentIndex)?.mediaId
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { durationById[it] = len }
                    return len
                }
            } catch (_: Exception) { }
        }
        val known = durationsMs.getOrElse(currentIndex) { 0L }
        if (known > 0L) return known
        return items.getOrNull(currentIndex)?.mediaId
            ?.let { durationById[it] } ?: 0L
    }
    private var videoScaleMode = "Best fit"
    // Wired LibVLC features state.
    private var rateValue = 1f
    private var equalizer: MediaPlayer.Equalizer? = null
    private var equalizerPreset = -1
    private var stopRunnable: Runnable? = null
    private var stopEndsAtMs = 0L
    private val shufflePlayed = mutableSetOf<Int>()

    data class TrackInfo(val id: Int, val name: String)

    init {
        vlc.setEventListener { event ->
            if (released) return@setEventListener
            when (event.type) {
                MediaPlayer.Event.Opening, MediaPlayer.Event.Buffering -> {
                    // Stale Opening from previous media after
                    // this load already reached Playing: ignore.
                    if (!awaitingPlaying &&
                        playbackStateValue == Player.STATE_READY
                    ) return@setEventListener
                    if (playbackStateValue != Player.STATE_READY) {
                        playbackStateValue = Player.STATE_BUFFERING
                        invalidateState()
                    }
                }
                MediaPlayer.Event.Playing -> {
                    playbackStateValue = Player.STATE_READY
                    playerErrorValue = null
                    startAnchor()
                    if (awaitingPlaying) {
                        // V1.5.42: anchor fresh starts AND
                        // resumes here, when the engine really
                        // starts — not at load() time. Fresh
                        // start (pending <= 1500) previously
                        // fell into setPlaying(), a no-op that
                        // left the clock extrapolating ahead
                        // of the engine from load time.
                        awaitingPlaying = false
                        if (pendingPositionMs > 1500) {
                            vlc.time = pendingPositionMs
                        }
                        clock = SeekbarClock.reset(
                            pendingPositionMs, nowMs(),
                            playWhenReadyState, rateValue
                        )
                    } else {
                        clock = SeekbarClock.setPlaying(
                            clock, playWhenReadyState,
                            nowMs(), liveDurationMs()
                        )
                    }
                    pendingPositionMs = 0L
                    applyVideoScale()
                    if (!playWhenReadyState) vlc.pause()
                    invalidateState()
                    callback?.onPlayingChanged(true)
                }
                MediaPlayer.Event.Paused -> {
                    clock = SeekbarClock.setPlaying(
                        clock, false, nowMs(), liveDurationMs()
                    )
                    stopAnchor()
                    playbackStateValue = Player.STATE_READY
                    invalidateState()
                    callback?.onPlayingChanged(false)
                }
                MediaPlayer.Event.Stopped -> {
                    // V1.5.42 stale-stop guard: a Stopped from
                    // the previous media landing after a new
                    // load() (awaiting its Playing, or already
                    // playing) must not unload the new load —
                    // that invited a reload-from-zero loop on
                    // fresh starts. Intentional stops clear
                    // awaitingPlaying first (handleStop /
                    // handleSetMediaItems / remove).
                    if (awaitingPlaying) return@setEventListener
                    try {
                        if (vlc.isPlaying &&
                            loadedIndex == currentIndex &&
                            playbackStateValue == Player.STATE_READY
                        ) return@setEventListener
                    } catch (_: Exception) { }
                    stopAnchor()
                    if (playbackStateValue != Player.STATE_ENDED) {
                        playbackStateValue = Player.STATE_IDLE
                    }
                    loadedIndex = -1
                    invalidateState()
                    callback?.onPlayingChanged(false)
                }
                MediaPlayer.Event.TimeChanged -> {
                    // VLC Android model: event-driven progress,
                    // never a raw getTime() poll for display.
                    clock = SeekbarClock.anchor(
                        clock, event.timeChanged,
                        nowMs(), liveDurationMs()
                    )
                }
                MediaPlayer.Event.PositionChanged -> {
                    val dur = liveDurationMs()
                    if (dur > 0L && event.positionChanged >= 0f) {
                        clock = SeekbarClock.anchor(
                            clock,
                            (event.positionChanged.toDouble() *
                                dur.toDouble()).toLong(),
                            nowMs(), dur
                        )
                    }
                }
                MediaPlayer.Event.LengthChanged -> {
                    val len = vlc.length
                    if (len > 0 && currentIndex in durationsMs.indices) {
                        durationsMs[currentIndex] = len
                        items.getOrNull(currentIndex)?.mediaId
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { durationById[it] = len }
                        invalidateState()
                    }
                }
                MediaPlayer.Event.EndReached -> onEndReached()
                MediaPlayer.Event.EncounteredError -> {
                    val path = items.getOrNull(currentIndex)?.mediaId.orEmpty()
                    val file = File(path)
                    val code = if (!file.exists()) {
                        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                    } else {
                        PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    }
                    val error = PlaybackException(
                        "LibVLC could not play ${file.name}", null, code
                    )
                    playerErrorValue = error
                    playbackStateValue = Player.STATE_IDLE
                    loadedIndex = -1
                    invalidateState()
                    callback?.onError(error)
                }
            }
        }
    }

    // ---- Wired LibVLC features ----
    fun speed(): Float = rateValue
    fun setSpeed(rate: Float) {
        if (released) return
        rateValue = rate.coerceIn(0.25f, 4f)
        clock = SeekbarClock.setRate(
            clock, rateValue, nowMs(), liveDurationMs()
        )
        try { vlc.setRate(rateValue) } catch (_: Exception) { }
        invalidateState()
    }
    fun audioTracks(): List<TrackInfo> = if (released) emptyList() else try {
        vlc.audioTracks?.map { TrackInfo(it.id, it.name ?: "Audio ${it.id}") }
            ?: emptyList()
    } catch (_: Exception) { emptyList() }
    fun currentAudioTrack(): Int = if (released) -1 else try { vlc.audioTrack } catch (_: Exception) { -1 }
    fun setAudioTrack(id: Int) { if (released) return; try { vlc.setAudioTrack(id) } catch (_: Exception) { } }
    fun subtitleTracks(): List<TrackInfo> = if (released) emptyList() else try {
        vlc.spuTracks?.map { TrackInfo(it.id, it.name ?: "Subtitle ${it.id}") }
            ?: emptyList()
    } catch (_: Exception) { emptyList() }
    fun currentSubtitleTrack(): Int = if (released) -1 else try { vlc.spuTrack } catch (_: Exception) { -1 }
    fun setSubtitleTrack(id: Int) { if (released) return; try { vlc.setSpuTrack(id) } catch (_: Exception) { } }
    fun addExternalSubtitle(uri: Uri): Boolean = if (released) false else try {
        vlc.addSlave(IMedia.Slave.Type.Subtitle, uri, true)
    } catch (_: Exception) { false }
    fun equalizerPresets(): List<String> = try {
        (0 until MediaPlayer.Equalizer.getPresetCount()).map {
            MediaPlayer.Equalizer.getPresetName(it) ?: "Preset $it"
        }
    } catch (_: Exception) { emptyList() }
    fun equalizerPresetIndex(): Int = equalizerPreset
    fun applyEqualizerPreset(index: Int) {
        if (released) return
        try {
            if (index < 0) {
                equalizer = null; equalizerPreset = -1
                vlc.setEqualizer(null)
            } else {
                val eq = MediaPlayer.Equalizer.createFromPreset(index)
                equalizer = eq; equalizerPreset = index
                vlc.setEqualizer(eq)
            }
        } catch (_: Exception) { }
    }
    private fun ensureEqualizer(): MediaPlayer.Equalizer? {
        if (equalizer == null) {
            try {
                val eq = MediaPlayer.Equalizer.create()
                equalizer = eq; equalizerPreset = -2
                vlc.setEqualizer(eq)
            } catch (_: Exception) { }
        }
        return equalizer
    }
    fun equalizerBands(): List<Pair<Float, Float>> {
        val eq = equalizer
        return try {
            (0 until MediaPlayer.Equalizer.getBandCount()).map {
                MediaPlayer.Equalizer.getBandFrequency(it) to
                    (eq?.getAmp(it) ?: 0f)
            }
        } catch (_: Exception) { emptyList() }
    }
    fun setEqualizerBand(band: Int, ampDb: Float) {
        try { ensureEqualizer()?.setAmp(band, ampDb.coerceIn(-20f, 20f)) }
        catch (_: Exception) { }
    }
    fun equalizerPreAmp(): Float = try { equalizer?.preAmp ?: 0f }
        catch (_: Exception) { 0f }
    fun setEqualizerPreAmp(db: Float) {
        try { ensureEqualizer()?.setPreAmp(db.coerceIn(-20f, 20f)) }
        catch (_: Exception) { }
    }
    fun setVideoScaleMode(mode: String) {
        videoScaleMode = mode
        applyVideoScale()
    }

    /**
     * V1.5.20 aspect fix: ScaleType alone was not visibly
     * changing the picture on phone. VLC for Android pairs
     * setVideoScale with an explicit aspect ratio / crop on
     * the vout; do the same and re-apply on Playing, surface
     * attach and every load, so a mode chosen before the
     * video track exists still lands.
     */
    private fun applyVideoScale() {
        if (released) return
        val (scale, aspect, crop) = videoScaleFor(videoScaleMode)
        try { vlc.setVideoScale(scale) } catch (_: Exception) { }
        try { vlc.setAspectRatio(aspect) } catch (_: Exception) { }
        // setCropRatio is not in LibVLC 3.6.5's public API
        // (CI compile error); call it reflectively so newer
        // LibVLC gets crop and 3.6.5 no-ops instead of
        // failing the build. Scale + aspect carry the mode.
        try {
            vlc.javaClass.getMethod(
                "setCropRatio", String::class.java
            ).invoke(vlc, crop)
        } catch (_: Exception) { }
    }

    companion object {
        /** Pure mapping, unit-tested (V1520Test). */
        fun videoScaleFor(
            mode: String
        ): Triple<MediaPlayer.ScaleType, String?, String?> = when (mode) {
            "Fit screen" -> Triple(
                MediaPlayer.ScaleType.SURFACE_FIT_SCREEN, null, null)
            "Fill" -> Triple(
                MediaPlayer.ScaleType.SURFACE_FILL, null, null)
            "16:9" -> Triple(
                MediaPlayer.ScaleType.SURFACE_16_9, "16:9", "16:9")
            "4:3" -> Triple(
                MediaPlayer.ScaleType.SURFACE_4_3, "4:3", "4:3")
            "16:10" -> Triple(
                MediaPlayer.ScaleType.SURFACE_16_10, "16:10", "16:10")
            "Original" -> Triple(
                MediaPlayer.ScaleType.SURFACE_ORIGINAL, null, null)
            else -> Triple(
                MediaPlayer.ScaleType.SURFACE_BEST_FIT, null, null)
        }
    }
    fun audioDelayMs(): Long = if (released) 0L else try { vlc.audioDelay / 1000L }
        catch (_: Exception) { 0L }
    fun setAudioDelayMs(ms: Long) { if (released) return;
        try { vlc.setAudioDelay(ms * 1000L) } catch (_: Exception) { }
    }
    fun subtitleDelayMs(): Long = if (released) 0L else try { vlc.spuDelay / 1000L }
        catch (_: Exception) { 0L }
    fun setSubtitleDelayMs(ms: Long) { if (released) return;
        try { vlc.setSpuDelay(ms * 1000L) } catch (_: Exception) { }
    }
    /** Stop timer: full stop after [minutes]. 0 = off.
     *  (Sleep timer removed V1.5.34 — same job.) */
    fun setStopAfterTimer(minutes: Int) {
        stopRunnable?.let { handler.removeCallbacks(it) }
        stopRunnable = null; stopEndsAtMs = 0L
        if (minutes <= 0) return
        val runnable = Runnable {
            playWhenReadyState = false
            awaitingPlaying = false
            try { vlc.stop() } catch (_: Exception) { }
            playbackStateValue = Player.STATE_IDLE
            stopEndsAtMs = 0L
            invalidateState()
            callback?.onPlayingChanged(false)
        }
        stopRunnable = runnable
        stopEndsAtMs = System.currentTimeMillis() + minutes * 60_000L
        handler.postDelayed(runnable, minutes * 60_000L)
    }
    fun stopAfterRemainingMinutes(): Int =
        if (stopEndsAtMs == 0L) 0
        else ((stopEndsAtMs - System.currentTimeMillis() + 59_999L) / 60_000L)
            .toInt().coerceAtLeast(0)

    fun attachSurface(view: SurfaceView) {
        if (released) return
        if (surfaceView === view && vlc.vlcVout.areViewsAttached()) return
        surfaceView = view
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
            vlc.vlcVout.setVideoView(view)
            vlc.vlcVout.attachViews()
            if (view.width > 0 && view.height > 0) {
                vlc.vlcVout.setWindowSize(view.width, view.height)
            }
            applyVideoScale()
        } catch (_: Exception) {
        }
    }

    fun detachSurface(view: SurfaceView) {
        if (released || surfaceView !== view) return
        surfaceView = null
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
        } catch (_: Exception) {
        }
    }

    fun surfaceResized(view: SurfaceView, width: Int, height: Int) {
        if (!released && surfaceView === view && width > 0 && height > 0) {
            try { vlc.vlcVout.setWindowSize(width, height) } catch (_: Exception) { }
        }
    }

    private fun load(index: Int, positionMs: Long, autoplay: Boolean) {
        if (index !in items.indices || released) return
        currentIndex = index
        loadedIndex = index
        loadGeneration++
        awaitingPlaying = true
        pendingPositionMs = positionMs.coerceAtLeast(0L)
        cachedPositionMs = pendingPositionMs
        // V1.5.42: do not extrapolate from load time; the
        // Playing event anchors the clock (fresh + resume).
        clock = SeekbarClock.reset(
            pendingPositionMs, nowMs(), false, rateValue
        )
        playerErrorValue = null
        playbackStateValue = Player.STATE_BUFFERING
        val path = items[index].mediaId
        val uri = items[index].localConfiguration?.uri ?: Uri.fromFile(File(path))
        val media = Media(libVlc, uri)
        media.setHWDecoderEnabled(true, false)
        vlc.media = media
        media.release()
        // Re-attach surface for the new media if screen is up.
        surfaceView?.let { view ->
            try {
                if (!vlc.vlcVout.areViewsAttached()) {
                    vlc.vlcVout.setVideoView(view)
                    vlc.vlcVout.attachViews()
                }
                if (view.width > 0 && view.height > 0) {
                    vlc.vlcVout.setWindowSize(view.width, view.height)
                }
            } catch (_: Exception) {
            }
        }
        vlc.play()
        applyVideoScale()
        try { vlc.setRate(rateValue) } catch (_: Exception) { }
        if (!autoplay) {
            // Playing event pauses again; this covers slow opens.
            handler.postDelayed({ if (!released && !playWhenReadyState) try { vlc.pause() } catch (_: Exception) { } }, 400)
        }
        invalidateState()
        callback?.onTransition()
    }

    private fun onEndReached() {
        loadedIndex = -1
        if (items.isEmpty()) {
            playbackStateValue = Player.STATE_ENDED
            invalidateState()
            return
        }
        if (callback?.pauseAtEndOfCurrent() == true &&
            repeatModeValue != Player.REPEAT_MODE_ONE
        ) {
            playWhenReadyState = false
            playbackStateValue = Player.STATE_ENDED
            pendingPositionMs = 0L
            invalidateState()
            callback?.onPlayingChanged(false)
            return
        }
        when {
            repeatModeValue == Player.REPEAT_MODE_ONE ->
                load(currentIndex, 0L, autoplay = playWhenReadyState)
            shuffleValue && items.size > 1 &&
                (items.indices.any { it != currentIndex && it !in shufflePlayed } ||
                    repeatModeValue == Player.REPEAT_MODE_ALL) -> {
                shufflePlayed.add(currentIndex)
                var pool = items.indices.filter {
                    it != currentIndex && it !in shufflePlayed
                }
                if (pool.isEmpty()) { // Repeat All: new shuffle round
                    shufflePlayed.clear(); shufflePlayed.add(currentIndex)
                    pool = items.indices.filter { it != currentIndex }
                }
                val next = pool.random()
                load(next, callback?.resumePositionFor(next) ?: 0L,
                    autoplay = playWhenReadyState)
            }
            currentIndex < items.lastIndex -> {
                val next = currentIndex + 1
                load(next, callback?.resumePositionFor(next) ?: 0L,
                    autoplay = playWhenReadyState)
            }
            repeatModeValue == Player.REPEAT_MODE_ALL ->
                load(0, callback?.resumePositionFor(0) ?: 0L,
                    autoplay = playWhenReadyState)
            else -> {
                playWhenReadyState = false
                playbackStateValue = Player.STATE_ENDED
                pendingPositionMs = 0L
                invalidateState()
                callback?.onPlayingChanged(false)
            }
        }
    }

    override fun getState(): State {
        val playlist = items.mapIndexed { index, item ->
            MediaItemData.Builder(item.mediaId.ifEmpty { index.toString() })
                .setMediaItem(item)
                .setDurationUs(
                    durationsMs.getOrElse(index) { 0L }
                        .takeIf { it > 0 }?.times(1000L) ?: C.TIME_UNSET
                )
                .setIsSeekable(true)
                .build()
        }
        val commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_RELEASE,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_SET_REPEAT_MODE,
            Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_SET_SPEED_AND_PITCH
        ).build()
        return State.Builder()
            .setAvailableCommands(commands)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(
                if (items.isEmpty()) 0 else currentIndex.coerceIn(items.indices)
            )
            .setContentPositionMs {
                // V1.5.20 crash fix: Media3 may poll this
                // supplier after release() (service stop);
                // querying a released LibVLC player throws
                // "can't get VLCObject instance". Serve the
                // cached position once released.
                when {
                    released -> cachedPositionMs
                    loadedIndex == currentIndex ->
                        // V1.5.41: serve the monotonic clock,
                        // not raw vlc.time (which cycled
                        // 0:00-0:02 on the phone video while
                        // audio advanced). Notification,
                        // session and resume saving all read
                        // this, so all stay correct.
                        SeekbarClock.positionAt(
                            clock, nowMs(), liveDurationMs()
                        ).also { cachedPositionMs = it }
                    pendingPositionMs > 0 -> pendingPositionMs
                    else -> cachedPositionMs
                }
            }
            .setContentBufferedPositionMs {
                if (!released && loadedIndex == currentIndex) {
                    SeekbarClock.positionAt(
                        clock, nowMs(), liveDurationMs()
                    )
                } else cachedPositionMs
            }
            .setPlaybackState(playbackStateValue)
            .setPlayWhenReady(
                playWhenReadyState,
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            )
            .setRepeatMode(repeatModeValue)
            .setShuffleModeEnabled(shuffleValue)
            .setPlaybackParameters(PlaybackParameters(rateValue))
            .setPlayerError(playerErrorValue)
            .setIsLoading(playbackStateValue == Player.STATE_BUFFERING)
            .build()
    }

    override fun handleSetPlayWhenReady(
        playWhenReady: Boolean
    ): ListenableFuture<*> {
        if (released) return Futures.immediateVoidFuture()
        playWhenReadyState = playWhenReady
        // While a load awaits its Playing event the clock
        // stays parked at the pending position; Playing
        // anchors it. Otherwise pause/resume as before.
        if (!awaitingPlaying) {
            clock = SeekbarClock.setPlaying(
                clock, playWhenReady, nowMs(), liveDurationMs()
            )
        }
        if (playWhenReady) {
            if (loadedIndex != currentIndex && items.isNotEmpty()) {
                load(currentIndex, pendingPositionMs, autoplay = true)
            } else {
                vlc.play()
            }
        } else {
            vlc.pause()
        }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (released) return Futures.immediateVoidFuture()
        if (items.isNotEmpty() && loadedIndex != currentIndex) {
            load(currentIndex, pendingPositionMs, autoplay = playWhenReadyState)
        } else if (playerErrorValue != null && items.isNotEmpty()) {
            load(currentIndex, pendingPositionMs, autoplay = playWhenReadyState)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        if (released) return Futures.immediateVoidFuture()
        playWhenReadyState = false
        pendingPositionMs = 0L
        cachedPositionMs = 0L
        loadGeneration++
        awaitingPlaying = false
        clock = SeekbarClock.reset(0L, nowMs(), false, rateValue)
        loadedIndex = -1
        playbackStateValue = Player.STATE_IDLE
        try { vlc.stop() } catch (_: Exception) { }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        if (released) return Futures.immediateVoidFuture()
        // Cache position BEFORE release; nothing may query
        // the player afterwards.
        try {
            val t = vlc.time
            if (t > 0) cachedPositionMs = t
        } catch (_: Exception) { }
        released = true
        stopAnchor()
        stopRunnable?.let { handler.removeCallbacks(it) }
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
        } catch (_: Exception) { }
        try { vlc.stop() } catch (_: Exception) { }
        try { vlc.release() } catch (_: Exception) { }
        try { libVlc.release() } catch (_: Exception) { }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        if (released) return Futures.immediateVoidFuture()
        items = mediaItems
        shufflePlayed.clear()
        durationsMs = mediaItems.map {
            durationById[it.mediaId] ?: 0L
        }.toMutableList()
        currentIndex = if (mediaItems.isEmpty()) 0
            else startIndex.coerceIn(mediaItems.indices)
        pendingPositionMs = startPositionMs.coerceAtLeast(0L)
        loadedIndex = -1
        loadGeneration++
        awaitingPlaying = false
        playerErrorValue = null
        playbackStateValue = Player.STATE_IDLE
        try { vlc.stop() } catch (_: Exception) { }
        invalidateState()
        callback?.onTransition()
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(
        index: Int,
        mediaItems: List<MediaItem>
    ): ListenableFuture<*> {
        val at = index.coerceIn(0, items.size)
        items = items.toMutableList().apply { addAll(at, mediaItems) }
        repeat(mediaItems.size) { durationsMs.add(at, 0L) }
        if (at <= currentIndex && items.size > mediaItems.size) {
            currentIndex += mediaItems.size
            if (loadedIndex >= 0) loadedIndex += mediaItems.size
        }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(
        fromIndex: Int,
        toIndex: Int
    ): ListenableFuture<*> {
        if (items.isEmpty()) return Futures.immediateVoidFuture()
        val from = fromIndex.coerceIn(items.indices)
        val to = toIndex.coerceIn(from, items.size)
        val removedCurrent = currentIndex in from until to
        items = items.filterIndexed { i, _ -> i !in from until to }
        durationsMs = durationsMs.filterIndexed { i, _ -> i !in from until to }
            .toMutableList()
        when {
            items.isEmpty() -> {
                currentIndex = 0
                loadedIndex = -1
                awaitingPlaying = false
                playWhenReadyState = false
                playbackStateValue = Player.STATE_IDLE
                try { vlc.stop() } catch (_: Exception) { }
            }
            removedCurrent -> {
                currentIndex = from.coerceAtMost(items.lastIndex)
                loadedIndex = -1
                awaitingPlaying = false
                pendingPositionMs = 0L
                try { vlc.stop() } catch (_: Exception) { }
            }
            currentIndex >= to -> {
                currentIndex -= (to - from)
                if (loadedIndex >= to) loadedIndex -= (to - from)
            }
        }
        invalidateState()
        callback?.onTransition()
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(
        fromIndex: Int,
        toIndex: Int,
        newIndex: Int
    ): ListenableFuture<*> {
        // Queue reorder is not used by the player UI; keep state
        // consistent by ignoring unsupported moves.
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>
    ): ListenableFuture<*> {
        handleRemoveMediaItems(fromIndex, toIndex)
        handleAddMediaItems(fromIndex, mediaItems)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int
    ): ListenableFuture<*> {
        if (released || items.isEmpty()) return Futures.immediateVoidFuture()
        val target = mediaItemIndex.coerceIn(items.indices)
        if (target == currentIndex && loadedIndex == target) {
            pendingPositionMs = 0L
            clock = SeekbarClock.reset(
                positionMs.coerceAtLeast(0L), nowMs(),
                playWhenReadyState, rateValue
            )
            vlc.time = positionMs.coerceAtLeast(0L)
            invalidateState()
        } else {
            load(target, positionMs, autoplay = playWhenReadyState)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(
        playbackParameters: PlaybackParameters
    ): ListenableFuture<*> {
        setSpeed(playbackParameters.speed)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repeatModeValue = repeatMode
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(
        shuffleModeEnabled: Boolean
    ): ListenableFuture<*> {
        shuffleValue = shuffleModeEnabled
        shufflePlayed.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }
}
