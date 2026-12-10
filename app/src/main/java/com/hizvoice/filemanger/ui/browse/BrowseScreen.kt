package com.hizvoice.filemanger.ui.browse

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileCategory
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.SortOrder
import com.hizvoice.filemanger.rom.PayloadBinStub
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(onOpenTextFile: (File) -> Unit) {
    val context = LocalContext.current
    val root = remember { FileRepository.internalStorageRoot() }
    var currentDir by remember { mutableStateOf(root) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SortOrder.NAME) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<File>() }

    val hasAccess = Permissions.hasAllFilesAccess()
    val entries = remember(currentDir, query, sort) {
        if (query.isNotBlank()) FileRepository.search(root, query)
        else FileRepository.listDir(currentDir, sort)
    }
    val recent = remember(root) { FileRepository.recentFiles(root, 10) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // All Files Access — Android 11+, asked in context, in Browse only.
        if (!hasAccess) {
            Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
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

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search files") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth()
        )

        // Categories — Xiaomi / One UI style, own implementation.
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
        ) {
            items(FileCategory.values().toList()) { category ->
                AssistChip(
                    onClick = {
                        // V1: filter the current list by category extension.
                        // For Downloads, jump to the Downloads folder.
                        if (category == FileCategory.DOWNLOADS) {
                            currentDir = FileRepository.downloadsDir()
                        } else {
                            infoMessage = "${category.label}: tap a file type to filter — full category filtering is in the V1 roadmap."
                        }
                    },
                    label = { Text(category.label) },
                    leadingIcon = {
                        Icon(
                            when (category) {
                                FileCategory.IMAGES -> Icons.Filled.Image
                                FileCategory.VIDEOS -> Icons.Filled.VideoFile
                                FileCategory.AUDIO -> Icons.Filled.AudioFile
                                FileCategory.DOCUMENTS -> Icons.Filled.Description
                                FileCategory.DOWNLOADS -> Icons.Filled.Download
                                FileCategory.APKS -> Icons.Filled.Apps
                                FileCategory.ARCHIVES -> Icons.Filled.InsertDriveFile
                            },
                            contentDescription = null
                        )
                    }
                )
            }
        }

        // Sort
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { sort = SortOrder.NAME }) { Text("Name") }
            TextButton(onClick = { sort = SortOrder.DATE_NEWEST }) { Text("Newest") }
            TextButton(onClick = { sort = SortOrder.SIZE }) { Text("Largest") }
        }

        // Multi-select action bar
        if (selected.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) {
                Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = {
                    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "*/*"
                        // TODO V1: attach selected files via FileProvider.
                    }
                    infoMessage = "Share ${selected.size} files — FileProvider wiring is a V1 TODO."
                }) { Icon(Icons.Filled.Share, contentDescription = "Share") }
                IconButton(onClick = {
                    // TODO V1: move to Recycle Bin (30 days), not permanent delete.
                    infoMessage = "Delete moves to the Recycle Bin in V1 — not permanent yet."
                }) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
                TextButton(onClick = { selected.clear() }) { Text("Clear") }
            }
        }

        // Breadcrumb / up navigation
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (currentDir != root) {
                IconButton(onClick = { currentDir = currentDir.parentFile ?: root }) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Up")
                }
            }
            Text(
                currentDir.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
        }

        // Recent files — plain Column (not a nested LazyColumn) so the
        // main file list below keeps its scrolling.
        if (query.isBlank() && currentDir == root && recent.isNotEmpty()) {
            Text("Recent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
            Column(modifier = Modifier.fillMaxWidth()) {
                recent.take(5).forEach { entry ->
                    FileRow(entry, selected.contains(entry.file), onToggleSelect = {
                        if (selected.contains(entry.file)) selected.remove(entry.file) else selected.add(entry.file)
                    }, onOpen = {
                        if (entry.isDirectory) currentDir = entry.file
                        else openEntry(entry, onOpenTextFile) { infoMessage = it }
                    })
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(entries) { entry ->
                FileRow(entry, selected.contains(entry.file), onToggleSelect = {
                    if (selected.contains(entry.file)) selected.remove(entry.file) else selected.add(entry.file)
                }, onOpen = {
                    if (entry.isDirectory) currentDir = entry.file
                    else openEntry(entry, onOpenTextFile) { infoMessage = it }
                })
            }
        }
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

private fun openEntry(entry: FileEntry, onOpenTextFile: (File) -> Unit, onInfo: (String) -> Unit) {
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
    onOpen: () -> Unit
) {
    // Folder navigation is handled by the onOpen lambda passed in from BrowseScreen.
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onToggleSelect
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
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
        }
    }
}
