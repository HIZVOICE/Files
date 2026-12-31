package com.hizvoice.filemanger

import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hizvoice.filemanger.crash.CrashLogger
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.media.PlaybackService
import com.hizvoice.filemanger.system.HomeShortcuts
import com.hizvoice.filemanger.ui.FilesApp
import com.hizvoice.filemanger.ui.theme.FilesTheme
import com.hizvoice.filemanger.ui.theme.SystemBarOverride
import com.hizvoice.filemanger.ui.components.PredictiveBackState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.activity.BackEventCompat
import androidx.compose.ui.graphics.Color

class MainActivity : FragmentActivity() {
    // TASK-C: home-screen shortcut target path (folder -> browse,
    // file -> location). Nonce forces FilesApp to re-handle repeat
    // taps of the same shortcut while the app is already open.
    private var openPathRequest by mutableStateOf<Pair<String, Long>?>(null)
    // V1.5.12: media-notification tap (PlaybackService
    // ACTION_OPEN_PLAYER). Nonce forces FilesApp to re-handle
    // repeat taps while the app is already open.
    private var openPlayerRequest by mutableStateOf<Long?>(null)
    private var openDownloadsRequest by mutableStateOf<Long?>(null)
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val url = com.hizvoice.filemanger.download.LinkExtractor.firstUrl(text) ?: return
        getSharedPreferences("files_downloads", MODE_PRIVATE).edit().putString("pending_url", url).apply()
        openDownloadsRequest = System.nanoTime()
    }

    private fun handleOpenPlayerIntent(intent: Intent?) {
        if (intent?.action == PlaybackService.ACTION_OPEN_PLAYER ||
            intent?.getBooleanExtra(
                PlaybackService.EXTRA_OPEN_PLAYER, false
            ) == true
        ) {
            openPlayerRequest = System.nanoTime()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenPlayerIntent(intent); handleShareIntent(intent)
        HomeShortcuts.pathFromIntent(intent)?.let { path ->
            openPathRequest = path to System.nanoTime()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // V1.4.0: first thing, so even a crash during startup or
        // first composition leaves a log in Download. Install is
        // internally guarded and cannot break startup.
        CrashLogger.install(this)
        com.hizvoice.filemanger.archive.SevenZipNative.nativeDir =
            applicationInfo.nativeLibraryDir
        com.hizvoice.filemanger.heavy.KitchenNative.nativeDir =
            applicationInfo.nativeLibraryDir
        Settings.migrateV1520(this)
        super.onCreate(savedInstanceState)
        handleOpenPlayerIntent(intent); handleShareIntent(intent)
        HomeShortcuts.pathFromIntent(intent)?.let { path ->
            openPathRequest = path to System.nanoTime()
        }
        enableEdgeToEdge()
        setContent {
            // V0.1.4: theme state lives here so Settings changes apply
            // app-wide immediately (state -> FilesTheme recomposes).
            var themeMode by remember { mutableStateOf(Settings.themeMode(this)) }
            var dynamicColor by remember { mutableStateOf(Settings.dynamicColor(this)) }
            var reduceEffects by remember { mutableStateOf(Settings.reduceEffects(this)) }
            FilesTheme(themeMode = themeMode, dynamicColor = dynamicColor, reduceEffects = reduceEffects) {
                // V1.5.30 global STATUS-bar inset (Hizvoice video:
                // status text/icons overlapped the app title,
                // worst on the black Terminal + Dev screens).
                // Root cause: only navigationBarsPadding was
                // applied at the root; custom headers (Browse,
                // Recent, Clean, Terminal, Dev, Settings, dual
                // pane, Vault, player) have no TopAppBar to eat
                // the status inset, so they drew under the bar.
                // One root statusBarsPadding lifts EVERY surface
                // in the single activity; it consumes the inset,
                // so TopAppBar screens do not double-pad, and
                // the background still paints behind the bar.
                // V1.2.0 global nav-bar insets (Hizvoice: gesture bar
                // overlapped bottom pills EVERYWHERE — image viewer,
                // PDF, editor, hex, archive, player, Trash...).
                // One root inset lifts every screen's bottom bar,
                // pills and FAB above the system navigation bar;
                // per-screen navigationBarsPadding was removed to
                // avoid double insets.
                // V1.5.35 predictive back: root follows the
                // system edge gesture (progress from
                // FilesBackHandler) — slide toward the swipe
                // edge, slight scale, rounded corners; commit
                // fires the back action, cancel settles back.
                val predictiveProgress = PredictiveBackState.progress
                val predictiveEdge = PredictiveBackState.swipeEdge
                Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = predictiveProgress
                            val dir = if (predictiveEdge ==
                                BackEventCompat.EDGE_LEFT) 1f else -1f
                            translationX = dir * p * 140.dp.toPx()
                            val scale = 1f - 0.06f * p
                            scaleX = scale
                            scaleY = scale
                            shadowElevation = 24f * p
                            shape = RoundedCornerShape((24 * p).dp)
                            clip = p > 0f
                        }
                        .background(
                            if (SystemBarOverride.darkSurfaceActive) Color.Black
                            else MaterialTheme.colorScheme.background
                        )
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                FilesApp(
                    openPathRequest = openPathRequest,
                    onOpenPathConsumed = { openPathRequest = null },
                    openPlayerRequest = openPlayerRequest,
                    onOpenPlayerConsumed = { openPlayerRequest = null },
                    openDownloadsRequest = openDownloadsRequest,
                    onOpenDownloadsConsumed = { openDownloadsRequest = null },
                    themeMode = themeMode,
                    dynamicColor = dynamicColor,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        Settings.setThemeMode(this@MainActivity, mode)
                    },
                    onDynamicColorChange = { enabled ->
                        dynamicColor = enabled
                        Settings.setDynamicColor(this@MainActivity, enabled)
                    },
                    reduceEffects = reduceEffects,
                    onReduceEffectsChange = { enabled ->
                        reduceEffects = enabled
                        Settings.setReduceEffects(this@MainActivity, enabled)
                    }
                )
                }
            }
        }
    }
}
