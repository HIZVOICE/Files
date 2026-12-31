package com.hizvoice.filemanger.ui

import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.media.PlaybackService
import com.hizvoice.filemanger.data.ThemeMode
import com.hizvoice.filemanger.ui.theme.LocalGlassStyle
import com.hizvoice.filemanger.ui.theme.glassEdge
import com.hizvoice.filemanger.ui.theme.glassContainerColor
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.ui.browse.BrowseScreen
import com.hizvoice.filemanger.ui.browse.OpenHandlers
import com.hizvoice.filemanger.ui.browse.RecentScreen
import com.hizvoice.filemanger.ui.archive.ArchiveScreen
import com.hizvoice.filemanger.ui.install.SplitInstallScreen
import com.hizvoice.filemanger.ui.player.PlayerScreen
import com.hizvoice.filemanger.ui.reader.PdfReaderScreen
import com.hizvoice.filemanger.ui.rom.PayloadScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.hizvoice.filemanger.ui.clean.CleanScreen
import com.hizvoice.filemanger.network.SavedConnection
import com.hizvoice.filemanger.ui.network.NetworkScreen
import com.hizvoice.filemanger.ui.network.RemoteBrowserScreen
import com.hizvoice.filemanger.data.LeftTab
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.UpdateChecker
import com.hizvoice.filemanger.heavy.VaultMoveOutcome
import com.hizvoice.filemanger.root.RootShell
import com.hizvoice.filemanger.ui.editor.CodeEditorScreen
import com.hizvoice.filemanger.ui.editor.DiffScreen
import com.hizvoice.filemanger.ui.editor.HexEditorScreen
import com.hizvoice.filemanger.ui.editor.StructuredViewerScreen
import com.hizvoice.filemanger.ui.settings.SettingsScreen
import com.hizvoice.filemanger.ui.components.GlobalProgressCircle
import java.io.File

private enum class Tab(val label: String, val icon: ImageVector) {
    // V1.5.15 (Hizvoice): bar order Recent | Browse | Clean,
    // with Root/Dev after when enabled. Enum order IS bar
    // order (SlimTabBar iterates values()). The start/default
    // tab stays BROWSE (categories) — see the tab state below,
    // deliberately plain remember so a process restart lands
    // on Browse again.
    RECENT("Recent", Icons.Filled.Schedule),
    CMD("Terminal", Icons.Filled.Terminal),
    DUAL("Dual", Icons.Filled.SwapHoriz),
    BROWSE("Browse", Icons.Filled.Folder),
    CLEAN("Clean", Icons.Filled.CleaningServices),
    // V1.5.1: Root joins the bottom bar only while root mode is
    // on (Settings.rootEnabled); content is BrowseScreen rooted
    // at "/". TOOLS keeps its internal name; the label is Dev.
    ROOT("Root", Icons.Filled.AdminPanelSettings),
    TOOLS("Dev", Icons.Filled.Build)
}

/**
 * Root Compose UI: Recent / Browse / Clean bottom tabs
 * (V1.5.15 order; Browse is the start tab).
 * V0.1.6:
 * - No welcome/onboarding screen. On the very first launch only, missing
 *   All Files Access goes straight to the system settings page
 *   (Files-by-Google style); later launches never auto-prompt — Browse
 *   shows a quiet grant card instead.
 * - Recent is its own tab (was a section on Browse home).
 * - Slimmer custom bottom bar: 56dp content (28dp indicator pill +
 *   20dp icon + labelSmall) with navigation-bar insets applied as
 *   padding, so nothing clips (the V0.1.1 forced-56dp NavigationBar
 *   clipped because the stock item needs ~64dp; this bar's math fits:
 *   6 + 28 + 2 + 14 + 6 = 56). Auto-hide on scroll retained.
 * - Back on Recent/Clean returns to Browse; Browse home exits.
 * Theme state is owned by MainActivity.
 */
@Composable
fun FilesApp(
    // TASK-C: home-screen shortcut request (path to nonce).
    openPathRequest: Pair<String, Long>? = null,
    onOpenPathConsumed: () -> Unit = {},
    // V1.5.12: media-notification tap nonce (see MainActivity).
    openPlayerRequest: Long? = null,
    onOpenPlayerConsumed: () -> Unit = {},
    openDownloadsRequest: Long? = null,
    onOpenDownloadsConsumed: () -> Unit = {},
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onDynamicColorChange: (Boolean) -> Unit = {},
    reduceEffects: Boolean = false,
    onReduceEffectsChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current

    // First launch only: straight to the All Files Access system page
    // when access is missing. Marked done before launching so a decline
    // never re-prompts on later launches.
    LaunchedEffect(Unit) {
        if (!Permissions.isFirstLaunchDone(context)) {
            Permissions.setFirstLaunchDone(context)
            if (!Permissions.hasAllFilesAccess()) {
                context.startActivity(Permissions.allFilesAccessIntent(context))
            }
        }
    }

    // V1.5.29: Recycle Bin retention (7/15/30, default 15).
    // First start after update keeps existing items (grace —
    // countdown recomputes, nothing purged that launch); from
    // the next start auto-purge respects the chosen days.
    LaunchedEffect(Unit) {
        TrashRepository.configureRetention(Settings.trashRetentionDays(context))
        val grace = Settings.consumeTrashMigrationGrace(context)
        if (!grace) withContext(Dispatchers.IO) { TrashRepository.purgeExpired() }
    }

    // V1.5.0: root mode ON = all partitions RW, no remount
    // dialog. This effect sits above every early-return screen
    // so it survives navigation; it fires when the pref is seen
    // ON at launch and again when Settings closes after root
    // was enabled there (the pref re-reads on that recompose).
    // RootShell claims the attempt atomically — once per root
    // enable/session, background IO, never retried — and only
    // a refusal summary comes back, shown once here. Success
    // and already-RW are silent.
    val appSnackbarHostState = remember { SnackbarHostState() }
    val rootEnabledPref = Settings.rootEnabled(context)
    LaunchedEffect(rootEnabledPref) {
        if (!rootEnabledPref) return@LaunchedEffect
        val refusal = withContext(Dispatchers.IO) {
            RootShell.remountAllRwOnce()
        }
        if (refusal != null) {
            appSnackbarHostState.showSnackbar(
                refusal,
                duration = SnackbarDuration.Long
            )
        }
    }

    var tab by remember { mutableStateOf(Tab.BROWSE) }
    var openTextFile by remember { mutableStateOf<File?>(null) }
    var openPdfFile by remember { mutableStateOf<File?>(null) }
    // V1.0.1: media opens carry a queue (list's media files in order)
    // plus the tapped start file, so playback advances track to track.
    // V1.5.3 player-foreground fix: the open player/photo queue
    // is rememberSaveable (paths only), so an activity
    // recreation (config change outside the manifest list,
    // system dark-mode/font flip, …) restores the player
    // instead of dropping to fresh Categories while the
    // playback service + notification keep playing.
    var mediaQueuePaths by rememberSaveable {
        mutableStateOf<ArrayList<String>?>(null)
    }
    var mediaStartPath by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    val openMedia: Pair<List<File>, File>? =
        mediaQueuePaths?.let { paths ->
            mediaStartPath?.let { start ->
                paths.map { File(it) } to File(start)
            }
        }
    fun setOpenMedia(value: Pair<List<File>, File>?) {
        mediaQueuePaths = value?.let {
            ArrayList(it.first.map { f -> f.absolutePath })
        }
        mediaStartPath = value?.second?.absolutePath
    }
    // When the player was opened, for the stray-Back guard below.
    var mediaOpenedAtMs by remember { mutableStateOf(0L) }
    // V1.5.12: true only for the player instance reopened from
    // the media notification (adopt queue, preserve pause).
    var mediaResumeExisting by remember { mutableStateOf(false) }
    var openPayloadFile by remember { mutableStateOf<File?>(null) }
    var installSplitFile by remember { mutableStateOf<File?>(null) }
    var openArchiveFile by remember { mutableStateOf<File?>(null) }
    // V1.5.2 archive back stack: APK "browse contents" parent, so
    // Back from the archive returns to the APK viewer, not home.
    var archiveParentApk by remember { mutableStateOf<File?>(null) }
    var browseJumpDir by remember { mutableStateOf<File?>(null) }
    var browseJumpFile by remember { mutableStateOf<File?>(null) }
    var imageQueuePaths by rememberSaveable {
        mutableStateOf<ArrayList<String>?>(null)
    }
    var imageStartPath by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    val openImage: Pair<List<File>, File>? =
        imageQueuePaths?.let { paths ->
            imageStartPath?.let { start ->
                paths.map { File(it) } to File(start)
            }
        }
    fun setOpenImage(value: Pair<List<File>, File>?) {
        imageQueuePaths = value?.let {
            ArrayList(it.first.map { f -> f.absolutePath })
        }
        imageStartPath = value?.second?.absolutePath
    }
    // V1.5.3 Move to Vault request (Browse/Recent/Bookmarks):
    // non-null shows the Vault overlay with these files pending.
    var vaultMoveFiles by remember { mutableStateOf<List<File>?>(null) }
    // V1.5.5: player/photo Vault move result handler. When set,
    // the Vault overlay renders ON TOP of the player/photo
    // viewer (both stay composed, playback/viewer state
    // intact) and the outcome goes back to that screen
    // (advance + Undo). Null = V1.5.3 browse flow.
    var vaultMoveResultHandler by remember {
        mutableStateOf<((VaultMoveOutcome) -> Unit)?>(null)
    }
    fun requestPlayerVaultMove(
        file: File,
        handler: (VaultMoveOutcome) -> Unit
    ) {
        vaultMoveResultHandler = handler
        vaultMoveFiles = listOf(file)
    }
    fun cancelVaultMove() {
        vaultMoveFiles = null
        vaultMoveResultHandler = null
    }
    // V1.5.3: bumped after overlay file mutations so Browse /
    // Recent underneath refresh (vault move, delete, undo).
    var filesRefreshNonce by remember { mutableIntStateOf(0) }
    val appScope = rememberCoroutineScope()
    // ONE toast at a time. showSnackbar() queues behind the
    // current snackbar, which is how messages stacked up in
    // V1.5.6 and earlier; a new toast now cancels/dismisses
    // the previous one instead.
    var toastJob by remember {
        mutableStateOf<kotlinx.coroutines.Job?>(null)
    }
    fun showSingleToast(message: String) {
        toastJob?.cancel()
        appSnackbarHostState.currentSnackbarData?.dismiss()
        toastJob = appScope.launch {
            appSnackbarHostState.showSnackbar(message)
        }
    }
    // V1.5.29 auto update check: once per start, throttled to
    // 12h, only when the Settings toggle is on. Silent when up
    // to date/offline; a toast points to Settings to update.
    LaunchedEffect(Unit) {
        if (!Settings.autoUpdateDue(context, System.currentTimeMillis())) {
            return@LaunchedEffect
        }
        Settings.setLastUpdateCheckMs(context, System.currentTimeMillis())
        val result = UpdateChecker.check(context)
        if (result is UpdateChecker.Result.Available) {
            showSingleToast(
                "Files ${result.info.version} is available — " +
                    "Settings → About → Check now to update"
            )
        }
    }
    var openStructuredFile by remember { mutableStateOf<File?>(null) }
    var openHexFile by remember { mutableStateOf<File?>(null) }
    var openDiff by remember { mutableStateOf<Pair<File, File>?>(null) }
    var openApkFile by remember { mutableStateOf<File?>(null) }
    var openDbFile by remember { mutableStateOf<File?>(null) }
    var openDevFile by remember { mutableStateOf<File?>(null) }
    var openDexFile by remember { mutableStateOf<File?>(null) }
    var openApkEditFile by remember { mutableStateOf<File?>(null) }
    var openOfficeFile by remember { mutableStateOf<File?>(null) }
    var openAxmlFile by remember { mutableStateOf<File?>(null) }
    var openScriptFile by remember { mutableStateOf<File?>(null) }
    var systemPage by remember { mutableStateOf<String?>(null) }

    val handlers = OpenHandlers(
        onText = { openTextFile = it },
        onPdf = { openPdfFile = it },
        onMedia = { file, queue ->
            mediaOpenedAtMs = System.currentTimeMillis()
            mediaResumeExisting = false
            setOpenMedia(queue to file)
        },
        onPayload = { openPayloadFile = it },
        onInstallSplit = { installSplitFile = it },
        onArchive = { archiveParentApk = null; openArchiveFile = it },
        onImage = { file, queue -> setOpenImage(queue to file) },
        onStructured = { openStructuredFile = it },
        onHex = { openHexFile = it },
        onCompare = { a, b -> openDiff = a to b },
        onApk = { openApkFile = it },
        onDatabase = { openDbFile = it },
        onDev = { openDevFile = it },
        onDex = { openDexFile = it },
        onOffice = { openOfficeFile = it },
        onAxml = { openAxmlFile = it },
        onScript = { openScriptFile = it }
    )
    var barVisible by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    // V1.2.0: the Categories tile opens the Network hub (saved
    // connections, WiFi share, FTP, downloads) instead of the old
    // FTP-only screen. Callback name onOpenFtp kept in BrowseScreen.
    var showNetwork by remember { mutableStateOf(false) }
    // V1.5.38: Download left the bottom bar; its one entry is
    // the Dev tile, opening this overlay (downloadsOnly).
    var showDownloads by remember { mutableStateOf(false) }
    // V1.4.1: Dev tab -> Browse request (legacy "root"; V1.5.1
    // root browsing is the Root tab, so nothing sends it now —
    // the wiring stays as a harmless fallback).
    var browseRequest by remember { mutableStateOf<String?>(null) }
    // V1.5.0 bottom-tab re-tap: Browse nonce = one Back step
    // (up one folder); Recent/Clean nonces key their screens so
    // a re-tap recomposes them at their tab root (scroll,
    // selection, search and Clean's open tool all reset).
    var browseRetapNonce by remember { mutableIntStateOf(0) }
    // V1.5.1: Root re-tap = one Back step in the Root instance,
    // with its own nonce so it never fires in Browse (or back).
    var rootRetapNonce by remember { mutableIntStateOf(0) }
    var recentResetNonce by remember { mutableIntStateOf(0) }
    var cleanResetNonce by remember { mutableIntStateOf(0) }
    // V1.4.3: Dev tab is opt-in (default off). Unpinned, Dev is
    // a full-screen route opened from the Browse top ⋮ menu
    // (showTools); pinned, it is a bottom tab. Back from
    // the unpinned route returns to Browse; Back from the pinned
    // tab returns to Browse via the tab BackHandler below.
    var toolsTabPinned by remember {
        mutableStateOf(Settings.toolsTabPinned(context))
    }
    var leftTab by remember { mutableStateOf(Settings.leftTab(context)) }
    var showTools by remember { mutableStateOf(false) }
    // V1.5.46: Kitchen/script "Open folder" lands in Browse
    // at the output folder (FilesKitchen/Out/<image>).
    LaunchedEffect(Unit) {
        com.hizvoice.filemanger.heavy.KitchenOutputs
            .openFolderHandler = { dir ->
                openScriptFile = null
                showTools = false
                tab = Tab.BROWSE
                browseJumpDir = dir
            }
    }
    var openConnection by remember { mutableStateOf<SavedConnection?>(null) }
    LaunchedEffect(openDownloadsRequest) {
        if (openDownloadsRequest == null) return@LaunchedEffect
        systemPage = null; showSettings = false; showTools = false; openConnection = null
        showNetwork = false; showDownloads = true; barVisible = true
        onOpenDownloadsConsumed()
    }


    // V1.5.1: root turned off (in Settings) while the Root tab
    // is selected -> fall back to Browse. rootEnabledPref is
    // re-read on every recompose, and closing Settings (or the
    // player above it) recomposes this body, so the flip lands
    // as soon as the user returns. effectiveTab below also
    // guards the one composition before this effect runs.
    LaunchedEffect(rootEnabledPref) {
        if (!rootEnabledPref && tab == Tab.ROOT) {
            tab = Tab.BROWSE
            barVisible = true
        }
    }
    val resolvedLeft = if (leftTab == LeftTab.ROOT && !rootEnabledPref)
        LeftTab.RECENT else leftTab
    val leftTabEnum = when (resolvedLeft) {
        LeftTab.RECENT -> Tab.RECENT; LeftTab.CMD -> Tab.CMD
        LeftTab.DUAL -> Tab.DUAL; LeftTab.ROOT -> Tab.ROOT
    }
    val effectiveTab = when {
        tab == Tab.ROOT && !rootEnabledPref -> Tab.BROWSE
        tab in listOf(Tab.RECENT, Tab.CMD, Tab.DUAL) && tab != leftTabEnum -> Tab.BROWSE
        else -> tab
    }

    // Single place pin changes land (Browse ⋮ toggle, and re-sync
    // after Settings, which writes the pref itself). Pinning while
    // the unpinned Dev route is open converts it to the tab;
    // unpinning while on the Dev tab keeps Dev open as the
    // unpinned route instead of yanking the user to Browse.
    fun applyToolsTabPinned(pinned: Boolean) {
        toolsTabPinned = pinned
        Settings.setToolsTabPinned(context, pinned)
        if (pinned && showTools) {
            showTools = false
            tab = Tab.TOOLS
        }
        if (!pinned && tab == Tab.TOOLS) {
            tab = Tab.BROWSE
            showTools = true
        }
    }

    // TASK-C: shortcut intent -> folder browses, file jumps to
    // its location highlighted; missing path just lands on Browse.
    LaunchedEffect(openPathRequest) {
        val request = openPathRequest ?: return@LaunchedEffect
        val target = File(request.first)
        // Leave any open sub-screen so the shortcut lands visibly.
        openTextFile = null; openPdfFile = null; setOpenMedia(null)
        openPayloadFile = null; installSplitFile = null
        openArchiveFile = null; archiveParentApk = null; setOpenImage(null)
        openStructuredFile = null; openHexFile = null; openDiff = null
        openApkFile = null; openDbFile = null; openDevFile = null
        openDexFile = null; openApkEditFile = null
        openOfficeFile = null; openAxmlFile = null
        systemPage = null; showSettings = false; showNetwork = false
        vaultMoveFiles = null
        vaultMoveResultHandler = null
        showTools = false
        openConnection = null
        tab = Tab.BROWSE
        if (target.isDirectory) {
            browseJumpDir = target
        } else if (target.isFile) {
            browseJumpFile = target
        }
        onOpenPathConsumed()
    }

    // V1.5.12: media-notification tap -> current playing media.
    // The service snapshot carries the live queue + current item;
    // PlayerScreen adopts that exact queue (no restart, paused
    // stays paused). No snapshot (process killed, queue empty,
    // Vault playback) lands home gracefully — never a crash,
    // never a Vault leak. Overlays above the player are cleared
    // so the player is what the tap visibly opens; if the player
    // is already open on this queue it simply comes forward.
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest == null) return@LaunchedEffect
        val snapshot = PlaybackService.currentSnapshot()
        if (snapshot != null) {
            openTextFile = null; openPdfFile = null
            openPayloadFile = null; installSplitFile = null
            openArchiveFile = null; archiveParentApk = null
            setOpenImage(null)
            openStructuredFile = null; openHexFile = null
            openDiff = null; openApkFile = null; openDbFile = null
            openDevFile = null; openDexFile = null
            openApkEditFile = null; openOfficeFile = null
            openAxmlFile = null
            systemPage = null; showSettings = false
            showNetwork = false; showTools = false
            openConnection = null
            vaultMoveFiles = null
            vaultMoveResultHandler = null
            mediaOpenedAtMs = System.currentTimeMillis()
            mediaResumeExisting = true
            setOpenMedia(
                snapshot.queuePaths.map { File(it) } to
                    File(snapshot.currentPath)
            )
        }
        onOpenPlayerConsumed()
    }

    // V1.5.3: computed before the Scaffold so the tab bar and
    // the tab screens underneath can be input-gated while an
    // overlay covers them (see overlay Box below).
    val overlayOpen = openAxmlFile != null || openTextFile != null ||
        openStructuredFile != null || openHexFile != null ||
        openDiff != null || openPdfFile != null || openMedia != null ||
        openPayloadFile != null || installSplitFile != null ||
        openImage != null || openArchiveFile != null ||
        openApkFile != null || openDbFile != null ||
        openDevFile != null || openDexFile != null ||
        openApkEditFile != null || openOfficeFile != null ||
        systemPage != null || showSettings || openConnection != null ||
        showNetwork || showDownloads || showTools || vaultMoveFiles != null

    // V1.5.6 Undo (player/photo Delete + Vault move): a small
    // round Undo ICON bottom-center in the player's/photo
    // viewer's Vault icon row — the old big snackbar text
    // blocked the controls. State lives here so it survives
    // the player/photo closing (last track deleted/vaulted):
    // then the same small icon floats bottom-center above the
    // tab bar. Expires after 8s; a newer Undo replaces the
    // older one. The message is the icon's content
    // description, not on-screen text.
    var undoState by remember {
        mutableStateOf<Pair<String, () -> Unit>?>(null)
    }
    LaunchedEffect(undoState) {
        val current = undoState ?: return@LaunchedEffect
        kotlinx.coroutines.delay(8000)
        if (undoState === current) undoState = null
    }
    fun showUndoSnackbar(message: String, undo: () -> Unit) {
        undoState = message to undo
    }
    fun performUndo() {
        val current = undoState ?: return
        undoState = null
        current.second()
    }

    BackHandler(
        enabled = effectiveTab != Tab.BROWSE && !overlayOpen
    ) {
        tab = Tab.BROWSE
        barVisible = true
    }

    Scaffold(
        bottomBar = {
            AnimatedVisibility(
                // V1.5.3: no tab bar under an overlay — it must
                // not receive taps (a Browse re-tap underneath
                // the player unwound the category to Categories).
                visible = barVisible && !overlayOpen &&
                    !(effectiveTab == Tab.CMD &&
                        WindowInsets.ime
                            .getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0),
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it })
            ) {
                SlimTabBar(
                    selected = effectiveTab,
                    toolsTabPinned = toolsTabPinned,
                    rootEnabled = rootEnabledPref,
                    leftTab = leftTabEnum,
                    onSelect = { selected ->
                        if (selected == tab) {
                            // V1.5.0 re-tap: Browse/Root = Back up
                            // one folder (one ladder step), Recent /
                            // Clean = back to the tab root. Dev
                            // re-tap is a no-op.
                            when (selected) {
                                Tab.BROWSE -> browseRetapNonce++
                                Tab.ROOT -> rootRetapNonce++
                                Tab.RECENT -> recentResetNonce++
                                Tab.CMD -> Unit // keep session
                                Tab.DUAL -> Unit
                                Tab.CLEAN -> cleanResetNonce++
                                Tab.TOOLS -> Unit
                            }
                            barVisible = true
                        } else {
                            tab = selected
                        }
                    }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (effectiveTab) {
                Tab.BROWSE -> BrowseScreen(
                    handlers = handlers,
                    onBarVisibilityChange = { barVisible = it },
                    onOpenSettings = { showSettings = true },
                    onOpenSystem = { systemPage = it },
                    jumpDir = browseJumpDir,
                    onJumpConsumed = { browseJumpDir = null },
                    jumpFile = browseJumpFile,
                    onJumpFileConsumed = { browseJumpFile = null },
                    openRequest = browseRequest,
                    onOpenRequestConsumed = { browseRequest = null },
                    retapBackNonce = browseRetapNonce,
                    onOpenTools = {
                        if (toolsTabPinned) tab = Tab.TOOLS
                        else showTools = true
                    },
                    toolsTabPinned = toolsTabPinned,
                    onToolsTabPinnedChange = { applyToolsTabPinned(it) },
                    onMoveToVault = { vaultMoveFiles = it },
                    inputEnabled = !overlayOpen,
                    externalRefreshNonce = filesRefreshNonce
                )
                // V1.5.1 Root tab: the same BrowseScreen starting
                // at "/" (no categories home, no jumps). Only
                // reachable while root mode is on — the bar hides
                // the tab otherwise and effectiveTab falls back
                // to Browse if root was just turned off.
                Tab.ROOT -> BrowseScreen(
                    handlers = handlers,
                    onBarVisibilityChange = { barVisible = it },
                    onOpenSettings = { showSettings = true },
                    onOpenSystem = { systemPage = it },
                    retapBackNonce = rootRetapNonce,
                    jumpFile = browseJumpFile,
                    onJumpFileConsumed = { browseJumpFile = null },
                    onOpenTools = {
                        if (toolsTabPinned) tab = Tab.TOOLS
                        else showTools = true
                    },
                    toolsTabPinned = toolsTabPinned,
                    onToolsTabPinnedChange = { applyToolsTabPinned(it) },
                    startAtRoot = true,
                    onMoveToVault = { vaultMoveFiles = it },
                    inputEnabled = !overlayOpen,
                    externalRefreshNonce = filesRefreshNonce
                )
                // key(nonce): a Recent/Clean re-tap bumps the
                // nonce and the screen recomposes fresh at its
                // root. Ordinary tab switches already dispose
                // these screens, so the key only bites on re-tap.
                Tab.RECENT -> key(recentResetNonce) {
                    RecentScreen(
                        handlers = handlers,
                        onBarVisibilityChange = { barVisible = it },
                        onOpenLocation = { file ->
                            tab = Tab.BROWSE
                            browseJumpFile = file
                        },
                        onMoveToVault = { vaultMoveFiles = it },
                        inputEnabled = !overlayOpen,
                        externalRefreshNonce = filesRefreshNonce
                    )
                }
                Tab.CMD -> com.hizvoice.filemanger.ui.terminal.TerminalScreen(
                    startDir = java.io.File(
                        android.os.Environment.getExternalStorageDirectory(),
                        "Download"
                    ),
                    embedded = true,
                    onBack = { tab = Tab.BROWSE; barVisible = true }
                )
                Tab.DUAL -> com.hizvoice.filemanger.ui.system.DualPaneScreen(
                    embedded = true,
                    onBack = { tab = Tab.BROWSE; barVisible = true },
                    handlers = handlers,
                    onMoveToVault = { vaultMoveFiles = it },
                    onOpenSystem = { systemPage = it }
                )
                Tab.CLEAN -> key(cleanResetNonce) {
                    CleanScreen(
                        onBarVisibilityChange = { barVisible = it },
                        onOpenLocation = { file ->
                            tab = Tab.BROWSE
                            browseJumpFile = file
                        }
                    )
                }
                Tab.TOOLS -> com.hizvoice.filemanger.ui.tools.ToolsScreen(
                    onOpenSystem = { systemPage = it },
                    onOpenNetwork = { showNetwork = true },
                    onOpenDownload = { showDownloads = true },
                    onBrowseRequest = { request ->
                        showTools = false
                        tab = Tab.BROWSE
                        browseRequest = request
                    },
                    onOpenSettings = { showSettings = true }
                )
            }
            // V1.5.3: the app snackbar host moved above the
            // overlay (end of this composable) so Undo and the
            // root-remount summary show over viewer overlays.
        }
    }
    // V1.5.2 shared viewer back stack: every viewer/tool screen
    // is an opaque overlay ON TOP of the tab Scaffold instead of
    // an early return. Browse/Recent stay composed underneath,
    // so Back from audio/video/photo/text/pdf/archive/apk/dev
    // (and Settings/Network/Dev/system pages) returns to the
    // exact containing folder, category, search and history —
    // never fresh Home. Priority order matches the old
    // early-return order; overlay BackHandlers register after
    // Browse's, so they win while an overlay is open.
    // V1.5.4 overlay bleed-through root fix: Liquid Glass sets
    // colorScheme.background = Transparent and every surface to
    // 85-95% alpha (Theme.kt), so the old
    // .background(colorScheme.background) wrapper was literally
    // transparent in that theme and Browse/Categories text bled
    // through Settings/archive/every viewer overlay. The wrapper
    // must be SOLID: the theme background when it is opaque,
    // otherwise the opaque version of surface (glass surface is
    // a real colour at 88% alpha, so forcing alpha=1 keeps the
    // light/dark glass tint without the see-through). No alpha
    // glass on a full-screen overlay; the clickable below keeps
    // consuming every tap the overlay content does not.
    val overlayBackground = MaterialTheme.colorScheme.background
        .takeIf { it.alpha >= 0.99f }
        ?: MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    if (overlayOpen) Box(
        Modifier.fillMaxSize()
            .background(overlayBackground)
            // V1.5.3 player-foreground fix: the overlay consumes
            // every tap that its content does not, so nothing
            // falls through to Browse/Recent/the tab bar composed
            // underneath (V1.5.2 overlay back stack). A tap
            // through to the tab bar fired a Browse re-tap =
            // goBackOne() underneath the player, and Browse's
            // own BackHandler competed with the player's — the
            // player closed / unwound to Categories while the
            // service kept playing in the notification.
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { }
    ) {
    openScriptFile?.let { scriptFile ->
        com.hizvoice.filemanger.ui.heavy.ScriptRunSheet(
            file = scriptFile,
            onDismiss = { openScriptFile = null },
            onView = {
                openScriptFile = null; openTextFile = scriptFile
            },
            onEdit = {
                openScriptFile = null; openTextFile = scriptFile
            }
        )
    }

    if (openAxmlFile != null) {
        val axmlFile = openAxmlFile!!
        BackHandler { openAxmlFile = null }
        com.hizvoice.filemanger.ui.archive.AxmlViewerScreen(
            file = axmlFile, onBack = { openAxmlFile = null }
        )
    }

    else if (openTextFile != null) {
        val textFile = openTextFile!!
        BackHandler { openTextFile = null }
        CodeEditorScreen(
            file = textFile,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { openTextFile = null }
        )
    }

    else if (openStructuredFile != null) {
        val structuredFile = openStructuredFile!!
        BackHandler { openStructuredFile = null }
        StructuredViewerScreen(
            file = structuredFile,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { openStructuredFile = null },
            onEdit = { openStructuredFile = null; openTextFile = it }
        )
    }

    else if (openHexFile != null) {
        val hexFile = openHexFile!!
        BackHandler { openHexFile = null }
        HexEditorScreen(
            file = hexFile,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { openHexFile = null }
        )
    }

    else if (openDiff != null) {
        val diff = openDiff!!
        BackHandler { openDiff = null }
        DiffScreen(
            first = diff.first, second = diff.second,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { openDiff = null }
        )
    }

    else if (openPdfFile != null) {
        val pdfFile = openPdfFile!!
        BackHandler { openPdfFile = null }
        PdfReaderScreen(file = pdfFile, onBack = { openPdfFile = null })
    }

    else if (openMedia != null) {
        val media = openMedia!!
        if (showSettings) {
            BackHandler {
                showSettings = false
                applyToolsTabPinned(Settings.toolsTabPinned(context)); leftTab = Settings.leftTab(context)
            }
            SettingsScreen(
                themeMode = themeMode,
                dynamicColor = dynamicColor,
                onThemeModeChange = onThemeModeChange,
                onDynamicColorChange = onDynamicColorChange,
                reduceEffects = reduceEffects,
                onReduceEffectsChange = onReduceEffectsChange,
                onBack = {
                    showSettings = false
                    applyToolsTabPinned(Settings.toolsTabPinned(context)); leftTab = Settings.leftTab(context)
                }
            )
        } else {
        // Stray-Back guard: a Back dispatched in the first
        // moments after opening (the opening tap/gesture still
        // settling) must not instantly close the player; the
        // player stays foreground while playing and background
        // play happens only via Home/minimise/the menu toggle.
        // The on-screen back button and Delete-last close are
        // explicit taps and are not guarded.
        BackHandler {
            if (System.currentTimeMillis() - mediaOpenedAtMs > 400) {
                mediaResumeExisting = false
                setOpenMedia(null)
            }
        }
        PlayerScreen(
            queue = media.first,
            startFile = media.second,
            resumeExistingPlayback = mediaResumeExisting,
            onBack = {
                mediaResumeExisting = false
                setOpenMedia(null)
            },
            onOpenSettings = { showSettings = true },
            onUndoSnackbar = { message, undo ->
                showUndoSnackbar(message, undo)
            },
            onToast = { message -> showSingleToast(message) },
            onFilesChanged = { filesRefreshNonce++ },
            onMoveToVault = { file, handler ->
                requestPlayerVaultMove(file, handler)
            },
            undoAvailable = undoState != null,
            undoDescription = undoState?.let { "Undo: ${it.first}" }
                ?: "Undo",
            onUndo = { performUndo() }
        )
        }
    }

    else if (openPayloadFile != null) {
        val payloadFile = openPayloadFile!!
        BackHandler { openPayloadFile = null }
        PayloadScreen(file = payloadFile, onBack = { openPayloadFile = null })
    }

    else if (installSplitFile != null) {
        val splitFile = installSplitFile!!
        BackHandler { installSplitFile = null }
        SplitInstallScreen(file = splitFile, onBack = { installSplitFile = null })
    }

    else if (openImage != null) {
        val image = openImage!!
        BackHandler { setOpenImage(null) }
        com.hizvoice.filemanger.ui.reader.ImageViewerScreen(
            queue = image.first,
            startFile = image.second,
            onBack = { setOpenImage(null) },
            onUndoSnackbar = { message, undo ->
                showUndoSnackbar(message, undo)
            },
            onFilesChanged = { filesRefreshNonce++ },
            onMoveToVault = { file, handler ->
                requestPlayerVaultMove(file, handler)
            },
            onToast = { message -> showSingleToast(message) },
            undoAvailable = undoState != null,
            undoDescription = undoState?.let { "Undo: ${it.first}" }
                ?: "Undo",
            onUndo = { performUndo() }
        )
    }

    else if (openArchiveFile != null) {
        val archiveFile = openArchiveFile!!
        // V1.5.2 overlay: Browse stays composed underneath, so
        // plain close returns to the exact folder/category/
        // search it was opened from. APK-contents parent
        // reopens the APK viewer. Nested archive folders step
        // back inside ArchiveScreen before this fires.
        fun closeArchive() {
            val parentApk = archiveParentApk
            openArchiveFile = null
            archiveParentApk = null
            if (parentApk != null) openApkFile = parentApk
        }
        BackHandler { closeArchive() }
        ArchiveScreen(
            archiveFile = archiveFile,
            onBack = { closeArchive() },
            onOpenFolder = { dir ->
                openArchiveFile = null
                archiveParentApk = null
                tab = Tab.BROWSE
                browseJumpDir = dir
            }
        )
    }

    else if (openApkFile != null) {
        val apkFile = openApkFile!!
        BackHandler { openApkFile = null }
        com.hizvoice.filemanger.ui.system.ApkViewerScreen(
            file = apkFile,
            onBack = { openApkFile = null },
            onInstallBundle = { openApkFile = null; installSplitFile = it },
            onEditApk = { openApkFile = null; openApkEditFile = it },
            onOpenDex = { openApkFile = null; openDexFile = it },
            // TASK-C: browse APK as archive (.xml -> AXML decode).
            onBrowseContents = {
                archiveParentApk = apkFile
                openApkFile = null; openArchiveFile = it
            }
        )
    }

    else if (openDbFile != null) {
        val dbFile = openDbFile!!
        BackHandler { openDbFile = null }
        com.hizvoice.filemanger.ui.system.SqliteViewerScreen(
            file = dbFile,
            onBack = { openDbFile = null }
        )
    }

    else if (openDevFile != null) {
        val devFile = openDevFile!!
        // V1.5.2 overlay: recovery/module zip info sheet
        // returns to the exact Browse state underneath.
        fun closeDev() { openDevFile = null }
        BackHandler { closeDev() }
        com.hizvoice.filemanger.ui.heavy.DevFormatScreen(
            file = devFile, onBack = { closeDev() }
        )
    }

    else if (openDexFile != null) {
        val dexFile = openDexFile!!
        BackHandler { openDexFile = null }
        com.hizvoice.filemanger.ui.heavy.DexScreen(
            file = dexFile, onBack = { openDexFile = null }
        )
    }

    else if (openApkEditFile != null) {
        val apkEditFile = openApkEditFile!!
        BackHandler { openApkEditFile = null }
        com.hizvoice.filemanger.ui.heavy.ApkEditorScreen(
            file = apkEditFile,
            onBack = { openApkEditFile = null },
            onOpenDex = { openApkEditFile = null; openDexFile = it }
        )
    }

    else if (openOfficeFile != null) {
        val officeFile = openOfficeFile!!
        BackHandler { openOfficeFile = null }
        com.hizvoice.filemanger.ui.heavy.OfficeScreen(
            file = officeFile, onBack = { openOfficeFile = null }
        )
    }

    else if (vaultMoveFiles != null) {
        // V1.5.21 Move to Vault: PIN/setup prompt only over
        // the exact folder/category/search/Recent underneath.
        // On unlock the encrypt runs in the background
        // (progress circle) and this prompt closes instantly —
        // the Vault list never renders during a send.
        val pending = vaultMoveFiles!!
        BackHandler { cancelVaultMove() }
        com.hizvoice.filemanger.ui.heavy.VaultScreen(
            onBack = { cancelVaultMove() },
            pendingMoveFiles = pending,
            onMoveDone = { filesRefreshNonce++ },
            onPendingMoveStarted = { vaultMoveFiles = null }
        )
    }

    else if (systemPage != null) {
    when (systemPage) {
        // V1.5.0: no "apps" route — App manager is the Installed
        // apps tab inside Browse -> Categories -> APKs.
        "dual" -> {
            BackHandler { systemPage = null }
            com.hizvoice.filemanger.ui.system.DualPaneScreen(
                onBack = { systemPage = null },
                handlers = handlers,
                onMoveToVault = { vaultMoveFiles = it },
                onOpenSystem = { systemPage = it }
            )
        }
        "vault" -> {
            BackHandler { systemPage = null }
            com.hizvoice.filemanger.ui.heavy.VaultScreen(
                onBack = { systemPage = null }
            )
        }
        "scripts" -> {
            BackHandler { systemPage = null }
            com.hizvoice.filemanger.ui.heavy.ScriptsScreen(
                onBack = { systemPage = null }
            )
        }
        "kitchen" -> {
            BackHandler { systemPage = null }
            com.hizvoice.filemanger.ui.heavy.KitchenScreen(
                onBack = { systemPage = null }
            )
        }
        "module" -> {
            BackHandler { systemPage = null }
            com.hizvoice.filemanger.ui.heavy.ModuleCreatorScreen(
                onBack = { systemPage = null }
            )
        }
        else -> if (systemPage!!.startsWith("terminal")) {
            BackHandler { systemPage = null }
            val dir = systemPage!!.removePrefix("terminal:")
                .takeIf { it.isNotBlank() && it != "terminal" }
            com.hizvoice.filemanger.ui.terminal.TerminalScreen(
                startDir = dir?.let { java.io.File(it) } ?: java.io.File(
                    android.os.Environment.getExternalStorageDirectory(),
                    "Download"
                ),
                onBack = { systemPage = null }
            )
        }
    }
    }

    else if (showSettings) {
        // Settings writes the pin pref itself; re-sync on close so
        // the bottom bar / Tools route match the saved choice.
        BackHandler {
            showSettings = false
            applyToolsTabPinned(Settings.toolsTabPinned(context)); leftTab = Settings.leftTab(context)
        }
        SettingsScreen(
            themeMode = themeMode,
            dynamicColor = dynamicColor,
            onThemeModeChange = onThemeModeChange,
            onDynamicColorChange = onDynamicColorChange,
            reduceEffects = reduceEffects,
            onReduceEffectsChange = onReduceEffectsChange,
            onBack = {
                showSettings = false
                applyToolsTabPinned(Settings.toolsTabPinned(context)); leftTab = Settings.leftTab(context)
            }
        )
    }

    // Remote browser sits on top of the Network hub: leaving it
    // returns to the hub. It owns its BackHandler (back walks up
    // folders first, then calls onBack), so no competing handler
    // is registered here.
    else if (openConnection != null) {
        val connection = openConnection!!
        RemoteBrowserScreen(
            conn = connection,
            onBack = { openConnection = null }
        )
    }

    else if (showNetwork) {
        BackHandler { showNetwork = false }
        NetworkScreen(
            onBack = { showNetwork = false },
            onConnect = { openConnection = it }
        )
    }

    // V1.5.38 Download (from Dev tile / notification): sits
    // above Dev, so Back returns to Dev. Only entry point.
    else if (showDownloads) {
        BackHandler { showDownloads = false }
        NetworkScreen(
            onBack = { showDownloads = false },
            onConnect = { openConnection = it },
            downloadsOnly = true
        )
    }

    // Unpinned Dev route: sits below system/Network/Settings
    // above, so leaving those returns here; Back returns to
    // Browse (the tab it was opened from).
    else if (showTools) {
        BackHandler { showTools = false }
        com.hizvoice.filemanger.ui.tools.ToolsScreen(
            onOpenSystem = { systemPage = it },
            onOpenNetwork = { showNetwork = true },
            onOpenDownload = { showDownloads = true },
            onBrowseRequest = { request ->
                showTools = false
                tab = Tab.BROWSE
                browseRequest = request
            },
            onOpenSettings = { showSettings = true }
        )
    }

    }
    // V1.5.21: Vault PIN/setup prompt ON TOP of the player/
    // photo viewer. Back cancels — original untouched. On
    // unlock the prompt closes instantly (playback/viewer
    // exactly as left, Vault list never shown) and encrypt
    // runs in the background; the outcome (advance + Undo)
    // is handed back when the job finishes. If the user has
    // left the player/photo by then, toast only — no forced
    // navigation.
    if (vaultMoveFiles != null &&
        vaultMoveResultHandler != null &&
        (openMedia != null || openImage != null)
    ) {
        val pending = vaultMoveFiles!!
        val handler = vaultMoveResultHandler!!
        BackHandler { cancelVaultMove() }
        Box(
            Modifier.fillMaxSize()
                .background(overlayBackground)
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) { }
        ) {
            com.hizvoice.filemanger.ui.heavy.VaultScreen(
                onBack = { cancelVaultMove() },
                pendingMoveFiles = pending,
                onMoveDone = { filesRefreshNonce++ },
                onPendingMoveStarted = { vaultMoveFiles = null },
                onPendingMoveResult = { outcome ->
                    if (vaultMoveResultHandler === handler) {
                        vaultMoveResultHandler = null
                    }
                    filesRefreshNonce++
                    if (openMedia != null || openImage != null) {
                        handler(outcome)
                    } else {
                        showSingleToast(outcome.message)
                    }
                }
            )
        }
    }
    // V1.5.20 global progress circle above every screen.
    GlobalProgressCircle()
    // App snackbar host above the overlay (toasts + root
    // remount summary; Undo is the icon below / in-player).
    Box(modifier = Modifier.fillMaxSize()) {
        SnackbarHost(
            hostState = appSnackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp)
                .padding(bottom = 80.dp)
        )
        // Undo fallback: player/photo closed (last track), so
        // the same small icon floats bottom-center here.
        val undo = undoState
        if (undo != null && openMedia == null && openImage == null &&
            systemPage != "vault"
        ) {
            IconButton(
                onClick = { performUndo() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 88.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme
                            .surfaceContainerHigh
                    )
            ) {
                Icon(
                    Icons.Filled.Undo,
                    contentDescription = "Undo: ${undo.first}"
                )
            }
        }
    }
}

/**
 * Slim bottom tab bar (V0.1.6). Content height 56dp:
 * 6dp top padding + 28dp indicator pill (20dp icon centered) + 2dp gap
 * + ~14dp labelSmall + 6dp bottom padding. System navigation-bar inset
 * is added below via navigationBarsPadding, never squeezed into the
 * 56dp — so icons, pill and labels always fit without clipping.
 */
@Composable
private fun SlimTabBar(
    selected: Tab,
    toolsTabPinned: Boolean,
    rootEnabled: Boolean,
    leftTab: Tab = Tab.RECENT,
    onSelect: (Tab) -> Unit
) {
    val glass = LocalGlassStyle.current
    val floating = glass.glass
    Surface(
        color = if (glass.glass) glassContainerColor(0.80f)
            else MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shape = if (floating) RoundedCornerShape(28.dp)
            else RoundedCornerShape(0.dp),
        modifier = if (floating) Modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .glassEdge(RoundedCornerShape(28.dp))
            else Modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // V1.4.3: Dev only joins the bar when pinned.
            // V1.5.1: Root only joins while root mode is on.
            // V1.5.27: chosen left tab first, Browse middle,
            // Clean, then Root (if on and not already left), Dev.
            (listOf(leftTab, Tab.BROWSE, Tab.CLEAN) +
                listOfNotNull(
                    Tab.ROOT.takeIf { rootEnabled && leftTab != Tab.ROOT },
                    Tab.TOOLS.takeIf { toolsTabPinned }
                )).forEach { tab ->
                val isSelected = tab == selected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 6.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(width = 52.dp, height = 28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                }
                            )
                    ) {
                        Icon(
                            tab.icon,
                            contentDescription = tab.label,
                            modifier = Modifier.size(20.dp),
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
