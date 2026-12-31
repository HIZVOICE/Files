package com.hizvoice.filemanger.ui.browse

import com.hizvoice.filemanger.ui.components.FilesAlertDialog
import com.hizvoice.filemanger.media.SeekbarTime

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.components.dragSelectKey
import com.hizvoice.filemanger.ui.components.dragSelectList
import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import com.hizvoice.filemanger.ui.components.OperationProgressDialog
import com.hizvoice.filemanger.ui.components.rememberOperationProgress
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import java.util.Calendar
import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.MediaStoreRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.data.SortOrder
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.ui.player.isMediaFile
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskProgressDialog
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.ui.share.copyPathToClipboard
import com.hizvoice.filemanger.ui.tools.CreateArchiveDialog
import com.hizvoice.filemanger.ui.share.shareFilesDirect
import com.hizvoice.filemanger.heavy.KitchenActions
import com.hizvoice.filemanger.heavy.ScriptRunner
import com.hizvoice.filemanger.ui.heavy.KitchenActionSheet
import com.hizvoice.filemanger.ui.heavy.ScriptRunSheet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recent tab — rebuilt alive in V1.5.12 (Hizvoice: the old Recent
 * was a dead list he barely opened; HyperOS Recent feels alive).
 * Own UI, not a copy: a visual thumbnail timeline grouped
 * Today / Yesterday / This week / Earlier, newest first, with
 * filter chips (All / Images / Videos / Audio / Docs / Downloads,
 * counts shown), big thumbnails, video duration badges, and live
 * refresh (MediaStore content observer + refresh on resume, so a
 * new screenshot/download appears without restarting the app).
 * Bounded query: latest 300 files (MediaStore, File-walk
 * fallback), hidden rules + 1 MB floor (V1.5.14), Vault temps
 * never listed. Same actions / multi-select / drag-select /
 * clipboard / player queue as Browse; Paste lands in internal
 * storage root and says so.
 */
@Composable
fun RecentScreen(
    handlers: OpenHandlers,
    onBarVisibilityChange: (Boolean) -> Unit = {},
    onOpenLocation: (File) -> Unit = {},
    // V1.5.3: Move to Vault + overlay input gating + external
    // refresh (see BrowseScreen).
    onMoveToVault: (List<File>) -> Unit = {},
    inputEnabled: Boolean = true,
    externalRefreshNonce: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // V1.5.15: delete-to-trash progress (same as Browse).
    val operationProgress = rememberOperationProgress()

    var refreshKey by remember { mutableIntStateOf(0) }
    val internalRoot = remember { FileRepository.internalStorageRoot() }
    var filter by remember { mutableStateOf(RecentFilter.ALL) }
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.RECENT, ViewMode.GRID)
        )
    }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    // V1.0.1: same flash class as Browse — Recent leaves composition
    // on tab switches, resetting entries to emptyList() and flashing
    // "No recent files" until the query landed. RecentEntriesCache
    // (bottom of file) keeps the last list per (sort, showHidden) for
    // the process; shownEntries is only ever that key's list, and
    // "No recent files" renders only after a load for the key.
    var loadedKey by remember { mutableStateOf<Boolean?>(null) }

    val selected = remember { mutableStateListOf<File>() }
    // Drag-select (V1.2.0) pre-drag selection snapshot (see Browse).
    var dragSnapshot by remember { mutableStateOf<List<File>>(emptyList()) }
    // Floating selection bar slide (see BrowseScreen).
    val selectionBarOffset by animateDpAsState(
        targetValue = if (selected.isNotEmpty()) 0.dp else 96.dp,
        label = "selectionBarOffset"
    )
    var clipboard by remember { mutableStateOf<List<File>>(emptyList()) }
    var clipboardMove by remember { mutableStateOf(false) }
    // V1.2.0: paste runs in BackgroundTasks like Browse — this
    // dialog previously had no Hide at all and leaving the tab
    // cancelled the copy. Hide backgrounds it with notification
    // progress; returning reattaches to a running paste.
    val withNotifications = rememberNotificationGate()
    var pasteTaskId by remember {
        mutableStateOf(BackgroundTasks.findRunning("paste:")?.id)
    }
    var pasteHandledTaskId by remember { mutableStateOf<Long?>(null) }
    var pasteHidden by remember { mutableStateOf(pasteTaskId != null) }
    val pasteTask = pasteTaskId?.let { BackgroundTasks.tasks[it] }

    // V1.0.5: floating pill menu + full chip sheet (see Browse).
    var pillEntry by remember { mutableStateOf<FileEntry?>(null) }
    var sheetEntry by remember { mutableStateOf<FileEntry?>(null) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<File>?>(null) }
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var shareFiles by remember { mutableStateOf<List<File>?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var showNewFolder by remember { mutableStateOf(false) }
    var extractTarget by remember { mutableStateOf<FileEntry?>(null) }
    var compressSources by remember { mutableStateOf<List<File>?>(null) }
    var compareFirst by remember { mutableStateOf<File?>(null) }
    // V1.5.47: selection Dev pill was dead (onTools never
    // passed); wire it like Browse selection Dev.
    var showSelectionTools by remember { mutableStateOf(false) }
    var selectionKitchenFile by remember {
        mutableStateOf<File?>(null)
    }
    var selectionScriptFile by remember {
        mutableStateOf<File?>(null)
    }

    // State, not a plain val, so granting All Files Access in
    // system Settings drops the banner on return (ON_RESUME
    // observer below; see BrowseScreen).
    var hasAccess by remember { mutableStateOf(Permissions.hasAllFilesAccess()) }

    fun showMessage(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun refresh() {
        // Mutations (paste / rename / delete) can change the recent
        // list; drop the cached copy before reloading.
        RecentEntriesCache.clear()
        FolderStatsCache.clear()
        refreshKey++
    }

    var lastExternalRefreshNonce by remember {
        mutableIntStateOf(externalRefreshNonce)
    }
    LaunchedEffect(externalRefreshNonce) {
        if (externalRefreshNonce != lastExternalRefreshNonce) {
            lastExternalRefreshNonce = externalRefreshNonce
            refresh()
        }
    }

    LaunchedEffect(pasteTask?.id, pasteTask?.status) {
        val task = pasteTask ?: return@LaunchedEffect
        if (task.isRunning || pasteHandledTaskId == task.id) {
            return@LaunchedEffect
        }
        pasteHandledTaskId = task.id
        clipboard = emptyList()
        selected.clear()
        refresh()
        if (!pasteHidden) {
            showMessage(
                when (task.status) {
                    TaskStatus.SUCCEEDED ->
                        (task.resultMessage ?: "Paste done") +
                            " to Internal storage"
                    TaskStatus.CANCELLED -> "Paste cancelled"
                    TaskStatus.FAILED ->
                        "Paste failed: ${task.resultMessage}"
                    TaskStatus.RUNNING -> return@LaunchedEffect
                }
            )
        }
        pasteHidden = false
    }

    // V1.5.12 live refresh, two surfaces:
    // 1) ON_RESUME always reloads (returning from Camera /
    //    Downloads / another app shows new files at once) and
    //    re-checks All Files Access for the banner. The old
    //    list stays on screen until the fresh query lands, so
    //    there is no empty flash.
    // 2) A MediaStore content observer reloads (debounced)
    //    while Recent is open, so a download finishing or a
    //    screenshot landing appears without leaving the tab.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAccess = Permissions.hasAllFilesAccess()
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var observerJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(context) {
        val contentObserver = object : ContentObserver(
            Handler(Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) {
                observerJob?.cancel()
                observerJob = scope.launch {
                    delay(700)
                    refresh()
                }
            }
        }
        val resolver = context.contentResolver
        listOf(
            MediaStore.Files.getContentUri("external"),
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        ).forEach { uri ->
            try {
                resolver.registerContentObserver(
                    uri, true, contentObserver
                )
            } catch (_: Throwable) {
                // A provider refusing registration only loses
                // live refresh; resume refresh still covers it.
            }
        }
        onDispose {
            observerJob?.cancel()
            try {
                resolver.unregisterContentObserver(contentObserver)
            } catch (_: Throwable) {
            }
        }
    }

    // V1.0: hidden files off by default (Settings toggle reveals them);
    // Recent also applies the 1 MB floor inside both repositories.
    val showHidden = remember { Settings.showHidden(context) }
    val entriesKey = showHidden
    val cachedEntries = RecentEntriesCache.get(entriesKey)
    val entriesLoaded = loadedKey == entriesKey || cachedEntries != null
    val shownEntries =
        if (loadedKey == entriesKey) entries else cachedEntries ?: emptyList()
    LaunchedEffect(entriesKey, refreshKey) {
        val fresh = withContext(Dispatchers.IO) {
            // Bounded: latest 300 only, newest first. Vault
            // decrypted temps are excluded explicitly so private
            // files can never surface here.
            val recent = MediaStoreRepository.recent(context, 300, showHidden)
                .ifEmpty { FileRepository.recentFiles(internalRoot, 300, showHidden) }
                .filter { "/vault-tmp/" !in it.file.absolutePath }
            FileRepository.sortEntries(recent, SortOrder.DATE_NEWEST)
        }
        RecentEntriesCache.put(entriesKey, fresh)
        entries = fresh
        loadedKey = entriesKey
    }
    // Filter + timeline sections over the loaded bound. Counts
    // are counts within the latest-300 window, labelled as such
    // by the chips sitting over that same list.
    val filterCounts = remember(shownEntries) {
        RecentFilter.values().associateWith { f ->
            shownEntries.count { recentMatches(it, f) }
        }
    }
    val displayEntries = remember(shownEntries, filter) {
        shownEntries.filter { recentMatches(it, filter) }
    }
    val sections = remember(displayEntries) {
        recentSections(displayEntries)
    }

    BackHandler(
        enabled = inputEnabled &&
            (pillEntry != null || selected.isNotEmpty())
    ) {
        if (pillEntry != null) pillEntry = null else selected.clear()
    }

    // Auto-hide bottom bar on scroll (same behavior as Browse).
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (listState.isScrollInProgress) {
                    pillEntry = null
                    // Reached the very top by scrolling: the bar
                    // belongs back (direction-consistent, and a
                    // short list can never strand it hidden).
                    if (index == 0 && offset == 0) {
                        onBarVisibilityChange(true)
                    }
                }
            }
    }
    // Entering this tab always starts with the bar shown (it
    // may have been hidden on the previous tab / a long list;
    // a short list here might offer no scroll to bring it back).
    LaunchedEffect(Unit) { onBarVisibilityChange(true) }
    // V1.5.4: strictly scroll-direction show/hide via nested
    // scroll (see BrowseScreen): finger/fling deltas only, so
    // the bar hiding/showing and resizing this list can never
    // flip the direction reading, pop the bar back in at the
    // end of the list, or cover the last file. ~48px in one
    // direction before toggling; nothing is consumed.
    val tabBarScrollConnection = remember {
        object : NestedScrollConnection {
            private var accumulated = 0f
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                val dy = available.y
                if (dy != 0f) {
                    if ((accumulated > 0f && dy < 0f) ||
                        (accumulated < 0f && dy > 0f)
                    ) accumulated = 0f
                    accumulated += dy
                    when {
                        accumulated <= -48f -> {
                            accumulated = 0f
                            onBarVisibilityChange(false)
                        }
                        accumulated >= 48f -> {
                            accumulated = 0f
                            onBarVisibilityChange(true)
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    fun openWith(entry: FileEntry) {
        if (entry.isDirectory) return
        if (entry.extension == "apk" && !Permissions.canInstallUnknownApps(context)) {
            infoMessage = "Allow Files to install unknown apps, then tap the APK again."
            context.startActivity(Permissions.installUnknownAppsIntent(context))
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", entry.file
            )
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.extension)
                ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open with"))
        } catch (_: ActivityNotFoundException) {
            infoMessage = "No app found to open ${entry.name}."
        } catch (_: IllegalArgumentException) {
            infoMessage = "Cannot open ${entry.name} from this location."
        }
    }

    fun startPaste() {
        val sources = clipboard
        if (sources.isEmpty() || pasteTask?.isRunning == true) return
        val move = clipboardMove
        val title = (if (move) "Move " else "Copy ") +
            if (sources.size == 1) {
                sources.first().name
            } else {
                "${sources.size} items"
            }
        withNotifications {
            pasteHidden = false
            pasteHandledTaskId = null
            pasteTaskId = BackgroundTasks.start(
                context = context,
                title = title,
                key = "paste:" + internalRoot.absolutePath
            ) { handle ->
                pasteFiles(sources, internalRoot, move) { progress ->
                    handle.progress(
                        progress.currentName,
                        progress.copiedBytes,
                        progress.totalBytes
                    )
                }
            }
        }
    }

    fun rowActions(entry: FileEntry) = RowActions(
        onOpen = {
            // Queue = Recent's media files in displayed order (V1.0.1).
            val mediaQueue = displayEntries.filter { !it.isDirectory && isMediaFile(it.file) }
                .map { it.file }
            openFile(
                context, entry, handlers, { infoMessage = it }, mediaQueue,
                displayEntries.filter {
                    !it.isDirectory &&
                        com.hizvoice.filemanger.ui.reader.isImageFile(it.file)
                }.map { it.file }
            )
        },
        onOpenWith = { openWith(entry) },
        onCopy = {
            clipboard = listOf(entry.file); clipboardMove = false
            showMessage("Copied — tap Paste to put it in Internal storage")
        },
        onMove = {
            clipboard = listOf(entry.file); clipboardMove = true
            showMessage("Move ready — tap Paste to move it to Internal storage")
        },
        onSelect = { if (!selected.contains(entry.file)) selected.add(entry.file) },
        onShare = { shareFiles = listOf(entry.file) },
        onRename = { renameTarget = entry },
        onDelete = { deleteTargets = listOf(entry.file) },
        onProperties = { propertiesTarget = entry },
        onExtract = { extractTarget = entry },
        onCompress = { compressSources = listOf(entry.file) },
        onEdit = { handlers.onText(entry.file) },
        onHex = { handlers.onHex(entry.file) },
        onCompare = { compareFirst = entry.file },
        // Files and folders alike (V1.2.0); Recent previously
        // left onBookmark at its no-op default.
        onBookmark = {
            if (Settings.toggleBookmark(context, entry.file.absolutePath)) {
                showMessage("Bookmarked ${entry.name}")
            } else {
                showMessage("Bookmark removed")
            }
        },
        onCopyPath = { copyPathToClipboard(context, entry.file.absolutePath) },
        onMoveToVault = {
            selected.clear()
            pillEntry = null
            onMoveToVault(listOf(entry.file))
        },
        onOpenLocation = { onOpenLocation(entry.file) }
    )

    // Selection-bar Bookmark (see BrowseScreen.bookmarkSelected).
    fun bookmarkSelected() {
        val paths = selected.map { it.absolutePath }
        if (paths.isEmpty()) return
        val (added, removed) = Settings.toggleBookmarks(context, paths)
        showMessage(
            when {
                removed > 0 ->
                    "Bookmark removed from $removed item(s)"
                added == paths.size ->
                    "Bookmarked $added item(s)"
                else ->
                    "Bookmarked $added item(s), " +
                        "${paths.size - added} already pinned"
            }
        )
        selected.clear()
    }

    // Drag-select range application (see BrowseScreen).
    val onDragSelectRange: (IntRange, Boolean) -> Unit = { range, select ->
        val rangeFiles = range.mapNotNull { displayEntries.getOrNull(it)?.file }
        val rangeSet = rangeFiles.toSet()
        selected.clear()
        selected.addAll(
            if (select) (dragSnapshot + rangeFiles).distinct()
            else dragSnapshot.filterNot { it in rangeSet }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)
        ) {
            Text(
                "Recent",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            PillButton(label = "Refresh", onClick = { refresh() })
            ViewModeToggle(viewMode, ViewContexts.RECENT) { viewMode = it }
        }

        // V1.5.12 filter chips with counts (within the
        // latest-300 window). Timeline is always newest first,
        // so the old Name/Newest/Largest sort row is gone from
        // Recent; Browse keeps its persisted sort untouched.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            RecentFilter.values().forEach { f ->
                SortChip(
                    "${f.label} ${filterCounts[f] ?: 0}",
                    filter == f
                ) { filter = f }
            }
            PillButton(label = "New folder", onClick = { showNewFolder = true })
        }

        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .nestedScroll(tabBarScrollConnection)
                    .dragSelectList(
                    state = listState,
                    totalCount = displayEntries.size,
                    columns = if (viewMode == ViewMode.GRID) 3 else 1,
                    horizontalPadding = 16.dp,
                    isSelected = { index ->
                        displayEntries.getOrNull(index)?.file?.let { it in selected } == true
                    },
                    onDragStart = { _, _ -> dragSnapshot = selected.toList() },
                    onDragRange = onDragSelectRange
                ),
                // V1.5.4: bottom padding >= the 56dp tab bar
                // (+16) so the bar popping back in on scroll-up
                // can never cover the last file; selection mode
                // keeps its larger floating-bar clearance.
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 16.dp,
                    bottom = if (selected.isNotEmpty()) 92.dp else 72.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!hasAccess) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("All Files Access needed", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Files needs All Files Access to list recent files everywhere on Android 11+.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Button(
                                    onClick = { context.startActivity(Permissions.allFilesAccessIntent(context)) },
                                    modifier = Modifier.padding(top = 8.dp)
                                ) { Text("Grant access") }
                            }
                        }
                    }
                }

                // Selection actions live in the floating bottom bar
                // (V1.0.2) — see FloatingSelectionBar overlay below.

                // V1.0.9: floating Paste pill overlay below.

                if (displayEntries.isEmpty()) {
                    item {
                        Text(
                            when {
                                !hasAccess -> "Grant All Files Access to see recent files"
                                !entriesLoaded -> "Loading…"
                                filter != RecentFilter.ALL ->
                                    "No recent ${filter.label.lowercase()} files"
                                else -> "No recent files"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }

                // V1.5.12 timeline sections. Headers carry no
                // drag-select key; rows/cells key on their
                // GLOBAL display index, so drag-select ranges
                // flow across section boundaries correctly.
                var sectionOffset = 0
                for ((sectionTitle, sectionEntries) in sections) {
                    val offset = sectionOffset
                    sectionOffset += sectionEntries.size
                    item(key = "recent-section-$sectionTitle") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 2.dp)
                        ) {
                            Text(
                                sectionTitle,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${sectionEntries.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (viewMode == ViewMode.GRID) {
                        itemsIndexed(
                            sectionEntries.chunked(3),
                            key = { index, _ ->
                                dragSelectKey(offset + index * 3)
                            }
                        ) { _, rowEntries ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (entry in rowEntries) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        RecentGridCell(
                                            entry = entry,
                                            isSelected = selected.contains(entry.file),
                                            selectionMode = selected.isNotEmpty(),
                                            onToggleSelect = {
                                                if (selected.contains(entry.file)) selected.remove(entry.file)
                                                else selected.add(entry.file)
                                            },
                                            actions = rowActions(entry),
                                            onPill = { pillEntry = it }
                                        )
                                    }
                                }
                                repeat(3 - rowEntries.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            sectionEntries,
                            key = { index, _ -> dragSelectKey(offset + index) }
                        ) { _, entry ->
                            RecentRow(
                                entry = entry,
                                isSelected = selected.contains(entry.file),
                                selectionMode = selected.isNotEmpty(),
                                onToggleSelect = {
                                    if (selected.contains(entry.file)) selected.remove(entry.file)
                                    else selected.add(entry.file)
                                },
                                actions = rowActions(entry),
                                onPill = { pillEntry = it }
                            )
                        }
                    }
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .padding(bottom = if (selected.isNotEmpty() || pillEntry != null || clipboard.isNotEmpty()) 76.dp else 0.dp)
            )

            // V1.0.9: floating Paste pill (was an in-list card).
            if (clipboard.isNotEmpty() && selected.isEmpty()) {
                FloatingPastePill(
                    count = clipboard.size,
                    move = clipboardMove,
                    onPaste = { startPaste() },
                    onCancel = { clipboard = emptyList() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                )
            }

            // V1.0.2: floating selection bar pinned at the bottom,
            // always visible while scrolling/selecting.
            if (selectionBarOffset < 96.dp) {
                SelectionBarOrRadial(
                    count = selected.size,
                    onSelectAll = {
                        displayEntries.forEach { if (!selected.contains(it.file)) selected.add(it.file) }
                    },
                    onCopy = {
                        clipboard = selected.toList(); clipboardMove = false
                        selected.clear()
                        showMessage("Copied — tap Paste to put them in Internal storage")
                    },
                    onMove = {
                        clipboard = selected.toList(); clipboardMove = true
                        selected.clear()
                        showMessage("Move ready — tap Paste to move them to Internal storage")
                    },
                    onShare = { shareFiles = selected.toList() },
                    onDelete = { deleteTargets = selected.toList() },
                    onClear = { selected.clear() },
                    onBookmark = { bookmarkSelected() },
                    onMoveToVault = {
                        val targets = selected.toList()
                        selected.clear()
                        onMoveToVault(targets)
                    },
                    onTools = { showSelectionTools = true },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .offset(y = selectionBarOffset)
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                )
            }

            // V1.0.5: floating pill menu (Share/Copy/Move/Delete/More).
            PillMenuOverlay(
                pillEntry = pillEntry,
                actionsFor = { rowActions(it) },
                onMore = { sheetEntry = it; pillEntry = null },
                onDismiss = { pillEntry = null },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    // V1.5.47: Recent selection Dev (was a dead pill).
    if (showSelectionTools) {
        FilesAlertDialog(
            onDismissRequest = { showSelectionTools = false },
            title = { Text("Dev (${selected.size} selected)") },
            text = {
                Column {
                    TextButton(onClick = {
                        compressSources = selected.toList()
                        showSelectionTools = false
                    }) { Text("Compress") }
                    if (selected.size == 1 &&
                        selected.first().isFile
                    ) {
                        if (KitchenActions.isKitchenFile(
                                selected.first()
                            )
                        ) {
                            TextButton(onClick = {
                                selectionKitchenFile =
                                    selected.first()
                                showSelectionTools = false
                            }) { Text("Kitchen") }
                        }
                        if (ScriptRunner.isScript(
                                selected.first()
                            )
                        ) {
                            TextButton(onClick = {
                                selectionScriptFile =
                                    selected.first()
                                showSelectionTools = false
                            }) { Text("Run script") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSelectionTools = false
                }) { Text("Close") }
            }
        )
    }
    selectionKitchenFile?.let { file ->
        KitchenActionSheet(
            file = file,
            onDismiss = { selectionKitchenFile = null }
        )
    }
    selectionScriptFile?.let { file ->
        ScriptRunSheet(
            file = file,
            onDismiss = { selectionScriptFile = null },
            onView = {
                selectionScriptFile = null
                handlers.onText(file)
            },
            onEdit = {
                selectionScriptFile = null
                handlers.onText(file)
            }
        )
    }

    // V1.0.9: Compare picker from Recent list.
    compareFirst?.let { first ->
        val candidates = displayEntries.filter {
            !it.isDirectory && it.file.absolutePath != first.absolutePath
        }
        FilesAlertDialog(
            onDismissRequest = { compareFirst = null },
            title = { Text("Compare ${first.name} with…") },
            text = {
                if (candidates.isEmpty()) Text("No other recent files.")
                else LazyColumn {
                    items(candidates) { candidate ->
                        Text(
                            candidate.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    compareFirst = null
                                    handlers.onCompare(first, candidate.file)
                                }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { compareFirst = null }) { Text("Cancel") }
            }
        )
    }

    sheetEntry?.let { entry ->
        ActionChipSheet(
            entry = entry,
            actions = rowActions(entry),
            onDismiss = { sheetEntry = null }
        )
    }

    OperationProgressDialog(operationProgress)

    // ---- Dialogs --------------------------------------------------------
    renameTarget?.let { entry ->
        var newName by remember(entry.file.absolutePath) { mutableStateOf(entry.name) }
        FilesAlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("New name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = newName.trim()
                    renameTarget = null
                    if (trimmed.isBlank() || trimmed.contains('/') || trimmed == entry.name) {
                        showMessage("Rename cancelled")
                    } else {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                entry.file.renameTo(File(entry.file.parentFile, trimmed))
                            }
                            if (ok) { refresh(); showMessage("Renamed to $trimmed") }
                            else showMessage("Rename failed")
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTargets?.let { targets ->
        FilesAlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = { Text("Move to Trash?") },
            text = {
                Text(
                    if (targets.size == 1) "\"${targets.first().name}\" will move to the Trash and stay there for ${Settings.trashRetentionDays(context)} days."
                    else "${targets.size} items will move to the Trash and stay there for ${Settings.trashRetentionDays(context)} days."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargets = null
                    scope.launch {
                        // V1.5.15: progress + named failures +
                        // Undo, never silent (same as Browse).
                        val totalBytes = withContext(Dispatchers.IO) {
                            targets.sumOf {
                                TrashRepository.totalSize(it)
                            }
                        }
                        val (trashedItems, failed) =
                            operationProgress.run(
                                title = "Moving to Trash…",
                                totalItems = targets.size,
                                totalBytes = totalBytes
                            ) { report ->
                                withContext(Dispatchers.IO) {
                                    TrashRepository
                                        .moveToTrashWithProgress(
                                            targets, report
                                        )
                                }
                            }
                        selected.clear()
                        refresh()
                        operationProgress.finish(failed.map { it.name })
                        val message = "Moved ${trashedItems.size} " +
                            "item(s) to Trash" +
                            if (failed.isNotEmpty()) {
                                " — ${failed.size} failed"
                            } else ""
                        if (trashedItems.isNotEmpty()) {
                            val result = snackbarHostState.showSnackbar(
                                message = message,
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )
                            if (result ==
                                SnackbarResult.ActionPerformed
                            ) {
                                val restored = withContext(
                                    Dispatchers.IO
                                ) {
                                    TrashRepository
                                        .restoreWithProgress(
                                            trashedItems
                                        ) { _, _, _, _, _ -> }.first
                                }
                                refresh()
                                showMessage(
                                    "Undone — $restored item(s) restored"
                                )
                            }
                        } else {
                            showMessage(message)
                        }
                    }
                }) { Text("Move") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargets = null }) { Text("Cancel") }
            }
        )
    }

    propertiesTarget?.let { entry ->
        var folderStats by remember(entry.file.absolutePath) {
            mutableStateOf<FolderStats?>(null)
        }
        LaunchedEffect(entry.file.absolutePath) {
            if (entry.isDirectory) {
                folderStats = withContext(Dispatchers.IO) {
                    folderStatsFor(entry.file, showHidden, false, emptyList())
                }
            }
        }
        FilesAlertDialog(
            onDismissRequest = { propertiesTarget = null },
            title = { Text("Properties") },
            text = {
                Column {
                    Text("Name: ${entry.name}")
                    Text("Path: ${entry.file.absolutePath}")
                    if (entry.isDirectory) {
                        val stats = folderStats
                        if (stats == null) {
                            Text("Contents: counting…")
                        } else {
                            Text("Files: ${stats.fileCount}")
                            Text("Folders: ${stats.folderCount}")
                            Text("Total size: ${FileEntry.formatSize(stats.totalBytes)}")
                        }
                    } else {
                        Text("Size: ${entry.sizeText}")
                    }
                    Text("Modified: ${entry.dateTimeText}")
                }
            },
            confirmButton = {
                TextButton(onClick = { propertiesTarget = null }) { Text("Close") }
            }
        )
    }

    if (showNewFolder) {
        NewFolderDialog(
            parentDir = internalRoot,
            rootEnabled = false,
            roots = listOf(internalRoot),
            onDismiss = { showNewFolder = false },
            onCreated = { name ->
                showNewFolder = false
                refresh()
                showMessage("Folder \"$name\" created in Internal storage")
            },
            onError = { showMessage(it) }
        )
    }

    compressSources?.let { sources ->
        CreateArchiveDialog(
            sources = sources,
            destDir = sources.firstOrNull()?.parentFile ?: internalRoot,
            onDismiss = { compressSources = null },
            onDone = { message ->
                compressSources = null; refresh(); showMessage(message)
            }
        )
    }

    extractTarget?.let { entry ->
        ExtractArchiveDialog(
            archiveFile = entry.file,
            onDismiss = { extractTarget = null },
            onDone = { message ->
                extractTarget = null
                refresh()
                showMessage(message)
            }
        )
    }

    pasteTask?.takeIf { it.isRunning && !pasteHidden }?.let { task ->
        TaskProgressDialog(
            state = task,
            onHide = {
                pasteHidden = true
                clipboard = emptyList()
                selected.clear()
                showMessage("Continuing in notification panel")
            },
            onCancel = { BackgroundTasks.cancel(task.id) }
        )
    }

    // V1.4.1: Share goes straight to the system chooser.
    shareFiles?.let { files ->
        androidx.compose.runtime.LaunchedEffect(files) {
            shareFilesDirect(context, files) { infoMessage = it }
            shareFiles = null
        }
    }

    infoMessage?.let { message ->
        FilesAlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = { PillButton(label = "OK", filled = true, onClick = { infoMessage = null }) }
        )
    }
}

/**
 * Last-known Recent lists for this process, keyed by
 * showHidden — the only input the Recent load depends on
 * (V1.5.12: always newest-first timeline). An
 * object so it survives Recent leaving composition on tab
 * switches. Main-thread access only, like BrowseEntriesCache.
 */
private object RecentEntriesCache {
    private val cache = linkedMapOf<Boolean, List<FileEntry>>()

    fun get(key: Boolean): List<FileEntry>? = cache[key]

    fun put(key: Boolean, entries: List<FileEntry>) {
        cache[key] = entries
    }

    fun clear() = cache.clear()
}

/** V1.5.12 Recent filter chips. */
private enum class RecentFilter(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCS("Docs"),
    DOWNLOADS("Downloads")
}

private val RECENT_IMAGE_EXT = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp",
    "avif", "svg", "ico", "tif", "tiff", "dng"
)
private val RECENT_VIDEO_EXT = setOf(
    "mp4", "mkv", "webm", "mov", "avi", "3gp", "3gpp", "m4v",
    "mpg", "mpeg", "wmv", "flv", "ts", "m2ts"
)
private val RECENT_AUDIO_EXT = setOf(
    "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma",
    "amr", "aiff", "aif", "mid", "midi", "mka", "weba", "caf"
)
private val RECENT_DOC_EXT = setOf(
    "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "odt",
    "ods", "odp", "rtf", "epub", "txt", "md", "csv"
)

private fun recentMatches(entry: FileEntry, filter: RecentFilter): Boolean =
    when (filter) {
        RecentFilter.ALL -> true
        RecentFilter.IMAGES -> entry.extension in RECENT_IMAGE_EXT
        RecentFilter.VIDEOS -> entry.extension in RECENT_VIDEO_EXT
        RecentFilter.AUDIO -> entry.extension in RECENT_AUDIO_EXT
        RecentFilter.DOCS -> entry.extension in RECENT_DOC_EXT
        RecentFilter.DOWNLOADS -> {
            val path = entry.file.absolutePath
            "/Download/" in path || path.endsWith("/Download")
        }
    }

/**
 * Timeline sections, newest first inside each: Today /
 * Yesterday / This week (last 7 days) / Earlier. Calendar-day
 * boundaries, so "Today" means since local midnight, not the
 * last 24 hours. Future timestamps (clock skew) read Today.
 */
private fun recentSections(
    entries: List<FileEntry>
): List<Pair<String, List<FileEntry>>> {
    if (entries.isEmpty()) return emptyList()
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val todayStart = cal.timeInMillis
    val dayMs = 24L * 60 * 60 * 1000
    val yesterdayStart = todayStart - dayMs
    val weekStart = todayStart - 6 * dayMs
    val today = mutableListOf<FileEntry>()
    val yesterday = mutableListOf<FileEntry>()
    val week = mutableListOf<FileEntry>()
    val earlier = mutableListOf<FileEntry>()
    for (entry in entries) {
        when {
            entry.lastModified >= todayStart -> today += entry
            entry.lastModified >= yesterdayStart -> yesterday += entry
            entry.lastModified >= weekStart -> week += entry
            else -> earlier += entry
        }
    }
    return listOf(
        "Today" to today,
        "Yesterday" to yesterday,
        "This week" to week,
        "Earlier" to earlier
    ).filter { it.second.isNotEmpty() }
}

/** Video durations for Recent badges, path -> ms (null = unknown). */
private object RecentDurationCache {
    private const val MAX_ENTRIES = 120
    private val cache = LinkedHashMap<String, Long?>()

    @Synchronized
    fun get(path: String): Long?? =
        if (cache.containsKey(path)) cache[path] else null

    @Synchronized
    fun has(path: String): Boolean = cache.containsKey(path)

    @Synchronized
    fun put(path: String, durationMs: Long?) {
        cache[path] = durationMs
        while (cache.size > MAX_ENTRIES) {
            cache.remove(cache.keys.first())
        }
    }
}

private fun loadVideoDurationMs(file: File): Long? {
    val retriever = try {
        MediaMetadataRetriever()
    } catch (_: Throwable) {
        return null
    }
    return try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_DURATION
        )?.toLongOrNull()?.takeIf { it > 0 }
    } catch (_: Throwable) {
        null
    } finally {
        try {
            retriever.release()
        } catch (_: Throwable) {
        }
    }
}

private fun formatDurationBadge(durationMs: Long): String =
    // V1.5.37: same rounded total as the player seekbar.
    SeekbarTime.formatDuration(durationMs)

/**
 * Big Recent visual: shared thumbnail/artwork/icon rendering
 * (cached, capped) at timeline size, plus a video duration
 * badge bottom-start (the play badge stays bottom-end).
 */
@Composable
private fun RecentVisual(entry: FileEntry, size: androidx.compose.ui.unit.Dp) {
    Box(modifier = Modifier.size(size)) {
        FileLeadingVisual(entry, size = size)
        if (entry.extension in RECENT_VIDEO_EXT) {
            val path = entry.file.absolutePath
            val durationMs by produceState<Long?>(
                initialValue = RecentDurationCache.get(path),
                key1 = path
            ) {
                if (!RecentDurationCache.has(path)) {
                    val loaded = withContext(Dispatchers.IO) {
                        loadVideoDurationMs(entry.file)
                    }
                    RecentDurationCache.put(path, loaded)
                    value = loaded
                }
            }
            durationMs?.let { ms ->
                Text(
                    formatDurationBadge(ms),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/** Recent timeline list row: 64dp visual, name, size + time. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    entry: FileEntry,
    isSelected: Boolean,
    selectionMode: Boolean,
    onToggleSelect: () -> Unit,
    actions: RowActions,
    onPill: (FileEntry) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (selectionMode) onToggleSelect()
                    else actions.onOpen()
                }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp
            )
        ) {
            if (selectionMode) {
                RoundCheckbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() }
                )
            }
            RecentVisual(entry, 64.dp)
            Column(
                modifier = Modifier.weight(1f).padding(start = 12.dp)
            ) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${entry.sizeText} • ${entry.relativeDateText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!selectionMode) {
                IconButton(onClick = { onPill(entry) }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "More options for ${entry.name}"
                    )
                }
            }
        }
    }
}

/** Recent timeline grid cell: 96dp visual is the card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentGridCell(
    entry: FileEntry,
    isSelected: Boolean,
    selectionMode: Boolean,
    onToggleSelect: () -> Unit,
    actions: RowActions,
    onPill: (FileEntry) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (selectionMode) onToggleSelect()
                    else actions.onOpen()
                }
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 8.dp, end = 8.dp,
                        top = 14.dp, bottom = 12.dp
                    )
            ) {
                RecentVisual(entry, 96.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Text(
                    "${entry.sizeText} • ${entry.relativeDateText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selectionMode) {
                RoundCheckbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier.align(Alignment.TopStart)
                )
            } else {
                IconButton(
                    onClick = { onPill(entry) },
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "More options for ${entry.name}"
                    )
                }
            }
        }
    }
}
