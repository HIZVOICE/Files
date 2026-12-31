package com.hizvoice.filemanger.ui.rom

import android.os.Environment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.rom.PayloadBin
import com.hizvoice.filemanger.rom.PayloadExtractor
import com.hizvoice.filemanger.rom.PayloadInfo
import com.hizvoice.filemanger.rom.PayloadPartition
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskProgressRow
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * payload.bin screen (V1.0 listing, V1.0.4 extraction): header facts,
 * partition list, per-partition Extract + Extract all into
 * FilesKitchen/Out/<name>/ (unique per run, V1.5.46) with progress, cancel, and SHA-256
 * verification against the manifest. Delta partitions (source ops)
 * are labelled and skipped honestly.
 *
 * V1.2.0: extraction runs in BackgroundTasks, not this screen's
 * scope — Hide collapses the progress row (and leaving the screen
 * no longer cancels a multi-GB extract); notification progress +
 * completion summary carry it. Reopening the same payload
 * reattaches to the running task (per-partition status lines are
 * screen-local and restart, the progress detail names the current
 * partition).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PayloadScreen(file: File, onBack: () -> Unit) {
    var info by remember(file) { mutableStateOf<PayloadInfo?>(null) }
    var parseDone by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file) {
        info = withContext(Dispatchers.IO) { PayloadBin.parse(file) }
        parseDone = true
    }

    val context = LocalContext.current
    val withNotifications = rememberNotificationGate()
    val statuses = remember { mutableStateMapOf<String, String>() }
    var summary by remember { mutableStateOf("") }
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning("payload:" + file.absolutePath)?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    var hidden by remember { mutableStateOf(false) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val running = task?.isRunning == true

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        if (!hidden) {
            summary = when (current.status) {
                TaskStatus.SUCCEEDED, TaskStatus.CANCELLED ->
                    current.resultMessage ?: ""
                TaskStatus.FAILED ->
                    "Extraction failed: ${current.resultMessage}"
                TaskStatus.RUNNING -> ""
            }
        }
        hidden = false
    }

    fun outputDir(): File {
        val base = if (file.name.equals("payload.bin", ignoreCase = true)) {
            val parentName = file.parentFile?.name.orEmpty()
            if (parentName.isBlank() || parentName == "Download" || parentName == "0") "payload"
            else parentName
        } else {
            file.nameWithoutExtension
        }
        // V1.5.46: dedicated FilesKitchen/Out/<base>/,
        // unique subfolder per run, never Download.
        return com.hizvoice.filemanger.heavy.KitchenOutputs
            .uniqueDir(
                com.hizvoice.filemanger.heavy.KitchenOutputs
                    .outDirFor(
                        Environment
                            .getExternalStorageDirectory(), base
                    ),
                "payload"
            )
    }

    fun startExtraction(targets: List<PayloadPartition>) {
        val loaded = info ?: return
        if (running) return
        val dir = outputDir()
        val title = if (targets.size == 1) {
            "Extract ${targets.first().name} from ${file.name}"
        } else {
            "Extract payload ${file.name}"
        }
        withNotifications {
            summary = ""
            hidden = false
            handledTaskId = null
            taskId = BackgroundTasks.start(
                context = context,
                title = title,
                key = "payload:" + file.absolutePath
            ) { handle ->
                var done = 0
                var failed = 0
                var skipped = 0
                var totalBytes = 0L
                val totalWork = targets.filter { it.isExtractable }
                    .sumOf { it.sizeBytes }.coerceAtLeast(1L)
                var completedWork = 0L
                for (partition in targets) {
                    if (handle.isCancelled()) break
                    if (!partition.isExtractable) {
                        skipped++
                        statuses[partition.name] =
                            "Skipped — needs delta ops " +
                                "(${partition.unsupportedOps.joinToString()})"
                        continue
                    }
                    statuses[partition.name] = "Extracting…"
                    val safeName = partition.name
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val outFile = File(dir, "$safeName.img")
                    try {
                        val result = PayloadExtractor.extract(
                            payload = file,
                            info = loaded,
                            partition = partition,
                            outFile = outFile,
                            isCancelled = { handle.isCancelled() },
                            onProgress = { written, total ->
                                val overallDone = if (total > 0) {
                                    completedWork +
                                        partition.sizeBytes * written / total
                                } else {
                                    completedWork
                                }
                                handle.progress(
                                    "${partition.name}: " +
                                        "${FileEntry.formatSize(written)} / " +
                                        FileEntry.formatSize(total),
                                    overallDone,
                                    totalWork
                                )
                            }
                        )
                        done++
                        totalBytes += result.sizeBytes
                        statuses[partition.name] = buildString {
                            append(
                                "Done — " +
                                    FileEntry.formatSize(result.sizeBytes)
                            )
                            append(
                                when (result.hashVerified) {
                                    true -> " · SHA-256 verified ✓"
                                    false -> " · SHA-256 MISMATCH"
                                    null -> " · no manifest hash"
                                }
                            )
                        }
                    } catch (e: PayloadExtractor.CancelledException) {
                        statuses[partition.name] = "Cancelled"
                        handle.noteCancelled()
                        break
                    } catch (e: CancellationException) {
                        statuses[partition.name] = "Cancelled"
                        handle.noteCancelled()
                        break
                    } catch (e: Exception) {
                        failed++
                        statuses[partition.name] =
                            "Failed — ${e.message ?: e.javaClass.simpleName}"
                    }
                    completedWork += partition.sizeBytes
                    handle.progress(
                        partition.name, completedWork, totalWork
                    )
                }
                if (handle.isCancelled()) handle.noteCancelled()
                if (done == 0 && failed > 0) handle.noteFailed()
                buildString {
                    append(
                        if (handle.isCancelled()) {
                            "Extraction cancelled. "
                        } else {
                            "Extraction finished. "
                        }
                    )
                    append(
                        "$done extracted " +
                            "(${FileEntry.formatSize(totalBytes)})"
                    )
                    if (skipped > 0) append(", $skipped skipped (delta)")
                    if (failed > 0) append(", $failed failed")
                    append(".\nFolder: ${dir.absolutePath}")
                }
            }
        }
    }

    val loaded = info
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            item {
                when {
                    !parseDone -> {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Reading payload manifest…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    loaded == null -> {
                        Text("OTA payload", style = MaterialTheme.typography.headlineSmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Could not read this payload.bin — the header or " +
                                "manifest is damaged, or it is not a real OTA payload.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    else -> {
                        Text("OTA payload", style = MaterialTheme.typography.headlineSmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Format version: ${loaded.formatVersion}")
                                Text(
                                    "Type: " + if (loaded.isDelta) {
                                        "Delta (minor version ${loaded.minorVersion}) — " +
                                            "partitions needing source images are skipped"
                                    } else {
                                        "Full payload"
                                    }
                                )
                                Text("Block size: ${loaded.blockSize}")
                                Text("Manifest size: ${FileEntry.formatSize(loaded.manifestSize)}")
                                Text("Partitions: ${loaded.partitions.size}")
                                Text(
                                    "Total partition size: " +
                                        FileEntry.formatSize(loaded.totalPartitionBytes)
                                )
                                Text("Extract to: FilesKitchen/Out/…/payload (unique folder)")
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row {
                            Button(
                                onClick = { startExtraction(loaded.partitions) },
                                enabled = !running &&
                                    loaded.partitions.any { it.isExtractable }
                            ) {
                                Text("Extract all")
                            }
                        }
                        val currentTask = task
                        if (running && !hidden && currentTask != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            TaskProgressRow(
                                state = currentTask,
                                onHide = { hidden = true },
                                onCancel = {
                                    BackgroundTasks.cancel(currentTask.id)
                                }
                            )
                        }
                        if (summary.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(summary, style = MaterialTheme.typography.bodyMedium)
                            val folderPath = summary.lineSequence()
                                .firstOrNull {
                                    it.startsWith("Folder: ")
                                }?.removePrefix("Folder: ")?.trim()
                            if (folderPath != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                com.hizvoice.filemanger.ui.components
                                    .PillButton(
                                        label = "Open folder",
                                        filled = true,
                                        onClick = {
                                            com.hizvoice.filemanger
                                                .heavy.KitchenOutputs
                                                .openFolder(
                                                    File(folderPath)
                                                )
                                            onBack()
                                        }
                                    )
                            }
                        }
                        if (loaded.partitions.isEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                "No partitions found in this manifest.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Partitions", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
            if (loaded != null) {
                items(loaded.partitions) { partition ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(partition.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                FileEntry.formatSize(partition.sizeBytes),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (partition.hashHex.isNotEmpty()) {
                                Text(
                                    "SHA-256: ${partition.hashHex.take(16)}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!partition.isExtractable) {
                                Text(
                                    if (partition.unsupportedOps.isNotEmpty()) {
                                        "Needs delta operations " +
                                            "(${partition.unsupportedOps.joinToString()}) — " +
                                            "extraction needs the source partition."
                                    } else {
                                        "No operations in the manifest — nothing to extract."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            val status = statuses[partition.name]
                            if (!status.isNullOrEmpty()) {
                                Text(
                                    status,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { startExtraction(listOf(partition)) },
                                enabled = !running && partition.isExtractable
                            ) {
                                Text("Extract")
                            }
                        }
                    }
                }
            }
        }
    }
}
