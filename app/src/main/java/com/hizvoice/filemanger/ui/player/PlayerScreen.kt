package com.hizvoice.filemanger.ui.player

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Rational
import android.view.WindowManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import com.hizvoice.filemanger.ui.components.PillButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.media.PlaybackPositions
import com.hizvoice.filemanger.media.SeekbarTime
import com.hizvoice.filemanger.media.PlaybackService
import com.hizvoice.filemanger.heavy.VaultMoveOutcome
import com.hizvoice.filemanger.media.DlnaCast
import com.hizvoice.filemanger.media.PlayerGestures
import com.hizvoice.filemanger.media.QueueNavigation
import com.hizvoice.filemanger.ui.theme.SystemBarOverride
import com.hizvoice.filemanger.ui.theme.applySystemBarAppearance
import com.hizvoice.filemanger.ui.theme.forceShowSystemBarsOnDark
import com.hizvoice.filemanger.ui.theme.isAppDarkTheme
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v")

fun isVideoFile(file: File): Boolean =
    file.extension.lowercase() in VIDEO_EXTENSIONS

fun isAudioFile(file: File): Boolean =
    file.extension.lowercase() in setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus")

fun isMediaFile(file: File): Boolean = isVideoFile(file) || isAudioFile(file)

/**
 * m:ss, or h:mm:ss past an hour. V1.5.37: delegates to
 * SeekbarTime so Up next durations round the same way as
 * the seekbar total (59.6 s reads 1:00 everywhere).
 */
private fun formatTime(durationMs: Long): String =
    SeekbarTime.formatDuration(durationMs)

/**
 * Build one queue item. Media id = file path (the service uses it to
 * save resume positions). Audio items carry embedded artwork + artist
 * so the media notification shows them; extraction is capped by the
 * caller for very long queues.
 */
private fun buildMediaItem(
    file: File, withArtwork: Boolean, vaultMode: Boolean = false
): MediaItem {
    // V1.5.6 vault playback: the media notification must not
    // leak the private file's name/artwork — generic title,
    // no artwork, whatever the queue item really is.
    val metadata = MediaMetadata.Builder()
        .setTitle(if (vaultMode) "Vault" else file.name)
    if (withArtwork && !vaultMode && isAudioFile(file)) {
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
 * Media player on Media3 with a real queue and background playback.
 *
 * Playback lives in [PlaybackService] (MediaSessionService); this
 * screen connects as a MediaController. Opening a media file from
 * any list queues that list's media files in displayed order.
 *
 * V1.5.0 full-screen player: video fills the screen; audio artwork
 * covers the screen as background under a readability overlay (an
 * enlarged music icon when the file has no artwork). There is ONE
 * transport — the Media3 PlayerView controller is disabled
 * (useController = false) and this screen draws the only controls:
 * title/artist, seek bar (current / -remaining / total, filled
 * progress), previous / play-pause / next. Tap toggles the
 * controls (they auto-hide while playing). Up next is hidden
 * behind swipe-up or the queue button (bottom sheet). Shuffle,
 * Repeat, PiP, Fullscreen, Background play, Continue play and
 * Resume position live in the ⋮ menu in the bottom-right
 * cluster beside bookmark + queue (V1.5.1; no Settings gear
 * in the player — [onOpenSettings] is kept only for caller
 * compatibility and is unused). Top row is back only, inset
 * below the status bar; bottom block is inset above the
 * navigation bar.
 *
 * Background play defaults ON for video and audio (see Settings
 * migration); turning it off pauses on leave/app-background.
 * Continue play OFF pauses audio at track end (enforced in the
 * service). Resume position OFF starts tracks from the beginning.
 *
 * Fullscreen is landscape only (V1.5.5: the status bar stays
 * visible in the player — system bars are never hidden here);
 * it relies on the manifest configChanges declaration from
 * V1.0.5 so rotation does not recreate the activity; back
 * exits fullscreen first. The top back row is inset below the
 * always-visible status bar (statusBarsPadding).
 *
 * V1.5.5 gestures (audio + video): double-tap left/right
 * seeks -/+10s with an accumulating overlay (20s, 30s… on
 * repeat taps), swipe left/right jumps next/previous track
 * (exactly one track; nothing auto-skips), swipe up opens Up
 * next, single tap still toggles controls (Compose delays it
 * by the double-tap window so the two never both fire). The
 * gesture layer sits below the controls, so buttons and the
 * seek bar keep their touches. Bottom-left Vault icon moves
 * the current track to the Vault (unlock/setup first via
 * FilesApp's overlay), advances to the next track, and Undo
 * restores it in place.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    queue: List<File>,
    startFile: File,
    onBack: () -> Unit,
    // Kept for caller compatibility (V1.5.1 removed the gear).
    onOpenSettings: (() -> Unit)? = null,
    // V1.5.3 Delete: FilesApp owns the Undo snackbar (it must
    // survive this screen closing when the last track is
    // deleted) and the origin-list refresh nonce.
    onUndoSnackbar: (String, () -> Unit) -> Unit = { _, _ -> },
    onToast: (String) -> Unit = {},
    onFilesChanged: () -> Unit = {},
    // V1.5.5 Vault (bottom-left icon): FilesApp shows the
    // Vault unlock/setup overlay on top of the player and
    // reports the outcome back here; cancelling the unlock
    // never calls it and playback is untouched.
    onMoveToVault: (File, (VaultMoveOutcome) -> Unit) -> Unit =
        { _, _ -> },
    // V1.5.6 Vault private-folder playback: queue files are
    // decrypted temps in app-private storage. No background
    // play (leaving/background/screen-off stops + clears the
    // service queue), no Delete/Vault/bookmark/Open-with on
    // the temp file, no resume/history, generic notification.
    vaultMode: Boolean = false,
    // V1.5.6 Undo: small icon bottom-center in the Vault icon
    // row instead of the big blocking snackbar text. FilesApp
    // owns the action + expiry; this screen only renders it.
    undoAvailable: Boolean = false,
    undoDescription: String = "Undo",
    onUndo: () -> Unit = {},
    // V1.5.12: reopened from the media notification. Adopt the
    // service queue exactly as it is: same item, same position,
    // paused stays paused (Play resumes), playing keeps playing.
    // A normal list tap keeps the old open-and-play behaviour.
    resumeExistingPlayback: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = context as? Activity

    // V1.5.3: state, not a plain remember — Delete removes the
    // current track from the queue/up-next in place.
    var effectiveQueue by remember(queue, startFile) {
        mutableStateOf(
            run {
                val base = queue.ifEmpty { listOf(startFile) }
                if (base.any { it.absolutePath == startFile.absolutePath }) {
                    base
                } else {
                    listOf(startFile)
                }
            }
        )
    }
    val queuePaths = remember(effectiveQueue) { effectiveQueue.map { it.absolutePath } }
    val targetIndex = remember(queuePaths, startFile) {
        effectiveQueue.indexOfFirst { it.absolutePath == startFile.absolutePath }
            .takeIf { it >= 0 } ?: 0
    }

    // Saved position to seek to, honouring the Resume toggle
    // (read live from Settings so a mid-session toggle applies
    // to the next track/jump immediately).
    fun savedPosition(file: File): Long =
        if (vaultMode) {
            0L
        } else if (Settings.resumePosition(context)) {
            PlaybackPositions.get(context, file)
        } else {
            0L
        }

    // Notification permission is requested contextually on first
    // play (API 33+); playback continues even if it is denied.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (!vaultMode && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Connect to the playback service. The controller future is
    // released when this screen leaves composition; the service (and
    // its player) keeps running for background playback.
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
    // V1.5.9 rapid Next/Previous: the last tapped jump that
    // has not landed yet. The MediaController index can lag
    // during a rapid sequence; QueueNavigation uses a recent
    // pending jump as the base so N taps move N items.
    var pendingJumpIndex by remember { mutableStateOf<Int?>(null) }
    var pendingJumpAtMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(true) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    // V1.5.0 player toggles (⋮ menu), all persisted in Settings.
    var backgroundPlay by remember { mutableStateOf(Settings.backgroundPlay(context)) }
    var autoPip by remember { mutableStateOf(Settings.autoPip(context)) }
    var continuePlay by remember { mutableStateOf(Settings.continuePlay(context)) }
    var resumePosition by remember { mutableStateOf(Settings.resumePosition(context)) }
    var controlsVisible by remember { mutableStateOf(true) }
    var menuExpanded by remember { mutableStateOf(false) }
    // V1.5.32 Cast (DLNA) + Aspect/Speed sliders.
    var castSheet by remember { mutableStateOf(false) }
    var castDevices by remember { mutableStateOf<List<com.hizvoice.filemanger.media.CastDevice>>(emptyList()) }
    var castSearching by remember { mutableStateOf(false) }
    var castStatus by remember { mutableStateOf<String?>(null) }
    val aspectModes = listOf(
        "Best fit", "Fit screen", "Fill",
        "16:9", "4:3", "16:10", "Original"
    )
    var aspectIndex by remember { mutableFloatStateOf(0f) }
    // V1.5.33 labelled speed stops (Hizvoice: dots with no
    // names are useless). Slider snaps to these presets.
    val speedPresets = listOf(
        0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f
    )
    var speedLevel by remember {
        mutableFloatStateOf(
            PlaybackService.vlc()?.speed()?.takeIf { it > 0f } ?: 1f
        )
    }
    // LibVLC wired-feature sheet: null = closed.
    var vlcSheet by remember { mutableStateOf<String?>(null) }
    var vlcTick by remember { mutableIntStateOf(0) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    val subtitleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val name = "subtitle-" + System.currentTimeMillis() + ".srt"
                        val dest = File(context.cacheDir, name)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(dest).use { input.copyTo(it) }
                        } ?: return@withContext false
                        PlaybackService.vlc()
                            ?.addExternalSubtitle(Uri.fromFile(dest)) == true
                    } catch (_: Exception) { false }
                }
                vlcTick++
                onToast(if (ok) "Subtitle loaded" else "Subtitle load failed")
            }
        }
    }
    var showQueue by remember { mutableStateOf(false) }
    var durations by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var timelineVersion by remember { mutableIntStateOf(0) }
    // V1.5.8: the ONLY playback error shown is a genuine
    // file-missing/read failure. The decoder-error overlay,
    // auto-skip and stop-on-error handling are removed
    // entirely (leftover from before NextLib FFmpeg played
    // AVI/AC3; it fired falsely on normal MP4s). No audio
    // note either. See QueueNavigation / PlaybackService.
    var fileError by remember { mutableStateOf<String?>(null) }
    // Seek bar state, polled from the player.
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    // Current track display metadata (audio artwork/artist/title).
    var artwork by remember { mutableStateOf<ImageBitmap?>(null) }
    var trackTitle by remember { mutableStateOf<String?>(null) }
    var trackArtist by remember { mutableStateOf<String?>(null) }

    val currentFile = effectiveQueue.getOrElse(currentIndex) { startFile }
    val isVideo = remember(currentFile) { isVideoFile(currentFile) }
    // V1.5.1 bookmark toggle: keyed on the current track's path
    // so it reflects the track after next/previous/auto-advance.
    var bookmarked by remember(currentFile.absolutePath) {
        mutableStateOf(currentFile.absolutePath in Settings.bookmarks(context))
    }
    var bookmarkFeedback by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(bookmarkFeedback) {
        if (bookmarkFeedback != null) {
            delay(2000)
            bookmarkFeedback = null
        }
    }

    // Latest toggle value for dispose/lifecycle callbacks, which
    // are registered once and would otherwise capture a stale one.
    // V1.5.5 double-tap seek overlay: (direction, totalSeconds)
    // plus a tick so repeat taps restart the hide timer.
    var seekFeedback by remember {
        mutableStateOf<Pair<Int, Int>?>(null)
    }
    var seekFeedbackTick by remember { mutableIntStateOf(0) }
    // V1.5.34 side gestures: brightness (left) / volume
    // (right) feedback pill; middle swipe opens the list.
    var gestureFeedback by remember { mutableStateOf<String?>(null) }
    var gestureFeedbackTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(gestureFeedbackTick) {
        if (gestureFeedback != null) {
            delay(900)
            gestureFeedback = null
        }
    }
    // Restore system brightness when leaving the player.
    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.let { window ->
                val attrs = window.attributes
                attrs.screenBrightness =
                    WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
            }
        }
    }
    var lastSeekTapMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(seekFeedbackTick) {
        if (seekFeedback != null) {
            delay(700)
            seekFeedback = null
        }
    }

    val backgroundPlayNow by rememberUpdatedState(backgroundPlay && !vaultMode)

    // V1.5.10: a playing movie must keep the screen awake.
    // Before this, nothing set FLAG_KEEP_SCREEN_ON, so the
    // display timed out mid-movie while the service player
    // kept the audio going. Flag is held only while a video
    // is actually playing on this screen; paused, audio-only,
    // or leaving the player releases it (normal timeout).
    DisposableEffect(activity, isVideo, isPlaying) {
        val window = activity?.window
        if (isVideo && isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // V1.5.10: manual screen-off (power button) pauses a
    // movie instead of leaving audio playing to a dark
    // screen. Audio tracks keep playing screen-off (music);
    // Home/background video behaviour is unchanged.
    val isVideoNow by rememberUpdatedState(isVideo)
    val playerNow by rememberUpdatedState(player)
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF &&
                    isVideoNow
                ) {
                    playerNow?.pause()
                }
            }
        }
        context.registerReceiver(
            receiver, IntentFilter(Intent.ACTION_SCREEN_OFF)
        )
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }
    // V1.5.3: Undo after Delete resumes in-player only while
    // this screen is still composed; after it closed (last
    // track deleted) Undo just restores the file.
    var playerDisposed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { playerDisposed = true }
    }

    // Load (or adopt) the queue in the service player. If the service
    // already holds this exact queue (playing in background), keep it
    // seamless: jump only when a different track was tapped.
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val existingIds = (0 until p.mediaItemCount).map {
            p.getMediaItemAt(it).mediaId
        }
        if (existingIds == queuePaths) {
            val wasPlaying = p.isPlaying || p.playWhenReady
            currentIndex = p.currentMediaItemIndex
            if (resumeExistingPlayback &&
                p.currentMediaItemIndex == targetIndex
            ) {
                // Notification return: no seek, no restart, no
                // forced play. prepare() only rebinds a surface
                // after an error; a paused video stays paused
                // on its frame until Play is tapped.
                fileError = null
                if (p.playerError != null) p.prepare()
            } else if (p.currentMediaItemIndex != targetIndex ||
                p.playerError != null
            ) {
                // Manual selection (or re-opening after a
                // stall): seek + prepare here; the service
                // turns the cross-item/error seek into
                // stop -> seek -> prepare, recreating the
                // decoders (V1.5.9 — a bare cross-item seek
                // failed decoder init and stalled silently).
                // Same index keeps its position.
                fileError = null
                if (p.currentMediaItemIndex != targetIndex) {
                    p.seekTo(
                        targetIndex,
                        savedPosition(effectiveQueue[targetIndex])
                    )
                }
                p.prepare()
            }
            // Notification return preserves the transport state;
            // every other open plays, as before.
            if (!resumeExistingPlayback || wasPlaying) p.play()
        } else {
            val items = withContext(Dispatchers.IO) {
                effectiveQueue.mapIndexed { index, file ->
                    buildMediaItem(file, withArtwork = index < 60, vaultMode = vaultMode)
                }
            }
            p.setMediaItems(
                items,
                targetIndex,
                savedPosition(effectiveQueue[targetIndex])
            )
            p.prepare()
            p.play()
        }
        currentIndex = p.currentMediaItemIndex
        shuffle = p.shuffleModeEnabled
        repeatMode = p.repeatMode
        isPlaying = p.isPlaying
    }

    // Track changes: UI index follows the player exactly (never
    // set optimistically — that is how track numbers jumped in
    // the V1.5.6 cascade). Resume seeks and all error decisions
    // live in PlaybackService; this listener only displays.
    DisposableEffect(player) {
        val p = player ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                fileError = null
                currentIndex = p.currentMediaItemIndex
                if (pendingJumpIndex == p.currentMediaItemIndex) {
                    pendingJumpIndex = null
                }
                // V1.5.37: never show the previous track's
                // total on the new track; poll refills both
                // from live LibVLC within 250 ms.
                positionMs = 0L
                durationMs = 0L
                scrubbing = false
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                timelineVersion++
            }

            override fun onPlayerError(error: PlaybackException) {
                // Genuine file-missing/read failure only. Every
                // other error shows nothing and changes nothing:
                // no overlay, no skip, no stop, no toast.
                val path = p.currentMediaItem?.mediaId.orEmpty()
                val file = File(path)
                fileError = if (QueueNavigation.isFileReadError(
                        error.errorCode, file.exists(), file.canRead()
                    )
                ) {
                    when {
                        vaultMode ->
                            "Could not read this Vault item."
                        file.exists() ->
                            "Could not read ${file.name}."
                        else ->
                            "File not found: ${file.name}."
                    }
                } else {
                    null
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Playing/buffering again: a stale file-read
                // message no longer describes reality.
                if (state == Player.STATE_READY ||
                    state == Player.STATE_BUFFERING
                ) {
                    fileError = null
                }
            }
        }
        p.addListener(listener)
        onDispose {
            p.removeListener(listener)
            // Background play OFF pauses on leave (audio and
            // video); ON (the default) leaves the service player
            // + notification carrying playback.
            if (!backgroundPlayNow) p.pause()
        }
    }

    // App to background (Home / recents) pauses only when
    // background play is off.
    // V1.5.20 auto PiP: Home/recents while a video plays
    // floats it automatically (toggle in ⋮). Vault video
    // NEVER PiPs — it locks instead (ON_STOP below).
    val autoPipNow by rememberUpdatedState(autoPip && !vaultMode)
    val playingNow by rememberUpdatedState(isPlaying)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        val act = activity
        val interactive = try {
            (context.getSystemService(android.content.Context.POWER_SERVICE)
                as? android.os.PowerManager)?.isInteractive == true
        } catch (_: Exception) { true }
        if (autoPipNow && isVideoNow && playingNow && interactive &&
            act != null && !act.isInPictureInPictureMode &&
            !act.isFinishing && !act.isChangingConfigurations
        ) {
            try {
                act.enterPictureInPictureMode(
                    android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(android.util.Rational(16, 9))
                        .build()
                )
            } catch (_: Exception) { }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        // V1.5.6 vault: background/screen-off stops playback
        // outright and clears the service queue (the Vault also
        // locks + wipes the decrypted temps on ON_STOP).
        if (vaultMode) {
            player?.pause()
            player?.stop()
            player?.clearMediaItems()
        } else if (!backgroundPlayNow) {
            player?.pause()
        }
    }

    // Leaving the vault player (back to the vault list, lock,
    // exit) must not leave the service holding decrypted-temp
    // queue items or a notification behind.
    DisposableEffect(player, vaultMode) {
        onDispose {
            if (vaultMode) {
                player?.pause()
                player?.stop()
                player?.clearMediaItems()
            }
        }
    }

    // Back exits fullscreen before leaving the player.
    BackHandler(enabled = fullscreen) { fullscreen = false }

    // Poll position/duration for the seek bar. The track index
    // is also re-synced from the player here (in addition to the
    // transition listener) so the displayed "Track N of M" can
    // never drift from what is actually playing.
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) {
            // V1.5.37: read live LibVLC values in-process.
            // The MediaController extrapolates position
            // from the last session event, which ran ahead
            // during buffering and snapped back — the
            // incorrect seekbar values. Controller is the
            // fallback only before LibVLC loads.
            val live = PlaybackService.vlc()
            val liveDuration = live?.liveDurationMs() ?: 0L
            durationMs = if (liveDuration > 0L) liveDuration
                else p.duration.coerceAtLeast(0L)
            if (!scrubbing) {
                val livePosition = live?.livePositionMs() ?: -1L
                positionMs = if (livePosition >= 0L) livePosition
                    else p.currentPosition.coerceAtLeast(0L)
            }
            if (p.mediaItemCount > 0 &&
                p.currentMediaItemIndex in effectiveQueue.indices &&
                p.currentMediaItemIndex != currentIndex
            ) {
                currentIndex = p.currentMediaItemIndex
            }
            delay(250)
        }
    }

    // Controls auto-hide while playing (never while the ⋮ menu or
    // the Up next sheet is open, and never while paused).
    LaunchedEffect(undoAvailable) {
        if (undoAvailable) controlsVisible = true
    }
    LaunchedEffect(
        controlsVisible, isPlaying, menuExpanded, showQueue, undoAvailable
    ) {
        if (controlsVisible && isPlaying && !menuExpanded &&
            !showQueue && !undoAvailable
        ) {
            delay(4000)
            controlsVisible = false
        }
    }

    // Artwork/artist/title for the current audio track.
    LaunchedEffect(currentFile, isVideo) {
        artwork = null
        trackTitle = null
        trackArtist = null
        if (isVideo) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            try {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(currentFile.absolutePath)
                val title = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_TITLE
                )?.takeIf { it.isNotBlank() }
                val artist = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ARTIST
                )?.takeIf { it.isNotBlank() }
                val bitmap = retriever.embeddedPicture?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
                retriever.release()
                Triple(title, artist, bitmap?.asImageBitmap())
            } catch (_: Exception) {
                Triple(null, null, null)
            }
        }
        trackTitle = loaded.first
        trackArtist = loaded.second
        artwork = loaded.third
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

    // V1.5.5: fullscreen = landscape ONLY. The status bar (and
    // navigation bar) stay visible in the player at all times —
    // bars are explicitly shown on entry, on every fullscreen
    // toggle and on exit, never hidden. Insets below
    // (statusBarsPadding / navigationBarsPadding) keep the top
    // back row under the status bar and the bottom block above
    // the navigation bar in both orientations.
    DisposableEffect(fullscreen) {
        // V1.5.6: show() alone was not enough — with
        // enableEdgeToEdge the bar is transparent and its icon
        // colour came from the SYSTEM theme, so dark icons on
        // this black surface were invisible (bar looked hidden
        // on the phone despite V1.5.5). Force visible + white
        // icons + clear legacy fullscreen flags, portrait and
        // landscape, audio and video; restore app theme on exit.
        SystemBarOverride.darkSurfaceActive = true
        activity?.window?.let { forceShowSystemBarsOnDark(it) }
        activity?.requestedOrientation = if (fullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose {
            activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            SystemBarOverride.darkSurfaceActive = false
            activity?.window?.let { window ->
                applySystemBarAppearance(
                    window, darkBackground = isAppDarkTheme(context)
                )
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
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.TopStart)
                    .statusBarsPadding().padding(8.dp)
            ) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center)
            ) {
                CircularProgressIndicator(color = Color.White)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "Starting player…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
            }
        }
        return
    }

    fun jumpTo(index: Int) {
        if (index !in effectiveQueue.indices) return
        fileError = null
        pendingJumpIndex = index
        pendingJumpAtMs = System.currentTimeMillis()
        // Manual selection: exactly the chosen item; nothing
        // is skipped over, and an error on it never advances
        // the queue. The service converts this cross-item
        // seek into stop -> seek -> prepare so the decoders
        // are released and recreated against the retained
        // video surface (V1.5.9; the bare seek stalled).
        // The UI index follows the player's transition.
        player.seekTo(index, savedPosition(effectiveQueue[index]))
        player.prepare()
        player.play()
    }

    /** Base for Next/Previous, rapid-tap aware (see above). */
    fun transitionBase(): Int = QueueNavigation.transitionBaseIndex(
        currentIndex = player.currentMediaItemIndex,
        pendingIndex = pendingJumpIndex,
        pendingAgeMs = System.currentTimeMillis() - pendingJumpAtMs,
        queueSize = effectiveQueue.size
    )

    fun previous(forceTrack: Boolean = false) {
        // Button: restart when past 3s — unless a rapid
        // sequence is in flight, where the position still
        // belongs to the item being left. Swipe
        // (forceTrack): always the previous track.
        val base = transitionBase()
        if (!forceTrack && base == player.currentMediaItemIndex &&
            player.currentPosition > 3000
        ) {
            player.seekTo(0)
            return
        }
        // Exactly one step back (wrap only on Repeat All);
        // never skips over items.
        val target = QueueNavigation.manualPrevious(
            effectiveQueue.size, base,
            wrap = repeatMode == Player.REPEAT_MODE_ALL
        )
        if (target != null) {
            jumpTo(target)
        } else {
            onToast("No track before this one")
        }
    }

    fun next() {
        // Shuffle on: random other track. Else exactly one
        // step forward (wrap only on Repeat All; Repeat One
        // still advances on a manual Next tap).
        val target = if (shuffle && effectiveQueue.size > 1) {
            val base = transitionBase()
            effectiveQueue.indices.filter { it != base }.random()
        } else QueueNavigation.manualNext(
            effectiveQueue.size, transitionBase(),
            wrap = repeatMode == Player.REPEAT_MODE_ALL
        )
        if (target != null) {
            jumpTo(target)
        } else {
            onToast("No track after this one")
        }
    }

    // V1.5.5 shared removal (Delete + Vault): drop [target]
    // from queue + service and hand playback over. Removing
    // the current track advances to the next playable-order
    // track auto-playing; removing the last-in-order current
    // track (or the only track) stops and returns to the
    // origin list. Removing a track playback already moved
    // past (Vault unlock took a while) leaves the current
    // track playing. Returns the removed index, or -1.
    fun removeTrackAndAdvance(target: File): Int {
        val removedIndex = effectiveQueue.indexOfFirst {
            it.absolutePath == target.absolutePath
        }
        if (removedIndex < 0) return -1
        val wasCurrent = removedIndex == currentIndex
        val timeline = player.currentTimeline
        val nextIndex = if (timeline.isEmpty) {
            C.INDEX_UNSET
        } else {
            timeline.getNextWindowIndex(removedIndex, repeatMode, shuffle)
        }
        try {
            player.removeMediaItem(removedIndex)
        } catch (_: Exception) {
            // Controller may already be gone; queue edit stands.
        }
        effectiveQueue = effectiveQueue.filterIndexed { index, _ ->
            index != removedIndex
        }
        fileError = null
        when {
            effectiveQueue.isEmpty() -> {
                player.stop()
                onBack()
            }
            wasCurrent && nextIndex == C.INDEX_UNSET -> {
                player.stop()
                onBack()
            }
            wasCurrent -> {
                val adjustedNext =
                    if (nextIndex > removedIndex) {
                        nextIndex - 1
                    } else {
                        nextIndex
                    }
                // Seek + prepare the advance target; the
                // service recreates the decoders for the
                // cross-item seek (V1.5.9). The UI index
                // follows the player's transition/poll.
                if (adjustedNext in effectiveQueue.indices) {
                    player.seekTo(
                        adjustedNext,
                        savedPosition(effectiveQueue[adjustedNext])
                    )
                    player.prepare()
                }
                player.play()
            }
            removedIndex < currentIndex -> currentIndex--
        }
        return removedIndex
    }

    // Undo re-insert (Delete + Vault): restore already done by
    // the caller; put the track back at its old index and
    // resume it when the player is still open.
    fun reinsertRestored(
        restored: File,
        insertIndex: Int,
        positionMs: Long
    ) {
        if (playerDisposed || effectiveQueue.isEmpty()) return
        val insertAt = insertIndex.coerceIn(0, effectiveQueue.size)
        effectiveQueue = effectiveQueue.toMutableList()
            .apply { add(insertAt, restored) }
        try {
            player.addMediaItem(
                insertAt,
                buildMediaItem(restored, withArtwork = true)
            )
            player.seekTo(insertAt, positionMs)
            player.prepare()
            player.play()
        } catch (_: Exception) {
            // File is restored either way.
        }
    }

    // V1.5.3 Delete (bottom-center, audio + video): straight to
    // the Recycle Bin, NO confirm dialog (Hizvoice: the bin
    // makes mistakes recoverable), Undo in the snackbar. The
    // queue advances to the next track auto-playing; deleting
    // the last/only track stops and returns to the origin list.
    fun deleteCurrent() {
        val target = currentFile
        val positionAtDelete = player.currentPosition
        val deletedIndex = removeTrackAndAdvance(target)
        scope.launch {
            val trashed = withContext(Dispatchers.IO) {
                TrashRepository.moveToTrashItem(target)
            }
            onFilesChanged()
            if (trashed != null) {
                onUndoSnackbar("Moved ${target.name} to Recycle Bin") {
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            TrashRepository.restore(trashed)
                        }
                        onFilesChanged()
                        if (restored) {
                            reinsertRestored(
                                target, deletedIndex, positionAtDelete
                            )
                        }
                    }
                }
            } else {
                onUndoSnackbar(
                    "Could not move ${target.name} to Recycle Bin"
                ) { }
            }
        }
    }

    // V1.5.5 Vault (bottom-left icon, audio + video): FilesApp
    // shows the Vault unlock/setup overlay on top of the
    // player (playback keeps running underneath); only a
    // completed move with the original removed takes the
    // track out of the queue and advances. Undo extracts it
    // back to its original path and resumes it here.
    fun vaultCurrent() {
        val target = currentFile
        val positionAtVault = player.currentPosition
        onMoveToVault(target) { outcome ->
            onFilesChanged()
            if (!outcome.moved || !outcome.originalRemoved) {
                onToast(outcome.message)
                return@onMoveToVault
            }
            val removedIndex = removeTrackAndAdvance(target)
            val undoRestore = outcome.undoRestore
            onUndoSnackbar(outcome.message) {
                if (undoRestore != null) {
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            undoRestore()
                        }
                        onFilesChanged()
                        if (restored != null) {
                            reinsertRestored(
                                restored,
                                removedIndex,
                                positionAtVault
                            )
                        } else {
                            onToast(
                                "Could not restore ${target.name} " +
                                    "from Vault"
                            )
                        }
                    }
                }
            }
        }
    }

    // V1.5.34 Snapshot on the player (beside repeat), moved
    // out of the options sheet (Hizvoice).
    fun snapshotCurrent() {
        val view = surfaceViewRef
        if (view == null || view.width == 0) {
            onToast("Snapshot not ready")
            return
        }
        val bmp = Bitmap.createBitmap(
            view.width, view.height, Bitmap.Config.ARGB_8888
        )
        PixelCopy.request(view, bmp, { result ->
            if (result == PixelCopy.SUCCESS) {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        try {
                            val dir = File(
                                Environment.getExternalStoragePublicDirectory(
                                    Environment.DIRECTORY_PICTURES
                                ), "Files"
                            ).apply { mkdirs() }
                            val out = File(dir,
                                "snapshot-" + System.currentTimeMillis() + ".png")
                            FileOutputStream(out).use {
                                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                            }
                            out.absolutePath
                        } catch (_: Exception) { null }
                    }
                    onToast(if (saved != null)
                        "Snapshot saved: $saved"
                        else "Snapshot save failed")
                }
            } else onToast("Snapshot failed")
        }, Handler(Looper.getMainLooper()))
    }

    // V1.5.5 double-tap seek: one 10s step per double-tap,
    // overlay total accumulates on repeat taps same side.
    fun doubleTapSeek(direction: Int) {
        val now = System.currentTimeMillis()
        val previous = seekFeedback
        val total = PlayerGestures.accumulatedSeconds(
            previousTotalSeconds = previous?.second ?: 0,
            previousDirection = previous?.first ?: 0,
            direction = direction,
            elapsedMs = now - lastSeekTapMs
        )
        lastSeekTapMs = now
        seekFeedback = direction to total
        seekFeedbackTick++
        val target = PlayerGestures.seekTargetMs(
            positionMs = player.currentPosition,
            direction = direction,
            durationMs = player.duration
        )
        player.seekTo(target)
        positionMs = target
    }

    val displayPositionMs = (if (scrubbing) scrubPositionMs else positionMs)
        .coerceAtLeast(0L)
        .let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
    // V1.5.37: current + remaining == total, always.
    val seekLabels = SeekbarTime.labels(displayPositionMs, durationMs)

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // ---- Background layer: video surface, or audio artwork ----
        if (isVideo) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                PlaybackService.attachVideoSurface(this@apply)
                            }
                            override fun surfaceChanged(
                                holder: SurfaceHolder, format: Int,
                                width: Int, height: Int
                            ) {
                                PlaybackService.attachVideoSurface(this@apply)
                                PlaybackService.videoSurfaceResized(
                                    this@apply, width, height
                                )
                            }
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                PlaybackService.detachVideoSurface(this@apply)
                            }
                        })
                    }
                },
                update = { view ->
                    surfaceViewRef = view
                    PlaybackService.attachVideoSurface(view)
                },
                onRelease = { view ->
                    if (surfaceViewRef === view) surfaceViewRef = null
                    PlaybackService.detachVideoSurface(view)
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val art = artwork
            if (art != null) {
                Image(
                    bitmap = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Audiotrack,
                        contentDescription = null,
                        modifier = Modifier.size(240.dp),
                        tint = Color.White.copy(alpha = 0.35f)
                    )
                }
            }
            // Readability overlay over the artwork/icon.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.25f),
                                Color.Black.copy(alpha = 0.75f)
                            )
                        )
                    )
            )
        }

        // ---- Gesture layer (V1.5.5): single tap toggles
        // controls, double-tap left/right seeks -/+10s
        // (accumulating overlay), swipe left/right jumps
        // next/previous track, swipe up opens Up next. Sits
        // above the surface, BELOW the controls overlay, so
        // buttons and the seek bar (which consume their own
        // touches) are never blocked by it. detectTapGestures
        // with onDoubleTap delays the single tap by the
        // double-tap window, so tap and double-tap never both
        // fire. Drag classification (PlayerGestures) requires
        // one axis to clearly beat the other, so a diagonal
        // swipe cannot change track AND open Up next. ----
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            doubleTapSeek(
                                if (offset.x < size.width / 2f) -1 else 1
                            )
                        }
                    )
                }
                .pointerInput(Unit) {
                    var totalDx = 0f
                    var totalDy = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { totalDx = 0f; totalDy = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            totalDx += dragAmount
                            totalDy += change.position.y -
                                change.previousPosition.y
                        },
                        onDragEnd = {
                            when (
                                PlayerGestures.swipeAction(
                                    totalDx, totalDy, 120f
                                )
                            ) {
                                PlayerGestures.Swipe.NEXT -> next()
                                PlayerGestures.Swipe.PREVIOUS ->
                                    previous(forceTrack = true)
                                else -> Unit
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    // V1.5.34 zones (Hizvoice): left third
                    // vertical drag = brightness, right third
                    // = volume, middle swipe up = Up next list.
                    var totalDx = 0f
                    var totalDy = 0f
                    var zone = PlayerGestures.Zone.LIST
                    var startLevel = 0f
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            totalDx = 0f; totalDy = 0f
                            zone = PlayerGestures.zone(
                                offset.x, size.width.toFloat()
                            )
                            startLevel = when (zone) {
                                PlayerGestures.Zone.BRIGHTNESS -> {
                                    val current = activity?.window
                                        ?.attributes?.screenBrightness
                                        ?: -1f
                                    if (current in 0f..1f) current else 0.5f
                                }
                                PlayerGestures.Zone.VOLUME -> {
                                    val audio = context.getSystemService(
                                        Context.AUDIO_SERVICE
                                    ) as? AudioManager
                                    val max = audio?.getStreamMaxVolume(
                                        AudioManager.STREAM_MUSIC
                                    ) ?: 1
                                    val vol = audio?.getStreamVolume(
                                        AudioManager.STREAM_MUSIC
                                    ) ?: 0
                                    if (max > 0) vol.toFloat() / max else 0f
                                }
                                PlayerGestures.Zone.LIST -> 0f
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            totalDy += dragAmount
                            totalDx += change.position.x -
                                change.previousPosition.x
                            val level = PlayerGestures.levelAfterDrag(
                                startLevel, totalDy,
                                size.height.toFloat()
                            )
                            when (zone) {
                                PlayerGestures.Zone.BRIGHTNESS -> {
                                    activity?.window?.let { window ->
                                        val attrs = window.attributes
                                        attrs.screenBrightness =
                                            level.coerceIn(0.01f, 1f)
                                        window.attributes = attrs
                                    }
                                    gestureFeedback =
                                        "Brightness ${(level * 100).toInt()}%"
                                    gestureFeedbackTick++
                                }
                                PlayerGestures.Zone.VOLUME -> {
                                    val audio = context.getSystemService(
                                        Context.AUDIO_SERVICE
                                    ) as? AudioManager
                                    if (audio != null) {
                                        val max = audio.getStreamMaxVolume(
                                            AudioManager.STREAM_MUSIC
                                        )
                                        audio.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            kotlin.math.round(level * max)
                                                .toInt().coerceIn(0, max),
                                            0
                                        )
                                    }
                                    gestureFeedback =
                                        "Volume ${(level * 100).toInt()}%"
                                    gestureFeedbackTick++
                                }
                                PlayerGestures.Zone.LIST -> Unit
                            }
                        },
                        onDragEnd = {
                            if (zone == PlayerGestures.Zone.LIST &&
                                PlayerGestures.swipeAction(
                                    totalDx, totalDy, 120f
                                ) == PlayerGestures.Swipe.UP_NEXT
                            ) {
                                showQueue = true
                            }
                        }
                    )
                }
        )

        // Status-bar scrim (V1.5.6): always present, even with
        // controls hidden, so the forced white status icons stay
        // readable over bright video/artwork. Height is exactly
        // the status-bar inset (background before padding).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .statusBarsPadding()
        )

        // ---- Double-tap seek overlay: accumulating total on
        // the tapped half. No pointer input, so it never
        // blocks the gesture layer or the controls. ----
        seekFeedback?.let { (direction, totalSeconds) ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = if (direction < 0) {
                    Alignment.CenterStart
                } else {
                    Alignment.CenterEnd
                }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .padding(horizontal = 48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Icon(
                        if (direction < 0) {
                            Icons.Filled.FastRewind
                        } else {
                            Icons.Filled.FastForward
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        if (direction < 0) {
                            "-${totalSeconds}s"
                        } else {
                            "+${totalSeconds}s"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                }
            }
        }

        // V1.5.34 brightness/volume feedback pill (top centre,
        // never blocks touches).
        gestureFeedback?.let { label ->
            Box(
                modifier = Modifier.fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 56.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Icon(
                        if (label.startsWith("Brightness"))
                            Icons.Filled.Brightness6
                        else Icons.Filled.VolumeUp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }
            }
        }

        // ---- Controls overlay (the only transport) ----
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top row (V1.5.35): back left; Share and Cast
                // icons top-right (Info removed V1.5.34, Playlist
                // hidden V1.5.35 — middle swipe opens the list).
                // Inset below the status bar, audio + video.
                // Vault never shares/casts.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (!vaultMode) IconButton(onClick = {
                        try {
                            val uri = androidx.core.content.FileProvider
                                .getUriForFile(
                                    context,
                                    context.packageName + ".fileprovider",
                                    currentFile
                                )
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = if (isVideo) "video/*" else "audio/*"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(
                                Intent.createChooser(intent, "Share")
                            )
                        } catch (_: Exception) {
                            onToast("Share failed")
                        }
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = "Share", tint = Color.White)
                    }
                    if (!vaultMode) IconButton(onClick = {
                        castSheet = true
                        castSearching = true; castDevices = emptyList()
                        castStatus = DlnaCast.active?.let {
                            "Casting to ${it.name}"
                        }
                        scope.launch {
                            val found = withContext(Dispatchers.IO) {
                                DlnaCast.discover(context)
                            }
                            castDevices = found; castSearching = false
                            if (found.isEmpty() && DlnaCast.active == null) {
                                castStatus =
                                    "No DLNA TV found on this Wi-Fi"
                            }
                        }
                    }) {
                        Icon(
                            Icons.Filled.Cast, contentDescription = "Cast",
                            tint = if (DlnaCast.active != null)
                                MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Bottom block: error, title/artist, seek, transport.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.35f),
                                    Color.Black.copy(alpha = 0.85f)
                                )
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    // Genuine file-missing/read failure only
                    // (V1.5.8). No decoder overlay exists.
                    fileError?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // Filename/title: max 2 lines, ellipsis,
                    // inside the bottom block's own scrim so it
                    // never overlaps the video/seek/transport.
                    Text(
                        trackTitle ?: currentFile.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        listOfNotNull(
                            trackArtist,
                            "Track ${currentIndex + 1} of ${effectiveQueue.size}"
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Slider(
                        // V1.5.37: fraction, not raw ms as
                        // Float (precision loss on long media
                        // made the thumb/labels disagree).
                        value = seekLabels.fraction,
                        onValueChange = { value ->
                            scrubbing = true
                            scrubPositionMs =
                                SeekbarTime.positionForFraction(
                                    value, durationMs
                                )
                        },
                        onValueChangeFinished = {
                            player.seekTo(scrubPositionMs)
                            positionMs = scrubPositionMs
                            scrubbing = false
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                        ),
                        // V1.5.6: Material3's default slider thumb
                        // is a narrow vertical bar (looked broken
                        // in Hizvoice's screenshot) — normal round
                        // thumb, scrub behaviour unchanged.
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .shadow(3.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .border(
                                        1.dp,
                                        Color.Black.copy(alpha = 0.35f),
                                        CircleShape
                                    )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            seekLabels.current,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            seekLabels.remaining,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.75f)
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            seekLabels.total,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }

                    // Transport (V1.5.32): raised, pill
                    // background fully transparent — buttons
                    // only, clear gap above Delete row.
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .offset(y = (-14).dp)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        // V1.5.34 Fullscreen on the player,
                        // before Shuffle (Hizvoice); out of sheet.
                        IconButton(
                            onClick = { fullscreen = !fullscreen },
                            enabled = isVideo
                        ) {
                            Icon(
                                Icons.Filled.Fullscreen,
                                contentDescription = "Fullscreen",
                                tint = if (!isVideo)
                                    Color.White.copy(alpha = 0.25f)
                                else if (fullscreen)
                                    MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.75f),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        IconButton(onClick = {
                            shuffle = !shuffle
                            player.shuffleModeEnabled = shuffle
                        }) {
                            Icon(
                                Icons.Filled.Shuffle,
                                contentDescription =
                                    if (shuffle) "Shuffle on" else "Shuffle off",
                                tint = if (shuffle) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.White.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        IconButton(onClick = { previous() }) {
                            Icon(
                                Icons.Filled.SkipPrevious,
                                contentDescription = "Previous",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                when {
                                    player.isPlaying -> player.pause()
                                    // After a stall the player sits
                                    // stalled: Play recreates the
                                    // decoder in the service
                                    // the same item at its position.
                                    // No stop+seek (V1.5.7 regression).
                                    player.playerError != null -> {
                                        fileError = null
                                        player.prepare()
                                        player.play()
                                    }
                                    else -> player.play()
                                }
                            },
                            modifier = Modifier.size(72.dp)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(56.dp)
                            )
                        }
                        IconButton(onClick = { next() }) {
                            Icon(
                                Icons.Filled.SkipNext,
                                contentDescription = "Next",
                                tint = Color.White,
                                modifier = Modifier.size(40.dp)
                            )
                        }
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
                                tint = if (repeatMode == Player.REPEAT_MODE_OFF) {
                                    Color.White.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        // V1.5.35 Snapshot on the player, after
                        // Repeat, bigger (32dp — the camera glyph
                        // read tiny beside Repeat at 26dp).
                        IconButton(
                            onClick = { snapshotCurrent() },
                            enabled = isVideo
                        ) {
                            Icon(
                                Icons.Filled.CameraAlt,
                                contentDescription = "Snapshot",
                                tint = if (isVideo)
                                    Color.White.copy(alpha = 0.75f)
                                else Color.White.copy(alpha = 0.25f),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    // Bottom row (V1.5.11): Vault bottom-left,
                    // Restore/Undo small icon left beside it,
                    // Delete bottom-CENTER in this row (moved
                    // down from under the transport — the old
                    // Delete pill sat right below pause and
                    // Hizvoice deleted files aiming for pause),
                    // bookmark/queue/⋮ bottom-right.
                    Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // V1.5.5 Vault, bottom-left (same spot in
                        // the photo viewer): move current track
                        // to the Vault, next track plays, Undo
                        // restores. In vault playback it is a
                        // static Vault marker instead.
                        if (vaultMode) {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = "Vault",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(
                                    "Vault",
                                    style = MaterialTheme
                                        .typography.labelMedium,
                                    color = Color.White
                                )
                            }
                        } else {
                            IconButton(onClick = { vaultCurrent() }) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = "Move to Vault",
                                    tint = Color.White
                                )
                            }
                        }
                        // Restore/Undo (V1.5.11): small round
                        // icon on the LEFT of the icon row,
                        // beside the Vault lock. Message lives
                        // in the content description.
                        if (undoAvailable) {
                            IconButton(
                                onClick = onUndo,
                                modifier = Modifier
                                    .size(40.dp)
                                    .shadow(4.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(
                                        MaterialTheme.colorScheme
                                            .surfaceContainerHigh
                                            .copy(alpha = 0.95f)
                                    )
                            ) {
                                Icon(
                                    Icons.Filled.Undo,
                                    contentDescription = undoDescription,
                                    tint = MaterialTheme.colorScheme
                                        .onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            bookmarkFeedback ?: "",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        if (!vaultMode) IconButton(onClick = {
                            bookmarked = Settings.toggleBookmark(
                                context, currentFile.absolutePath
                            )
                            bookmarkFeedback =
                                if (bookmarked) "Bookmarked" else "Bookmark removed"
                        }) {
                            Icon(
                                if (bookmarked) {
                                    Icons.Filled.Bookmark
                                } else {
                                    Icons.Filled.BookmarkBorder
                                },
                                contentDescription =
                                    if (bookmarked) "Remove bookmark" else "Bookmark",
                                tint = Color.White
                            )
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = "Player options",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                    // Delete (V1.5.11): bottom-center of the
                    // icon row, well below pause — no confirm,
                    // straight to Recycle Bin, Restore/Undo
                    // small icon on the left. Hidden in the
                    // Vault (temp file is not the vault item).
                    if (!vaultMode) {
                        IconButton(
                            onClick = { deleteCurrent() },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(48.dp)
                                .shadow(4.dp, CircleShape)
                                .clip(CircleShape)
                                .background(
                                    MaterialTheme.colorScheme
                                        .errorContainer
                                )
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme
                                    .onErrorContainer
                            )
                        }
                    }
                    }
                }
            }
        }
    }


    // ---- V1.5.32 player options sheet ----
    // Circle icons with feature name below, Aspect ratio +
    // Speed sliders. Info/Share/Playlist/Cast live top-right
    // on the player; Playback mode stays on the player only
    // (shuffle/repeat), no duplicate in this menu.
    if (menuExpanded) {
        ModalBottomSheet(
            onDismissRequest = { menuExpanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = 28.dp, topEnd = 28.dp
            ),
            containerColor = Color(0xFF1C1C1E),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp)
            ) {
                @Composable
                fun GridItem(
                    icon: ImageVector, label: String,
                    enabled: Boolean = true, active: Boolean = false,
                    onClick: () -> Unit
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = enabled) { onClick() }
                            .padding(vertical = 6.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(
                                        alpha = if (enabled) 0.12f else 0.05f
                                    )
                                )
                        ) {
                            Icon(
                                icon, contentDescription = label,
                                tint = Color.White.copy(
                                    alpha = if (enabled) 1f else 0.35f
                                ),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(
                                alpha = if (enabled) 1f else 0.35f
                            ),
                            maxLines = 2,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
                // Circle icons, name below (Hizvoice).
                // V1.5.34 even grid: fixed 4 columns, every
                // cell the same width, same space both sides
                // (was FlowRow left-packed, big empty right).
                // Fullscreen/Snapshot moved to the player,
                // Sleep timer removed, Stop timer is a
                // visible slider below (no tap to reveal).
                val gridItems = mutableListOf<@Composable () -> Unit>()
                gridItems += {
                    GridItem(Icons.Filled.Subtitles, "Subtitles") {
                        menuExpanded = false; vlcTick++; vlcSheet = "Subtitles"
                    }
                }
                gridItems += {
                    GridItem(Icons.Filled.Audiotrack, "Audio track") {
                        menuExpanded = false; vlcTick++; vlcSheet = "Audio track"
                    }
                }
                gridItems += {
                    GridItem(
                        Icons.Filled.Headphones, "Background playback",
                        enabled = !vaultMode, active = backgroundPlay
                    ) {
                        backgroundPlay = !backgroundPlay
                        Settings.setBackgroundPlay(context, backgroundPlay)
                    }
                }
                gridItems += {
                    GridItem(
                        Icons.Filled.PictureInPictureAlt, "Floating",
                        enabled = isVideo && !vaultMode
                    ) {
                        menuExpanded = false
                        try {
                            activity?.enterPictureInPictureMode(
                                PictureInPictureParams.Builder()
                                    .setAspectRatio(Rational(16, 9)).build()
                            )
                        } catch (_: Exception) { }
                    }
                }
                if (!vaultMode) gridItems += {
                    GridItem(
                        Icons.Filled.PictureInPictureAlt,
                        "Auto floating video",
                        enabled = isVideo, active = autoPip
                    ) {
                        autoPip = !autoPip
                        Settings.setAutoPip(context, autoPip)
                    }
                }
                gridItems += {
                    GridItem(
                        Icons.Filled.Subtitles, "Load subtitle file",
                        enabled = isVideo
                    ) {
                        menuExpanded = false
                        subtitleLauncher.launch(arrayOf("*/*"))
                    }
                }
                gridItems += {
                    GridItem(Icons.Filled.Tune, "Audio / subtitle delay") {
                        menuExpanded = false; vlcTick++
                        vlcSheet = "Audio / subtitle delay"
                    }
                }
                gridItems += {
                    GridItem(Icons.Filled.GraphicEq, "Equalizer") {
                        menuExpanded = false; vlcTick++
                        vlcSheet = "Equalizer"
                    }
                }
                if (!vaultMode) gridItems += {
                    GridItem(
                        Icons.Filled.History, "Resume position",
                        active = resumePosition
                    ) {
                        resumePosition = !resumePosition
                        Settings.setResumePosition(context, resumePosition)
                    }
                }
                gridItems.chunked(4).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowItems.forEach { item ->
                            Box(modifier = Modifier.weight(1f)) { item() }
                        }
                        repeat(4 - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                // Aspect ratio bar (replaces Volume).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.AspectRatio,
                        contentDescription = "Aspect ratio",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Aspect ratio: " +
                            aspectModes[aspectIndex.toInt()
                                .coerceIn(0, aspectModes.lastIndex)],
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                }
                Slider(
                    value = aspectIndex,
                    onValueChange = { v ->
                        val idx = kotlin.math.round(v).toInt()
                            .coerceIn(0, aspectModes.lastIndex)
                        aspectIndex = idx.toFloat()
                        PlaybackService.vlc()
                            ?.setVideoScaleMode(aspectModes[idx])
                    },
                    valueRange = 0f..aspectModes.lastIndex.toFloat(),
                    steps = aspectModes.size - 2,
                    enabled = isVideo,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF2E8CFF),
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )
                // V1.5.33: name under every aspect stop,
                // selected one highlighted; tap a name too.
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        "Best fit", "Fit", "Fill", "16:9",
                        "4:3", "16:10", "Original"
                    ).forEachIndexed { idx, name ->
                        val selected = aspectIndex.toInt() == idx
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Color(0xFF2E8CFF)
                                else Color.White.copy(alpha = 0.55f),
                            fontWeight = if (selected)
                                androidx.compose.ui.text.font.FontWeight.Bold
                                else null,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.weight(1f)
                                .clickable(enabled = isVideo) {
                                    aspectIndex = idx.toFloat()
                                    PlaybackService.vlc()
                                        ?.setVideoScaleMode(aspectModes[idx])
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                // Speed bar (replaces Brightness).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Speed,
                        contentDescription = "Speed",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Speed: ${"%.2f".format(speedLevel)
                            .trimEnd('0').trimEnd('.')}x",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                }
                Slider(
                    value = speedPresets.indexOfFirst {
                        kotlin.math.abs(it - speedLevel) < 0.01f
                    }.takeIf { it >= 0 }?.toFloat()
                        ?: speedPresets.indices.minByOrNull {
                            kotlin.math.abs(speedPresets[it] - speedLevel)
                        }?.toFloat() ?: 3f,
                    onValueChange = { v ->
                        val idx = kotlin.math.round(v).toInt()
                            .coerceIn(0, speedPresets.lastIndex)
                        speedLevel = speedPresets[idx]
                        PlaybackService.vlc()?.setSpeed(speedLevel)
                    },
                    valueRange = 0f..speedPresets.lastIndex.toFloat(),
                    steps = speedPresets.size - 2,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF2E8CFF),
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )
                // V1.5.33: default speeds named under the bar
                // (0.5x, 1x, 1.5x...), selected highlighted.
                Row(modifier = Modifier.fillMaxWidth()) {
                    speedPresets.forEachIndexed { idx, rate ->
                        val selected =
                            kotlin.math.abs(rate - speedLevel) < 0.01f
                        Text(
                            if (rate == 1f) "1x"
                            else "${"%.2f".format(rate)
                                .trimEnd('0').trimEnd('.')}x",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Color(0xFF2E8CFF)
                                else Color.White.copy(alpha = 0.55f),
                            fontWeight = if (selected)
                                androidx.compose.ui.text.font.FontWeight.Bold
                                else null,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.weight(1f)
                                .clickable {
                                    speedLevel = rate
                                    PlaybackService.vlc()?.setSpeed(rate)
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                // V1.5.34 Stop timer slider visible here like
                // Aspect/Speed (Hizvoice) — no tap to reveal.
                // Sleep timer removed (same job). Full stop
                // after the chosen minutes; end-of-track stop
                // is the pill under it.
                var stopMinutes by remember {
                    mutableFloatStateOf(
                        (PlaybackService.vlc()
                            ?.stopAfterRemainingMinutes() ?: 0).toFloat()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Timer,
                        contentDescription = "Stop timer",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (stopMinutes <= 0f) "Stop timer: Off"
                        else "Stop timer: ${stopMinutes.toInt()} min",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                }
                Slider(
                    value = stopMinutes,
                    onValueChange = { v ->
                        stopMinutes =
                            (kotlin.math.round(v / 5f) * 5)
                                .toFloat().coerceIn(0f, 120f)
                    },
                    onValueChangeFinished = {
                        val m = stopMinutes.toInt()
                        PlaybackService.vlc()?.setStopAfterTimer(m)
                        onToast(
                            if (m == 0) "Stop timer off"
                            else "Stop timer: $m min"
                        )
                    },
                    valueRange = 0f..120f,
                    steps = 23,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF2E8CFF),
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf(0, 30, 60, 90, 120).forEach { m ->
                        val selected = stopMinutes.toInt() == m
                        Text(
                            if (m == 0) "Off" else "${m}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Color(0xFF2E8CFF)
                                else Color.White.copy(alpha = 0.55f),
                            fontWeight = if (selected)
                                androidx.compose.ui.text.font.FontWeight.Bold
                                else null,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.weight(1f)
                                .clickable {
                                    stopMinutes = m.toFloat()
                                    PlaybackService.vlc()
                                        ?.setStopAfterTimer(m)
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (!continuePlay)
                                MaterialTheme.colorScheme.primary
                            else Color.White.copy(alpha = 0.12f)
                        )
                        .clickable {
                            continuePlay = !continuePlay
                            Settings.setContinuePlay(context, continuePlay)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        "Stop at end of this track",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (!continuePlay) Icon(
                        Icons.Filled.Check,
                        contentDescription = "Selected",
                        tint = Color.White
                    )
                }
            }
        }
    }

    // ---- V1.5.31 Cast sheet (DLNA TVs on same Wi-Fi) ----
    if (castSheet) {
        ModalBottomSheet(
            onDismissRequest = { castSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = 28.dp, topEnd = 28.dp
            ),
            containerColor = Color(0xFF1C1C1E),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text("Cast to TV", style = MaterialTheme.typography.titleLarge)
                Text(
                    "DLNA smart TVs on this Wi-Fi. Chromecast not supported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(14.dp))
                if (castSearching) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp), color = Color.White
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Searching TVs\u2026")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
                castStatus?.let {
                    Text(it, color = Color.White.copy(alpha = 0.85f))
                    Spacer(modifier = Modifier.height(12.dp))
                }
                castDevices.forEach { device ->
                    PillButton(
                        label = device.name,
                        filled = DlnaCast.active?.controlUrl == device.controlUrl,
                        onClick = {
                            castStatus = "Connecting to ${device.name}\u2026"
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    DlnaCast.castTo(device, currentFile)
                                }
                                castStatus = if (ok) {
                                    player.pause()
                                    "Casting ${currentFile.name} to ${device.name}"
                                } else "Cast failed \u2014 TV refused or format unsupported"
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                if (DlnaCast.active != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PillButton(label = "Pause TV", onClick = {
                            scope.launch(Dispatchers.IO) { DlnaCast.pause() }
                        })
                        PillButton(label = "Play TV", onClick = {
                            scope.launch(Dispatchers.IO) { DlnaCast.resume() }
                        })
                        PillButton(label = "Stop cast", filled = true, onClick = {
                            scope.launch(Dispatchers.IO) { DlnaCast.stop() }
                            castStatus = "Cast stopped"
                        })
                    }
                }
            }
        }
    }

    // ---- V1.5.20 LibVLC wired-feature sheet ----
    vlcSheet?.let { sheetName ->
        val vlc = PlaybackService.vlc()
        ModalBottomSheet(
            onDismissRequest = { vlcSheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(
                topStart = 28.dp, topEnd = 28.dp
            ),
            // V1.5.35: Files dark player background (was the
            // light theme surface — white board in light mode,
            // Hizvoice Equalizer screenshot). Every vlcSheet
            // surface (Equalizer/Speed/tracks/delay) shares it.
            containerColor = Color(0xFF1C1C1E),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text("$sheetName", style = MaterialTheme.typography.titleMedium)
                if (vlcTick < 0) Text("") // state read: refresh sheet
                Spacer(modifier = Modifier.height(12.dp))
                if (vlc == null) {
                    Text("Player not ready yet.")
                } else when (sheetName) {
                    "Speed" -> {
                        listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f)
                            .forEach { rate ->
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            vlc.setSpeed(rate); vlcTick++
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (rate == 1f) "Normal (1x)" else "${rate}x",
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (vlc.speed() == rate) Icon(
                                        Icons.Filled.Check, contentDescription = "Selected"
                                    )
                                }
                            }
                    }
                    "Audio track" -> {
                        val tracks = vlc.audioTracks()
                        if (tracks.isEmpty()) Text("No audio tracks reported yet — play first.")
                        tracks.forEach { track ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        vlc.setAudioTrack(track.id); vlcTick++
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(track.name, modifier = Modifier.weight(1f))
                                if (vlc.currentAudioTrack() == track.id) Icon(
                                    Icons.Filled.Check, contentDescription = "Selected"
                                )
                            }
                        }
                    }
                    "Subtitles" -> {
                        val tracks = vlc.subtitleTracks()
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { vlc.setSubtitleTrack(-1); vlcTick++ }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Off", modifier = Modifier.weight(1f))
                            if (vlc.currentSubtitleTrack() == -1) Icon(
                                Icons.Filled.Check, contentDescription = "Selected"
                            )
                        }
                        if (tracks.isEmpty()) Text("No subtitle tracks in this file. Use Load subtitle file in the menu.")
                        tracks.forEach { track ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        vlc.setSubtitleTrack(track.id); vlcTick++
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(track.name, modifier = Modifier.weight(1f))
                                if (vlc.currentSubtitleTrack() == track.id) Icon(
                                    Icons.Filled.Check, contentDescription = "Selected"
                                )
                            }
                        }
                    }
                    "Equalizer" -> {
                        // V1.5.35: presets as pills on the dark
                        // sheet (Hizvoice), selected filled.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PillButton(
                                label = "Off",
                                filled = vlc.equalizerPresetIndex() == -1,
                                onClick = {
                                    vlc.applyEqualizerPreset(-1); vlcTick++
                                }
                            )
                            vlc.equalizerPresets().forEachIndexed { index, name ->
                                PillButton(
                                    label = name,
                                    filled = vlc.equalizerPresetIndex() == index,
                                    onClick = {
                                        vlc.applyEqualizerPreset(index); vlcTick++
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Preamp ${"%.0f".format(vlc.equalizerPreAmp())} dB",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = vlc.equalizerPreAmp(),
                            onValueChange = { vlc.setEqualizerPreAmp(it); vlcTick++ },
                            valueRange = -12f..12f
                        )
                        vlc.equalizerBands().forEachIndexed { band, (freq, amp) ->
                            val label = if (freq >= 1000f) {
                                "${"%.1f".format(freq / 1000f)} kHz"
                            } else "${freq.toInt()} Hz"
                            Text(
                                "$label  ${"%.0f".format(amp)} dB",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Slider(
                                value = amp,
                                onValueChange = {
                                    vlc.setEqualizerBand(band, it); vlcTick++
                                },
                                valueRange = -12f..12f
                            )
                        }
                    }
                    "Aspect ratio" -> {
                        listOf(
                            "Best fit", "Fit screen", "Fill",
                            "16:9", "4:3", "16:10", "Original"
                        ).forEach { mode ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        vlc.setVideoScaleMode(mode)
                                        vlcSheet = null
                                        onToast("Aspect: $mode")
                                    }
                                    .padding(vertical = 10.dp)
                            ) { Text(mode) }
                        }
                    }
                    "Audio / subtitle delay" -> {
                        Text("Audio delay: ${vlc.audioDelayMs()} ms")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = {
                                vlc.setAudioDelayMs(vlc.audioDelayMs() - 50); vlcTick++
                            }) { Text("-50 ms") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                vlc.setAudioDelayMs(0); vlcTick++
                            }) { Text("Reset") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                vlc.setAudioDelayMs(vlc.audioDelayMs() + 50); vlcTick++
                            }) { Text("+50 ms") }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Subtitle delay: ${vlc.subtitleDelayMs()} ms")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = {
                                vlc.setSubtitleDelayMs(vlc.subtitleDelayMs() - 50); vlcTick++
                            }) { Text("-50 ms") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                vlc.setSubtitleDelayMs(0); vlcTick++
                            }) { Text("Reset") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                vlc.setSubtitleDelayMs(vlc.subtitleDelayMs() + 50); vlcTick++
                            }) { Text("+50 ms") }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    // ---- Up next bottom sheet (swipe up / middle swipe /
    // queue button). V1.5.34: each track its own pill on
    // the dark sheet — no white board rows (Hizvoice).
    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = Color(0xFF1C1C1E),
            contentColor = Color.White
        ) {
            Text(
                "Up next",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            if (upNextIndices.isEmpty()) {
                Text(
                    "Nothing after this track.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 480.dp)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(upNextIndices) { index ->
                        val file = effectiveQueue[index]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable {
                                    jumpTo(index)
                                    showQueue = false
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(30.dp)
                                    .clip(CircleShape)
                                    .background(
                                        MaterialTheme.colorScheme.primary
                                    )
                            ) {
                                Text(
                                    "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val durationText = durations[file.absolutePath]
                                ?.takeIf { it > 0 }
                                ?.let { formatTime(it) }
                            if (durationText != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    durationText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.65f)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
