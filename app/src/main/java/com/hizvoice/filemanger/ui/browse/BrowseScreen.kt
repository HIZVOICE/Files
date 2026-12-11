package com.hizvoice.filemanger.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileCategory
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.SortOrder
import com.hizvoice.filemanger.data.StorageInfo
import com.hizvoice.filemanger.rom.PayloadBinStub
import com.hizvoice.filemanger.ui.share.ShareSheet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Browse (V0.1.1 redesign from Hizvoice's phone feedback):
 * Material3 SearchBar, storage cards with remaining space, 2-column
 * category grid, per-file Share sheet (apps / FTP / copy path).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(onOpenTextFile: (File) -> Unit) {
    val context = LocalContext.current
    val volumes = remember { FileRepository.storageVolumes(context) }
    val internalRoot = volumes.firstOrNull()?.root ?: FileRepository.internalStorageRoot()
    val roots = remember(volumes) { volumes.map { it.root } }

    var currentDir by remember { mutableStateOf(internalRoot) }
    var query by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(SortOrder.NAME) }
    var categoryFilter by remember { mutableStateOf<FileCategory?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var shareFiles by remember { mutableStateOf<List<File>?>(null) }
    val selected = remember { mutableStateListOf<File>() }

    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var recent by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var categoryCounts by remember { mutableStateOf<Map<FileCategory, Int>>(emptyMap()) }

    val hasAccess = Permissions.hasAllFilesAccess()
    val atHome = query.isBlank() && categoryFilter == null &&
        roots.any { it.absolutePath == currentDir.absolutePath }

    LaunchedEffect(currentDir, query, sort, categoryFilter, roots) {
        entries = withContext(Dispatchers.IO) {
            when {
                query.isNotBlank() -> roots.flatMap { FileRepository.search(it, query) }
                categoryFilter != null -> FileRepository.filesByCategory(roots, categoryFilter!!, sort)
                else -> FileRepository.listDir(currentDir, sort)
            }
        }
    }
    LaunchedEffect(internalRoot) {
        recent = withContext(Dispatchers.IO) { FileRepository.recentFiles(internalRoot, 10) }
    }
    LaunchedEffect(roots) {
        categoryCounts = withContext(Dispatchers.IO) { FileRepository.categoryCounts(roots) }
    }

    fun openEntry(entry: FileEntry) {
        if (entry.isDirectory) {
            currentDir = entry.file
            categoryFilter = null
        } else {
            openFile(entry, onOpenTextFile) { infoMessage = it }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // All Files Access — Android 11+, asked in context, in Browse only.
        if (!hasAccess) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("All Files Access needed", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Files needs All Files Access to list and copy files everywhere on Android 11+.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(
                            onClick = { context.startActivity(Permissions.allFilesAccessIntent(context)) },
                            modifier = Modifier.padding(top = 8.dp)
                        ) { Text("Grant access") }
                    }
                }
            }
        }

        item {
            SearchBar(
                inputField = {
                    SearchBarDefaults.InputField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = { searchExpanded = false },
                        expanded = searchExpanded,
                        onExpandedChange = { searchExpanded = it },
                        placeholder = { Text("Search files") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                }
                            }
                        }
                    )
                },
                expanded = searchExpanded,
                onExpandedChange = { searchExpanded = it },
                modifier = Modifier.fillMaxWidth()
            ) {
                // Expanded search shows live results; tap one to open it.
                if (query.isBlank()) {
                    Text(
                        "Type to search across storage",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(entries) { entry ->
                            FileRow(
                                entry = entry,
                                isSelected = selected.contains(entry.file),
                                onToggleSelect = { toggleSelect(selected, entry.file) },
                                onOpen = {
                                    searchExpanded = false
                                    openEntry(entry)
                                },
                                onShare = { shareFiles = listOf(entry.file) }
                            )
                        }
                    }
                }
            }
        }

        if (atHome) {
            item {
                Text("Storage", style = MaterialTheme.typography.titleMedium)
            }
            items(volumes) { volume ->
                StorageCard(volume) {
                    currentDir = volume.root
                    categoryFilter = null
                }
            }

            item {
                Text("Categories", style = MaterialTheme.typography.titleMedium)
            }
            item {
                CategoryGrid(categoryCounts) { category ->
                    if (category == FileCategory.DOWNLOADS) {
                        currentDir = FileRepository.downloadsDir()
                        categoryFilter = null
                    } else {
                        categoryFilter = if (categoryFilter == category) null else category
                    }
                }
            }
        }

        // Sort + active category filter
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(onClick = { sort = SortOrder.NAME }) { Text("Name") }
                TextButton(onClick = { sort = SortOrder.DATE_NEWEST }) { Text("Newest") }
                TextButton(onClick = { sort = SortOrder.SIZE }) { Text("Largest") }
                Spacer(modifier = Modifier.weight(1f))
                categoryFilter?.let { category ->
                    Text(category.label, style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { categoryFilter = null }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear category")
                    }
                }
            }
        }

        // Multi-select action bar
        if (selected.isNotEmpty()) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { shareFiles = selected.toList() }) {
                        Icon(Icons.Filled.Share, contentDescription = "Share selected")
                    }
                    IconButton(onClick = {
                        // TODO V1: move to Recycle Bin (30 days), not permanent delete.
                        infoMessage = "Delete moves to the Recycle Bin in V1 — not permanent yet."
                    }) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
                    TextButton(onClick = { selected.clear() }) { Text("Clear") }
                }
            }
        }

        // Breadcrumb / up navigation
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!atHome && categoryFilter == null && query.isBlank()) {
                    IconButton(onClick = {
                        currentDir = currentDir.parentFile ?: internalRoot
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Up")
                    }
                }
                Text(
                    when {
                        query.isNotBlank() -> "Search: $query"
                        categoryFilter != null -> categoryFilter!!.label
                        else -> currentDir.absolutePath
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (atHome && recent.isNotEmpty()) {
            item {
                Text("Recent", style = MaterialTheme.typography.titleMedium)
            }
            items(recent.take(5)) { entry ->
                FileRow(
                    entry = entry,
                    isSelected = selected.contains(entry.file),
                    onToggleSelect = { toggleSelect(selected, entry.file) },
                    onOpen = { openEntry(entry) },
                    onShare = { shareFiles = listOf(entry.file) }
                )
            }
            item {
                Text("All files", style = MaterialTheme.typography.titleMedium)
            }
        }

        if (entries.isEmpty()) {
            item {
                Text(
                    if (hasAccess) "Nothing here" else "Grant All Files Access to see files",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }

        items(entries) { entry ->
            FileRow(
                entry = entry,
                isSelected = selected.contains(entry.file),
                onToggleSelect = { toggleSelect(selected, entry.file) },
                onOpen = { openEntry(entry) },
                onShare = { shareFiles = listOf(entry.file) }
            )
        }
    }

    shareFiles?.let { files ->
        ShareSheet(
            files = files,
            onDismiss = { shareFiles = null },
            onInfo = { infoMessage = it }
        )
    }

    infoMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { infoMessage = null }) { Text("OK") } }
        )
    }
}

private fun toggleSelect(selected: MutableList<File>, file: File) {
    if (selected.contains(file)) selected.remove(file) else selected.add(file)
}

@Composable
private fun StorageCard(volume: StorageInfo, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (volume.isRemovable) Icons.Filled.SdCard else Icons.Filled.PhoneAndroid,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(volume.label, style = MaterialTheme.typography.titleMedium)
                    Text(volume.freeText, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { volume.usedFraction },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CategoryGrid(
    counts: Map<FileCategory, Int>,
    onCategory: (FileCategory) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FileCategory.values().toList().chunked(2).forEach { rowCategories ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowCategories.forEach { category ->
                    Card(
                        modifier = Modifier.weight(1f).clickable { onCategory(category) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Icon(categoryIcon(category), contentDescription = null, modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(category.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${counts[category] ?: 0} files",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                if (rowCategories.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun categoryIcon(category: FileCategory): ImageVector = when (category) {
    FileCategory.IMAGES -> Icons.Filled.Image
    FileCategory.VIDEOS -> Icons.Filled.VideoFile
    FileCategory.AUDIO -> Icons.Filled.AudioFile
    FileCategory.DOCUMENTS -> Icons.Filled.Description
    FileCategory.DOWNLOADS -> Icons.Filled.Download
    FileCategory.APKS -> Icons.Filled.Apps
    FileCategory.ARCHIVES -> Icons.Filled.Archive
}

private fun openFile(entry: FileEntry, onOpenTextFile: (File) -> Unit, onInfo: (String) -> Unit) {
    if (entry.isDirectory) return // folders are navigated by the caller, not here
    when {
        PayloadBinStub.isPayloadBin(entry.file) ->
            onInfo("payload.bin — AOSP ROM reader is a V1 TODO. It will list partitions and let you extract them.")
        entry.extension in setOf("apk", "xapk", "apks", "apkm") ->
            onInfo("${entry.name} — APK/XAPK install via the normal system installer is a V1 TODO. It will ask for Install Unknown Apps permission first.")
        entry.extension in setOf("mp4", "mkv", "mp3", "flac", "wav") ->
            onInfo("${entry.name} — VLC player with resume + background play is a V1 TODO.")
        entry.extension in setOf("doc", "docx", "ppt", "pptx", "xls", "xlsx") ->
            onInfo("${entry.name} — Office reader is a V2 TODO.")
        entry.extension in setOf("txt", "md") -> onOpenTextFile(entry.file)
        else -> onInfo("${entry.name} — no built-in viewer for this type yet.")
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: FileEntry,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    // Folder navigation is handled by the onOpen lambda passed in from BrowseScreen.
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onToggleSelect
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
        ) {
            Icon(
                if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.InsertDriveFile,
                contentDescription = null
            )
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (entry.isDirectory) entry.dateText else "${entry.sizeText} • ${entry.dateText}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (isSelected) Text("✓", style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onShare) {
                Icon(Icons.Filled.Share, contentDescription = "Share ${entry.name}")
            }
        }
    }
}
