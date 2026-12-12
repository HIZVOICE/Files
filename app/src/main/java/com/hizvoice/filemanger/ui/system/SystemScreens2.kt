package com.hizvoice.filemanger.ui.system

import com.hizvoice.filemanger.ui.components.PillButton
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.system.SizedItem
import com.hizvoice.filemanger.system.StorageReport
import com.hizvoice.filemanger.system.createSymlink
import com.hizvoice.filemanger.system.resolveLinkTarget
import com.hizvoice.filemanger.system.scanStorage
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

// ---- Storage analyzer -------------------------------------------------

/**
 * Last completed storage scan + its task, process-lifetime so the
 * scan (V1.2.0 BackgroundTasks) survives leaving the screen:
 * Hide/back no longer cancels it, and reopening shows the running
 * progress or the finished report instead of rescanning.
 */
private object StorageScanCache {
    @Volatile
    var report: StorageReport? = null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageAnalyzerScreen(
    onBack: () -> Unit,
    onOpenFolder: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val withNotifications = rememberNotificationGate()
    var report by remember { mutableStateOf(StorageScanCache.report) }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var taskId by remember {
        mutableStateOf(BackgroundTasks.findRunning("storage-analyzer")?.id)
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    var hidden by remember { mutableStateOf(false) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val scanning = task?.isRunning == true

    fun startScan() {
        if (scanning) return
        val showHidden = Settings.showHidden(context)
        handledTaskId = null
        hidden = false
        taskId = BackgroundTasks.start(
            context = context,
            title = "Storage analyzer scan",
            key = "storage-analyzer"
        ) { handle ->
            handle.progress("Scanning internal storage…", 0L, -1L)
            val result = scanStorage(
                FileRepository.internalStorageRoot(),
                showHidden
            )
            // scanStorage has no cancel poll: a cancel during the
            // walk discards the result here instead of caching it.
            handle.throwIfCancelled()
            StorageScanCache.report = result
            "Scanned ${FileEntry.formatSize(result.totalBytes)} " +
                "of files in internal storage"
        }
    }

    // First entry with no cached report (or an explicit refresh
    // after trashing a large file) starts a scan; reopening with
    // a cached report or a running scan does not rescan.
    LaunchedEffect(refreshKey) {
        if (refreshKey > 0) {
            report = null
            StorageScanCache.report = null
            startScan()
        } else if (report == null && !scanning) {
            startScan()
        }
    }

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        when (current.status) {
            TaskStatus.SUCCEEDED -> report = StorageScanCache.report
            TaskStatus.CANCELLED -> message = "Scan cancelled"
            TaskStatus.FAILED ->
                message = "Scan failed: ${current.resultMessage}"
            TaskStatus.RUNNING -> Unit
        }
        hidden = false
    }

    Scaffold(topBar = { SystemTopBar("Storage analyzer", onBack) }) { padding ->
        val r = report
        if (r == null) {
            Column(
                Modifier.fillMaxSize().padding(padding)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val currentTask = task
                if (scanning && currentTask != null && !hidden) {
                    Text("Scanning internal storage…")
                    Spacer(Modifier.height(16.dp))
                    TaskProgressRow(
                        state = currentTask,
                        onHide = {
                            // Hide = leave; scan continues with
                            // notification progress/completion.
                            withNotifications {
                                hidden = true
                                onBack()
                            }
                        },
                        onCancel = {
                            BackgroundTasks.cancel(currentTask.id)
                        }
                    )
                } else {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(8.dp))
                    Text(message ?: "Scanning internal storage…")
                    if (!scanning) {
                        Spacer(Modifier.height(16.dp))
                        PillButton(
                            label = "Scan again",
                            onClick = { refreshKey++ },
                            filled = true
                        )
                    }
                }
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    "Scanned ${FileEntry.formatSize(r.totalBytes)} of files",
                    style = MaterialTheme.typography.titleMedium
                )
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(8.dp))
                Text("By category", style = MaterialTheme.typography.titleMedium)
            }
            items(r.byCategory, key = { it.first }) { (cat, bytes) ->
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        Text(cat, Modifier.weight(1f))
                        Text(FileEntry.formatSize(bytes))
                    }
                    LinearProgressIndicator(
                        progress = {
                            if (r.totalBytes > 0) bytes.toFloat() / r.totalBytes else 0f
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text("Largest folders", style = MaterialTheme.typography.titleMedium)
            }
            items(r.largestFolders, key = { it.file.absolutePath }) { item ->
                SizedRow(item, r.totalBytes) {
                    onOpenFolder(item.file)
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text("Largest files", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tap a file to move it to Trash.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            items(r.largestFiles, key = { it.file.absolutePath }) { item ->
                SizedRow(item, r.totalBytes) {
                    scope.launch {
                        val n = withContext(Dispatchers.IO) {
                            TrashRepository.moveToTrash(listOf(item.file))
                        }
                        message = if (n > 0) "Moved ${item.file.name} to Trash"
                        else "Could not trash ${item.file.name}"
                        refreshKey++
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun SizedRow(item: SizedItem, total: Long, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onClick() }) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(
                    item.file.name.ifBlank { item.file.absolutePath },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                Text(FileEntry.formatSize(item.bytes))
            }
            Text(
                item.file.parent ?: "",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1
            )
            LinearProgressIndicator(
                progress = { if (total > 0) item.bytes.toFloat() / total else 0f },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---- Dual pane --------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DualPaneScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val root = remember { FileRepository.internalStorageRoot() }
    val showHidden = remember { Settings.showHidden(context) }
    var dirA by remember { mutableStateOf(root) }
    var dirB by remember { mutableStateOf(FileRepository.downloadsDir()) }
    var selectedA by remember { mutableStateOf<File?>(null) }
    var selectedB by remember { mutableStateOf<File?>(null) }
    var activePane by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    // V1.2.0: transfers run in BackgroundTasks with the same
    // chunked, cancellable paste engine as Browse (before: a
    // silent scope-bound recursive copy with no progress, no
    // cancel, cancelled by leaving the screen). Hide collapses
    // the progress row; notification carries progress/completion.
    val withNotifications = rememberNotificationGate()
    var transferTaskId by remember {
        mutableStateOf(BackgroundTasks.findRunning("paste:")?.id)
    }
    var transferHandledTaskId by remember { mutableStateOf<Long?>(null) }
    var transferHidden by remember {
        mutableStateOf(transferTaskId != null)
    }
    val transferTask = transferTaskId?.let { BackgroundTasks.tasks[it] }

    LaunchedEffect(transferTask?.id, transferTask?.status) {
        val current = transferTask ?: return@LaunchedEffect
        if (current.isRunning || transferHandledTaskId == current.id) {
            return@LaunchedEffect
        }
        transferHandledTaskId = current.id
        selectedA = null
        selectedB = null
        refreshKey++
        if (!transferHidden) {
            message = when (current.status) {
                TaskStatus.SUCCEEDED -> current.resultMessage
                TaskStatus.CANCELLED -> "Transfer cancelled"
                TaskStatus.FAILED ->
                    "Transfer failed: ${current.resultMessage}"
                TaskStatus.RUNNING -> null
            }
        }
        transferHidden = false
    }

    fun transfer(from: File?, destDir: File, move: Boolean) {
        if (from == null) {
            message = "Long-press a file or folder to select it first."
            return
        }
        if (transferTask?.isRunning == true) {
            message = "A transfer is already running — Hide it or " +
                "wait for it to finish."
            return
        }
        withNotifications {
            transferHidden = false
            transferHandledTaskId = null
            transferTaskId = BackgroundTasks.start(
                context = context,
                title = (if (move) "Move " else "Copy ") + from.name,
                key = "paste:" + destDir.absolutePath
            ) { handle ->
                val result = pasteFiles(listOf(from), destDir, move) {
                    progress ->
                    handle.progress(
                        progress.currentName,
                        progress.copiedBytes,
                        progress.totalBytes
                    )
                }
                "$result → ${destDir.name}"
            }
        }
    }

    @Composable
    fun Pane(
        title: String,
        dir: File,
        selected: File?,
        onDir: (File) -> Unit,
        onSelect: (File?) -> Unit,
        modifier: Modifier = Modifier
    ) {
        val entries = remember(dir.absolutePath, refreshKey) {
            FileRepository.listDir(dir, showHidden = showHidden)
        }
        Column(modifier.padding(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                dir.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1
            )
            Row {
                TextButton(
                    onClick = { dir.parentFile?.let(onDir) },
                    enabled = dir.parentFile != null
                ) { Text("Up") }
                TextButton(onClick = { onDir(root) }) { Text("Home") }
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(entries, key = { it.file.absolutePath }) { entry ->
                    Card(
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = {
                                if (entry.isDirectory) onDir(entry.file)
                                else onSelect(entry.file)
                            },
                            onLongClick = { onSelect(entry.file) }
                        )
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                (if (entry.isDirectory) "📁 " else "") + entry.name,
                                maxLines = 1,
                                style = if (selected?.absolutePath == entry.file.absolutePath) {
                                    MaterialTheme.typography.bodyLarge
                                } else {
                                    MaterialTheme.typography.bodyMedium
                                }
                            )
                            Text(
                                if (entry.isDirectory) "folder"
                                else entry.sizeText,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (selected?.absolutePath == entry.file.absolutePath) {
                                Text(
                                    "Selected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Scaffold(topBar = { SystemTopBar("Dual pane", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            transferTask?.takeIf { it.isRunning && !transferHidden }
                ?.let { current ->
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        TaskProgressRow(
                            state = current,
                            onHide = { transferHidden = true },
                            onCancel = {
                                BackgroundTasks.cancel(current.id)
                            }
                        )
                    }
                }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillButton(label = "Copy A→B", onClick = { transfer(selectedA, dirB, false) })
                PillButton(label = "Move A→B", onClick = { transfer(selectedA, dirB, true) })
                PillButton(label = "Copy B→A", onClick = { transfer(selectedB, dirA, false) })
                PillButton(label = "Move B→A", onClick = { transfer(selectedB, dirA, true) })
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth > 600.dp) {
                    Row(Modifier.fillMaxSize()) {
                        Pane("Pane A", dirA, selectedA, { dirA = it }, { selectedA = it },
                            Modifier.weight(1f))
                        Pane("Pane B", dirB, selectedB, { dirB = it }, { selectedB = it },
                            Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PillButton(
                                label = "Pane A",
                                onClick = { activePane = 0 },
                                filled = activePane == 0
                            )
                            PillButton(
                                label = "Pane B",
                                onClick = { activePane = 1 },
                                filled = activePane == 1
                            )
                        }
                        if (activePane == 0) {
                            Pane("Pane A", dirA, selectedA, { dirA = it }, { selectedA = it },
                                Modifier.fillMaxSize())
                        } else {
                            Pane("Pane B", dirB, selectedB, { dirB = it }, { selectedB = it },
                                Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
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
    AlertDialog(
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
