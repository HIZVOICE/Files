package com.hizvoice.filemanger.ui.system

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.PillButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.DualStart
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.SortOrder
import com.hizvoice.filemanger.root.RootFiles
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.system.createSymlink
import com.hizvoice.filemanger.system.resolveLinkTarget
import com.hizvoice.filemanger.system.symlinkInfo
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskProgressRow
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.ui.browse.pasteFiles
import com.hizvoice.filemanger.ui.browse.ActionChipSheet
import com.hizvoice.filemanger.ui.browse.ExtractArchiveDialog
import com.hizvoice.filemanger.ui.browse.OpenHandlers
import com.hizvoice.filemanger.ui.browse.RowActions
import com.hizvoice.filemanger.ui.browse.openFile
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import com.hizvoice.filemanger.ui.player.isMediaFile
import com.hizvoice.filemanger.ui.reader.isImageFile
import com.hizvoice.filemanger.ui.share.copyPathToClipboard
import com.hizvoice.filemanger.ui.share.shareFilesDirect
import com.hizvoice.filemanger.ui.tools.ChecksumDialog
import com.hizvoice.filemanger.ui.tools.CreateArchiveDialog
import com.hizvoice.filemanger.ui.tools.SplitMergeDialog
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.root.RootShell
import com.hizvoice.filemanger.system.HomeShortcuts
import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- Dual pane --------------------------------------------------------

/**
 * V1.5.28 MT-exact dual pane: both panes side-by-side always
 * (portrait too), path headers, .. parent, date/size rows,
 * bottom Back/Forward/New/Swap/Up for the active pane.
 * V1.5.35 (Hizvoice): bigger proper icons/thumbnails (shared
 * FileLeadingVisual, images/videos show thumbnails), tap a
 * file opens/plays it like Browse, long-press or ⋮ opens the
 * full Browse menu (ActionChipSheet + RowActions) — not only
 * copy/move. Copy/Move in that menu transfer to the other
 * pane; Select arms the transfer row. Default both
 * Internal; root granted + root mode + start=Root (or Last with a
 * saved root pane) opens pane A at / and B Internal. Start mode
 * and per-pane folders persist in Settings.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DualPaneScreen(
    onBack: () -> Unit,
    embedded: Boolean = false,
    handlers: OpenHandlers = OpenHandlers(
        onText = {}, onPdf = {}, onMedia = { _, _ -> },
        onPayload = {}, onInstallSplit = {}
    ),
    onMoveToVault: (List<File>) -> Unit = {},
    onOpenSystem: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val internal = remember { FileRepository.internalStorageRoot() }
    val roots = remember { FileRepository.storageVolumes(context).map { it.root } }
    val showHidden = remember { Settings.showHidden(context) }
    val rootEnabled = remember { Settings.rootEnabled(context) }
    val startMode = remember { Settings.dualStart(context) }
    fun initialDir(pane: Int): File = when (startMode) {
        DualStart.INTERNAL -> internal
        DualStart.ROOT -> if (pane == 0 && rootEnabled) File("/") else internal
        DualStart.LAST -> Settings.dualDir(context, pane)?.let { File(it) }
            ?.takeIf { it.absolutePath == "/" || it.isDirectory }
            ?: if (pane == 0 && rootEnabled) File("/") else internal
    }
    var dirA by remember { mutableStateOf(initialDir(0)) }
    var dirB by remember { mutableStateOf(initialDir(1)) }
    var selectedA by remember { mutableStateOf<File?>(null) }
    var selectedB by remember { mutableStateOf<File?>(null) }
    var activePane by remember { mutableIntStateOf(0) }
    var backA by remember { mutableStateOf<List<File>>(emptyList()) }
    var backB by remember { mutableStateOf<List<File>>(emptyList()) }
    var fwdA by remember { mutableStateOf<List<File>>(emptyList()) }
    var fwdB by remember { mutableStateOf<List<File>>(emptyList()) }
    var showNewFolder by remember { mutableStateOf(false) }
    // V1.5.35 full-menu state (pane that owns the entry kept
    // so Copy/Move know the other pane + dialogs refresh).
    var menuEntry by remember { mutableStateOf<Triple<Int, FileEntry, List<FileEntry>>?>(null) }
    var renameEntry by remember { mutableStateOf<FileEntry?>(null) }
    var deleteEntry by remember { mutableStateOf<FileEntry?>(null) }
    var propertiesEntry by remember { mutableStateOf<FileEntry?>(null) }
    var extractEntry by remember { mutableStateOf<FileEntry?>(null) }
    var checksumFile by remember { mutableStateOf<File?>(null) }
    var compressEntry by remember { mutableStateOf<Pair<Int, FileEntry>?>(null) }
    var splitMergeFile by remember { mutableStateOf<File?>(null) }
    var symlinkEntry by remember { mutableStateOf<FileEntry?>(null) }
    var compareFirst by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    fun setDir(pane: Int, dir: File, record: Boolean = true) {
        val cur = if (pane == 0) dirA else dirB
        if (record && cur.absolutePath != dir.absolutePath) {
            if (pane == 0) { backA = backA + cur; fwdA = emptyList() }
            else { backB = backB + cur; fwdB = emptyList() }
        }
        if (pane == 0) dirA = dir else dirB = dir
        Settings.setDualDir(context, pane, dir.absolutePath)
    }
    fun goBack(pane: Int) {
        val stack = if (pane == 0) backA else backB
        val prev = stack.lastOrNull() ?: return
        val cur = if (pane == 0) dirA else dirB
        if (pane == 0) { backA = stack.dropLast(1); fwdA = fwdA + cur }
        else { backB = stack.dropLast(1); fwdB = fwdB + cur }
        setDir(pane, prev, record = false)
    }
    fun goForward(pane: Int) {
        val stack = if (pane == 0) fwdA else fwdB
        val next = stack.lastOrNull() ?: return
        val cur = if (pane == 0) dirA else dirB
        if (pane == 0) { fwdA = stack.dropLast(1); backA = backA + cur }
        else { fwdB = stack.dropLast(1); backB = backB + cur }
        setDir(pane, next, record = false)
    }
    val scope = rememberCoroutineScope()
    val withNotifications = rememberNotificationGate()
    var transferTaskId by remember { mutableStateOf(BackgroundTasks.findRunning("paste:")?.id) }
    var transferHandledTaskId by remember { mutableStateOf<Long?>(null) }
    var transferHidden by remember { mutableStateOf(transferTaskId != null) }
    val transferTask = transferTaskId?.let { BackgroundTasks.tasks[it] }
    LaunchedEffect(transferTask?.id, transferTask?.status) {
        val current = transferTask ?: return@LaunchedEffect
        if (current.isRunning || transferHandledTaskId == current.id) return@LaunchedEffect
        transferHandledTaskId = current.id
        selectedA = null; selectedB = null; refreshKey++
        if (!transferHidden) message = when (current.status) {
            TaskStatus.SUCCEEDED -> current.resultMessage
            TaskStatus.CANCELLED -> "Transfer cancelled"
            TaskStatus.FAILED -> "Transfer failed: ${current.resultMessage}"
            TaskStatus.RUNNING -> null
        }
        transferHidden = false
    }
    fun transfer(from: File?, destDir: File, move: Boolean) {
        if (from == null) { message = "Tap a file to select it first (long-press a folder)."; return }
        if (transferTask?.isRunning == true) { message = "A transfer is already running."; return }
        withNotifications {
            transferHidden = false; transferHandledTaskId = null
            transferTaskId = BackgroundTasks.start(
                context = context,
                title = (if (move) "Move " else "Copy ") + from.name,
                key = "paste:" + destDir.absolutePath
            ) { handle ->
                val useRoot = rootEnabled &&
                    (RootFiles.needsRoot(from, roots) || RootFiles.destNeedsRoot(destDir, roots))
                val result = if (useRoot) {
                    RootFiles.pasteRoot(listOf(from), destDir, move, roots, rootEnabled) { n, d, t ->
                        handle.progress(n, d, t)
                    }
                } else {
                    pasteFiles(listOf(from), destDir, move) { pr ->
                        handle.progress(pr.currentName, pr.copiedBytes, pr.totalBytes)
                    }
                }
                "$result → ${destDir.name.ifBlank { "/" }}"
            }
        }
    }

    // V1.5.35: tap opens/plays like Browse (same openFile +
    // handlers, media/image queues from this pane, root files
    // copied to cache first).
    fun openEntry(pane: Int, entry: FileEntry, paneEntries: List<FileEntry>) {
        if (entry.isDirectory) { setDir(pane, entry.file); return }
        if (rootEnabled && RootFiles.needsRoot(entry.file, roots)) {
            scope.launch {
                val copy = withContext(Dispatchers.IO) {
                    RootFiles.copyToCache(context, entry.file)
                }
                if (copy != null) {
                    openFile(context, FileEntry(copy), handlers,
                        { message = it }, listOf(copy))
                } else message = "Could not read ${entry.name} with root."
            }
            return
        }
        val mediaQueue = paneEntries
            .filter { !it.isDirectory && isMediaFile(it.file) }
            .map { it.file }
        val imageQueue = paneEntries
            .filter { !it.isDirectory && isImageFile(it.file) }
            .map { it.file }
        openFile(context, entry, handlers, { message = it },
            mediaQueue, imageQueue)
    }
    fun openWithEntry(entry: FileEntry) {
        if (entry.isDirectory) return
        if (entry.extension == "apk" &&
            !Permissions.canInstallUnknownApps(context)) {
            message = "Allow Files to install unknown apps, then tap the APK again."
            context.startActivity(Permissions.installUnknownAppsIntent(context))
            return
        }
        fun launch(file: File) {
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file)
                val mime = context.contentResolver.getType(uri)
                    ?: MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(entry.extension) ?: "*/*"
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Open with"))
            } catch (_: ActivityNotFoundException) {
                message = "No app found to open ${entry.name}."
            } catch (_: IllegalArgumentException) {
                message = "Cannot open ${entry.name} from this location."
            }
        }
        if (rootEnabled && RootFiles.needsRoot(entry.file, roots)) {
            scope.launch {
                val copy = withContext(Dispatchers.IO) {
                    RootFiles.copyToCache(context, entry.file)
                }
                if (copy != null) launch(copy)
                else message = "Could not read ${entry.name} with root."
            }
        } else launch(entry.file)
    }
    fun shareEntry(entry: FileEntry) {
        if (rootEnabled && !entry.isDirectory &&
            RootFiles.needsRoot(entry.file, roots)) {
            scope.launch {
                val copy = withContext(Dispatchers.IO) {
                    RootFiles.copyToCache(context, entry.file)
                }
                if (copy != null) shareFilesDirect(context, listOf(copy)) {
                    message = it
                } else message = "Could not prepare ${entry.name} for sharing with root."
            }
        } else shareFilesDirect(context, listOf(entry.file)) { message = it }
    }
    // Full Browse menu actions for one dual-pane entry.
    fun dualRowActions(pane: Int, entry: FileEntry,
                       paneEntries: List<FileEntry>) = RowActions(
        onOpen = { openEntry(pane, entry, paneEntries) },
        onOpenWith = { openWithEntry(entry) },
        onCopy = {
            transfer(entry.file, if (pane == 0) dirB else dirA, false)
        },
        onMove = {
            transfer(entry.file, if (pane == 0) dirB else dirA, true)
        },
        onSelect = {
            if (pane == 0) selectedA = entry.file else selectedB = entry.file
            message = "Selected ${entry.name} — use Copy/Move row"
        },
        onShare = { shareEntry(entry) },
        onRename = { renameEntry = entry },
        onDelete = { deleteEntry = entry },
        onProperties = { propertiesEntry = entry },
        onExtract = { extractEntry = entry },
        onChecksum = { checksumFile = entry.file },
        onEdit = { handlers.onText(entry.file) },
        onHex = { handlers.onHex(entry.file) },
        onCompare = {
            val first = compareFirst
            if (first == null) {
                compareFirst = entry.file
                message = "Compare: now pick the second file (Compare again)"
            } else {
                compareFirst = null
                handlers.onCompare(first, entry.file)
            }
        },
        onCompress = { compressEntry = pane to entry },
        onSplitMerge = { splitMergeFile = entry.file },
        onSymlink = { symlinkEntry = entry },
        onBookmark = {
            message = if (Settings.toggleBookmark(
                    context, entry.file.absolutePath))
                "Bookmarked ${entry.name}" else "Bookmark removed"
        },
        onCopyPath = {
            copyPathToClipboard(context, entry.file.absolutePath)
            message = "Path copied"
        },
        onAddToHome = {
            message = HomeShortcuts.requestPin(context, entry.file)
        },
        onMoveToVault = { onMoveToVault(listOf(entry.file)) },
        onTerminalHere = {
            val dir = if (entry.isDirectory) entry.file
                else entry.file.parentFile
            onOpenSystem("terminal:" + (dir?.absolutePath ?: "/sdcard/Download"))
        },
        onOpenLocation = {
            entry.file.parentFile?.let { setDir(pane, it) }
        }
    )
    @Composable
    fun Pane(pane: Int, dir: File, selected: File?, onSelect: (File?) -> Unit, modifier: Modifier = Modifier) {
        var entries by remember(dir.absolutePath, refreshKey) { mutableStateOf<List<FileEntry>>(emptyList()) }
        var loading by remember(dir.absolutePath, refreshKey) { mutableStateOf(true) }
        LaunchedEffect(dir.absolutePath, refreshKey) {
            loading = true
            entries = withContext(Dispatchers.IO) {
                RootFiles.listDirSmart(dir, SortOrder.NAME, showHidden, rootEnabled, roots)
            }
            loading = false
        }
        val active = activePane == pane
        Column(modifier.fillMaxSize()) {
            // MT path header: full path, active pane highlighted
            Text(
                dir.absolutePath,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (active) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .clickable { activePane = pane }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            )
            if (loading) CircularProgressIndicator(Modifier.padding(8.dp))
            else LazyColumn(Modifier.fillMaxSize()) {
                // MT ".." parent row first
                if (dir.absolutePath != "/") item(key = ".." + pane) {
                    Row(Modifier.fillMaxWidth().clickable {
                        activePane = pane; dir.parentFile?.let { setDir(pane, it) }
                    }.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        FileLeadingVisual(FileEntry(dir), size = 36.dp)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text("..", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text("parent folder", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                }
                if (entries.isEmpty()) item {
                    Text("Empty or no access", Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
                items(entries, key = { it.file.absolutePath }) { entry ->
                    val isSel = selected?.absolutePath == entry.file.absolutePath
                    // V1.5.35: bigger proper icon/thumbnail,
                    // tap opens/plays, long-press/⋮ full menu.
                    Row(Modifier.fillMaxWidth()
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                            else androidx.compose.ui.graphics.Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                activePane = pane
                                onSelect(if (entry.isDirectory) null else entry.file)
                                openEntry(pane, entry, entries)
                            },
                            onLongClick = {
                                activePane = pane; onSelect(entry.file)
                                menuEntry = Triple(pane, entry, entries)
                            }
                        ).padding(start = 6.dp, top = 4.dp, bottom = 4.dp, end = 0.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        FileLeadingVisual(entry, size = 36.dp)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                entry.dateText + "  •  " +
                                    if (entry.isDirectory) "folder" else entry.sizeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(
                            onClick = {
                                activePane = pane; onSelect(entry.file)
                                menuEntry = Triple(pane, entry, entries)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Filled.MoreVert,
                                contentDescription = "More options for ${entry.name}",
                                modifier = Modifier.size(18.dp))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                }
            }
        }
    }
    val body: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
            transferTask?.takeIf { it.isRunning && !transferHidden }?.let { current ->
                Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                    TaskProgressRow(state = current, onHide = { transferHidden = true },
                        onCancel = { BackgroundTasks.cancel(current.id) })
                }
            }
            // MT: both panes always visible side-by-side, portrait too
            Row(Modifier.fillMaxWidth().weight(1f)) {
                Pane(0, dirA, selectedA, { selectedA = it }, Modifier.weight(1f))
                VerticalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                Pane(1, dirB, selectedB, { selectedB = it }, Modifier.weight(1f))
            }
            // Transfer row (selected file -> other pane)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PillButton(label = "Copy →", onClick = { transfer(selectedA, dirB, false) })
                PillButton(label = "Move →", onClick = { transfer(selectedA, dirB, true) })
                PillButton(label = "← Copy", onClick = { transfer(selectedB, dirA, false) })
                PillButton(label = "← Move", onClick = { transfer(selectedB, dirA, true) })
            }
            // MT bottom bar: Back | Forward | New | Swap | Up (active pane)
            Row(Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { goBack(activePane) },
                    enabled = (if (activePane == 0) backA else backB).isNotEmpty()) { Text("◀ Back") }
                TextButton(onClick = { goForward(activePane) },
                    enabled = (if (activePane == 0) fwdA else fwdB).isNotEmpty()) { Text("Forward ▶") }
                TextButton(onClick = { showNewFolder = true }) { Text("＋ New") }
                TextButton(onClick = {
                    val a = dirA; val b = dirB
                    val sa = selectedA; val sb = selectedB
                    val ba = backA; val bb = backB; val fa = fwdA; val fb = fwdB
                    backA = bb; backB = ba; fwdA = fb; fwdB = fa
                    selectedA = sb; selectedB = sa
                    setDir(0, b, record = false); setDir(1, a, record = false)
                }) { Text("⇄ Swap") }
                TextButton(onClick = {
                    val cur = if (activePane == 0) dirA else dirB
                    cur.parentFile?.let { setDir(activePane, it) }
                }, enabled = (if (activePane == 0) dirA else dirB).absolutePath != "/") { Text("↑ Up") }
            }
        }

        // ---- V1.5.35 full Browse menu + its dialogs ----
        menuEntry?.let { (pane, entry, paneEntries) ->
            ActionChipSheet(
                entry = entry,
                actions = dualRowActions(pane, entry, paneEntries),
                onDismiss = { menuEntry = null }
            )
        }
        renameEntry?.let { entry ->
            var newName by remember(entry.file.absolutePath) {
                mutableStateOf(entry.name)
            }
            FilesAlertDialog(
                onDismissRequest = { renameEntry = null },
                title = { Text("Rename") },
                text = {
                    OutlinedTextField(value = newName,
                        onValueChange = { newName = it },
                        singleLine = true, label = { Text("New name") })
                },
                confirmButton = {
                    TextButton(onClick = {
                        val trimmed = newName.trim()
                        renameEntry = null
                        if (trimmed.isBlank() || trimmed.contains('/') ||
                            trimmed == entry.name) {
                            message = "Rename cancelled"
                        } else scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val dest = File(entry.file.parentFile, trimmed)
                                if (rootEnabled &&
                                    RootFiles.needsRoot(entry.file, roots)) {
                                    RootShell.move(entry.file.absolutePath,
                                        dest.absolutePath,
                                        fixDestPerms = RootFiles
                                            .isUnderUserStorage(dest, roots))
                                } else entry.file.renameTo(dest)
                            }
                            message = if (ok) "Renamed to $trimmed"
                                else "Rename failed"
                            refreshKey++
                        }
                    }) { Text("Rename") }
                },
                dismissButton = {
                    TextButton(onClick = { renameEntry = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        deleteEntry?.let { entry ->
            FilesAlertDialog(
                onDismissRequest = { deleteEntry = null },
                title = { Text("Move to Trash?") },
                text = {
                    Text("\"${entry.name}\" will move to the Trash and " +
                        "stay there for " +
                        "${Settings.trashRetentionDays(context)} days.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        deleteEntry = null
                        scope.launch {
                            val rootTarget = rootEnabled &&
                                RootFiles.needsRoot(entry.file, roots)
                            val (trashed, failed) = withContext(Dispatchers.IO) {
                                if (rootTarget) {
                                    TrashRepository
                                        .moveToTrashRootWithProgress(
                                            listOf(entry.file)
                                        ) { _, _, _, _, _ -> }
                                } else {
                                    TrashRepository.moveToTrashWithProgress(
                                        listOf(entry.file)
                                    ) { _, _, _, _, _ -> }
                                }
                            }
                            message = if (trashed.isNotEmpty())
                                "Moved ${entry.name} to Trash"
                            else "Could not move ${entry.name} to Trash" +
                                if (failed.isNotEmpty())
                                    " (root path may need permanent delete in Browse)"
                                else ""
                            selectedA = null; selectedB = null
                            refreshKey++
                        }
                    }) { Text("Move") }
                },
                dismissButton = {
                    TextButton(onClick = { deleteEntry = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        propertiesEntry?.let { entry ->
            FilesAlertDialog(
                onDismissRequest = { propertiesEntry = null },
                title = { Text("Properties") },
                text = {
                    Column {
                        Text("Name: ${entry.name}")
                        Text("Path: ${entry.file.absolutePath}")
                        Text(if (entry.isDirectory) "Type: folder"
                            else "Size: ${entry.sizeText}")
                        Text("Modified: ${entry.dateTimeText}")
                        if (rootEnabled &&
                            RootFiles.needsRoot(entry.file, roots))
                            Text("Root path — operations use su")
                    }
                },
                confirmButton = {
                    TextButton(onClick = { propertiesEntry = null }) {
                        Text("Close")
                    }
                }
            )
        }
        extractEntry?.let { entry ->
            ExtractArchiveDialog(
                archiveFile = entry.file,
                onDismiss = { extractEntry = null },
                onOpenFolder = { dir ->
                    extractEntry = null; refreshKey++
                    setDir(activePane, dir)
                },
                onDone = { msg ->
                    extractEntry = null; refreshKey++; message = msg
                }
            )
        }
        checksumFile?.let { file ->
            ChecksumDialog(file = file,
                onDismiss = { checksumFile = null },
                onMessage = { message = it })
        }
        compressEntry?.let { (pane, entry) ->
            CreateArchiveDialog(
                sources = listOf(entry.file),
                destDir = if (pane == 0) dirA else dirB,
                onDismiss = { compressEntry = null },
                onDone = { msg ->
                    compressEntry = null; refreshKey++; message = msg
                }
            )
        }
        splitMergeFile?.let { file ->
            SplitMergeDialog(file = file,
                onDismiss = { splitMergeFile = null },
                onDone = { msg ->
                    splitMergeFile = null; refreshKey++; message = msg
                })
        }
        symlinkEntry?.let { entry ->
            SymlinkDialog(entry = entry, rootEnabled = rootEnabled,
                onDismiss = { symlinkEntry = null },
                onMessage = { message = it; refreshKey++ })
        }
        if (showNewFolder) {
            var name by remember { mutableStateOf("") }
            val target = if (activePane == 0) dirA else dirB
            FilesAlertDialog(
                onDismissRequest = { showNewFolder = false },
                title = { Text("New folder") },
                text = {
                    Column {
                        Text(target.absolutePath, style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = name, onValueChange = { name = it },
                            label = { Text("Folder name") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val clean = name.trim().replace("/", "")
                        showNewFolder = false
                        if (clean.isBlank()) { message = "Folder name is empty." }
                        else {
                            val ok = runCatching { File(target, clean).mkdirs() }.getOrDefault(false)
                            message = if (ok) "Created $clean" else "Could not create folder here (root/access?)"
                            refreshKey++
                        }
                    }) { Text("Create") }
                },
                dismissButton = { PillButton(label = "Cancel", onClick = { showNewFolder = false }) }
            )
        }
    }
    if (embedded) body(androidx.compose.foundation.layout.PaddingValues(0.dp))
    else Scaffold(topBar = { SystemTopBar("Dual pane", onBack) }) { padding -> body(padding) }
}

// ---- Symlink dialog ---------------------------------------------------

@Composable
fun SymlinkDialog(
    entry: FileEntry,
    rootEnabled: Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val info = remember(entry.file.absolutePath) { symlinkInfo(entry.file) }
    var linkName by remember { mutableStateOf(entry.name + "-link") }
    var linkDir by remember {
        mutableStateOf(entry.file.parent ?: "/storage/emulated/0")
    }
    FilesAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Symlink") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                InfoRow("Item", entry.file.absolutePath)
                if (info.isSymlink) {
                    InfoRow("Target", info.target ?: "—")
                    InfoRow(
                        "Resolved",
                        info.target?.let {
                            resolveLinkTarget(entry.file, it).absolutePath
                        } ?: "—"
                    )
                    InfoRow("Broken", if (info.broken) "YES — target missing" else "No")
                } else {
                    Text(
                        "Not a symlink. Create a link pointing to this item:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = linkName,
                        onValueChange = { linkName = it },
                        label = { Text("Link name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = linkDir,
                        onValueChange = { linkDir = it },
                        label = { Text("Link folder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!rootEnabled) {
                        Text(
                            "Root mode off: links work in writable folders only.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!info.isSymlink) {
                TextButton(onClick = {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            createSymlink(
                                entry.file,
                                File(linkDir.trim(), linkName.trim()),
                                rootEnabled
                            )
                        }
                        onMessage(msg)
                        onDismiss()
                    }
                }) { Text("Create link") }
            } else {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
