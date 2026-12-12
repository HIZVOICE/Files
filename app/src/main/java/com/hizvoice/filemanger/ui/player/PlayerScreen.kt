package com.hizvoice.filemanger.ui.player

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.media.PlaybackPositions
import com.hizvoice.filemanger.media.PlaybackService
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v")

fun isVideoFile(file: File): Boolean =
    file.extension.lowercase() in VIDEO_EXTENSIONS

fun isAudioFile(file: File): Boolean =
    file.extension.lowercase() in setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")

fun isMediaFile(file: File): Boolean = isVideoFile(file) || isAudioFile(file)

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return ""
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

/**
 * Build one queue item. Media id = file path (the service uses it to
 * save resume positions). Audio items carry embedded artwork + artist
 * so the media notification shows them; extraction is capped by the
 * caller for very long queues.
 */
private fun buildMediaItem(file: File, withArtwork: Boolean): MediaItem {
    val metadata = MediaMetadata.Builder().setTitle(file.name)
    if (withArtwork && isAudioFile(file)) {
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?.let { metadata.setArtist(it) }
            retriever.embeddedPicture?.let { bytes ->
                metadata.setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
            retriever.release()
        } catch (_: Exception) {
            // Artwork is decoration; a file that refuses metadata
            // simply plays without it.
        }
    }
    return MediaItem.Builder()
        .setMediaId(file.absolutePath)
        .setUri(android.net.Uri.fromFile(file))
        .setMediaMetadata(metadata.build())
        .build()
}

/**
 * Media player (V1.0.2) on Media3 with a real queue and background
 * audio.
 *
 * Playback lives in [PlaybackService] (MediaSessionService); this
 * screen connects as a MediaController. Opening a media file from
 * any list queues that list's media files in displayed order:
 * playback auto-advances at track end, Next / Previous jump between
 * tracks, the Up next list shows what follows (tap to jump), and
 * shuffle / repeat (off / all / one) are one tap away. Per-file
 * positions are saved and resumed (the service saves them too).
 *
 * Audio keeps playing when the user leaves this screen or the app,
 * controlled from the media notification. Video pauses on leave by
 * default; the background-video toggle in the transport row
 * (V1.4.3: moved out of Settings, same persisted pref) keeps it
 * playing (audio + notification) like audio instead.
 *
 * V1.0.5 fullscreen fix: the reported fullscreen "crash" (drop to
 * Browse home) was activity recreation — MainActivity had no
 * android:configChanges, so forcing sensor-landscape destroyed and
 * recreated it, resetting remember-state navigation to Browse and
 * disposing this screen (which also paused the video). The manifest
 * now declares configChanges for orientation/screenSize/etc. (the
 * standard Media3 fullscreen arrangement), fullscreen state is
 * rememberSaveable, back exits fullscreen first, and PlayerViews
 * detach their player on release so surfaces hand over cleanly
 * between inline/fullscreen/background.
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
    val targetIndex = remember(queuePaths, startFile) {
        effectiveQueue.indexOfFirst { it.absolutePath == startFile.absolutePath }
            .takeIf { it >= 0 } ?: 0
    }

    // Notification permission is requested contextually on first
    // play (API 33+); playback continues even if it is denied.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Connect to the playback service. The controller future is
    // released when this screen leaves composition; the service (and
    // its player) keeps running for background audio.
    val controllerFuture = remember {
        MediaController.Builder(
            context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))
        ).buildAsync()
    }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    DisposableEffect(controllerFuture) {
        controllerFuture.addListener(
            {
                // A failed service connection must not crash the
                // screen; it simply stays on "Starting player…".
                controller = try {
                    controllerFuture.get()
                } catch (_: Exception) {
                    null
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        onDispose { MediaController.releaseFuture(controllerFuture) }
    }

    val player = controller

    var currentIndex by remember { mutableIntStateOf(targetIndex) }
    var isPlaying by remember { mutableStateOf(true) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    // Background video playback (transport toggle, default off,
    // persisted; V1.4.3 removed the Settings copy).
    var backgroundVideo by remember { mutableStateOf(Settings.backgroundVideo(context)) }
    var durations by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var timelineVersion by remember { mutableIntStateOf(0) }
    // V1.0.6: honest playback errors. Before this, a decoder or
    // extractor failure (e.g. an AVI codec the phone cannot
    // decode) stalled silently at 0:01 with no explanation.
    var playbackError by remember { mutableStateOf<String?>(null) }

    val currentFile = effectiveQueue.getOrElse(currentIndex) { startFile }
    val isVideo = remember(currentFile) { isVideoFile(currentFile) }

    // Load (or adopt) the queue in the service player. If the service
    // already holds this exact queue (audio playing in background),
    // keep it seamless: jump only when a different track was tapped.
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val existingIds = (0 until p.mediaItemCount).map {
            p.getMediaItemAt(it).mediaId
        }
        if (existingIds == queuePaths) {
            shuffle = p.shuffleModeEnabled
            repeatMode = p.repeatMode
            currentIndex = p.currentMediaItemIndex
            if (p.currentMediaItemIndex != targetIndex) {
                p.seekTo(
                    targetIndex,
                    PlaybackPositions.get(context, effectiveQueue[targetIndex])
                )
            }
            p.play()
        } else {
            val items = withContext(Dispatchers.IO) {
                effectiveQueue.mapIndexed { index, file ->
                    buildMediaItem(file, withArtwork = index < 60)
                }
            }
            p.setMediaItems(
                items,
                targetIndex,
                PlaybackPositions.get(context, effectiveQueue[targetIndex])
            )
            p.prepare()
            p.play()
        }
        currentIndex = p.currentMediaItemIndex
    }

    // Track changes: keep UI state and per-file resume in sync. A
    // track reached by next/previous/auto-advance resumes at its
    // saved position (finished tracks were saved as 0).
    DisposableEffect(player) {
        val p = player ?: return@DisposableEffect onDispose { }
        var resumedForIndex = targetIndex
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                playbackError = null
                currentIndex = p.currentMediaItemIndex
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
                    currentIndex != resumedForIndex &&
                    currentIndex in effectiveQueue.indices
                ) {
                    resumedForIndex = currentIndex
                    val saved = PlaybackPositions.get(
                        context, effectiveQueue[currentIndex]
                    )
                    if (saved > 1500) p.seekTo(saved)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                timelineVersion++
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                        "This file's codec is not supported by the " +
                            "built-in player (${error.errorCodeName}). " +
                            "Try Open with for another player."
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                        "This container format is not supported by " +
                            "the built-in player " +
                            "(${error.errorCodeName}). " +
                            "Try Open with for another player."
                    else ->
                        "Playback failed (${error.errorCodeName}). " +
                            "Try Open with for another player."
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) playbackError = null
            }
        }
        p.addListener(listener)
        onDispose {
            p.removeListener(listener)
            // Video pauses on leave unless background video playback
            // is enabled; audio always keeps playing. With the
            // toggle on, the service player + notification carry the
            // video's audio and returning reattaches the surface.
            val path = p.currentMediaItem?.mediaId
            if (!backgroundVideo && path != null && isVideoFile(File(path))) {
                p.pause()
            }
        }
    }

    // App to background (Home / recents) also pauses video,
    // unless background video playback is enabled (V1.0.5).
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        val path = player?.currentMediaItem?.mediaId
        if (!backgroundVideo && player != null && path != null &&
            isVideoFile(File(path))
        ) {
            player.pause()
        }
    }

    // Back exits fullscreen before leaving the player (V1.0.5).
    BackHandler(enabled = fullscreen) { fullscreen = false }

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
            val controllerInsets = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                controllerInsets.hide(WindowInsetsCompat.Type.systemBars())
                controllerInsets.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                controllerInsets.show(WindowInsetsCompat.Type.systemBars())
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

    // Upcoming tracks in true playback order (shuffle/repeat aware),
    // walked through the player's timeline.
    val upNextIndices = remember(currentIndex, shuffle, repeatMode, timelineVersion, effectiveQueue, player) {
        val result = mutableListOf<Int>()
        val timeline = player?.currentTimeline
        if (timeline != null && !timeline.isEmpty) {
            var next = timeline.getNextWindowIndex(currentIndex, repeatMode, shuffle)
            while (next != C.INDEX_UNSET && result.size < effectiveQueue.size) {
                result.add(next)
                next = timeline.getNextWindowIndex(next, repeatMode, shuffle)
            }
        }
        result
    }

    if (player == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(startFile.name, maxLines = 1) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Starting player…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        return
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
                // Detach on release so the surface hands over cleanly
                // to the inline view / background playback.
                onRelease = { view -> view.player = null },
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentFile.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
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
                    onRelease = { view -> view.player = null },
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
                    onRelease = { view -> view.player = null },
                    modifier = Modifier.fillMaxWidth().height(120.dp)
                )
            }

            playbackError?.let { message ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = {
                        try {
                            val uri = androidx.core.content.FileProvider
                                .getUriForFile(
                                    context,
                                    "${'$'}{context.packageName}.fileprovider",
                                    currentFile
                                )
                            val mime = android.webkit.MimeTypeMap
                                .getSingleton()
                                .getMimeTypeFromExtension(
                                    currentFile.extension.lowercase()
                                ) ?: "video/*"
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW
                            ).apply {
                                setDataAndType(uri, mime)
                                addFlags(
                                    android.content.Intent
                                        .FLAG_GRANT_READ_URI_PERMISSION
                                )
                            }
                            context.startActivity(
                                android.content.Intent
                                    .createChooser(intent, "Open with")
                            )
                        } catch (_: Exception) {
                            // No other player installed; the error
                            // text above already explains the state.
                        }
                    }) {
                        Text("Open with another player")
                    }
                }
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
                // V1.0.8 (Hizvoice): background-play toggle and
                // fullscreen live in the player controls row, not
                // the top bar.
                if (isVideo) {
                    IconButton(onClick = {
                        backgroundVideo = !backgroundVideo
                        Settings.setBackgroundVideo(context, backgroundVideo)
                    }) {
                        Icon(
                            Icons.Filled.PictureInPictureAlt,
                            contentDescription = if (backgroundVideo) {
                                "Background video playback on"
                            } else {
                                "Background video playback off"
                            },
                            tint = if (backgroundVideo) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(onClick = { fullscreen = true }) {
                        Icon(
                            Icons.Filled.Fullscreen,
                            contentDescription = "Fullscreen"
                        )
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(currentFile.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Track ${currentIndex + 1} of ${effectiveQueue.size}. " +
                        "Audio keeps playing in the background — control it " +
                        "from the notification. " +
                        if (backgroundVideo) {
                            "Video also keeps playing in the background " +
                                "(background-play toggle in the controls " +
                                "above). "
                        } else {
                            "Video pauses when you leave — tap the " +
                                "background-play toggle in the controls " +
                                "above to keep it playing. "
                        } +
                        "Position is saved per file. " +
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
