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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- Dual pane --------------------------------------------------------

/**
 * V1.5.28 MT-exact dual pane: both panes side-by-side always
 * (portrait too), path headers, .. parent, date/size rows,
 * bottom Back/Forward/New/Swap/Up for the active pane. Default both
 * Internal; root granted + root mode + start=Root (or Last with a
 * saved root pane) opens pane A at / and B Internal. Start mode
 * and per-pane folders persist in Settings.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DualPaneScreen(onBack: () -> Unit, embedded: Boolean = false) {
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
                    Column(Modifier.fillMaxWidth().clickable {
                        activePane = pane; dir.parentFile?.let { setDir(pane, it) }
                    }.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text("📁 ..", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        Text("parent folder", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                }
                if (entries.isEmpty()) item {
                    Text("Empty or no access", Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
                items(entries, key = { it.file.absolutePath }) { entry ->
                    val isSel = selected?.absolutePath == entry.file.absolutePath
                    Column(Modifier.fillMaxWidth()
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                            else androidx.compose.ui.graphics.Color.Transparent)
                        .combinedClickable(
                            onClick = {
                                activePane = pane
                                if (entry.isDirectory) setDir(pane, entry.file) else onSelect(entry.file)
                            },
                            onLongClick = { activePane = pane; onSelect(entry.file) }
                        ).padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text((if (entry.isDirectory) "📁 " else "📄 ") + entry.name,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            entry.dateText + "  •  " +
                                if (entry.isDirectory) "folder" else entry.sizeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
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
