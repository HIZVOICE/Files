package com.hizvoice.filemanger.ui.clean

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

// ---- Recycle Bin ------------------------------------------------------

@Composable
fun TrashScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<TrashItem>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmForever by remember { mutableStateOf<TrashItem?>(null) }

    LaunchedEffect(refreshKey) {
        items = withContext(Dispatchers.IO) { TrashRepository.list() }
    }

    ToolScaffold("Recycle Bin", onBack) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "Deleted items stay here for 30 days, then are removed for good.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "${items.size} item(s) · ${FileEntry.formatSize(items.sumOf { it.sizeBytes })}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            message?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (items.isEmpty()) {
                Text("The Recycle Bin is empty.", style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items) { item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${item.sizeText} · ${item.daysLeft} day(s) left",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "From: ${item.originalPath}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                TrashRepository.restore(item)
                                            }
                                            message = if (ok) "Restored ${item.name}" else "Restore failed"
                                            refreshKey++
                                        }
                                    }) { Text("Restore") }
                                    TextButton(onClick = { confirmForever = item }) {
                                        Text("Delete forever")
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { confirmEmpty = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Empty Recycle Bin") }
            }
        }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty Recycle Bin?") },
            text = { Text("All ${items.size} item(s) will be deleted permanently. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    scope.launch {
                        val done = withContext(Dispatchers.IO) { TrashRepository.emptyBin() }
                        message = "Emptied — $done item(s) deleted"
                        refreshKey++
                    }
                }) { Text("Empty") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") }
            }
        )
    }

    confirmForever?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmForever = null },
            title = { Text("Delete forever?") },
            text = { Text("\"${item.name}\" will be deleted permanently. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmForever = null
                    scope.launch {
                        withContext(Dispatchers.IO) { TrashRepository.deleteForever(item) }
                        message = "Deleted ${item.name}"
                        refreshKey++
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmForever = null }) { Text("Cancel") }
            }
        )
    }
}

// ---- Junk scan --------------------------------------------------------

@Composable
fun JunkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Scanning…") }
    var items by remember { mutableStateOf<List<JunkItem>>(emptyList()) }
    val checked = remember { mutableStateListOf<File>() }
    var message by remember { mutableStateOf<String?>(null) }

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

    ToolScaffold("Junk files", onBack) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (scanning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(status, modifier = Modifier.padding(start = 12.dp))
                }
            } else {
                val selectedSize = items.filter { checked.contains(it.file) }.sumOf { it.sizeBytes }
                Text(
                    "Selected: ${FileEntry.formatSize(selectedSize)} · cleaned items go to the Recycle Bin (30 days).",
                    style = MaterialTheme.typography.bodyMedium
                )
                message?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                if (items.isEmpty()) {
                    Text("No junk found. Storage is clean.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        JunkGroup.values().forEach { group ->
                            val groupItems = items.filter { it.group == group }
                            if (groupItems.isEmpty()) return@forEach
                            item {
                                Text(
                                    "${group.label} · ${FileEntry.formatSize(groupItems.sumOf { it.sizeBytes })}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            items(groupItems) { junk ->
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
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(junk.file.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                junk.file.absolutePath,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(junk.sizeText, style = MaterialTheme.typography.bodyMedium)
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
                                val done = withContext(Dispatchers.IO) {
                                    TrashRepository.moveToTrash(targets)
                                }
                                items = items.filter { !targets.contains(it.file) }
                                checked.clear()
                                message = "Moved $done item(s) to the Recycle Bin"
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
fun DuplicatesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Scanning…") }
    var groups by remember { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    val checked = remember { mutableStateListOf<File>() }
    var message by remember { mutableStateOf<String?>(null) }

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

    ToolScaffold("Duplicates", onBack) {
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
                        "removed copies go to the Recycle Bin.",
                    style = MaterialTheme.typography.bodyMedium
                )
                message?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                if (groups.isEmpty()) {
                    Text("No duplicates found.", style = MaterialTheme.typography.bodyMedium)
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
                                        Column(modifier = Modifier.weight(1f)) {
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
                                val done = withContext(Dispatchers.IO) {
                                    TrashRepository.moveToTrash(targets)
                                }
                                groups = groups.map { group ->
                                    group.copy(files = group.files.filter { !targets.contains(it) })
                                }.filter { it.files.size > 1 }
                                checked.clear()
                                message = "Moved $done duplicate(s) to the Recycle Bin"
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
fun GroupFilesScreen(onBack: () -> Unit) {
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

    ToolScaffold(title = "Group files", onBack = onBack) {
        val current = candidates
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                "Loose files in storage root and Download, grouped " +
                    "by type. Preview first — nothing moves until " +
                    "you tap Group.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(12.dp))
            when {
                current == null -> CircularProgressIndicator()
                current.isEmpty() -> Text(
                    "Nothing scattered — everything is already grouped."
                )
                else -> {
                    LazyColumn(modifier = Modifier.weight(1f)) {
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
                                    Text(
                                        "    ${candidate.file.name}  →  " +
                                            "${group.folderName}/",
                                        style = MaterialTheme.typography
                                            .bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            vertical = 2.dp
                                        )
                                    )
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
        AlertDialog(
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
