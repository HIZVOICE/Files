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
 * TEST BUILD ONLY (1.5.19-test-libvlc): LibVLC engine behind a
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
    // TEST LibVLC2 wired features state.
    private var rateValue = 1f
    private var equalizer: MediaPlayer.Equalizer? = null
    private var equalizerPreset = -1
    private var sleepRunnable: Runnable? = null
    private var sleepEndsAtMs = 0L
    private val shufflePlayed = mutableSetOf<Int>()

    data class TrackInfo(val id: Int, val name: String)

    init {
        vlc.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Opening, MediaPlayer.Event.Buffering -> {
                    if (playbackStateValue != Player.STATE_READY) {
                        playbackStateValue = Player.STATE_BUFFERING
                        invalidateState()
                    }
                }
                MediaPlayer.Event.Playing -> {
                    playbackStateValue = Player.STATE_READY
                    playerErrorValue = null
                    if (pendingPositionMs > 1500) {
                        vlc.time = pendingPositionMs
                    }
                    pendingPositionMs = 0L
                    if (!playWhenReadyState) vlc.pause()
                    invalidateState()
                    callback?.onPlayingChanged(true)
                }
                MediaPlayer.Event.Paused -> {
                    playbackStateValue = Player.STATE_READY
                    invalidateState()
                    callback?.onPlayingChanged(false)
                }
                MediaPlayer.Event.Stopped -> {
                    if (playbackStateValue != Player.STATE_ENDED) {
                        playbackStateValue = Player.STATE_IDLE
                    }
                    loadedIndex = -1
                    invalidateState()
                    callback?.onPlayingChanged(false)
                }
                MediaPlayer.Event.LengthChanged -> {
                    val len = vlc.length
                    if (len > 0 && currentIndex in durationsMs.indices) {
                        durationsMs[currentIndex] = len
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

    // ---- TEST LibVLC2: wired LibVLC features ----
    fun speed(): Float = rateValue
    fun setSpeed(rate: Float) {
        rateValue = rate.coerceIn(0.25f, 4f)
        try { vlc.setRate(rateValue) } catch (_: Exception) { }
        invalidateState()
    }
    fun audioTracks(): List<TrackInfo> = try {
        vlc.audioTracks?.map { TrackInfo(it.id, it.name ?: "Audio ${it.id}") }
            ?: emptyList()
    } catch (_: Exception) { emptyList() }
    fun currentAudioTrack(): Int = try { vlc.audioTrack } catch (_: Exception) { -1 }
    fun setAudioTrack(id: Int) { try { vlc.setAudioTrack(id) } catch (_: Exception) { } }
    fun subtitleTracks(): List<TrackInfo> = try {
        vlc.spuTracks?.map { TrackInfo(it.id, it.name ?: "Subtitle ${it.id}") }
            ?: emptyList()
    } catch (_: Exception) { emptyList() }
    fun currentSubtitleTrack(): Int = try { vlc.spuTrack } catch (_: Exception) { -1 }
    fun setSubtitleTrack(id: Int) { try { vlc.setSpuTrack(id) } catch (_: Exception) { } }
    fun addExternalSubtitle(uri: Uri): Boolean = try {
        vlc.addSlave(IMedia.Slave.Type.Subtitle, uri, true)
    } catch (_: Exception) { false }
    fun equalizerPresets(): List<String> = try {
        (0 until MediaPlayer.Equalizer.getPresetCount()).map {
            MediaPlayer.Equalizer.getPresetName(it) ?: "Preset $it"
        }
    } catch (_: Exception) { emptyList() }
    fun equalizerPresetIndex(): Int = equalizerPreset
    fun applyEqualizerPreset(index: Int) {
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
        val eq = equalizer ?: return try {
            val probe = MediaPlayer.Equalizer.create()
            (0 until probe.bandCount).map {
                probe.getBandFrequency(it) to 0f
            }
        } catch (_: Exception) { emptyList() }
        return try {
            (0 until eq.bandCount).map { eq.getBandFrequency(it) to eq.getAmp(it) }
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
        val scale = when (mode) {
            "Fit screen" -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            "Fill" -> MediaPlayer.ScaleType.SURFACE_FILL
            "16:9" -> MediaPlayer.ScaleType.SURFACE_16_9
            "4:3" -> MediaPlayer.ScaleType.SURFACE_4_3
            "16:10" -> MediaPlayer.ScaleType.SURFACE_16_10
            "Original" -> MediaPlayer.ScaleType.SURFACE_ORIGINAL
            else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
        }
        try { vlc.setVideoScale(scale) } catch (_: Exception) { }
    }
    fun audioDelayMs(): Long = try { vlc.audioDelay / 1000L }
        catch (_: Exception) { 0L }
    fun setAudioDelayMs(ms: Long) {
        try { vlc.setAudioDelay(ms * 1000L) } catch (_: Exception) { }
    }
    fun subtitleDelayMs(): Long = try { vlc.spuDelay / 1000L }
        catch (_: Exception) { 0L }
    fun setSubtitleDelayMs(ms: Long) {
        try { vlc.setSpuDelay(ms * 1000L) } catch (_: Exception) { }
    }
    fun setSleepTimer(minutes: Int) {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null; sleepEndsAtMs = 0L
        if (minutes <= 0) return
        val runnable = Runnable {
            playWhenReadyState = false
            try { vlc.pause() } catch (_: Exception) { }
            sleepEndsAtMs = 0L
            invalidateState()
            callback?.onPlayingChanged(false)
        }
        sleepRunnable = runnable
        sleepEndsAtMs = System.currentTimeMillis() + minutes * 60_000L
        handler.postDelayed(runnable, minutes * 60_000L)
    }
    fun sleepRemainingMinutes(): Int =
        if (sleepEndsAtMs == 0L) 0
        else ((sleepEndsAtMs - System.currentTimeMillis() + 59_999L) / 60_000L)
            .toInt().coerceAtLeast(0)

    fun attachSurface(view: SurfaceView) {
        if (surfaceView === view && vlc.vlcVout.areViewsAttached()) return
        surfaceView = view
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
            vlc.vlcVout.setVideoView(view)
            vlc.vlcVout.attachViews()
            if (view.width > 0 && view.height > 0) {
                vlc.vlcVout.setWindowSize(view.width, view.height)
            }
        } catch (_: Exception) {
        }
    }

    fun detachSurface(view: SurfaceView) {
        if (surfaceView !== view) return
        surfaceView = null
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
        } catch (_: Exception) {
        }
    }

    fun surfaceResized(view: SurfaceView, width: Int, height: Int) {
        if (surfaceView === view && width > 0 && height > 0) {
            try { vlc.vlcVout.setWindowSize(width, height) } catch (_: Exception) { }
        }
    }

    private fun load(index: Int, positionMs: Long, autoplay: Boolean) {
        if (index !in items.indices || released) return
        currentIndex = index
        loadedIndex = index
        pendingPositionMs = positionMs.coerceAtLeast(0L)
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
        try { vlc.setRate(rateValue) } catch (_: Exception) { }
        if (!autoplay) {
            // Playing event pauses again; this covers slow opens.
            handler.postDelayed({ if (!playWhenReadyState) vlc.pause() }, 400)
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
                when {
                    loadedIndex == currentIndex && vlc.time > 0 -> vlc.time
                    pendingPositionMs > 0 -> pendingPositionMs
                    else -> 0L
                }
            }
            .setContentBufferedPositionMs {
                if (loadedIndex == currentIndex) vlc.time.coerceAtLeast(0L) else 0L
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
        playWhenReadyState = playWhenReady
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
        if (items.isNotEmpty() && loadedIndex != currentIndex) {
            load(currentIndex, pendingPositionMs, autoplay = playWhenReadyState)
        } else if (playerErrorValue != null && items.isNotEmpty()) {
            load(currentIndex, pendingPositionMs, autoplay = playWhenReadyState)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playWhenReadyState = false
        pendingPositionMs = 0L
        loadedIndex = -1
        playbackStateValue = Player.STATE_IDLE
        try { vlc.stop() } catch (_: Exception) { }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        try {
            if (vlc.vlcVout.areViewsAttached()) vlc.vlcVout.detachViews()
        } catch (_: Exception) { }
        try { vlc.stop() } catch (_: Exception) { }
        vlc.release()
        libVlc.release()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        items = mediaItems
        shufflePlayed.clear()
        durationsMs = MutableList(mediaItems.size) { 0L }
        currentIndex = if (mediaItems.isEmpty()) 0
            else startIndex.coerceIn(mediaItems.indices)
        pendingPositionMs = startPositionMs.coerceAtLeast(0L)
        loadedIndex = -1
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
                playWhenReadyState = false
                playbackStateValue = Player.STATE_IDLE
                try { vlc.stop() } catch (_: Exception) { }
            }
            removedCurrent -> {
                currentIndex = from.coerceAtMost(items.lastIndex)
                loadedIndex = -1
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
        if (items.isEmpty()) return Futures.immediateVoidFuture()
        val target = mediaItemIndex.coerceIn(items.indices)
        if (target == currentIndex && loadedIndex == target) {
            pendingPositionMs = 0L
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
