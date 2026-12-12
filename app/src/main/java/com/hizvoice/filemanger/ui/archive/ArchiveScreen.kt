package com.hizvoice.filemanger.ui.archive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.archive.ArchiveEntryInfo
import com.hizvoice.filemanger.archive.ArchiveSupport
import com.hizvoice.filemanger.archive.ExtractResult
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.FilterChip
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row in the archive browser: a folder or a file at this level. */
private data class ArchiveRow(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMs: Long
)

/**
 * Archive browser + extractor (V1.0.5): tap a .zip/.tar/.tar.gz/
 * .tar.xz/.tar.bz2/.7z and browse it like a folder — folder
 * navigation inside the archive, search across all entries,
 * multi-select, Extract all / Extract here / Extract selected.
 *
 * Destinations are sensible defaults (no picker): Extract all and
 * Extract selected go to a subfolder named after the archive next
 * to it; Extract here writes the current archive folder's contents
 * into the archive's own folder. Extraction streams with progress
 * + cancel; zip-slip entries are blocked by ArchiveSupport.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(archiveFile: File, onBack: () -> Unit, onOpenFolder: (File) -> Unit = {}) {
    val context = LocalContext.current
    var viewMode by remember { mutableStateOf(Settings.viewMode(context)) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<ArchiveEntryInfo>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var prefix by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }

    var extracting by remember { mutableStateOf(false) }
    var extractJob by remember { mutableStateOf<Job?>(null) }
    var progressName by remember { mutableStateOf("") }
    var progressDone by remember { mutableStateOf(0L) }
    var progressTotal by remember { mutableStateOf(-1L) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultDest by remember { mutableStateOf<File?>(null) }
    // Cancel flips the flag the extraction engine polls.
    var cancelExtract by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(archiveFile.absolutePath) {
        try {
            entries = withContext(Dispatchers.IO) {
                ArchiveSupport.listEntries(archiveFile)
            }
        } catch (e: Exception) {
            loadError = "Could not read this archive: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    val allEntries = entries ?: emptyList()
    val totalSize = remember(allEntries) { allEntries.sumOf { it.size } }
    val fileCount = remember(allEntries) { allEntries.count { !it.isDirectory } }

    // Children of the current prefix, synthesizing folder rows for
    // archives that omit explicit directory entries.
    val rows = remember(allEntries, prefix, query) {
        if (query.isNotBlank()) {
            val q = query.lowercase()
            allEntries
                .filter { !it.isDirectory && it.path.lowercase().contains(q) }
                .take(500)
                .map {
                    ArchiveRow(
                        name = it.path.substringAfterLast('/'),
                        path = it.path,
                        isDirectory = false,
                        size = it.size,
                        modifiedMs = it.modifiedMs
                    )
                }
                .sortedBy { it.path.lowercase() }
        } else {
            val dirs = linkedMapOf<String, ArchiveRow>()
            val files = mutableListOf<ArchiveRow>()
            for (entry in allEntries) {
                if (prefix.isNotEmpty() && !entry.path.startsWith(prefix)) continue
                val rest = entry.path.removePrefix(prefix).trim('/')
                if (rest.isEmpty()) continue
                val first = rest.substringBefore('/')
                if (rest.contains('/') || entry.isDirectory) {
                    val dirPath = prefix + first + "/"
                    if (!dirs.containsKey(dirPath)) {
                        dirs[dirPath] = ArchiveRow(
                            name = first,
                            path = dirPath,
                            isDirectory = true,
                            size = 0L,
                            modifiedMs = entry.modifiedMs
                        )
                    }
                } else {
                    files.add(
                        ArchiveRow(
                            name = first,
                            path = entry.path,
                            isDirectory = false,
                            size = entry.size,
                            modifiedMs = entry.modifiedMs
                        )
                    )
                }
            }
            dirs.values.sortedBy { it.name.lowercase() } +
                files.sortedBy { it.name.lowercase() }
        }
    }

    fun startExtract(
        destDir: File,
        selectedPaths: Set<String>?,
        stripPrefix: String,
        label: String
    ) {
        if (extracting) return
        val total = allEntries
            .filter { entry ->
                !entry.isDirectory && (selectedPaths == null ||
                    selectedPaths.any { sel ->
                        val s = sel.trimEnd('/')
                        entry.path == s || entry.path.startsWith("$s/")
                    })
            }
            .sumOf { it.size }
        extracting = true
        progressName = ""
        progressDone = 0L
        progressTotal = total
        var cancelledFlag = false
        extractJob = scope.launch {
            try {
                val result: ExtractResult = withContext(Dispatchers.IO) {
                    ArchiveSupport.extract(
                        file = archiveFile,
                        destDir = destDir,
                        selected = selectedPaths,
                        stripPrefix = stripPrefix,
                        totalBytes = total,
                        isCancelled = { cancelledFlag },
                        onProgress = { name, done, tot ->
                            scope.launch {
                                progressName = name
                                progressDone = done
                                progressTotal = tot
                            }
                        }
                    )
                }
                resultDest = if (result.cancelled) null else destDir
                resultMessage = buildString {
                    append(
                        if (result.cancelled) "$label cancelled. "
                        else "$label done. "
                    )
                    append(
                        "${result.extractedFiles} file(s), " +
                            "${FileEntry.formatSize(result.extractedBytes)} " +
                            "extracted to ${destDir.absolutePath}."
                    )
                    if (result.blockedEntries > 0) {
                        append(
                            " ${result.blockedEntries} unsafe entr" +
                                (if (result.blockedEntries == 1) "y was" else "ies were") +
                                " blocked (path escapes the destination)."
                        )
                    }
                }
                if (!result.cancelled) selected.clear()
            } catch (e: CancellationException) {
                resultMessage = "$label cancelled."
            } catch (e: Exception) {
                resultMessage = "$label failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                extracting = false
                extractJob = null
            }
        }
        // Cancel button flips the flag the engine polls; the job
        // itself is left to finish the current chunk cleanly.
        cancelExtract = { cancelledFlag = true }
    }

    val parentDir = archiveFile.parentFile ?: File("/storage/emulated/0")
    val subfolder = File(parentDir, ArchiveSupport.baseName(archiveFile))

    BackHandler(enabled = selected.isNotEmpty() || prefix.isNotEmpty() || query.isNotBlank()) {
        when {
            selected.isNotEmpty() -> selected.clear()
            query.isNotBlank() -> query = ""
            prefix.isNotEmpty() -> {
                val trimmed = prefix.trimEnd('/')
                val cut = trimmed.lastIndexOf('/')
                prefix = if (cut < 0) "" else trimmed.substring(0, cut + 1)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            archiveFile.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            when {
                                loadError != null -> "Archive"
                                entries == null -> "Reading archive…"
                                else -> "$fileCount file(s) • " +
                                    FileEntry.formatSize(totalSize) +
                                    if (prefix.isNotEmpty()) " • /$prefix" else ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            selected.isNotEmpty() -> selected.clear()
                            prefix.isNotEmpty() -> {
                                val trimmed = prefix.trimEnd('/')
                                val cut = trimmed.lastIndexOf('/')
                                prefix = if (cut < 0) "" else trimmed.substring(0, cut + 1)
                            }
                            else -> onBack()
                        }
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search in archive") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )

            // Extract actions. Defaults: all/selected -> subfolder
            // named after the archive; here -> archive's own folder.
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                Button(
                    onClick = {
                        startExtract(subfolder, null, "", "Extract all")
                    },
                    enabled = entries != null && !extracting,
                    modifier = Modifier.weight(1f)
                ) { Text("Extract all") }
                OutlinedButton(
                    onClick = {
                        val hereSelection = if (prefix.isEmpty()) {
                            null
                        } else {
                            setOf(prefix)
                        }
                        startExtract(parentDir, hereSelection, prefix, "Extract here")
                    },
                    enabled = entries != null && !extracting,
                    modifier = Modifier.weight(1f)
                ) { Text("Extract here") }
                if (selected.isNotEmpty()) {
                    AssistChip(
                        onClick = {
                            startExtract(
                                subfolder,
                                selected.toSet(),
                                "",
                                "Extract selected"
                            )
                        },
                        enabled = !extracting,
                        label = { Text("Extract selected (${selected.size})") }
                    )
                }
            }
            Text(
                "Extract all/selected → ${subfolder.name}/ • " +
                    "Extract here → ${parentDir.name}/",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                FilterChip(
                    selected = viewMode == ViewMode.LIST,
                    onClick = {
                        viewMode = ViewMode.LIST
                        Settings.setViewMode(context, ViewMode.LIST)
                    },
                    label = { Text("List") }
                )
                FilterChip(
                    selected = viewMode == ViewMode.GRID,
                    onClick = {
                        viewMode = ViewMode.GRID
                        Settings.setViewMode(context, ViewMode.GRID)
                    },
                    label = { Text("Grid") }
                )
            }

            when {
                loadError != null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        loadError!!,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(24.dp)
                    )
                }
                entries == null -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "Reading archive…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                rows.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (query.isNotBlank()) "No matches in archive"
                        else "This archive is empty",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (viewMode == ViewMode.GRID) {
                        items(rows.chunked(3), key = { chunk ->
                            chunk.joinToString("|") { it.path }
                        }) { chunk ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (row in chunk) {
                                    val isSelected = selected.contains(row.path)
                                    Card(
                                        modifier = Modifier
                                            .weight(1f)
                                            .combinedClickable(
                                                onClick = {
                                                    when {
                                                        selected.isNotEmpty() -> {
                                                            if (isSelected) selected.remove(row.path)
                                                            else selected.add(row.path)
                                                        }
                                                        row.isDirectory -> prefix = row.path
                                                        else -> selected.add(row.path)
                                                    }
                                                },
                                                onLongClick = {
                                                    if (isSelected) selected.remove(row.path)
                                                    else selected.add(row.path)
                                                }
                                            )
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(8.dp)
                                        ) {
                                            if (selected.isNotEmpty()) {
                                                RoundCheckbox(
                                                    checked = isSelected,
                                                    onCheckedChange = {
                                                        if (isSelected) selected.remove(row.path)
                                                        else selected.add(row.path)
                                                    }
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme
                                                    .secondaryContainer,
                                                modifier = Modifier.size(44.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        if (row.isDirectory) {
                                                            Icons.Filled.Folder
                                                        } else {
                                                            Icons.Filled.InsertDriveFile
                                                        },
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme
                                                            .onSecondaryContainer
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                row.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = androidx.compose.ui.text
                                                    .style.TextAlign.Center
                                            )
                                            Text(
                                                buildString {
                                                    if (!row.isDirectory) {
                                                        append(FileEntry.formatSize(row.size))
                                                        append(" • ")
                                                    }
                                                    append(
                                                        FileEntry.formatRelativeTime(
                                                            row.modifiedMs,
                                                            System.currentTimeMillis()
                                                        )
                                                    )
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                repeat(3 - chunk.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    items(
                        if (viewMode == ViewMode.GRID) emptyList() else rows,
                        key = { it.path }
                    ) { row ->
                        val isSelected = selected.contains(row.path)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selected.isNotEmpty() -> {
                                                if (isSelected) selected.remove(row.path)
                                                else selected.add(row.path)
                                            }
                                            row.isDirectory -> prefix = row.path
                                            else -> selected.add(row.path)
                                        }
                                    },
                                    onLongClick = {
                                        if (isSelected) selected.remove(row.path)
                                        else selected.add(row.path)
                                    }
                                )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(
                                    start = 12.dp, top = 8.dp, bottom = 8.dp, end = 12.dp
                                )
                            ) {
                                if (selected.isNotEmpty()) {
                                    RoundCheckbox(
                                        checked = isSelected,
                                        onCheckedChange = {
                                            if (isSelected) selected.remove(row.path)
                                            else selected.add(row.path)
                                        }
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (row.isDirectory) Icons.Filled.Folder
                                            else Icons.Filled.InsertDriveFile,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme
                                                .onSecondaryContainer
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 12.dp)
                                ) {
                                    Text(
                                        row.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        buildString {
                                            if (query.isNotBlank()) {
                                                append(row.path)
                                                append(" • ")
                                            }
                                            if (!row.isDirectory) {
                                                append(FileEntry.formatSize(row.size))
                                                append(" • ")
                                            }
                                            append(
                                                FileEntry.formatRelativeTime(
                                                    row.modifiedMs,
                                                    System.currentTimeMillis()
                                                )
                                            )
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (extracting) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Extracting…") },
            text = {
                Column {
                    Text(
                        progressName.ifBlank { "Preparing…" },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (progressTotal > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (progressDone.toFloat() / progressTotal.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "${FileEntry.formatSize(progressDone)} of " +
                                FileEntry.formatSize(progressTotal),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { cancelExtract?.invoke() }) {
                    Text("Cancel")
                }
            }
        )
    }

    resultMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { resultMessage = null },
            title = { Text("Archive") },
            text = { Text(message) },
            confirmButton = {
                Row {
                    resultDest?.let { dest ->
                        TextButton(onClick = {
                            resultMessage = null
                            onOpenFolder(dest)
                        }) { Text("Open") }
                    }
                    TextButton(onClick = { resultMessage = null }) {
                        Text("OK")
                    }
                }
            }
        )
    }
}

