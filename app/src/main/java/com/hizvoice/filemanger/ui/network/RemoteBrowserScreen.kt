package com.hizvoice.filemanger.ui.network

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.network.ConnectionStore
import com.hizvoice.filemanger.network.NetworkPaths
import com.hizvoice.filemanger.network.RemoteCancelledException
import com.hizvoice.filemanger.network.RemoteClient
import com.hizvoice.filemanger.network.RemoteEntry
import com.hizvoice.filemanger.network.RemoteProtocol
import com.hizvoice.filemanger.network.SavedConnection
import com.hizvoice.filemanger.network.openRemoteClient
import com.hizvoice.filemanger.ui.components.PillButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class TransferUi(val title: String, val done: Long, val total: Long)

/**
 * Remote file browser (V1.2.0) for one saved/unsaved connection —
 * SMB, SFTP and WebDAV all look the same here because RemoteClient
 * hides the protocol. Connects on IO, folders first, back walks up
 * the folder stack and only then leaves. Download lands in the
 * phone's Download folder; upload picks from that same folder.
 * Rename / delete / new folder are word pills in dialogs.
 *
 * List/Grid: starts from the app-wide Settings view mode, but the
 * toggle here is session-only so it never flips Browse behind the
 * user's back (Settings has no per-screen key).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteBrowserScreen(
    conn: SavedConnection,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var client by remember { mutableStateOf<RemoteClient?>(null) }
    var connected by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var currentPath by remember { mutableStateOf(conn.startPath()) }
    // Folder stack for Back: parents of the start path first, so
    // Back walks up before it leaves the browser.
    var stack by remember {
        mutableStateOf(parentStack(conn.startPath()))
    }
    // V1.4.3: remote folders remember their own mode
    // (folder browsing, so LIST by default like Browse).
    var grid by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.REMOTE, ViewMode.LIST) ==
                ViewMode.GRID
        )
    }
    var message by remember { mutableStateOf<String?>(null) }

    var actionFor by remember { mutableStateOf<RemoteEntry?>(null) }
    var renameFor by remember { mutableStateOf<RemoteEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteFor by remember { mutableStateOf<RemoteEntry?>(null) }
    var mkdirOpen by remember { mutableStateOf(false) }
    var mkdirText by remember { mutableStateOf("") }
    var uploadOpen by remember { mutableStateOf(false) }
    var uploadLoading by remember { mutableStateOf(false) }
    var uploadFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var uploadOverwrite by remember { mutableStateOf<File?>(null) }

    var transfer by remember { mutableStateOf<TransferUi?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    val transferCancelled = remember { AtomicBoolean(false) }

    fun humanError(e: Exception): String =
        e.message?.takeIf { it.isNotBlank() }
            ?: "Something went wrong (${e.javaClass.simpleName})."

    fun load(path: String, onLoaded: () -> Unit = {}) {
        val c = client ?: return
        loading = true
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { c.list(path) }
                entries = list
                    .filter { it.name != "." && it.name != ".." }
                    .sortedWith(
                        compareByDescending<RemoteEntry> { it.isDirectory }
                            .thenBy { it.name.lowercase() }
                    )
                currentPath = path
                error = null
                onLoaded()
            } catch (e: Exception) {
                error = humanError(e)
            } finally {
                loading = false
            }
        }
    }

    fun connectAndLoad() {
        loading = true
        error = null
        scope.launch {
            try {
                val c = withContext(Dispatchers.IO) {
                    // SFTP host-key store needs a Context before connect.
                    ConnectionStore.appContext = context.applicationContext
                    client?.let { runCatching { it.close() } }
                    val fresh = openRemoteClient(conn, ConnectionStore)
                    fresh.connect()
                    fresh
                }
                client = c
                connected = true
                load(conn.startPath())
            } catch (e: Exception) {
                connected = false
                error = humanError(e)
                loading = false
            }
        }
    }

    LaunchedEffect(conn.id) { connectAndLoad() }

    DisposableEffect(conn.id) {
        onDispose {
            val c = client
            client = null
            if (c != null) {
                // close() can block on the network — never on the UI thread.
                CoroutineScope(Dispatchers.IO).launch { runCatching { c.close() } }
            }
        }
    }

    fun openEntry(entry: RemoteEntry) {
        if (entry.isDirectory) {
            val from = currentPath
            load(entry.path) { stack = stack + from }
        } else {
            actionFor = entry
        }
    }

    fun goBack() {
        val parent = stack.lastOrNull()
        if (parent == null || !connected) {
            onBack()
        } else {
            load(parent) { stack = stack.dropLast(1) }
        }
    }

    BackHandler { goBack() }

    fun download(entry: RemoteEntry) {
        val c = client ?: return
        scope.launch {
            val dest = withContext(Dispatchers.IO) { uniqueDownloadDest(entry.name) }
            transferCancelled.set(false)
            cancelling = false
            transfer = TransferUi("Downloading ${entry.name}", 0L, entry.size)
            try {
                withContext(Dispatchers.IO) {
                    c.download(entry.path, dest) { done, total ->
                        transfer = TransferUi("Downloading ${entry.name}", done, total)
                        !transferCancelled.get()
                    }
                }
                message = "Saved to Download/${dest.name}."
            } catch (e: RemoteCancelledException) {
                withContext(Dispatchers.IO) { dest.delete() }
                message = "Download cancelled. The partial file was removed."
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { dest.delete() }
                error = humanError(e)
            } finally {
                transfer = null
            }
        }
    }

    fun upload(file: File) {
        val c = client ?: return
        val destPath = NetworkPaths.join(currentPath, file.name)
        scope.launch {
            transferCancelled.set(false)
            cancelling = false
            transfer = TransferUi("Uploading ${file.name}", 0L, file.length())
            try {
                withContext(Dispatchers.IO) {
                    c.upload(file, destPath) { done, total ->
                        transfer = TransferUi("Uploading ${file.name}", done, total)
                        !transferCancelled.get()
                    }
                }
                message = "Uploaded ${file.name}."
                load(currentPath)
            } catch (e: RemoteCancelledException) {
                message = "Upload cancelled. A partial file may remain on the server."
                load(currentPath)
            } catch (e: Exception) {
                error = humanError(e)
            } finally {
                transfer = null
            }
        }
    }

    fun openUploadPicker() {
        uploadOpen = true
        uploadLoading = true
        scope.launch {
            uploadFiles = withContext(Dispatchers.IO) {
                FileRepository.downloadsDir().listFiles()
                    ?.filter { it.isFile }
                    ?.sortedBy { it.name.lowercase() }
                    ?: emptyList()
            }
            uploadLoading = false
        }
    }

    /** Run one blocking client op on IO, then refresh the listing. */
    fun runOp(op: (RemoteClient) -> Unit) {
        val c = client ?: return
        loading = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { op(c) }
                load(currentPath)
            } catch (e: Exception) {
                error = humanError(e)
                loading = false
            }
        }
    }

    val displayPath = buildString {
        if (conn.protocol == RemoteProtocol.SMB && conn.shareOrPath.isNotBlank()) {
            append("/").append(conn.shareOrPath)
        }
        when {
            currentPath.isBlank() -> Unit
            currentPath == "." -> append("/~")
            else -> append("/").append(currentPath.trimStart('/'))
        }
        if (isEmpty()) append("/")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { goBack() }) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    conn.name,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${conn.protocol.name} • ${conn.host} • $displayPath",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState())
        ) {
            PillButton(
                label = "Refresh",
                enabled = connected && !loading,
                onClick = { load(currentPath) }
            )
            PillButton(
                label = "Upload",
                enabled = connected && !loading,
                onClick = { openUploadPicker() }
            )
            PillButton(
                label = "New folder",
                enabled = connected && !loading,
                onClick = {
                    mkdirText = ""
                    mkdirOpen = true
                }
            )
            PillButton(
                label = if (grid) "List" else "Grid",
                onClick = {
                    grid = !grid
                    Settings.setViewMode(
                        context, ViewContexts.REMOTE,
                        if (grid) ViewMode.GRID else ViewMode.LIST
                    )
                }
            )
        }

        if (loading && entries.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        error?.let { errorText ->
            Spacer(modifier = Modifier.height(10.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(errorText, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            label = "Retry",
                            filled = true,
                            onClick = {
                                if (connected) load(currentPath) else connectAndLoad()
                            }
                        )
                        PillButton(label = "Leave", onClick = onBack)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.weight(1f)) {
            when {
                loading && entries.isEmpty() && error == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            if (connected) "Loading…" else "Connecting to ${conn.host}…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                connected && entries.isEmpty() && !loading && error == null -> {
                    Text(
                        "This folder is empty.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                grid -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        gridItems(entries, key = { it.path.ifBlank { it.name } }) { entry ->
                            RemoteGridCell(
                                entry = entry,
                                onClick = { openEntry(entry) },
                                onLongClick = { actionFor = entry }
                            )
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(entries, key = { it.path.ifBlank { it.name } }) { entry ->
                            RemoteListRow(
                                entry = entry,
                                onClick = { openEntry(entry) },
                                onLongClick = { actionFor = entry }
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- entry actions ----
    actionFor?.let { entry ->
        FilesAlertDialog(
            onDismissRequest = { actionFor = null },
            title = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(entrySubtitle(entry), style = MaterialTheme.typography.bodySmall)
                    if (entry.isDirectory) {
                        PillButton(
                            label = "Open",
                            filled = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                actionFor = null
                                openEntry(entry)
                            }
                        )
                    } else {
                        PillButton(
                            label = "Download",
                            filled = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                actionFor = null
                                download(entry)
                            }
                        )
                    }
                    PillButton(
                        label = "Rename",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            actionFor = null
                            renameText = entry.name
                            renameFor = entry
                        }
                    )
                    PillButton(
                        label = "Delete",
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            actionFor = null
                            deleteFor = entry
                        }
                    )
                }
            },
            confirmButton = {
                PillButton(label = "Close", onClick = { actionFor = null })
            }
        )
    }

    renameFor?.let { entry ->
        FilesAlertDialog(
            onDismissRequest = { renameFor = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("New name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                PillButton(
                    label = "Rename",
                    filled = true,
                    enabled = renameText.isNotBlank() && renameText.trim() != entry.name &&
                        !renameText.contains('/'),
                    onClick = {
                        val newName = renameText.trim()
                        renameFor = null
                        runOp { it.rename(entry, newName) }
                    }
                )
            },
            dismissButton = {
                PillButton(label = "Cancel", onClick = { renameFor = null })
            }
        )
    }

    deleteFor?.let { entry ->
        FilesAlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("Delete on server?") },
            text = {
                Text(
                    if (entry.isDirectory) {
                        "\"${entry.name}\" and everything inside it will be " +
                            "deleted from ${conn.host}. This cannot be undone."
                    } else {
                        "\"${entry.name}\" will be deleted from ${conn.host}. " +
                            "This cannot be undone."
                    }
                )
            },
            confirmButton = {
                PillButton(
                    label = "Delete",
                    destructive = true,
                    filled = true,
                    onClick = {
                        deleteFor = null
                        runOp { it.delete(entry) }
                    }
                )
            },
            dismissButton = {
                PillButton(label = "Keep", onClick = { deleteFor = null })
            }
        )
    }

    if (mkdirOpen) {
        FilesAlertDialog(
            onDismissRequest = { mkdirOpen = false },
            title = { Text("New folder") },
            text = {
                OutlinedTextField(
                    value = mkdirText,
                    onValueChange = { mkdirText = it },
                    singleLine = true,
                    label = { Text("Folder name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                PillButton(
                    label = "Create",
                    filled = true,
                    enabled = mkdirText.isNotBlank() && !mkdirText.contains('/'),
                    onClick = {
                        val name = mkdirText.trim()
                        mkdirOpen = false
                        runOp { it.mkdir(NetworkPaths.join(currentPath, name)) }
                    }
                )
            },
            dismissButton = {
                PillButton(label = "Cancel", onClick = { mkdirOpen = false })
            }
        )
    }

    if (uploadOpen) {
        FilesAlertDialog(
            onDismissRequest = { uploadOpen = false },
            title = { Text("Upload from Download") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    when {
                        uploadLoading -> Text(
                            "Loading…",
                            style = MaterialTheme.typography.bodySmall
                        )
                        uploadFiles.isEmpty() -> Text(
                            "No files in the Download folder to upload.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        else -> uploadFiles.forEach { file ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(onClick = {
                                        uploadOpen = false
                                        if (entries.any {
                                                !it.isDirectory && it.name == file.name
                                            }
                                        ) {
                                            uploadOverwrite = file
                                        } else {
                                            upload(file)
                                        }
                                    })
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Description,
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp)
                                )
                                Column(modifier = Modifier.padding(start = 10.dp)) {
                                    Text(
                                        file.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        NetworkPaths.humanBytes(file.length()),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                PillButton(label = "Cancel", onClick = { uploadOpen = false })
            }
        )
    }

    uploadOverwrite?.let { file ->
        FilesAlertDialog(
            onDismissRequest = { uploadOverwrite = null },
            title = { Text("Replace on server?") },
            text = {
                Text(
                    "\"${file.name}\" already exists in this folder. " +
                        "Uploading will replace the server copy."
                )
            },
            confirmButton = {
                PillButton(
                    label = "Upload anyway",
                    filled = true,
                    onClick = {
                        uploadOverwrite = null
                        upload(file)
                    }
                )
            },
            dismissButton = {
                PillButton(label = "Cancel", onClick = { uploadOverwrite = null })
            }
        )
    }

    // ---- transfer progress (modal, cancellable) ----
    transfer?.let { t ->
        FilesAlertDialog(
            onDismissRequest = { },
            title = { Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (t.total > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (t.done.toFloat() / t.total.toFloat()).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "${NetworkPaths.humanBytes(t.done)} of " +
                                NetworkPaths.humanBytes(t.total),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            NetworkPaths.humanBytes(t.done),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(
                    label = if (cancelling) "Cancelling…" else "Cancel",
                    destructive = true,
                    enabled = !cancelling,
                    onClick = {
                        cancelling = true
                        transferCancelled.set(true)
                    }
                )
            }
        )
    }

    message?.let { text ->
        FilesAlertDialog(
            onDismissRequest = { message = null },
            title = { Text(conn.name) },
            text = { Text(text) },
            confirmButton = {
                PillButton(label = "OK", filled = true, onClick = { message = null })
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteListRow(
    entry: RemoteEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Icon(
            if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = if (entry.isDirectory) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                entrySubtitle(entry),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteGridCell(
    entry: RemoteEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = if (entry.isDirectory) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            if (!entry.isDirectory) {
                Text(
                    NetworkPaths.humanBytes(entry.size),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun entrySubtitle(entry: RemoteEntry): String {
    val parts = mutableListOf<String>()
    parts += if (entry.isDirectory) "Folder" else NetworkPaths.humanBytes(entry.size)
    if (entry.modified > 0) {
        parts += SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
            .format(Date(entry.modified))
    }
    return parts.joinToString(" • ")
}

/** Parents of [startPath], outermost first; empty for root/home. */
private fun parentStack(startPath: String): List<String> {
    if (startPath.isBlank() || startPath == ".") return emptyList()
    val absolute = startPath.startsWith("/")
    val parents = mutableListOf<String>()
    var current = NetworkPaths.parent(startPath.trimEnd('/'))
    while (true) {
        // Absolute (SFTP) paths walk up to "/", relative ones to "".
        val parent = if (absolute && current.isEmpty()) "/" else current
        parents += parent
        if (parent.isEmpty() || parent == "/") break
        current = NetworkPaths.parent(current)
    }
    return parents.reversed()
}

/** Download destination that never overwrites an existing file. */
private fun uniqueDownloadDest(fileName: String): File {
    val dir = FileRepository.downloadsDir()
    dir.mkdirs()
    val safeName = fileName.replace(Regex("[/\\\\]"), "_").ifBlank { "download.bin" }
    var dest = File(dir, safeName)
    if (!dest.exists()) return dest
    val dot = safeName.lastIndexOf('.')
    val base = if (dot > 0) safeName.substring(0, dot) else safeName
    val ext = if (dot > 0) safeName.substring(dot) else ""
    var index = 1
    while (dest.exists()) {
        dest = File(dir, "$base ($index)$ext")
        index++
    }
    return dest
}
