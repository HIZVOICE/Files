package com.hizvoice.filemanger.ui.tools

import com.hizvoice.filemanger.ui.components.PillButton
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import com.hizvoice.filemanger.root.RootShell
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.tools.DevTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * V1.0.8 developer-tools dialogs: checksum, archive create, batch
 * rename, split/merge, bookmarks, remount RW, permission editor.
 * Engines live in tools/DevTools.kt (unit-tested); these are thin
 * Compose shells with progress + cancel where work can be long.
 *
 * V1.2.0: the long operations (checksum, compress, batch rename,
 * split/merge) run in BackgroundTasks, not the dialog scope.
 * While running, the dismiss button becomes Hide: the dialog
 * closes, work continues with notification progress + a
 * completion notification carrying the result (hash / archive
 * size / part count). Reopening the same dialog reattaches to a
 * still-running task by key. Batch rename has no cancel poll in
 * its engine, so it offers Hide only — renames are not
 * interrupted half-way.
 */

@Composable
private fun ToolProgress(name: String, done: Long, total: Long) {
    Column {
        if (name.isNotBlank()) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Spacer(modifier = Modifier.height(8.dp))
        }
        if (total > 0) {
            LinearProgressIndicator(
                progress = { (done.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${FileEntry.formatSize(done)} of " +
                    FileEntry.formatSize(total),
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChecksumDialog(file: File, onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val withNotifications = rememberNotificationGate()
    var algorithm by remember { mutableStateOf("SHA-256") }
    var result by remember { mutableStateOf<String?>(null) }
    var expected by remember { mutableStateOf("") }
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning("checksum:" + file.absolutePath)?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val running = task?.isRunning == true
    val progress = (task?.doneBytes ?: 0L) to
        (task?.totalBytes?.takeIf { it > 0 } ?: file.length())

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        when (current.status) {
            TaskStatus.SUCCEEDED -> result = current.resultMessage
            TaskStatus.CANCELLED -> onMessage("Checksum cancelled")
            TaskStatus.FAILED ->
                onMessage("Checksum failed: ${current.resultMessage}")
            TaskStatus.RUNNING -> Unit
        }
    }

    fun compute() {
        if (running) return
        result = null
        val algo = algorithm
        withNotifications {
            handledTaskId = null
            taskId = BackgroundTasks.start(
                context = context,
                title = "Checksum $algo ${file.name}",
                key = "checksum:" + file.absolutePath
            ) { handle ->
                // Result summary is the hash itself, so the
                // completion notification carries it when hidden.
                DevTools.checksum(
                    file, algo,
                    isCancelled = { handle.isCancelled() },
                    onProgress = { done, total ->
                        handle.progress(file.name, done, total)
                    }
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Checksum") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(file.name, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DevTools.CHECKSUM_ALGORITHMS.forEach { algo ->
                        PillButton(
                            label = if (algo == algorithm) "✓ $algo" else algo,
                            onClick = { algorithm = algo; result = null },
                            filled = algo == algorithm
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                if (running) {
                    ToolProgress("", progress.first, progress.second)
                }
                result?.let { hash ->
                    Text(
                        hash,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable {
                            val clipboard = context.getSystemService(
                                Context.CLIPBOARD_SERVICE
                            ) as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText("checksum", hash)
                            )
                            onMessage("Checksum copied")
                        }
                    )
                    Text(
                        "Tap hash to copy",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = expected,
                        onValueChange = { expected = it },
                        label = { Text("Verify against (paste hash)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    val parsed = DevTools.parseExpectedHash(
                        expected, DevTools.hashLength(algorithm)
                    )
                    if (expected.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            when {
                                parsed == null -> "No valid $algorithm hash found in pasted text"
                                parsed == hash -> "✓ MATCH — file is intact"
                                else -> "✗ MISMATCH — file differs"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (parsed == hash) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    // Sidecar file next to the target, if present.
                    val sidecar = listOf(
                        File(file.parentFile, file.name + ".sha256"),
                        File(file.parentFile, file.name + ".md5")
                    ).firstOrNull { it.isFile }
                    if (sidecar != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = {
                            scope.launch {
                                val text = withContext(Dispatchers.IO) {
                                    runCatching { sidecar.readText() }
                                        .getOrDefault("")
                                }
                                expected = text
                            }
                        }) { Text("Load ${sidecar.name}") }
                    }
                }
            }
        },
        confirmButton = {
            if (running) {
                TextButton(onClick = {
                    taskId?.let { BackgroundTasks.cancel(it) }
                }) { Text("Cancel") }
            } else {
                TextButton(onClick = { compute() }) { Text("Compute") }
            }
        },
        dismissButton = {
            // While running this is Hide: dialog closes, checksum
            // continues with notification progress.
            TextButton(onClick = onDismiss) {
                Text(if (running) "Hide" else "Close")
            }
        }
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CreateArchiveDialog(
    sources: List<File>,
    destDir: File,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val context = LocalContext.current
    val withNotifications = rememberNotificationGate()
    var format by remember { mutableStateOf(DevTools.CreateFormat.ZIP_DEFLATE) }
    var name by remember {
        mutableStateOf(
            if (sources.size == 1) sources.first().name else "archive"
        )
    }
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning(
                "create:" + destDir.absolutePath + ":"
            )?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val running = task?.isRunning == true
    val progress = Triple(
        task?.detail ?: "",
        task?.doneBytes ?: 0L,
        task?.totalBytes?.takeIf { it > 0 } ?: 0L
    )

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        onDone(
            when (current.status) {
                TaskStatus.SUCCEEDED, TaskStatus.CANCELLED ->
                    current.resultMessage ?: "Compress done"
                TaskStatus.FAILED ->
                    "Compress failed: ${current.resultMessage}"
                TaskStatus.RUNNING -> return@LaunchedEffect
            }
        )
    }

    fun extension(): String = when (format) {
        DevTools.CreateFormat.TAR_GZ -> ".tar.gz"
        else -> ".zip"
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Compress") },
        text = {
            Column {
                Text(
                    "${sources.size} item(s) → ${destDir.name}/",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Archive name") },
                    suffix = { Text(extension()) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DevTools.CreateFormat.ZIP_DEFLATE to "ZIP",
                        DevTools.CreateFormat.ZIP_STORE to "ZIP (store)",
                        DevTools.CreateFormat.TAR_GZ to "tar.gz"
                    ).forEach { (fmt, label) ->
                        PillButton(
                            label = if (fmt == format) "✓ $label" else label,
                            onClick = { format = fmt },
                            filled = fmt == format
                        )
                    }
                }
                if (running) {
                    Spacer(modifier = Modifier.height(12.dp))
                    ToolProgress(progress.first, progress.second, progress.third)
                }
            }
        },
        confirmButton = {
            if (running) {
                TextButton(onClick = {
                    taskId?.let { BackgroundTasks.cancel(it) }
                }) { Text("Cancel") }
            } else {
                TextButton(onClick = {
                    val clean = name.trim().replace('/', '_')
                    if (clean.isBlank()) return@TextButton
                    val dest = File(destDir, clean + extension())
                    val fmt = format
                    val srcs = sources
                    withNotifications {
                        handledTaskId = null
                        taskId = BackgroundTasks.start(
                            context = context,
                            title = "Compress ${dest.name}",
                            key = "create:" + destDir.absolutePath +
                                ":" + dest.name
                        ) { handle ->
                            val result = DevTools.createArchive(
                                srcs, dest, fmt,
                                isCancelled = { handle.isCancelled() },
                                onProgress = { entry, done, total ->
                                    handle.progress(entry, done, total)
                                }
                            )
                            if (result.cancelled) {
                                handle.noteCancelled()
                                dest.delete()
                                "Compress cancelled"
                            } else {
                                "Created ${dest.name} " +
                                    "(${FileEntry.formatSize(dest.length())})"
                            }
                        }
                    }
                }) { Text("Compress") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (running) "Hide" else "Cancel")
            }
        }
    )
}

@Composable
fun BatchRenameDialog(
    files: List<File>,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val context = LocalContext.current
    val withNotifications = rememberNotificationGate()
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var pattern by remember { mutableStateOf("") }
    var startNumber by remember { mutableStateOf("1") }

    val plans = remember(find, replace, useRegex, pattern, startNumber, files) {
        DevTools.planBatchRename(
            files = files,
            find = find,
            replace = replace,
            useRegex = useRegex,
            pattern = pattern,
            startNumber = startNumber.toIntOrNull() ?: 1
        )
    }
    val problems = remember(plans) { DevTools.renameProblems(plans) }
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning("batchrename:")?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val running = task?.isRunning == true

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        onDone(
            when (current.status) {
                TaskStatus.SUCCEEDED, TaskStatus.CANCELLED ->
                    current.resultMessage ?: "Renamed"
                TaskStatus.FAILED ->
                    "Batch rename failed: ${current.resultMessage}"
                TaskStatus.RUNNING -> return@LaunchedEffect
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Batch rename (${files.size})") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = find, onValueChange = { find = it },
                    label = { Text("Find") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = replace, onValueChange = { replace = it },
                    label = { Text("Replace with") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = useRegex,
                        onCheckedChange = { useRegex = it }
                    )
                    Text("Regex", style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(
                    value = pattern, onValueChange = { pattern = it },
                    label = { Text("Pattern {name} {n} {ext}") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = startNumber,
                    onValueChange = { startNumber = it.filter { c -> c.isDigit() } },
                    label = { Text("Start number") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text("Preview", style = MaterialTheme.typography.titleSmall)
                Column(
                    modifier = Modifier
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    plans.take(100).forEach { plan ->
                        Text(
                            "${plan.file.name} → ${plan.newName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (plan.changed) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                problems.forEach { problem ->
                    Text(
                        problem,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (running) {
                    Spacer(modifier = Modifier.height(12.dp))
                    ToolProgress(task?.detail ?: "Renaming…", 0L, 0L)
                }
            }
        },
        confirmButton = {
            if (!running) {
                TextButton(
                    enabled = problems.isEmpty() && plans.any { it.changed },
                    onClick = {
                        val toApply = plans
                        withNotifications {
                            handledTaskId = null
                            taskId = BackgroundTasks.start(
                                context = context,
                                title = "Batch rename ${toApply.size} item(s)",
                                key = "batchrename:" +
                                    (files.firstOrNull()?.parent ?: "")
                            ) { handle ->
                                handle.progress(
                                    "Renaming ${toApply.count { it.changed }} item(s)…",
                                    0L, -1L
                                )
                                // No cancel poll in applyBatchRename:
                                // a rename set is never interrupted
                                // half-way; Hide is the way out.
                                val renamed =
                                    DevTools.applyBatchRename(toApply)
                                "Renamed $renamed item(s)"
                            }
                        }
                    }
                ) { Text("Rename") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (running) "Hide" else "Cancel")
            }
        }
    )
}

@Composable
fun SplitMergeDialog(
    file: File,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val context = LocalContext.current
    val withNotifications = rememberNotificationGate()
    val parts = remember(file.absolutePath) { DevTools.splitParts(file) }
    var partSizeMb by remember { mutableStateOf("100") }
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning("splitmerge:" + file.absolutePath)?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val running = task?.isRunning == true
    val progress = (task?.doneBytes ?: 0L) to
        (task?.totalBytes?.takeIf { it > 0 } ?: 0L)

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        onDone(
            when (current.status) {
                TaskStatus.SUCCEEDED, TaskStatus.CANCELLED ->
                    current.resultMessage ?: "Done"
                TaskStatus.FAILED -> "Failed: ${current.resultMessage}"
                TaskStatus.RUNNING -> return@LaunchedEffect
            }
        )
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text(if (parts.isNotEmpty()) "Merge parts" else "Split file") },
        text = {
            Column {
                Text(file.name, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                if (parts.isNotEmpty()) {
                    Text(
                        "${parts.size} part(s), " +
                            FileEntry.formatSize(parts.sumOf { it.length() }) +
                            " total. Merged file: " +
                            file.name.replace(Regex("\\.\\d{3}$"), "")
                    )
                } else {
                    OutlinedTextField(
                        value = partSizeMb,
                        onValueChange = {
                            partSizeMb = it.filter { c -> c.isDigit() }
                        },
                        label = { Text("Part size (MB)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Parts: ${file.name}.001, .002, …",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (running) {
                    Spacer(modifier = Modifier.height(12.dp))
                    ToolProgress("", progress.first, progress.second)
                }
            }
        },
        confirmButton = {
            if (running) {
                TextButton(onClick = {
                    taskId?.let { BackgroundTasks.cancel(it) }
                }) { Text("Cancel") }
            } else {
                TextButton(onClick = {
                    val merge = parts.isNotEmpty()
                    val partList = parts
                    val sizeMb = partSizeMb
                    withNotifications {
                        handledTaskId = null
                        taskId = BackgroundTasks.start(
                            context = context,
                            title = (if (merge) "Merge " else "Split ") +
                                file.name,
                            key = "splitmerge:" + file.absolutePath
                        ) { handle ->
                            if (merge) {
                                val destName = file.name
                                    .replace(Regex("\\.\\d{3}$"), "")
                                var dest = File(file.parentFile, destName)
                                if (dest.exists()) {
                                    dest = File(
                                        file.parentFile,
                                        "$destName (merged)"
                                    )
                                }
                                val existedBefore = dest.exists()
                                try {
                                    DevTools.mergeParts(
                                        partList, dest,
                                        isCancelled = {
                                            handle.isCancelled()
                                        },
                                        onProgress = { done, total ->
                                            handle.progress(
                                                dest.name, done, total
                                            )
                                        }
                                    )
                                } catch (e: Exception) {
                                    // Never leave a partial merge
                                    // looking like the real file.
                                    if (!existedBefore) dest.delete()
                                    throw e
                                }
                                "Merged into ${dest.name} " +
                                    "(${FileEntry.formatSize(dest.length())})"
                            } else {
                                val size = (sizeMb.toLongOrNull()
                                    ?: 100L) * 1024 * 1024
                                val created = DevTools.splitFile(
                                    file, size,
                                    isCancelled = { handle.isCancelled() },
                                    onProgress = { done, total ->
                                        handle.progress(
                                            file.name, done, total
                                        )
                                    }
                                )
                                "Split into ${created.size} part(s)"
                            }
                        }
                    }
                }) { Text(if (parts.isNotEmpty()) "Merge" else "Split") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (running) "Hide" else "Cancel")
            }
        }
    )
}

/**
 * Bookmarks (V1.0.8 folders; V1.2.0 files too): pinned paths
 * from Settings. Tap opens — folders navigate, files go through
 * Browse's openEntry/openFile routing (viewer / player / editor)
 * via [onOpen]. Long-press (or Remove) unpins. A bookmark whose
 * file/folder was deleted or moved says so and offers removal
 * instead of opening nothing. Each row shows the shared
 * FileLeadingVisual, so a pinned song shows its artwork/music
 * icon and a pinned APK its app icon.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookmarksDialog(
    currentDir: File,
    onDismiss: () -> Unit,
    onOpen: (File) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var bookmarks by remember { mutableStateOf(Settings.bookmarks(context)) }
    // Path tapped while missing: honest message + remove option.
    var missingPath by remember { mutableStateOf<String?>(null) }

    fun remove(path: String) {
        bookmarks = bookmarks - path
        Settings.setBookmarks(context, bookmarks)
        onMessage("Bookmark removed")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmarks") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (bookmarks.isEmpty()) {
                    Text(
                        "No bookmarks yet. Use \u22ee \u2192 Bookmark on " +
                            "a file or folder to pin it here."
                    )
                }
                bookmarks.forEach { path ->
                    val target = File(path)
                    val exists = target.exists()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (exists) onOpen(target)
                                    else missingPath = path
                                },
                                onLongClick = { remove(path) }
                            )
                            .padding(vertical = 8.dp)
                    ) {
                        FileLeadingVisual(FileEntry(target))
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                target.name.ifBlank { path },
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1
                            )
                            Text(
                                if (exists) {
                                    path
                                } else {
                                    "Missing \u2014 deleted or moved\n$path"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (exists) {
                                    MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        TextButton(onClick = { remove(path) }) {
                            Text("Remove")
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (currentDir.absolutePath in bookmarks) {
                    onMessage("Already bookmarked")
                } else {
                    bookmarks = bookmarks + currentDir.absolutePath
                    Settings.setBookmarks(context, bookmarks)
                    onMessage("Bookmarked ${currentDir.name}")
                }
            }) { Text("Pin current folder") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )

    missingPath?.let { path ->
        AlertDialog(
            onDismissRequest = { missingPath = null },
            title = { Text("Bookmark no longer exists") },
            text = {
                Text(
                    "\"${File(path).name}\" was deleted or moved, " +
                        "so this bookmark cannot open it.\n\n$path"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    missingPath = null
                    remove(path)
                }) { Text("Remove bookmark") }
            },
            dismissButton = {
                TextButton(onClick = { missingPath = null }) {
                    Text("Keep")
                }
            }
        )
    }
}

@Composable
fun RemountDialog(onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var mounts by remember {
        mutableStateOf<Map<String, DevTools.MountInfo>?>(null)
    }
    var busy by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            mounts = withContext(Dispatchers.IO) {
                DevTools.parseMounts(RootShell.mountsContent())
            }
        }
    }
    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remount partitions") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Read-only ROM partitions can be remounted RW with " +
                        "root. EROFS and shared-block partitions refuse — " +
                        "the real error is shown. Changes last until " +
                        "reboot; edits to RW partitions persist.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                val current = mounts
                if (current == null) {
                    Text("Reading /proc/mounts…")
                } else {
                    DevTools.REMOUNT_PARTITIONS.forEach { partition ->
                        val info = current[partition]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    partition,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    when {
                                        info == null -> "not mounted"
                                        info.readOnly -> "${info.fsType} • RO"
                                        else -> "${info.fsType} • RW"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                            }
                            if (info != null) {
                                Switch(
                                    checked = !info.readOnly,
                                    enabled = busy == null,
                                    onCheckedChange = { wantRw ->
                                        busy = partition
                                        scope.launch {
                                            val result = withContext(
                                                Dispatchers.IO
                                            ) {
                                                RootShell.remount(
                                                    partition, wantRw
                                                )
                                            }
                                            busy = null
                                            if (result.ok) {
                                                onMessage(
                                                    "$partition remounted " +
                                                        if (wantRw) "RW" else "RO"
                                                )
                                            } else {
                                                onMessage(
                                                    "$partition refused: " +
                                                        result.output.trim()
                                                            .lines()
                                                            .lastOrNull()
                                                            .orEmpty()
                                                            .ifBlank {
                                                                "exit ${result.exitCode}"
                                                            }
                                                )
                                            }
                                            reload()
                                        }
                                    }
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun PermissionEditorDialog(
    file: File,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("") }
    var ownerGroup by remember { mutableStateOf("") }
    var context by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var confirmApply by remember { mutableStateOf(false) }

    LaunchedEffect(file.absolutePath) {
        val stat = withContext(Dispatchers.IO) {
            RootShell.statInfo(file.absolutePath)
        }
        if (stat != null) {
            mode = stat.mode
            ownerGroup = "${stat.owner}:${stat.group}"
            context = stat.context
        }
        loaded = true
    }

    if (confirmApply) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("Apply with root?") },
            text = {
                Text(
                    "chmod $mode, chown $ownerGroup, chcon $context\n" +
                        "on ${file.absolutePath}"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmApply = false
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                RootShell.applyPermissions(
                                    file.absolutePath,
                                    mode.trim().ifBlank { null },
                                    ownerGroup.trim().ifBlank { null },
                                    context.trim().ifBlank { null }
                                )
                            }.getOrElse {
                                com.hizvoice.filemanger.root.RootResult(
                                    -1, it.message ?: "invalid input"
                                )
                            }
                        }
                        onMessage(
                            if (result.ok) "Permissions applied"
                            else "Failed: ${result.output.trim().ifBlank { "exit ${result.exitCode}" }}"
                        )
                        onDismiss()
                    }
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { confirmApply = false }) {
                    Text("Cancel")
                }
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permissions (root)") },
        text = {
            Column {
                Text(
                    file.absolutePath,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                if (!loaded) {
                    Text("Reading stat…")
                } else {
                    OutlinedTextField(
                        value = mode, onValueChange = { mode = it },
                        label = { Text("Mode (e.g. 644, 755)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ownerGroup,
                        onValueChange = { ownerGroup = it },
                        label = { Text("Owner:group") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = context, onValueChange = { context = it },
                        label = { Text("SELinux context") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = loaded,
                onClick = { confirmApply = true }
            ) { Text("Apply…") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
