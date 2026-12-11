package com.hizvoice.filemanger.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v")

fun isVideoFile(file: File): Boolean =
    file.extension.lowercase() in VIDEO_EXTENSIONS

fun isAudioFile(file: File): Boolean =
    file.extension.lowercase() in setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")

fun isMediaFile(file: File): Boolean = isVideoFile(file) || isAudioFile(file)

/** Per-file resume positions (SharedPreferences), keyed by path hash. */
private object PlaybackPositions {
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
 * In-session playback memory (V1.0.1): leaving the player and coming
 * back to the same queue resumes at the same track with the same
 * shuffle/repeat choices. Per-file positions persist separately in
 * [PlaybackPositions].
 */
private object PlaybackSession {
    var queuePaths: List<String> = emptyList()
    var index: Int = 0
    var shuffle: Boolean = false
    var repeatMode: Int = Player.REPEAT_MODE_OFF
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return ""
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

/**
 * Media player (V1.0.1) on Media3 ExoPlayer with a real queue.
 *
 * Opening a media file from any list queues that list's media files
 * in displayed order: playback auto-advances at track end, Next /
 * Previous jump between tracks, the Up next list shows what follows
 * (tap to jump), and shuffle / repeat (off / all / one) are one tap
 * away. Works for audio and video lists alike. Per-file positions
 * are saved and resumed; the queue position survives leaving and
 * re-entering the player within the session.
 *
 * Background playback (media service) is still deferred — leaving
 * this screen stops playback; positions are kept for resume.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(queue: List<File>, startFile: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity

    val effectiveQueue = remember(queue, startFile) {
        val base = queue.ifEmpty { listOf(startFile) }
        if (base.any { it.absolutePath == startFile.absolutePath }) base else listOf(startFile)
    }
    val queuePaths = remember(effectiveQueue) { effectiveQueue.map { it.absolutePath } }
    val startIndex = remember(queuePaths, startFile) {
        if (PlaybackSession.queuePaths == queuePaths) {
            PlaybackSession.index.coerceIn(0, effectiveQueue.lastIndex)
        } else {
            effectiveQueue.indexOfFirst { it.absolutePath == startFile.absolutePath }
                .takeIf { it >= 0 } ?: 0
        }
    }

    var currentIndex by remember { mutableIntStateOf(startIndex) }
    var isPlaying by remember { mutableStateOf(true) }
    var shuffle by remember { mutableStateOf(PlaybackSession.shuffle) }
    var repeatMode by remember { mutableIntStateOf(PlaybackSession.repeatMode) }
    var fullscreen by remember { mutableStateOf(false) }
    var durations by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    val currentFile = effectiveQueue.getOrElse(currentIndex) { startFile }
    val isVideo = remember(currentFile) { isVideoFile(currentFile) }

    val player = remember(queuePaths) {
        ExoPlayer.Builder(context).build().apply {
            val items = effectiveQueue.map { file ->
                MediaItem.Builder()
                    .setUri(android.net.Uri.fromFile(file))
                    .setMediaMetadata(
                        MediaMetadata.Builder().setTitle(file.name).build()
                    )
                    .build()
            }
            val resumeAt = PlaybackPositions.get(context, effectiveQueue[startIndex])
            setMediaItems(items, startIndex, resumeAt)
            shuffleModeEnabled = PlaybackSession.shuffle
            repeatMode = PlaybackSession.repeatMode
            prepare()
            playWhenReady = true
        }
    }

    // Track changes: keep UI state, session memory and per-file
    // resume in sync. A track reached by next/previous/auto-advance
    // resumes at its saved position (finished tracks were saved as 0).
    DisposableEffect(player) {
        var resumedForIndex = startIndex
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentIndex = player.currentMediaItemIndex
                PlaybackSession.index = currentIndex
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
                    currentIndex != resumedForIndex
                ) {
                    resumedForIndex = currentIndex
                    val saved = PlaybackPositions.get(
                        context, effectiveQueue[currentIndex]
                    )
                    if (saved > 1500) player.seekTo(saved)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            val index = player.currentMediaItemIndex
            if (index in effectiveQueue.indices) {
                PlaybackPositions.saveLive(
                    context, effectiveQueue[index],
                    player.currentPosition, player.duration
                )
            }
            PlaybackSession.queuePaths = queuePaths
            PlaybackSession.index = index.coerceIn(0, effectiveQueue.lastIndex)
            PlaybackSession.shuffle = player.shuffleModeEnabled
            PlaybackSession.repeatMode = player.repeatMode
            player.release()
        }
    }

    // Persist the live position once a second so leaving mid-track
    // (or the app being killed) still resumes correctly.
    LaunchedEffect(player) {
        while (true) {
            delay(1000)
            val index = player.currentMediaItemIndex
            if (index in effectiveQueue.indices) {
                PlaybackPositions.saveLive(
                    context, effectiveQueue[index],
                    player.currentPosition, player.duration
                )
            }
        }
    }

    // Durations for the Up next list, read off the main thread.
    LaunchedEffect(queuePaths) {
        val loaded = withContext(Dispatchers.IO) {
            val result = mutableMapOf<String, Long>()
            effectiveQueue.take(100).forEach { file ->
                try {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(file.absolutePath)
                    val ms = retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION
                    )?.toLongOrNull()
                    retriever.release()
                    if (ms != null && ms > 0) result[file.absolutePath] = ms
                } catch (_: Exception) {
                    // Duration is decoration; a file that refuses to
                    // report one simply shows no time.
                }
            }
            result
        }
        durations = loaded
    }

    DisposableEffect(fullscreen) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    fun jumpTo(index: Int) {
        if (index !in effectiveQueue.indices) return
        val saved = PlaybackPositions.get(context, effectiveQueue[index])
        player.seekTo(index, saved)
        player.play()
    }

    fun previous() {
        if (player.currentPosition > 3000) {
            player.seekTo(0)
        } else {
            player.seekToPreviousMediaItem()
        }
    }

    if (fullscreen) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        setShowNextButton(true)
                        setShowPreviousButton(true)
                    }
                },
                update = { view -> view.player = player },
                modifier = Modifier.fillMaxSize()
            )
            IconButton(
                onClick = { fullscreen = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            ) {
                Icon(Icons.Filled.FullscreenExit, contentDescription = "Exit fullscreen", tint = Color.White)
            }
        }
        return
    }

    // Upcoming tracks in true playback order (shuffle/repeat aware),
    // walked through the player's timeline.
    val upNextIndices = remember(currentIndex, shuffle, repeatMode, effectiveQueue) {
        val result = mutableListOf<Int>()
        val timeline = player.currentTimeline
        if (!timeline.isEmpty) {
            var next = timeline.getNextWindowIndex(currentIndex, repeatMode, shuffle)
            while (next != C.INDEX_UNSET && result.size < effectiveQueue.size) {
                result.add(next)
                next = timeline.getNextWindowIndex(next, repeatMode, shuffle)
            }
        }
        result
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentFile.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (isVideo) {
                        IconButton(onClick = { fullscreen = true }) {
                            Icon(Icons.Filled.Fullscreen, contentDescription = "Fullscreen")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (isVideo) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                            setShowNextButton(true)
                            setShowPreviousButton(true)
                        }
                    },
                    update = { view -> view.player = player },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Audiotrack,
                        contentDescription = null,
                        modifier = Modifier.size(96.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                            setShowNextButton(true)
                            setShowPreviousButton(true)
                        }
                    },
                    update = { view -> view.player = player },
                    modifier = Modifier.fillMaxWidth().height(120.dp)
                )
            }

            // Transport row: shuffle / previous / play-pause / next /
            // repeat. The PlayerView controller above carries the
            // seek bar (and its own next/previous for video).
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                IconButton(onClick = {
                    shuffle = !shuffle
                    player.shuffleModeEnabled = shuffle
                }) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = if (shuffle) "Shuffle on" else "Shuffle off",
                        tint = if (shuffle) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = { previous() }) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "Previous",
                        modifier = Modifier.size(36.dp)
                    )
                }
                IconButton(onClick = {
                    if (player.isPlaying) player.pause() else player.play()
                }) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(44.dp)
                    )
                }
                IconButton(onClick = { player.seekToNextMediaItem() }) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "Next",
                        modifier = Modifier.size(36.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    repeatMode = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    player.repeatMode = repeatMode
                }) {
                    Icon(
                        if (repeatMode == Player.REPEAT_MODE_ONE) {
                            Icons.Filled.RepeatOne
                        } else {
                            Icons.Filled.Repeat
                        },
                        contentDescription = when (repeatMode) {
                            Player.REPEAT_MODE_ALL -> "Repeat all"
                            Player.REPEAT_MODE_ONE -> "Repeat one"
                            else -> "Repeat off"
                        },
                        tint = if (repeatMode != Player.REPEAT_MODE_OFF) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(currentFile.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Track ${currentIndex + 1} of ${effectiveQueue.size}. " +
                        "Position is saved per file — reopening resumes where you " +
                        "stopped. Playback stops when you leave this screen. " +
                        "Use ⋮ → Open with for another player.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Text(
                "Up next",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (upNextIndices.isEmpty()) {
                Text(
                    "Nothing after this track.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(upNextIndices) { index ->
                        val file = effectiveQueue[index]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { jumpTo(index) }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                            Text(
                                file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            val durationText = formatDuration(
                                durations[file.absolutePath] ?: 0L
                            )
                            if (durationText.isNotEmpty()) {
                                Text(
                                    durationText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }
    }
}
