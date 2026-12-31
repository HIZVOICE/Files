package com.hizvoice.filemanger.ui.archive

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.PillShape
import com.hizvoice.filemanger.ui.components.PillHeight
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.archive.ArchiveEntryInfo
import com.hizvoice.filemanger.archive.ArchiveKind
import com.hizvoice.filemanger.archive.ArchiveSupport
import com.hizvoice.filemanger.tools.DevTools
import com.hizvoice.filemanger.archive.Axml
import com.hizvoice.filemanger.archive.ExtractResult
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskProgressDialog
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.FilterChip
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row in the archive browser: a folder or a file at this level. */
private data class Tuple4<A, B, C, D>(
    val first: A, val second: B, val third: C, val fourth: D
)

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
 * into the archive's own folder. V1.5.46: ROM packages (payload/
 * flash script/partition images) extract instead to a unique
 * FilesKitchen/Out/<archive>/extracted folder, never Download
 * root, no Extract here. Extraction streams with progress
 * + cancel; zip-slip entries are blocked by ArchiveSupport.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(archiveFile: File, onBack: () -> Unit, onOpenFolder: (File) -> Unit = {}) {
    val context = LocalContext.current
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.ARCHIVE, ViewMode.LIST)
        )
    }
    var entries by remember { mutableStateOf<List<ArchiveEntryInfo>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var prefix by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }

    // V1.2.0: extraction runs in BackgroundTasks (app scope +
    // foreground service), not this composition — Hide dismisses
    // the dialog and the work continues with notification
    // progress. Reopening this archive reattaches to a running
    // extract instead of starting a duplicate.
    val withNotifications = rememberNotificationGate()
    var extractTaskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning("extract:" + archiveFile.absolutePath)?.id
        )
    }
    var extractHidden by remember { mutableStateOf(false) }
    var extractDest by remember { mutableStateOf<File?>(null) }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val extractTask = extractTaskId?.let { BackgroundTasks.tasks[it] }
    val extracting = extractTask?.isRunning == true
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultDest by remember { mutableStateOf<File?>(null) }
    // V1.4.3: password-protected 7z/RAR. Prompted when listing
    // fails (encrypted headers) or extraction fails (encrypted
    // contents, plain headers); retry re-runs the pending extract.
    var archivePassword by remember { mutableStateOf("") }
    var passwordPrompt by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var loadAttempt by remember { mutableStateOf(0) }
    var pendingExtract by remember {
        mutableStateOf<Tuple4<File, Set<String>?, String, String>?>(null)
    }
    // V1.4.3: .xml entry preview (AXML inside APKs decoded).
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun openXmlPreview(row: ArchiveRow) {
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    val bytes = ArchiveSupport.readEntryBytes(
                        archiveFile, row.path,
                        archivePassword.takeIf { it.isNotEmpty() }
                            ?.toCharArray()
                    )
                    if (Axml.isBinaryXml(bytes)) {
                        Axml.decode(bytes)
                    } else {
                        String(bytes, Charsets.UTF_8)
                    }
                } catch (e: Exception) {
                    "Could not read ${row.path}: " +
                        (e.message ?: e.javaClass.simpleName)
                }
            }
            preview = row.path to text
        }
    }

    // Terminal handling: a still-visible dialog shows the result
    // (with Open); a hidden one leaves it to the completion
    // notification, which carries the same summary + path.
    LaunchedEffect(extractTask?.id, extractTask?.status) {
        val task = extractTask ?: return@LaunchedEffect
        if (task.isRunning || handledTaskId == task.id) return@LaunchedEffect
        handledTaskId = task.id
        if (task.status == TaskStatus.SUCCEEDED) selected.clear()
        if (task.status == TaskStatus.FAILED &&
            ArchiveSupport.mayNeedPassword(archiveFile) &&
            pendingExtract != null
        ) {
            // Likely encrypted contents / wrong password: prompt
            // and offer retry instead of a dead-end failure.
            passwordInput = ""
            passwordPrompt = true
            return@LaunchedEffect
        }
        if (!extractHidden) {
            resultDest = if (task.status == TaskStatus.SUCCEEDED) {
                extractDest
            } else {
                null
            }
            resultMessage = task.resultMessage
        }
    }

    LaunchedEffect(archiveFile.absolutePath, loadAttempt) {
        try {
            entries = withContext(Dispatchers.IO) {
                ArchiveSupport.listEntries(
                    archiveFile,
                    archivePassword.takeIf { it.isNotEmpty() }
                        ?.toCharArray()
                )
            }
            loadError = null
        } catch (e: Exception) {
            if (ArchiveSupport.mayNeedPassword(archiveFile)) {
                // Encrypted headers (or corrupt): ask for password.
                passwordInput = ""
                passwordPrompt = true
            } else {
                loadError = "Could not read this archive: " +
                    (e.message ?: e.javaClass.simpleName)
            }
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
        pendingExtract = Tuple4(destDir, selectedPaths, stripPrefix, label)
        val total = allEntries
            .filter { entry ->
                !entry.isDirectory && (selectedPaths == null ||
                    selectedPaths.any { sel ->
                        val s = sel.trimEnd('/')
                        entry.path == s || entry.path.startsWith("$s/")
                    })
            }
            .sumOf { it.size }
        withNotifications {
            if (extracting) return@withNotifications
            extractHidden = false
            extractDest = destDir
            handledTaskId = null
            extractTaskId = BackgroundTasks.start(
                context = context,
                title = "$label ${archiveFile.name}",
                key = "extract:" + archiveFile.absolutePath
            ) { handle ->
                val result: ExtractResult = ArchiveSupport.extract(
                    file = archiveFile,
                    destDir = destDir,
                    selected = selectedPaths,
                    stripPrefix = stripPrefix,
                    totalBytes = total,
                    password = archivePassword
                        .takeIf { it.isNotEmpty() }?.toCharArray(),
                    isCancelled = { handle.isCancelled() },
                    onProgress = { name, done, tot ->
                        handle.progress(name, done, tot)
                    }
                )
                if (result.cancelled) handle.noteCancelled()
                buildString {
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
            }
        }
    }

    val parentDir = archiveFile.parentFile ?: File("/storage/emulated/0")
    val subfolder = File(parentDir, ArchiveSupport.baseName(archiveFile))
    val isRom = remember(allEntries) {
        com.hizvoice.filemanger.heavy.KitchenOutputs
            .isRomArchive(allEntries.map { it.path })
    }
    fun extractDest(): File = if (isRom) {
        com.hizvoice.filemanger.heavy.KitchenOutputs.romExtractDir(
            android.os.Environment.getExternalStorageDirectory(),
            archiveFile
        )
    } else {
        subfolder
    }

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
                },
                actions = {
                    ViewModeToggle(viewMode, ViewContexts.ARCHIVE) { viewMode = it }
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
                PillButton(
                    label = "Extract all",
                    onClick = { startExtract(extractDest(), null, "", "Extract all") },
                    filled = true,
                    enabled = entries != null && !extracting,
                    modifier = Modifier.weight(1f)
                )
                if (!isRom) PillButton(
                    label = "Extract here",
                    onClick = {
                        val hereSelection = if (prefix.isEmpty()) null else setOf(prefix)
                        startExtract(parentDir, hereSelection, prefix, "Extract here")
                    },
                    enabled = entries != null && !extracting,
                    modifier = Modifier.weight(1f)
                )
                if (selected.isNotEmpty()) {
                    PillButton(
                        label = "Extract selected (${selected.size})",
                        onClick = {
                            startExtract(extractDest(), selected.toSet(), "", "Extract selected")
                        },
                        enabled = !extracting,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 16.dp)) {
                PillButton(label = "Test integrity", onClick = {
                    testMessage = "Testing…"
                    scope.launch {
                        testMessage = withContext(Dispatchers.IO) {
                            try {
                                if (ArchiveSupport.kindFor(archiveFile) == ArchiveKind.SEVEN_Z) {
                                    val r = DevTools.testArchive(archiveFile,
                                        archivePassword.takeIf { it.isNotEmpty() }?.toCharArray())
                                    "OK: ${r.entries} files, ${FileEntry.formatSize(r.bytes)} verified"
                                } else {
                                    val tmp = java.nio.file.Files.createTempDirectory("files-test").toFile()
                                    try {
                                        val r = ArchiveSupport.extract(archiveFile, tmp, null, "",
                                            password = archivePassword.takeIf { it.isNotEmpty() }?.toCharArray())
                                        "OK: ${r.extractedFiles} files, ${FileEntry.formatSize(r.extractedBytes)} verified"
                                    } finally { tmp.deleteRecursively() }
                                }
                            } catch (e: Exception) {
                                "FAILED: " + (e.message ?: e.javaClass.simpleName)
                            }
                        }
                    }
                }, modifier = Modifier.weight(1f))
                PillButton(label = "7z benchmark", onClick = {
                    testMessage = "Benchmarking…"
                    scope.launch {
                        testMessage = withContext(Dispatchers.IO) {
                            try {
                                val r = DevTools.benchmark7z()
                                "LZMA2 L5/16MB: %.1f MB/s, ratio %.0f%% (%d ms)".format(r.mbPerSec, r.ratioPercent, r.millis)
                            } catch (e: Exception) { "Benchmark failed: ${e.message}" }
                        }
                    }
                }, modifier = Modifier.weight(1f))
            }
            testMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            Text(
                if (isRom) {
                    "ROM package → FilesKitchen/Out/" +
                        "${archiveFile.nameWithoutExtension}/extracted " +
                        "(unique folder, not Download)"
                } else {
                    "Extract all/selected → ${subfolder.name}/ • " +
                        "Extract here → ${parentDir.name}/"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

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
                                                        row.name.endsWith(
                                                            ".xml", true
                                                        ) -> openXmlPreview(row)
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
                                            row.name.endsWith(".xml", true) ->
                                                openXmlPreview(row)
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

    extractTask?.takeIf { it.isRunning && !extractHidden }?.let { task ->
        TaskProgressDialog(
            state = task,
            onHide = { extractHidden = true },
            onCancel = { BackgroundTasks.cancel(task.id) }
        )
    }

    if (passwordPrompt) {
        FilesAlertDialog(
            onDismissRequest = {
                passwordPrompt = false
                if (entries == null) {
                    loadError = "This archive needs a password to open."
                }
            },
            title = { Text("Password required") },
            text = {
                Column {
                    Text(
                        "${archiveFile.name} appears to be " +
                            "password-protected (or damaged). " +
                            "Enter its password to continue."
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text
                            .input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    archivePassword = passwordInput
                    passwordPrompt = false
                    val pending = pendingExtract
                    if (entries == null) {
                        loadAttempt++
                    } else if (pending != null) {
                        startExtract(
                            pending.first, pending.second,
                            pending.third, pending.fourth
                        )
                    }
                }) { Text("Unlock") }
            },
            dismissButton = {
                TextButton(onClick = {
                    passwordPrompt = false
                    if (entries == null) {
                        loadError =
                            "This archive needs a password to open."
                    }
                }) { Text("Cancel") }
            }
        )
    }

    preview?.let { (title, text) ->
        FilesAlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(title, maxLines = 2) },
            text = {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { preview = null }) { Text("Close") }
            }
        )
    }

    resultMessage?.let { message ->
        FilesAlertDialog(
            onDismissRequest = { resultMessage = null },
            title = { Text("Archive") },
            text = { Text(message) },
            confirmButton = {
                Row {
                    resultDest?.let { dest ->
                        TextButton(onClick = {
                            resultMessage = null
                            onOpenFolder(dest)
                        }) { Text("Open folder") }
                    }
                    TextButton(onClick = {
                        resultMessage = null
                        extractTaskId?.let {
                            BackgroundTasks.dismiss(context, it)
                        }
                    }) {
                        Text("OK")
                    }
                }
            }
        )
    }
}

