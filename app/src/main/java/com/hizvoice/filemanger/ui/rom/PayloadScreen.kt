package com.hizvoice.filemanger.ui.rom

import android.os.Environment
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.rom.PayloadBin
import com.hizvoice.filemanger.rom.PayloadExtractor
import com.hizvoice.filemanger.rom.PayloadInfo
import com.hizvoice.filemanger.rom.PayloadPartition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * payload.bin screen (V1.0 listing, V1.0.4 extraction): header facts,
 * partition list, per-partition Extract + Extract all into
 * Download/FilesPayload/<name>/ with progress, cancel, and SHA-256
 * verification against the manifest. Delta partitions (source ops)
 * are labelled and skipped honestly.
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

    val scope = rememberCoroutineScope()
    val statuses = remember { mutableStateMapOf<String, String>() }
    var running by remember { mutableStateOf(false) }
    var currentName by remember { mutableStateOf("") }
    var progressFraction by remember { mutableStateOf(0f) }
    var progressText by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    fun outputDir(): File {
        val base = if (file.name.equals("payload.bin", ignoreCase = true)) {
            val parentName = file.parentFile?.name.orEmpty()
            if (parentName.isBlank() || parentName == "Download" || parentName == "0") "payload"
            else parentName
        } else {
            file.nameWithoutExtension
        }
        val safe = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "FilesPayload/$safe"
        )
    }

    fun startExtraction(targets: List<PayloadPartition>) {
        val loaded = info ?: return
        if (running) return
        cancelFlag.set(false)
        running = true
        summary = ""
        val dir = outputDir()
        job = scope.launch {
            var done = 0
            var failed = 0
            var skipped = 0
            var totalBytes = 0L
            val totalWork = targets.filter { it.isExtractable }
                .sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var completedWork = 0L
            try {
                for (partition in targets) {
                    if (cancelFlag.get()) break
                    if (!partition.isExtractable) {
                        skipped++
                        statuses[partition.name] =
                            "Skipped — needs delta ops (${partition.unsupportedOps.joinToString()})"
                        continue
                    }
                    currentName = partition.name
                    statuses[partition.name] = "Extracting…"
                    val safeName = partition.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val outFile = File(dir, "$safeName.img")
                    try {
                        val result = withContext(Dispatchers.IO) {
                            PayloadExtractor.extract(
                                payload = file,
                                info = loaded,
                                partition = partition,
                                outFile = outFile,
                                isCancelled = { cancelFlag.get() },
                                onProgress = { written, total ->
                                    val overall = if (total > 0) {
                                        (completedWork + partition.sizeBytes * written / total)
                                            .toFloat() / totalWork.toFloat()
                                    } else 0f
                                    progressFraction = overall.coerceIn(0f, 1f)
                                    progressText =
                                        "${partition.name}: ${FileEntry.formatSize(written)} / " +
                                            FileEntry.formatSize(total)
                                }
                            )
                        }
                        done++
                        totalBytes += result.sizeBytes
                        statuses[partition.name] = buildString {
                            append("Done — ${FileEntry.formatSize(result.sizeBytes)}")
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
                        break
                    } catch (e: CancellationException) {
                        statuses[partition.name] = "Cancelled"
                        break
                    } catch (e: Exception) {
                        failed++
                        statuses[partition.name] = "Failed — ${e.message ?: e.javaClass.simpleName}"
                    }
                    completedWork += partition.sizeBytes
                    progressFraction =
                        (completedWork.toFloat() / totalWork.toFloat()).coerceIn(0f, 1f)
                }
            } finally {
                running = false
                currentName = ""
                progressText = ""
                summary = buildString {
                    append(
                        if (cancelFlag.get()) "Extraction cancelled. "
                        else "Extraction finished. "
                    )
                    append("$done extracted (${FileEntry.formatSize(totalBytes)})")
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
                                        "Delta (some partitions need source images)"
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
                                Text("Extract to: ${outputDir().absolutePath}")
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
                            if (running) {
                                Spacer(modifier = Modifier.width(12.dp))
                                OutlinedButton(onClick = {
                                    cancelFlag.set(true)
                                    job?.cancel()
                                }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        if (running) {
                            Spacer(modifier = Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { progressFraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                progressText.ifEmpty { "Extracting $currentName…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (summary.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(summary, style = MaterialTheme.typography.bodyMedium)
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
                                    "Needs delta operations " +
                                        "(${partition.unsupportedOps.joinToString()}) — " +
                                        "extraction needs the source partition.",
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
