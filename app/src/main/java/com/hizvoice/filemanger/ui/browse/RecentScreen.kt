package com.hizvoice.filemanger.ui.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.components.dragSelectKey
import com.hizvoice.filemanger.ui.components.dragSelectList
import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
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
import com.hizvoice.filemanger.ui.share.shareFilesDirect
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recent tab (V0.1.6) — Recent graduated from a Browse-home section to
 * its own bottom tab. Full-screen MediaStore recent list (File-walk
 * fallback), same rows / chip-grid actions / multi-select / clipboard
 * as Browse; Paste here lands in internal storage root and says so.
 * Sort chips share the persisted sort order with Browse.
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

    var refreshKey by remember { mutableIntStateOf(0) }
    val internalRoot = remember { FileRepository.internalStorageRoot() }
    var sort by remember { mutableStateOf(Settings.sortOrder(context)) }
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
    var loadedKey by remember { mutableStateOf<Pair<SortOrder, Boolean>?>(null) }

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
    var compareFirst by remember { mutableStateOf<File?>(null) }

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

    // Re-check All Files Access on resume; only a change reloads
    // (banner + entries), so no refresh loop and no reload on
    // ordinary resumes. Observer removed on dispose.
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasAccessNow by rememberUpdatedState(hasAccess)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = Permissions.hasAllFilesAccess()
                if (granted != hasAccessNow) {
                    hasAccess = granted
                    refresh()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // V1.0: hidden files off by default (Settings toggle reveals them);
    // Recent also applies the 1 KB floor inside both repositories.
    val showHidden = remember { Settings.showHidden(context) }
    val entriesKey = sort to showHidden
    val cachedEntries = RecentEntriesCache.get(entriesKey)
    val entriesLoaded = loadedKey == entriesKey || cachedEntries != null
    val shownEntries =
        if (loadedKey == entriesKey) entries else cachedEntries ?: emptyList()
    LaunchedEffect(entriesKey, refreshKey) {
        val fresh = withContext(Dispatchers.IO) {
            val recent = MediaStoreRepository.recent(context, 100, showHidden)
                .ifEmpty { FileRepository.recentFiles(internalRoot, 100, showHidden) }
            FileRepository.sortEntries(recent, sort)
        }
        RecentEntriesCache.put(entriesKey, fresh)
        entries = fresh
        loadedKey = entriesKey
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
            val mediaQueue = shownEntries.filter { !it.isDirectory && isMediaFile(it.file) }
                .map { it.file }
            openFile(
                context, entry, handlers, { infoMessage = it }, mediaQueue,
                shownEntries.filter {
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
        val rangeFiles = range.mapNotNull { shownEntries.getOrNull(it)?.file }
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
            ViewModeToggle(viewMode, ViewContexts.RECENT) { viewMode = it }
        }

        // Scrollable: sort + New folder + List/Grid pills overflow
        // phone width; without scroll List/Grid sat off-screen
        // (Hizvoice: "Recent tab has no Grid option").
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SortChip("Name", sort == SortOrder.NAME) {
                sort = SortOrder.NAME; Settings.setSortOrder(context, SortOrder.NAME)
            }
            SortChip("Newest", sort == SortOrder.DATE_NEWEST) {
                sort = SortOrder.DATE_NEWEST; Settings.setSortOrder(context, SortOrder.DATE_NEWEST)
            }
            SortChip("Largest", sort == SortOrder.SIZE) {
                sort = SortOrder.SIZE; Settings.setSortOrder(context, SortOrder.SIZE)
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
                    totalCount = shownEntries.size,
                    columns = if (viewMode == ViewMode.GRID) 3 else 1,
                    horizontalPadding = 16.dp,
                    isSelected = { index ->
                        shownEntries.getOrNull(index)?.file?.let { it in selected } == true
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

                if (shownEntries.isEmpty()) {
                    item {
                        Text(
                            when {
                                !hasAccess -> "Grant All Files Access to see recent files"
                                !entriesLoaded -> "Loading…"
                                else -> "No recent files"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }

                if (viewMode == ViewMode.GRID) {
                    itemsIndexed(
                        shownEntries.chunked(3),
                        key = { index, _ -> dragSelectKey(index * 3) }
                    ) { _, rowEntries ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (entry in rowEntries) {
                                Box(modifier = Modifier.weight(1f)) {
                                    FileGridCell(
                                        entry = entry,
                                        isSelected = selected.contains(entry.file),
                                        selectionMode = selected.isNotEmpty(),
                                        onToggleSelect = {
                                            if (selected.contains(entry.file)) selected.remove(entry.file)
                                            else selected.add(entry.file)
                                        },
                                        showHidden = showHidden,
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
                        shownEntries,
                        key = { index, _ -> dragSelectKey(index) }
                    ) { _, entry ->
                        FileRow(
                            entry = entry,
                            isSelected = selected.contains(entry.file),
                            selectionMode = selected.isNotEmpty(),
                            onToggleSelect = {
                                if (selected.contains(entry.file)) selected.remove(entry.file)
                                else selected.add(entry.file)
                            },
                            showHidden = showHidden,
                            actions = rowActions(entry),
                            onPill = { pillEntry = it }
                        )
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
                FloatingSelectionBar(
                    count = selected.size,
                    onSelectAll = {
                        shownEntries.forEach { if (!selected.contains(it.file)) selected.add(it.file) }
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

    // V1.0.9: Compare picker from Recent list.
    compareFirst?.let { first ->
        val candidates = shownEntries.filter {
            !it.isDirectory && it.file.absolutePath != first.absolutePath
        }
        AlertDialog(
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

    // ---- Dialogs --------------------------------------------------------
    renameTarget?.let { entry ->
        var newName by remember(entry.file.absolutePath) { mutableStateOf(entry.name) }
        AlertDialog(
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
        AlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = { Text("Move to Trash?") },
            text = {
                Text(
                    if (targets.size == 1) "\"${targets.first().name}\" will move to the Trash and stay there for 30 days."
                    else "${targets.size} items will move to the Trash and stay there for 30 days."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargets = null
                    scope.launch {
                        val trashed = withContext(Dispatchers.IO) {
                            TrashRepository.moveToTrash(targets)
                        }
                        selected.clear()
                        refresh()
                        showMessage("Moved $trashed item(s) to Trash")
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
        AlertDialog(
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
        AlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { infoMessage = null }) { Text("OK") } }
        )
    }
}

/**
 * Last-known Recent lists for this process, keyed by (sort,
 * showHidden) — the only inputs the Recent load depends on. An
 * object so it survives Recent leaving composition on tab
 * switches. Main-thread access only, like BrowseEntriesCache.
 */
private object RecentEntriesCache {
    private val cache = linkedMapOf<Pair<SortOrder, Boolean>, List<FileEntry>>()

    fun get(key: Pair<SortOrder, Boolean>): List<FileEntry>? = cache[key]

    fun put(key: Pair<SortOrder, Boolean>, entries: List<FileEntry>) {
        cache[key] = entries
    }

    fun clear() = cache.clear()
}
