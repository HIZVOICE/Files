package com.hizvoice.filemanger.ui.browse

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.player.isMediaFile
import com.hizvoice.filemanger.ui.share.copyPathToClipboard
import com.hizvoice.filemanger.ui.share.shareFilesDirect
import com.hizvoice.filemanger.ui.tools.CreateArchiveDialog
import java.io.File

/**
 * Bookmarks as a folder-style full screen (V1.4.2, Hizvoice):
 * not a dialog menu. Grid/list with thumbnails, search, tap
 * audio plays (queue = bookmarked media), tap file opens,
 * folder bookmarks navigate, ⋮ menu removes / opens location.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    currentDir: File,
    handlers: OpenHandlers,
    onBack: () -> Unit,
    onOpenFolder: (File) -> Unit,
    onOpenLocation: (File) -> Unit,
    onMessage: (String) -> Unit,
    // V1.5.3: Move to Vault from the pill menu / chip sheet.
    onMoveToVault: (List<File>) -> Unit = {}
) {
    val context = LocalContext.current
    var bookmarks by remember { mutableStateOf(Settings.bookmarks(context)) }
    var query by remember { mutableStateOf("") }
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.BOOKMARKS, ViewMode.GRID)
        )
    }
    var pillEntry by remember { mutableStateOf<FileEntry?>(null) }
    var sheetEntry by remember { mutableStateOf<FileEntry?>(null) }
    var missingPath by remember { mutableStateOf<String?>(null) }
    var compressSources by remember { mutableStateOf<List<File>?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    BackHandler { onBack() }

    fun remove(path: String) {
        bookmarks = bookmarks - path
        Settings.setBookmarks(context, bookmarks)
        onMessage("Bookmark removed")
    }

    val entries = bookmarks
        .map { FileEntry(File(it)) }
        .filter {
            query.isBlank() ||
                it.name.contains(query, ignoreCase = true) ||
                it.file.absolutePath.contains(query, ignoreCase = true)
        }

    fun open(entry: FileEntry) {
        when {
            entry.isDirectory -> onOpenFolder(entry.file)
            entry.file.isFile -> {
                val mediaQueue = entries
                    .filter { !it.isDirectory && isMediaFile(it.file) }
                    .map { it.file }
                val imageQueue = entries
                    .filter {
                        !it.isDirectory &&
                            com.hizvoice.filemanger.ui.reader.isImageFile(it.file)
                    }
                    .map { it.file }
                openFile(
                    context, entry, handlers, { infoMessage = it },
                    mediaQueue, imageQueue
                )
            }
            else -> missingPath = entry.file.absolutePath
        }
    }

    fun actions(entry: FileEntry) = RowActions(
        onOpen = { open(entry) },
        onOpenWith = { open(entry) },
        onCopy = { onMessage("Copy from Browse after opening location") },
        onMove = { onMessage("Move from Browse after opening location") },
        onSelect = {},
        onShare = {
            if (entry.file.isFile) {
                shareFilesDirect(context, listOf(entry.file)) { infoMessage = it }
            }
        },
        onRename = { onMessage("Rename from Browse after opening location") },
        onDelete = { remove(entry.file.absolutePath) },
        onProperties = {
            infoMessage = entry.file.absolutePath
        },
        onBookmark = { remove(entry.file.absolutePath) },
        onCopyPath = { copyPathToClipboard(context, entry.file.absolutePath) },
        // TASK-C: bookmark -> home-screen shortcut.
        onAddToHome = {
            onMessage(
                com.hizvoice.filemanger.system.HomeShortcuts
                    .requestPin(context, entry.file)
            )
        },
        onMoveToVault = {
            pillEntry = null
            // Bookmark is left in place: if the vault move is
            // cancelled at unlock the file (and bookmark) stay
            // valid; after a completed move the bookmark simply
            // points at a missing path and can be removed here.
            onMoveToVault(listOf(entry.file))
        },
        onCompress = { compressSources = listOf(entry.file) },
        onOpenLocation = { onOpenLocation(entry.file) }
    )

    // V1.5.4 overlay bleed-through fix: Bookmarks is composed
    // ON TOP of the Browse list (BrowseScreen returns after it),
    // and Liquid Glass makes colorScheme.background Transparent
    // with 85-95% alpha surfaces, so the default Scaffold/TopAppBar
    // containers let the Categories list bleed through. Solid
    // containers (opaque surface in glass, theme background
    // otherwise) + a tap-consuming modifier: nothing shows or
    // taps through to Browse underneath.
    val opaqueBackground = MaterialTheme.colorScheme.background
        .takeIf { it.alpha >= 0.99f }
        ?: MaterialTheme.colorScheme.surface.copy(alpha = 1f)
    Scaffold(
        modifier = Modifier.fillMaxSize().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) { },
        containerColor = opaqueBackground,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = opaqueBackground
                ),
                title = { Text("Bookmarks") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    ViewModeToggle(viewMode, ViewContexts.BOOKMARKS) { viewMode = it }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search bookmarks") },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    PillButton(
                        label = "Pin current folder",
                        onClick = {
                            if (currentDir.absolutePath in bookmarks) {
                                onMessage("Already bookmarked")
                            } else {
                                bookmarks = bookmarks + currentDir.absolutePath
                                Settings.setBookmarks(context, bookmarks)
                                onMessage("Bookmarked ${currentDir.name}")
                            }
                        }
                    )
                    Text(
                        "${entries.size} pinned",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
                if (entries.isEmpty()) {
                    Text(
                        if (bookmarks.isEmpty()) {
                            "No bookmarks yet. Use ⋮ → Bookmark on a file or folder to pin it here."
                        } else {
                            "Nothing matches \"$query\"."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                } else if (viewMode == ViewMode.GRID) {
                    LazyColumn(
                        // V1.5.4: bottom padding >= 56dp tab bar
                        // (+16) so the bar popping back in can
                        // never cover the last bookmark.
                        contentPadding = androidx.compose.foundation.layout
                            .PaddingValues(
                                start = 16.dp, end = 16.dp,
                                top = 16.dp, bottom = 72.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(entries.chunked(3)) { rowEntries ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (entry in rowEntries) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        FileGridCell(
                                            entry = entry,
                                            isSelected = false,
                                            actions = actions(entry),
                                            onPill = { pillEntry = it }
                                        )
                                    }
                                }
                                repeat(3 - rowEntries.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = androidx.compose.foundation.layout
                            .PaddingValues(
                                start = 16.dp, end = 16.dp,
                                top = 16.dp, bottom = 72.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(entries) { _, entry ->
                            FileRow(
                                entry = entry,
                                isSelected = false,
                                actions = actions(entry),
                                onPill = { pillEntry = it }
                            )
                        }
                    }
                }
            }
            PillMenuOverlay(
                pillEntry = pillEntry,
                actionsFor = { actions(it) },
                onMore = { sheetEntry = it; pillEntry = null },
                onDismiss = { pillEntry = null },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    sheetEntry?.let { entry ->
        ActionChipSheet(
            entry = entry,
            actions = actions(entry),
            onDismiss = { sheetEntry = null }
        )
    }

    missingPath?.let { path ->
        FilesAlertDialog(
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
                TextButton(onClick = { missingPath = null }) { Text("Keep") }
            }
        )
    }

    infoMessage?.let { message ->
        FilesAlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { infoMessage = null }) { Text("OK") }
            }
        )
    }

    compressSources?.let { sources ->
        CreateArchiveDialog(
            sources = sources,
            destDir = sources.firstOrNull()?.parentFile ?: currentDir,
            onDismiss = { compressSources = null },
            onDone = { message ->
                compressSources = null; onMessage(message)
            }
        )
    }
}
