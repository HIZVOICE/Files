package com.hizvoice.filemanger.ui.clean

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.PillShape
import com.hizvoice.filemanger.ui.components.PillHeight
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.CleanRepository
import com.hizvoice.filemanger.data.DuplicateGroup
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.JunkGroup
import com.hizvoice.filemanger.data.JunkItem
import com.hizvoice.filemanger.data.TrashItem
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.ui.browse.OpenHandlers
import com.hizvoice.filemanger.ui.browse.openFile
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import com.hizvoice.filemanger.ui.components.OperationProgressDialog
import com.hizvoice.filemanger.ui.components.rememberOperationProgress
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import com.hizvoice.filemanger.ui.components.dragSelectGrid
import com.hizvoice.filemanger.ui.components.dragSelectKey
import com.hizvoice.filemanger.ui.components.dragSelectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { actions() }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

// ---- Deletion-candidate previews (V1.2.0) -----------------------------
//
// Hizvoice rule: anything being deleted must show a preview
// thumbnail (image / video frame / APK icon / type icon) — no
// second guessing. Junk, Duplicates, Group files and Trash all
// render candidates through the two composables below, and the
// Smart Cleaner (next stage) MUST reuse them for its candidates
// too. Thumbnails come from FileLeadingVisual (Coil image cache,
// cached video frames / audio artwork / APK icons, type-icon
// placeholder while loading and on error) — no second loader.
//
// Tapping the thumbnail opens the same viewer Browse opens
// (image viewer / player / APK viewer / PDF / text / archive …)
// via Browse's openFile routing, WITHOUT toggling selection:
// the thumbnail's own clickable consumes the tap before the
// card/row toggle sees it. Long-press drag-select is unaffected:
// DragSelect observes in the Initial pass and consumes the up
// after a long-press, so neither preview nor toggle fires at
// the end of a drag. Folders show the folder icon and are not
// tappable (nothing to preview; the tap still toggles).

/** Preview entry for a live candidate file. */
internal fun candidateEntry(file: File): FileEntry = FileEntry(file)

/**
 * Preview entry for a Trash item: thumbnail/viewer read the
 * stored copy in the trash dir, while the original name drives
 * the type (the stored name is "<id>__<original name>", so the
 * extension survives either way). A missing/unreadable stored
 * copy degrades to the type icon via FileLeadingVisual.
 */
internal fun trashEntry(item: TrashItem): FileEntry = FileEntry(
    file = item.trashedFile,
    name = item.name,
    isDirectory = item.isDirectory,
    sizeBytes = item.sizeBytes,
    extension = File(item.name).extension.lowercase()
)

/** Leading thumbnail for a candidate list row (tap = preview). */
@Composable
internal fun DeletionCandidateThumbnail(
    entry: FileEntry,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp
) {
    Box(
        modifier = modifier.then(
            if (entry.isDirectory) Modifier
            else Modifier.clickable { onPreview() }
        )
    ) {
        FileLeadingVisual(entry, size = size)
    }
}

/**
 * Card-top preview area for a candidate grid card (tap =
 * preview). When [checked]/[onToggle] are given the round
 * checkbox overlays the top-start corner and keeps its own
 * tap; Group files passes neither (selection is per group).
 */
@Composable
internal fun DeletionCandidateGridPreview(
    entry: FileEntry,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    onToggle: (() -> Unit)? = null,
    previewHeight: Dp = 104.dp,
    thumbSize: Dp = 96.dp
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(previewHeight)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (entry.isDirectory) Modifier
                else Modifier.clickable { onPreview() }
            )
    ) {
        FileLeadingVisual(entry, size = thumbSize)
        if (checked != null && onToggle != null) {
            RoundCheckbox(
                checked = checked,
                onCheckedChange = { onToggle() },
                modifier = Modifier.align(Alignment.TopStart)
            )
        }
    }
}

/**
 * Preview viewer state for the Clean tools, hosted locally in
 * each tool screen instead of routed through FilesApp.
 *
 * Why not FilesApp's handlers: FilesApp renders viewers by
 * early-returning before its Scaffold, which disposes the whole
 * Clean tab. Returning from a preview would then lose the scan
 * and the user's selection — and Junk/Duplicates would rescan
 * and re-check their defaults, silently re-arming items the
 * user had just unchecked after previewing them. Hosting the
 * same viewer screens here (same openFile routing, same
 * screens FilesApp shows) keeps scan + selection intact under
 * the preview. Smart Cleaner must reuse this host too.
 */
internal class CleanPreviewState {
    var image by mutableStateOf<Pair<List<File>, File>?>(null)
    var media by mutableStateOf<Pair<List<File>, File>?>(null)
    var apk by mutableStateOf<File?>(null)
    var pdf by mutableStateOf<File?>(null)
    var text by mutableStateOf<File?>(null)
    var structured by mutableStateOf<File?>(null)
    var archive by mutableStateOf<File?>(null)
    var payload by mutableStateOf<File?>(null)
    var database by mutableStateOf<File?>(null)
    var installSplit by mutableStateOf<File?>(null)

    val isOpen: Boolean
        get() = image != null || media != null || apk != null ||
            pdf != null || text != null || structured != null ||
            archive != null || payload != null ||
            database != null || installSplit != null

    fun handlers(): OpenHandlers = OpenHandlers(
        onText = { text = it },
        onPdf = { pdf = it },
        onMedia = { file, queue -> media = queue to file },
        onPayload = { payload = it },
        onInstallSplit = { installSplit = it },
        onArchive = { archive = it },
        onImage = { file, queue -> image = queue to file },
        onStructured = { structured = it },
        onApk = { apk = it },
        onDatabase = { database = it }
    )

    /**
     * Opens [entry] exactly as Browse does; image/media queues
     * are the candidate list's images/media in displayed order
     * so the viewer/player can swipe/advance through candidates.
     */
    fun open(
        context: android.content.Context,
        entry: FileEntry,
        candidates: List<FileEntry>,
        onInfo: (String) -> Unit
    ) {
        val mediaQueue = candidates
            .filter { !it.isDirectory &&
                com.hizvoice.filemanger.ui.player.isMediaFile(it.file) }
            .map { it.file }
        val imageQueue = candidates
            .filter { !it.isDirectory &&
                com.hizvoice.filemanger.ui.reader.isImageFile(it.file) }
            .map { it.file }
        openFile(context, entry, handlers(), onInfo, mediaQueue, imageQueue)
    }
}

@Composable
internal fun rememberCleanPreview(
    onBarVisibilityChange: (Boolean) -> Unit
): CleanPreviewState {
    val preview = remember { CleanPreviewState() }
    // Preview covers the tool; hide the tab bar like FilesApp's
    // full-screen viewers do, restore it on close/dispose.
    LaunchedEffect(preview.isOpen) {
        onBarVisibilityChange(!preview.isOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onBarVisibilityChange(true) }
    }
    return preview
}

/**
 * Renders the open preview viewer, if any. Returns true when a
 * preview is showing (the tool screen returns early, keeping
 * its scan/selection state composed underneath).
 */
@Composable
internal fun CleanPreviewHost(preview: CleanPreviewState): Boolean {
    val context = LocalContext.current
    val image = preview.image
    if (image != null) {
        BackHandler { preview.image = null }
        com.hizvoice.filemanger.ui.reader.ImageViewerScreen(
            queue = image.first,
            startFile = image.second,
            onBack = { preview.image = null }
        )
        return true
    }
    val media = preview.media
    if (media != null) {
        BackHandler { preview.media = null }
        com.hizvoice.filemanger.ui.player.PlayerScreen(
            queue = media.first,
            startFile = media.second,
            onBack = { preview.media = null }
        )
        return true
    }
    val apk = preview.apk
    if (apk != null) {
        BackHandler { preview.apk = null }
        com.hizvoice.filemanger.ui.system.ApkViewerScreen(
            file = apk,
            onBack = { preview.apk = null },
            onInstallBundle = {
                preview.apk = null
                preview.installSplit = it
            }
        )
        return true
    }
    val split = preview.installSplit
    if (split != null) {
        BackHandler { preview.installSplit = null }
        com.hizvoice.filemanger.ui.install.SplitInstallScreen(
            file = split,
            onBack = { preview.installSplit = null }
        )
        return true
    }
    val pdf = preview.pdf
    if (pdf != null) {
        BackHandler { preview.pdf = null }
        com.hizvoice.filemanger.ui.reader.PdfReaderScreen(
            file = pdf,
            onBack = { preview.pdf = null }
        )
        return true
    }
    val text = preview.text
    if (text != null) {
        BackHandler { preview.text = null }
        com.hizvoice.filemanger.ui.editor.CodeEditorScreen(
            file = text,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { preview.text = null }
        )
        return true
    }
    val structured = preview.structured
    if (structured != null) {
        BackHandler { preview.structured = null }
        com.hizvoice.filemanger.ui.editor.StructuredViewerScreen(
            file = structured,
            rootEnabled = Settings.rootEnabled(context),
            onBack = { preview.structured = null },
            onEdit = {
                preview.structured = null
                preview.text = it
            }
        )
        return true
    }
    val archive = preview.archive
    if (archive != null) {
        BackHandler { preview.archive = null }
        com.hizvoice.filemanger.ui.archive.ArchiveScreen(
            archiveFile = archive,
            onBack = { preview.archive = null },
            // No Browse jump from inside a Clean tool; closing
            // the preview returns to the candidate list.
            onOpenFolder = { preview.archive = null }
        )
        return true
    }
    val payload = preview.payload
    if (payload != null) {
        BackHandler { preview.payload = null }
        com.hizvoice.filemanger.ui.rom.PayloadScreen(
            file = payload,
            onBack = { preview.payload = null }
        )
        return true
    }
    val database = preview.database
    if (database != null) {
        BackHandler { preview.database = null }
        com.hizvoice.filemanger.ui.system.SqliteViewerScreen(
            file = database,
            onBack = { preview.database = null }
        )
        return true
    }
    return false
}

// ---- Trash (V1.0.9 redesign, Google Files style) ----------------------

@Composable
fun TrashScreen(
    onBack: () -> Unit,
    onBarVisibilityChange: (Boolean) -> Unit = {}
) {
    val preview = rememberCleanPreview(onBarVisibilityChange)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<TrashItem>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    // V1.5.15: restore/delete/empty progress.
    val operationProgress = rememberOperationProgress()
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    // Drag-select (V1.2.0): list state + pre-drag selection snapshot.
    val trashListState = rememberLazyListState()
    var dragSnapshot by remember { mutableStateOf<List<String>>(emptyList()) }
    var grid by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.TRASH, ViewMode.GRID) ==
                ViewMode.GRID
        )
    }

    LaunchedEffect(refreshKey) {
        items = withContext(Dispatchers.IO) { TrashRepository.list() }
        selected.retainAll(items.map { it.id }.toSet())
    }

    if (CleanPreviewHost(preview)) return

    val selectedItems = items.filter { it.id in selected }
    val allSelected = items.isNotEmpty() && selected.size == items.size

    fun restoreSelected() {
        val targets = selectedItems
        scope.launch {
            val (done, failed) = operationProgress.run(
                title = "Restoring…",
                totalItems = targets.size,
                totalBytes = targets.sumOf { it.sizeBytes }
            ) { report ->
                withContext(Dispatchers.IO) {
                    TrashRepository.restoreWithProgress(targets, report)
                }
            }
            operationProgress.finish(failed.map { it.name })
            message = "Restored $done item(s)" +
                if (failed.isNotEmpty()) {
                    " — ${failed.size} failed"
                } else ""
            selected.clear()
            refreshKey++
        }
    }

    fun deleteSelected() {
        val targets = selectedItems
        scope.launch {
            val (done, failed) = operationProgress.run(
                title = "Deleting forever…",
                totalItems = targets.size,
                totalBytes = targets.sumOf { it.sizeBytes }
            ) { report ->
                withContext(Dispatchers.IO) {
                    TrashRepository.deleteForeverWithProgress(
                        targets, report
                    )
                }
            }
            operationProgress.finish(failed.map { it.name })
            message = "Deleted $done item(s) forever" +
                if (failed.isNotEmpty()) {
                    " — ${failed.size} failed"
                } else ""
            selected.clear()
            refreshKey++
        }
    }

    ToolScaffold(
        "Trash", onBack,
        actions = {
            ViewModeToggle(
                if (grid) ViewMode.GRID else ViewMode.LIST,
                ViewContexts.TRASH
            ) { mode -> grid = mode == ViewMode.GRID }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "Deleted items stay here for ${Settings.trashRetentionDays(context)} days (Settings → Recycle Bin), then are removed for good.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "${items.size} item(s) · " +
                    FileEntry.formatSize(items.sumOf { it.sizeBytes }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            // V1.1.0 (Hizvoice): Grid toggle + Empty all are pill
            // buttons like Restore/Delete, not plain text links.
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { confirmEmpty = true },
                    enabled = items.isNotEmpty(),
                    shape = PillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier.weight(1f).height(PillHeight)
                ) { Text("Empty all") }
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (items.isEmpty()) {
                Text("Trash is empty.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            if (allSelected) selected.clear()
                            else {
                                selected.clear()
                                selected.addAll(items.map { it.id })
                            }
                        }
                        .padding(vertical = 6.dp)
                ) {
                    RoundCheckbox(checked = allSelected, onCheckedChange = {
                        if (allSelected) selected.clear()
                        else {
                            selected.clear()
                            selected.addAll(items.map { it.id })
                        }
                    })
                    Text(
                        "All items",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                    if (selected.isNotEmpty()) {
                        Text(
                            "  ·  ${selected.size} selected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                // Sections grouped by days left, soonest expiry last
                // section order = most days left first (newest first).
                val sections = items.groupBy { it.daysLeft }
                    .toSortedMap(compareByDescending { it })
                // Drag-select index space = flattened section order
                // (headers carry no dragSelectKey, so they are
                // skipped by the gesture and ranges flow across
                // sections).
                val flatItems = sections.values.flatten()
                val sectionOffsets = mutableMapOf<Long, Int>()
                var runningOffset = 0
                for ((days, sectionItems) in sections) {
                    sectionOffsets[days] = runningOffset
                    runningOffset += sectionItems.size
                }
                LazyColumn(
                    state = trashListState,
                    modifier = Modifier.weight(1f).dragSelectList(
                        state = trashListState,
                        totalCount = flatItems.size,
                        columns = if (grid) 3 else 1,
                        isSelected = { index ->
                            flatItems.getOrNull(index)?.id in selected
                        },
                        onDragStart = { _, _ -> dragSnapshot = selected.toList() },
                        onDragRange = { range, select ->
                            val rangeIds =
                                range.mapNotNull { flatItems.getOrNull(it)?.id }
                            val rangeSet = rangeIds.toSet()
                            selected.clear()
                            selected.addAll(
                                if (select) (dragSnapshot + rangeIds).distinct()
                                else dragSnapshot.filterNot { it in rangeSet }
                            )
                        }
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sections.forEach { (daysLeft, sectionItems) ->
                        item(key = "header-$daysLeft") {
                            Text(
                                when (daysLeft) {
                                    0L -> "Deletes today"
                                    1L -> "1 day left"
                                    else -> "$daysLeft days left"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        if (grid) {
                            items(
                                count = (sectionItems.size + 2) / 3,
                                key = {
                                    dragSelectKey(
                                        (sectionOffsets[daysLeft] ?: 0) + it * 3
                                    )
                                }
                            ) { rowIndex ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    sectionItems.chunked(3)[rowIndex].forEach { item ->
                                        TrashGridCell(
                                            item = item,
                                            checked = item.id in selected,
                                            onToggle = {
                                                if (item.id in selected) {
                                                    selected.remove(item.id)
                                                } else selected.add(item.id)
                                            },
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    trashEntry(item),
                                                    items.map { trashEntry(it) }
                                                ) { message = it }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - sectionItems.chunked(3)[rowIndex].size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        } else {
                            itemsIndexed(
                                sectionItems,
                                key = { index, _ ->
                                    dragSelectKey(
                                        (sectionOffsets[daysLeft] ?: 0) + index
                                    )
                                }
                            ) { _, item ->
                                TrashRow(
                                    item = item,
                                    checked = item.id in selected,
                                    onToggle = {
                                        if (item.id in selected) {
                                            selected.remove(item.id)
                                        } else selected.add(item.id)
                                    },
                                    onPreview = {
                                        preview.open(
                                            context,
                                            trashEntry(item),
                                            items.map { trashEntry(it) }
                                        ) { message = it }
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                ) {
                    Button(
                        onClick = { restoreSelected() },
                        enabled = selected.isNotEmpty(),
                        shape = PillShape,
                        modifier = Modifier.weight(1f).height(PillHeight)
                    ) { Text("Restore") }
                    OutlinedButton(
                        onClick = { confirmDeleteSelected = true },
                        enabled = selected.isNotEmpty(),
                        shape = PillShape,
                        modifier = Modifier.weight(1f).height(PillHeight)
                    ) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    OperationProgressDialog(operationProgress)

    if (confirmEmpty) {
        FilesAlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty all trash?") },
            text = {
                Text(
                    "All ${items.size} item(s) will be deleted permanently. " +
                        "This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    val targets = items
                    scope.launch {
                        val (done, failed) = operationProgress.run(
                            title = "Emptying Trash…",
                            totalItems = targets.size,
                            totalBytes = targets.sumOf { it.sizeBytes }
                        ) { report ->
                            withContext(Dispatchers.IO) {
                                TrashRepository.emptyBinWithProgress(report)
                            }
                        }
                        operationProgress.finish(failed.map { it.name })
                        message = "Emptied — $done item(s) deleted" +
                            if (failed.isNotEmpty()) {
                                " — ${failed.size} failed"
                            } else ""
                        selected.clear()
                        refreshKey++
                    }
                }) { Text("Empty all") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmDeleteSelected) {
        FilesAlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("Delete forever?") },
            text = {
                Text(
                    "${selected.size} selected item(s) will be deleted " +
                        "permanently. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteSelected = false
                    deleteSelected()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteSelected = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun TrashRow(
    item: TrashItem,
    checked: Boolean,
    onToggle: () -> Unit,
    onPreview: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            RoundCheckbox(checked = checked, onCheckedChange = { onToggle() })
            Spacer(modifier = Modifier.padding(horizontal = 4.dp))
            // Thumbnail from the stored copy; tap previews it
            // without toggling selection.
            DeletionCandidateThumbnail(trashEntry(item), onPreview)
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    "${if (item.isDirectory && item.sizeBytes == 0L) "Empty folder" else item.sizeText} · From: ${item.originalPath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TrashGridCell(
    item: TrashItem,
    checked: Boolean,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.clickable { onToggle() }) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Card-top preview (3-column grid, so a touch
            // smaller than Junk/Duplicates); checkbox overlays
            // the corner, tap on the preview opens the viewer.
            DeletionCandidateGridPreview(
                entry = trashEntry(item),
                onPreview = onPreview,
                checked = checked,
                onToggle = onToggle,
                previewHeight = 84.dp,
                thumbSize = 76.dp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(item.name, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            Text(
                if (item.isDirectory && item.sizeBytes == 0L) "Empty folder"
                else item.sizeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}



// ---- Junk scan --------------------------------------------------------

@Composable
fun JunkScreen(
    onBack: () -> Unit,
    onBarVisibilityChange: (Boolean) -> Unit = {},
    onOpenLocation: (File) -> Unit = {}
) {
    val preview = rememberCleanPreview(onBarVisibilityChange)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Scanning…") }
    var items by remember { mutableStateOf<List<JunkItem>>(emptyList()) }
    val checked = remember { mutableStateListOf<File>() }
    // Drag-select (V1.2.0): states for both view modes + snapshot.
    val junkListState = rememberLazyListState()
    val junkGridState = rememberLazyGridState()
    var dragSnapshot by remember { mutableStateOf<List<File>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    // V1.5.15: move-to-trash progress.
    val operationProgress = rememberOperationProgress()
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.JUNK, ViewMode.GRID)
        )
    }
    var menuJunk by remember { mutableStateOf<JunkItem?>(null) }

    LaunchedEffect(Unit) {
        val roots = FileRepository.storageVolumes(context).map { it.root }
        items = withContext(Dispatchers.IO) {
            CleanRepository.scanJunk(roots) { phase ->
                scope.launch(Dispatchers.Main) { status = phase }
            }
        }
        checked.clear()
        items.filter { it.group.checkedByDefault }.forEach { checked += it.file }
        scanning = false
    }

    if (CleanPreviewHost(preview)) return

    OperationProgressDialog(operationProgress)

    menuJunk?.let { junk ->
        FilesAlertDialog(
            onDismissRequest = { menuJunk = null },
            title = { Text(junk.file.name, maxLines = 2) },
            text = {
                Column {
                    Text(junk.file.absolutePath, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        menuJunk = null
                        onOpenLocation(junk.file)
                    }) { Text("Open location") }
                    TextButton(onClick = {
                        menuJunk = null
                        preview.open(
                            context, candidateEntry(junk.file),
                            items.map { candidateEntry(it.file) }
                        ) { message = it }
                    }) { Text("Preview") }
                }
            },
            confirmButton = {
                TextButton(onClick = { menuJunk = null }) { Text("Close") }
            }
        )
    }

    ToolScaffold(
        "Junk files", onBack,
        actions = {
            ViewModeToggle(viewMode, ViewContexts.JUNK) { viewMode = it }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (scanning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(status, modifier = Modifier.padding(start = 12.dp))
                }
            } else {
                val selectedSize = items.filter { checked.contains(it.file) }.sumOf { it.sizeBytes }
                Text(
                    "Selected: ${FileEntry.formatSize(selectedSize)} · cleaned items go to the Trash (${Settings.trashRetentionDays(context)} days).",
                    style = MaterialTheme.typography.bodyMedium
                )
                message?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Spacer(modifier = Modifier.height(12.dp))
                // Drag-select index space = groups flattened in
                // display order; group headers carry no
                // dragSelectKey and are skipped by the gesture.
                // Note some groups are checked by default, so a
                // long-press on a checked item drag-DESELECTS.
                val junkGroups = JunkGroup.values()
                    .map { group -> group to items.filter { it.group == group } }
                    .filter { it.second.isNotEmpty() }
                val flatJunk = junkGroups.flatMap { it.second }
                val junkOffsets = mutableMapOf<JunkGroup, Int>()
                var junkRunning = 0
                for ((group, groupItems) in junkGroups) {
                    junkOffsets[group] = junkRunning
                    junkRunning += groupItems.size
                }
                val junkIsSelected: (Int) -> Boolean = { index ->
                    flatJunk.getOrNull(index)?.file in checked
                }
                val junkOnDragStart: (Int, Boolean) -> Unit = { _, _ ->
                    dragSnapshot = checked.toList()
                }
                val junkOnDragRange: (IntRange, Boolean) -> Unit = { range, select ->
                    val rangeFiles =
                        range.mapNotNull { flatJunk.getOrNull(it)?.file }
                    val rangeSet = rangeFiles.toSet()
                    checked.clear()
                    checked.addAll(
                        if (select) (dragSnapshot + rangeFiles).distinct()
                        else dragSnapshot.filterNot { it in rangeSet }
                    )
                }
                if (items.isEmpty()) {
                    Text("No junk found. Storage is clean.", style = MaterialTheme.typography.bodyMedium)
                } else if (viewMode == ViewMode.GRID) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        state = junkGridState,
                        modifier = Modifier.weight(1f).dragSelectGrid(
                            state = junkGridState,
                            totalCount = flatJunk.size,
                            isSelected = junkIsSelected,
                            onDragStart = junkOnDragStart,
                            onDragRange = junkOnDragRange
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        junkGroups.forEach { (group, groupItems) ->
                            item(span = { GridItemSpan(2) }) {
                                Text(
                                    "${group.label} · ${FileEntry.formatSize(groupItems.sumOf { it.sizeBytes })}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            gridItemsIndexed(
                                groupItems,
                                key = { index, _ ->
                                    dragSelectKey((junkOffsets[group] ?: 0) + index)
                                }
                            ) { _, junk ->
                                val isChecked = checked.contains(junk.file)
                                Card(modifier = Modifier.fillMaxWidth().clickable {
                                    if (isChecked) checked.remove(junk.file)
                                    else checked.add(junk.file)
                                }) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        DeletionCandidateGridPreview(
                                            entry = candidateEntry(junk.file),
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    candidateEntry(junk.file),
                                                    items.map {
                                                        candidateEntry(it.file)
                                                    }
                                                ) { message = it }
                                            },
                                            checked = isChecked,
                                            onToggle = {
                                                if (isChecked) {
                                                    checked.remove(junk.file)
                                                } else checked.add(junk.file)
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(junk.file.name, maxLines = 2,
                                            style = MaterialTheme.typography.bodyMedium)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(junk.sizeText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f))
                                            IconButton(onClick = { menuJunk = junk }) {
                                                Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${junk.file.name}")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val targets = checked.toList()
                                val totalBytes =
                                    withContext(Dispatchers.IO) {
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
                                operationProgress.finish(
                                    failed.map { it.name }
                                )
                                items = items.filter {
                                    !targets.contains(it.file) ||
                                        failed.contains(it.file)
                                }
                                checked.clear()
                                message = "Moved ${trashedItems.size} " +
                                    "item(s) to the Trash" +
                                    if (failed.isNotEmpty()) {
                                        " — ${failed.size} failed"
                                    } else ""
                            }
                        },
                        enabled = checked.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Clean selected (${FileEntry.formatSize(selectedSize)})") }
                } else {
                    LazyColumn(
                        state = junkListState,
                        modifier = Modifier.weight(1f).dragSelectList(
                            state = junkListState,
                            totalCount = flatJunk.size,
                            columns = 1,
                            isSelected = junkIsSelected,
                            onDragStart = junkOnDragStart,
                            onDragRange = junkOnDragRange
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        junkGroups.forEach { (group, groupItems) ->
                            item {
                                Text(
                                    "${group.label} · ${FileEntry.formatSize(groupItems.sumOf { it.sizeBytes })}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            itemsIndexed(
                                groupItems,
                                key = { index, _ ->
                                    dragSelectKey((junkOffsets[group] ?: 0) + index)
                                }
                            ) { _, junk ->
                                val isChecked = checked.contains(junk.file)
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clickable {
                                                if (isChecked) checked.remove(junk.file)
                                                else checked.add(junk.file)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        RoundCheckbox(
                                            checked = isChecked,
                                            onCheckedChange = { value ->
                                                if (value) checked.add(junk.file)
                                                else checked.remove(junk.file)
                                            }
                                        )
                                        DeletionCandidateThumbnail(
                                            entry = candidateEntry(junk.file),
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    candidateEntry(junk.file),
                                                    items.map {
                                                        candidateEntry(it.file)
                                                    }
                                                ) { message = it }
                                            }
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f)
                                                .padding(start = 12.dp)
                                        ) {
                                            Text(junk.file.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                junk.file.absolutePath,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(junk.sizeText, style = MaterialTheme.typography.bodyMedium)
                                        IconButton(onClick = { menuJunk = junk }) {
                                            Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${junk.file.name}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val targets = checked.toList()
                                val totalBytes =
                                    withContext(Dispatchers.IO) {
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
                                operationProgress.finish(
                                    failed.map { it.name }
                                )
                                items = items.filter {
                                    !targets.contains(it.file) ||
                                        failed.contains(it.file)
                                }
                                checked.clear()
                                message = "Moved ${trashedItems.size} " +
                                    "item(s) to the Trash" +
                                    if (failed.isNotEmpty()) {
                                        " — ${failed.size} failed"
                                    } else ""
                            }
                        },
                        enabled = checked.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Clean selected (${FileEntry.formatSize(selectedSize)})") }
                }
            }
        }
    }
}

// ---- Duplicates -------------------------------------------------------

@Composable
fun DuplicatesScreen(
    onBack: () -> Unit,
    onBarVisibilityChange: (Boolean) -> Unit = {}
) {
    val preview = rememberCleanPreview(onBarVisibilityChange)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Scanning…") }
    var groups by remember { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    val checked = remember { mutableStateListOf<File>() }
    var message by remember { mutableStateOf<String?>(null) }
    // V1.5.15: move-to-trash progress.
    val operationProgress = rememberOperationProgress()
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.DUPLICATES, ViewMode.GRID)
        )
    }

    LaunchedEffect(Unit) {
        val roots = FileRepository.storageVolumes(context).map { it.root }
        groups = withContext(Dispatchers.IO) {
            CleanRepository.findDuplicates(roots) { phase ->
                scope.launch(Dispatchers.Main) { status = phase }
            }
        }
        checked.clear()
        // Default: keep the newest copy in each group, trash the rest.
        groups.forEach { group -> checked += group.files.drop(1) }
        scanning = false
    }

    if (CleanPreviewHost(preview)) return

    OperationProgressDialog(operationProgress)

    ToolScaffold(
        "Duplicates", onBack,
        actions = {
            ViewModeToggle(viewMode, ViewContexts.DUPLICATES) { viewMode = it }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (scanning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(status, modifier = Modifier.padding(start = 12.dp))
                }
            } else {
                val selectedSize = groups.flatMap { it.files }
                    .filter { checked.contains(it) }
                    .sumOf { it.length() }
                Text(
                    "Identical files (same size + SHA-256). The newest copy is kept by default; " +
                        "removed copies go to the Trash.",
                    style = MaterialTheme.typography.bodyMedium
                )
                message?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Spacer(modifier = Modifier.height(12.dp))
                if (groups.isEmpty()) {
                    Text("No duplicates found.", style = MaterialTheme.typography.bodyMedium)
                } else if (viewMode == ViewMode.GRID) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groups.forEachIndexed { index, group ->
                            item(span = { GridItemSpan(2) }) {
                                Text(
                                    "Group ${index + 1} · ${group.files.size} copies · " +
                                        "wasted ${FileEntry.formatSize(group.wastedBytes)}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            gridItems(group.files) { file ->
                                val isChecked = checked.contains(file)
                                Card(modifier = Modifier.fillMaxWidth().clickable {
                                    if (isChecked) checked.remove(file)
                                    else checked.add(file)
                                }) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        DeletionCandidateGridPreview(
                                            entry = candidateEntry(file),
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    candidateEntry(file),
                                                    groups.flatMap { it.files }
                                                        .map {
                                                            candidateEntry(it)
                                                        }
                                                ) { message = it }
                                            },
                                            checked = isChecked,
                                            onToggle = {
                                                if (isChecked) {
                                                    checked.remove(file)
                                                } else checked.add(file)
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(file.name, maxLines = 2,
                                            style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            if (isChecked) file.parentFile?.name ?: ""
                                            else "Keep · ${file.parentFile?.name ?: ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val targets = checked.toList()
                                val totalBytes =
                                    withContext(Dispatchers.IO) {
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
                                operationProgress.finish(
                                    failed.map { it.name }
                                )
                                groups = groups.map { group ->
                                    group.copy(
                                        files = group.files.filter {
                                            !targets.contains(it) ||
                                                failed.contains(it)
                                        }
                                    )
                                }.filter { it.files.size > 1 }
                                checked.clear()
                                message =
                                    "Moved ${trashedItems.size} " +
                                        "duplicate(s) to the Trash" +
                                        if (failed.isNotEmpty()) {
                                            " — ${failed.size} failed"
                                        } else ""
                            }
                        },
                        enabled = checked.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Remove selected (${FileEntry.formatSize(selectedSize)})") }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groups.forEachIndexed { index, group ->
                            item {
                                Text(
                                    "Group ${index + 1} · ${group.files.size} copies · " +
                                        "${FileEntry.formatSize(group.sizeBytes)} each · " +
                                        "wasted ${FileEntry.formatSize(group.wastedBytes)}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            items(group.files) { file ->
                                val isChecked = checked.contains(file)
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clickable {
                                                if (isChecked) checked.remove(file)
                                                else checked.add(file)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        RoundCheckbox(
                                            checked = isChecked,
                                            onCheckedChange = { value ->
                                                if (value) checked.add(file) else checked.remove(file)
                                            }
                                        )
                                        DeletionCandidateThumbnail(
                                            entry = candidateEntry(file),
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    candidateEntry(file),
                                                    groups.flatMap { it.files }
                                                        .map {
                                                            candidateEntry(it)
                                                        }
                                                ) { message = it }
                                            }
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f)
                                                .padding(start = 12.dp)
                                        ) {
                                            Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                file.absolutePath,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (!isChecked) {
                                            Text(
                                                "Keep",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                val targets = checked.toList()
                                val totalBytes =
                                    withContext(Dispatchers.IO) {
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
                                operationProgress.finish(
                                    failed.map { it.name }
                                )
                                groups = groups.map { group ->
                                    group.copy(
                                        files = group.files.filter {
                                            !targets.contains(it) ||
                                                failed.contains(it)
                                        }
                                    )
                                }.filter { it.files.size > 1 }
                                checked.clear()
                                message =
                                    "Moved ${trashedItems.size} " +
                                        "duplicate(s) to the Trash" +
                                        if (failed.isNotEmpty()) {
                                            " — ${failed.size} failed"
                                        } else ""
                            }
                        },
                        enabled = checked.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Remove selected (${FileEntry.formatSize(selectedSize)})") }
                }
            }
        }
    }
}

// ---- Group files (V1.0.8, real implementation) ------------------------

@Composable
fun GroupFilesScreen(
    onBack: () -> Unit,
    onBarVisibilityChange: (Boolean) -> Unit = {}
) {
    val preview = rememberCleanPreview(onBarVisibilityChange)
    var previewInfo by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.GROUP_FILES, ViewMode.GRID)
        )
    }
    val scope = rememberCoroutineScope()
    val root = remember { FileRepository.internalStorageRoot() }
    var candidates by remember {
        mutableStateOf<List<com.hizvoice.filemanger.tools.DevTools.GroupCandidate>?>(null)
    }
    val checkedGroups = remember {
        mutableStateListOf<com.hizvoice.filemanger.tools.DevTools.FileGroup>()
    }
    var moving by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var resultText by remember { mutableStateOf<String?>(null) }
    var movedPairs by remember {
        mutableStateOf<List<Pair<File, File>>>(emptyList())
    }
    var cancelFlag by remember { mutableStateOf(false) }

    fun rescan() {
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                com.hizvoice.filemanger.tools.DevTools
                    .scanGroupCandidates(root)
            }
            candidates = found
            checkedGroups.clear()
            checkedGroups.addAll(found.map { it.group }.distinct())
        }
    }
    LaunchedEffect(Unit) { rescan() }

    if (CleanPreviewHost(preview)) return

    ToolScaffold(
        title = "Group files", onBack = onBack,
        actions = {
            ViewModeToggle(viewMode, ViewContexts.GROUP_FILES) { viewMode = it }
        }
    ) {
        val current = candidates
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                "Loose files in storage root and Download, grouped " +
                    "by type. Preview first — nothing moves until " +
                    "you tap Group.",
                style = MaterialTheme.typography.bodyMedium
            )
            previewInfo?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Spacer(modifier = Modifier.height(12.dp))
            when {
                current == null -> CircularProgressIndicator()
                current.isEmpty() -> Text(
                    "Nothing scattered — everything is already grouped."
                )
                else -> {
                    if (viewMode == ViewMode.GRID) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            com.hizvoice.filemanger.tools.DevTools.FileGroup
                                .entries.forEach { group ->
                                    val items = current.filter { it.group == group }
                                    if (items.isEmpty()) return@forEach
                                    item(span = { GridItemSpan(2) }) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                if (group in checkedGroups) {
                                                    checkedGroups.remove(group)
                                                } else checkedGroups.add(group)
                                            }.padding(vertical = 8.dp)
                                        ) {
                                            RoundCheckbox(
                                                checked = group in checkedGroups,
                                                onCheckedChange = {
                                                    if (group in checkedGroups) {
                                                        checkedGroups.remove(group)
                                                    } else checkedGroups.add(group)
                                                })
                                            Text(
                                                "${group.folderName} · ${items.size} file(s)",
                                                style = MaterialTheme.typography.titleSmall,
                                                modifier = Modifier.padding(start = 12.dp))
                                        }
                                    }
                                    gridItems(items, key = {
                                        it.file.absolutePath
                                    }) { candidate ->
                                        Card(modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                DeletionCandidateGridPreview(
                                                    entry = candidateEntry(
                                                        candidate.file
                                                    ),
                                                    onPreview = {
                                                        preview.open(
                                                            context,
                                                            candidateEntry(
                                                                candidate.file
                                                            ),
                                                            current.map {
                                                                candidateEntry(
                                                                    it.file
                                                                )
                                                            }
                                                        ) { previewInfo = it }
                                                    }
                                                )
                                                Spacer(
                                                    modifier = Modifier
                                                        .height(6.dp)
                                                )
                                                Text(candidate.file.name, maxLines = 2,
                                                    style = MaterialTheme.typography.bodyMedium)
                                                Text("→ ${group.folderName}/",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme
                                                        .onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                        }
                    } else LazyColumn(modifier = Modifier.weight(1f)) {
                        com.hizvoice.filemanger.tools.DevTools.FileGroup
                            .entries.forEach { group ->
                                val items = current.filter {
                                    it.group == group
                                }
                                if (items.isEmpty()) return@forEach
                                item(key = "head-${group.name}") {
                                    Row(
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (group in checkedGroups) {
                                                    checkedGroups.remove(group)
                                                } else {
                                                    checkedGroups.add(group)
                                                }
                                            }
                                            .padding(vertical = 8.dp)
                                    ) {
                                        RoundCheckbox(
                                            checked = group in checkedGroups,
                                            onCheckedChange = {
                                                if (group in checkedGroups) {
                                                    checkedGroups.remove(group)
                                                } else {
                                                    checkedGroups.add(group)
                                                }
                                            }
                                        )
                                        Text(
                                            "${group.folderName} · " +
                                                "${items.size} file(s) · " +
                                                FileEntry.formatSize(
                                                    items.sumOf {
                                                        it.file.length()
                                                    }
                                                ),
                                            style = MaterialTheme.typography
                                                .titleSmall,
                                            modifier = Modifier.padding(
                                                start = 12.dp
                                            )
                                        )
                                    }
                                }
                                items(items, key = {
                                    it.file.absolutePath
                                }) { candidate ->
                                    Row(
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                    ) {
                                        DeletionCandidateThumbnail(
                                            entry = candidateEntry(
                                                candidate.file
                                            ),
                                            onPreview = {
                                                preview.open(
                                                    context,
                                                    candidateEntry(
                                                        candidate.file
                                                    ),
                                                    current.map {
                                                        candidateEntry(
                                                            it.file
                                                        )
                                                    }
                                                ) { previewInfo = it }
                                            }
                                        )
                                        Text(
                                            "${candidate.file.name}  →  " +
                                                "${group.folderName}/",
                                            style = MaterialTheme
                                                .typography.bodySmall,
                                            color = MaterialTheme
                                                .colorScheme
                                                .onSurfaceVariant,
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                        )
                                    }
                                }
                            }
                    }
                    if (moving) {
                        Text(progressText)
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = { cancelFlag = true }) {
                            Text("Cancel")
                        }
                    } else {
                        Button(
                            enabled = checkedGroups.isNotEmpty(),
                            onClick = {
                                val selected = current.filter {
                                    it.group in checkedGroups
                                }
                                moving = true
                                cancelFlag = false
                                scope.launch {
                                    val result = withContext(
                                        Dispatchers.IO
                                    ) {
                                        com.hizvoice.filemanger.tools
                                            .DevTools.groupMove(
                                                root, selected,
                                                isCancelled = { cancelFlag },
                                                onProgress = { name, done, total ->
                                                    scope.launch {
                                                        progressText =
                                                            "$name ($done/$total)"
                                                    }
                                                }
                                            )
                                    }
                                    moving = false
                                    movedPairs = result.moved
                                    resultText = buildString {
                                        append(
                                            if (result.cancelled) {
                                                "Grouping cancelled. "
                                            } else "Grouped. "
                                        )
                                        append(
                                            "${result.moved.size} file(s) moved:\n"
                                        )
                                        result.moved.forEach { (from, to) ->
                                            append(
                                                "${from.name} → " +
                                                    "${to.parentFile?.name}/\n"
                                            )
                                        }
                                    }
                                    rescan()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Group selected") }
                    }
                }
            }
        }
    }

    resultText?.let { text ->
        FilesAlertDialog(
            onDismissRequest = { resultText = null },
            title = { Text("Group files") },
            text = {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .height(300.dp)
                )
            },
            confirmButton = {
                Row {
                    if (movedPairs.isNotEmpty()) {
                        TextButton(onClick = {
                            val pairs = movedPairs
                            resultText = null
                            scope.launch {
                                val restored = withContext(Dispatchers.IO) {
                                    com.hizvoice.filemanger.tools.DevTools
                                        .groupUndo(pairs)
                                }
                                movedPairs = emptyList()
                                resultText =
                                    "Undone — $restored file(s) put back."
                                rescan()
                            }
                        }) { Text("Undo") }
                    }
                    TextButton(onClick = { resultText = null }) {
                        Text("OK")
                    }
                }
            }
        )
    }
}
