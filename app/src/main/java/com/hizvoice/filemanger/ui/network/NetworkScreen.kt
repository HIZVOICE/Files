package com.hizvoice.filemanger.ui.network

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.download.DownloadNaming
import com.hizvoice.filemanger.download.ExtractResult
import com.hizvoice.filemanger.download.FilesDownloads
import com.hizvoice.filemanger.download.LinkExtractor
import com.hizvoice.filemanger.download.TorrentEngine
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.network.ConnectionStore
import com.hizvoice.filemanger.network.NetworkPaths
import com.hizvoice.filemanger.network.RemoteProtocol
import com.hizvoice.filemanger.network.SavedConnection
import com.hizvoice.filemanger.share.FtpServer
import com.hizvoice.filemanger.share.FtpService
import com.hizvoice.filemanger.share.HttpShareServer
import com.hizvoice.filemanger.share.HttpShareService
import com.hizvoice.filemanger.ui.components.PillButton
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Network hub (V1.2.0) — replaces the old FTP screen as the
 * Categories entry. One place for:
 *  - saved SMB / SFTP / WebDAV connections (tap to browse),
 *  - adding a connection (Save & Connect, or Connect only),
 *  - WiFi share (HTTP server + QR code for the PC browser),
 *  - the read-only FTP server,
 *  - the download manager (URL downloads with pause/resume).
 *
 * Passwords are only ever typed into masked fields here; they are
 * stored via ConnectionStore (encrypted) and never displayed.
 * Server/download state is polled while the screen is visible,
 * same pattern as the old FtpScreen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NetworkScreen(
    onBack: () -> Unit,
    onConnect: (SavedConnection) -> Unit,
    // V1.5.36: Download has its own tab; Network keeps
    // connections/WiFi/FTP only — no duplicate Downloads here.
    downloadsOnly: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- saved connections ----
    var saved by remember { mutableStateOf<List<SavedConnection>>(emptyList()) }
    var savedLoaded by remember { mutableStateOf(false) }
    var optionsFor by remember { mutableStateOf<SavedConnection?>(null) }
    var deleteFor by remember { mutableStateOf<SavedConnection?>(null) }

    fun reloadSaved() {
        scope.launch {
            saved = withContext(Dispatchers.IO) { ConnectionStore.list(context) }
            savedLoaded = true
        }
    }

    LaunchedEffect(Unit) { reloadSaved() }

    // ---- add / edit form ----
    var protocol by remember { mutableStateOf(RemoteProtocol.SMB) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingName by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var share by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var guest by remember { mutableStateOf(false) }
    var keyPath by remember { mutableStateOf("") }
    var remotePath by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }

    fun clearForm() {
        editingId = null
        editingName = ""
        name = ""
        host = ""
        share = ""
        port = ""
        username = ""
        password = ""
        guest = false
        keyPath = ""
        remotePath = ""
        formError = null
    }

    fun editConnection(conn: SavedConnection) {
        protocol = conn.protocol
        editingId = conn.id
        editingName = conn.name
        name = conn.name
        host = conn.host
        share = if (conn.protocol == RemoteProtocol.SMB) conn.shareOrPath else ""
        port = if (conn.port > 0) conn.port.toString() else ""
        username = conn.username
        // Loaded into the masked field only — never shown as text.
        password = conn.password
        guest = conn.guest
        keyPath = conn.keyPath
        remotePath = if (conn.protocol == RemoteProtocol.SMB) "" else conn.shareOrPath
        formError = null
    }

    /** Build + validate the form; null (with formError set) when invalid. */
    fun buildConnection(): SavedConnection? {
        val portNum = port.trim().toIntOrNull() ?: 0
        if (port.isNotBlank() && (portNum !in 1..65535)) {
            formError = "Port must be a number between 1 and 65535."
            return null
        }
        val conn = when (protocol) {
            RemoteProtocol.SMB -> {
                // Accept "host", "host/share", "smb://host/share",
                // "\\host\share" in the host field.
                val (parsedHost, parsedShare) = NetworkPaths.parseSmbLocation(host)
                val finalShare = share.trim().trim('/').ifBlank { parsedShare }
                if (parsedHost.isBlank()) {
                    formError = "Enter the server address, for example 192.168.1.5."
                    return null
                }
                if (finalShare.isBlank()) {
                    formError = "Enter the share name on that server."
                    return null
                }
                if (!guest && username.isBlank()) {
                    formError = "Enter a username, or turn on Guest."
                    return null
                }
                SavedConnection(
                    id = editingId ?: UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { "SMB $parsedHost" },
                    protocol = protocol,
                    host = parsedHost,
                    port = portNum,
                    username = if (guest) "" else username.trim(),
                    password = if (guest) "" else password,
                    shareOrPath = finalShare,
                    guest = guest
                )
            }
            RemoteProtocol.SFTP -> {
                val finalHost = host.trim()
                    .removePrefix("sftp://").removePrefix("ssh://")
                    .trimEnd('/')
                if (finalHost.isBlank()) {
                    formError = "Enter the server address, for example 192.168.1.5."
                    return null
                }
                if (username.isBlank()) {
                    formError = "Enter a username."
                    return null
                }
                if (password.isEmpty() && keyPath.isBlank()) {
                    formError = "Enter a password, or the path to a private key file."
                    return null
                }
                SavedConnection(
                    id = editingId ?: UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { "SFTP $finalHost" },
                    protocol = protocol,
                    host = finalHost,
                    port = portNum,
                    username = username.trim(),
                    password = password,
                    shareOrPath = remotePath.trim(),
                    keyPath = keyPath.trim()
                )
            }
            RemoteProtocol.WEBDAV -> {
                val url = NetworkPaths.normalizeWebDavUrl(host)
                if (url == null) {
                    formError = "Enter the WebDAV address, for example https://example.com/dav."
                    return null
                }
                SavedConnection(
                    id = editingId ?: UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { "WebDAV ${url.substringAfter("://")}" },
                    protocol = protocol,
                    host = url,
                    port = portNum,
                    username = username.trim(),
                    password = password,
                    shareOrPath = remotePath.trim().trim('/')
                )
            }
        }
        formError = null
        return conn
    }

    fun connect(conn: SavedConnection, saveFirst: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) {
                if (saveFirst) ConnectionStore.upsert(context, conn)
                ConnectionStore.touch(context, conn.id)
            }
            if (saveFirst) reloadSaved()
            onConnect(conn)
        }
    }

    // ---- notification permission (asked on first server/download
    // start, never blocks the action — same pattern as FtpScreen) ----
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val action = pendingAction
        pendingAction = null
        action?.invoke()
    }

    fun withNotificationPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !Permissions.hasNotifications(context)
        ) {
            pendingAction = action
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    // ---- WiFi share (HTTP) ----
    var wifiFolder by remember { mutableStateOf(FileRepository.internalStorageRoot()) }
    var wifiPinEnabled by remember { mutableStateOf(false) }
    var wifiPin by remember { mutableStateOf("") }
    var wifiRunning by remember { mutableStateOf(HttpShareServer.isRunning) }
    var wifiAddress by remember { mutableStateOf<String?>(null) }
    var wifiServed by remember { mutableStateOf(HttpShareServer.servedRoot) }
    var wifiPinProtected by remember { mutableStateOf(HttpShareServer.pinProtected) }
    var wifiError by remember { mutableStateOf<String?>(null) }
    var pickWifiFolder by remember { mutableStateOf(false) }

    fun startWifiShare() {
        if (wifiPinEnabled && wifiPin.length < 4) {
            wifiError = "PIN must be at least 4 digits."
            return
        }
        scope.launch {
            val ip = withContext(Dispatchers.IO) { FtpServer.localIpAddress() }
            if (ip == null) {
                wifiError = "No Wi-Fi address found — connect to Wi-Fi and try again."
                return@launch
            }
            wifiError = null
            val pin = if (wifiPinEnabled) wifiPin else null
            withNotificationPermission {
                HttpShareService.start(context, wifiFolder.absolutePath, pin)
            }
        }
    }

    // ---- FTP ----
    var ftpFolder by remember { mutableStateOf(FileRepository.internalStorageRoot()) }
    var ftpRunning by remember { mutableStateOf(FtpServer.isRunning) }
    var ftpClient by remember { mutableStateOf(FtpServer.clientConnected) }
    var ftpAddress by remember { mutableStateOf<String?>(null) }
    var ftpServed by remember { mutableStateOf(FtpServer.servedRoot) }
    var ftpError by remember { mutableStateOf<String?>(null) }
    var pickFtpFolder by remember { mutableStateOf(false) }

    fun startFtp() {
        scope.launch {
            val ip = withContext(Dispatchers.IO) { FtpServer.localIpAddress() }
            if (ip == null) {
                ftpError = "No Wi-Fi address found — connect to Wi-Fi and try again."
                return@launch
            }
            ftpError = null
            withNotificationPermission {
                FtpService.start(context, ftpFolder.absolutePath)
            }
        }
    }

    // ---- downloads ----
    var downloadUrl by remember { mutableStateOf(
        context.getSharedPreferences("files_downloads", android.content.Context.MODE_PRIVATE)
            .let { it.getString("pending_torrent", null) ?: it.getString("pending_url", "") ?: "" }) }
    var extracting by remember { mutableStateOf(false) }
    var extractResult by remember { mutableStateOf<ExtractResult?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var downloads by remember { mutableStateOf(FilesDownloads.items()) }


    fun refreshDownloads() {
        scope.launch {
            downloads = withContext(Dispatchers.IO) { FilesDownloads.items() }
        }
    }

    // Load the persisted download queue (paused items survive restart).
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { FilesDownloads.init(context) }
        refreshDownloads()
    }

    fun addDownload() {
        // V1.5.29: pasted share text ("Check this out https://…")
        // yields its first clean URL; magnet/.torrent pass through.
        val pasted = downloadUrl.trim()
        val raw = if (TorrentEngine.isMagnet(pasted) ||
            pasted.endsWith(".torrent", true)) pasted
            else LinkExtractor.firstUrl(pasted) ?: pasted
        if (raw.isBlank()) {
            downloadError = "Paste a download link first."
            return
        }
        if (TorrentEngine.isMagnet(raw) || raw.endsWith(".torrent", true)) {
            downloadError = null
            context.getSharedPreferences("files_downloads", android.content.Context.MODE_PRIVATE)
                .edit().remove("pending_url").remove("pending_torrent").apply()
            val destDir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS)
            withNotificationPermission {
                BackgroundTasks.start(context, "Torrent ${TorrentEngine.magnetName(raw)}",
                    key = "torrent:" + raw.hashCode()) { handle ->
                    val name = TorrentEngine.download(context, raw, destDir,
                        isCancelled = { handle.isCancelled() },
                        onProgress = { label, done, total -> handle.progress(label, done, total) })
                    "Torrent done: $name (in Download)"
                }
                downloadUrl = ""
            }
            return
        }
        val url = if (raw.contains("://")) raw else "https://$raw"
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            downloadError = "Only http and https links can be downloaded."
            return
        }
        downloadError = null
        context.getSharedPreferences("files_downloads", android.content.Context.MODE_PRIVATE)
            .edit().remove("pending_url").apply()
        if (LinkExtractor.isPageLink(url)) {
            extracting = true
            scope.launch {
                try {
                    extractResult = withContext(Dispatchers.IO) { LinkExtractor.extract(url) }
                } catch (e: Exception) {
                    downloadError = e.message?.takeIf {
                        it.isNotBlank() && !it.startsWith("http://") &&
                            !it.startsWith("https://")
                    } ?: "Could not extract that page link"
                }
                extracting = false
            }
            return
        }
        withNotificationPermission {
            scope.launch {
                withContext(Dispatchers.IO) { FilesDownloads.enqueue(context, url) }
                downloadUrl = ""
                refreshDownloads()
            }
        }
    }

    // Poll server + download state while visible (FtpScreen pattern).
    LaunchedEffect(Unit) {
        while (true) {
            wifiRunning = HttpShareServer.isRunning
            wifiServed = HttpShareServer.servedRoot
            wifiPinProtected = HttpShareServer.pinProtected
            ftpRunning = FtpServer.isRunning
            ftpClient = FtpServer.clientConnected
            ftpServed = FtpServer.servedRoot
            val ip = withContext(Dispatchers.IO) { FtpServer.localIpAddress() }
            // activePort: the server falls back to 8081..8085 when
            // 8080 is busy, so never hard-code PORT in the address.
            val wifiPort = HttpShareServer.activePort.takeIf { it > 0 }
                ?: HttpShareServer.PORT
            wifiAddress = if (wifiRunning && ip != null) {
                "http://$ip:$wifiPort"
            } else null
            ftpAddress = if (ftpRunning && ip != null) {
                "ftp://$ip:${FtpServer.PORT}"
            } else null
            downloads = withContext(Dispatchers.IO) { FilesDownloads.items() }
            delay(700)
        }
    }

    // QR code for the WiFi-share address (zxing core, off the UI thread).
    val qr by produceState<Bitmap?>(null, wifiAddress) {
        val address = wifiAddress
        value = if (address == null) null else withContext(Dispatchers.IO) {
            qrBitmap(address)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text(if (downloadsOnly) "Download" else "Network", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            if (downloadsOnly) "Links, extractor and torrents" else "Servers, WiFi share and FTP",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (!downloadsOnly) { // V1.5.36 Network only
        // ---------- (a) saved connections ----------
        item { SectionTitle("Saved connections") }
        if (savedLoaded && saved.isEmpty()) {
            item {
                Text(
                    "No saved connections yet. Add one below — it will " +
                        "appear here, most recent first.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(saved, key = { it.id }) { conn ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { connect(conn, saveFirst = false) },
                        onLongClick = { optionsFor = conn }
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            conn.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${conn.protocol.name} • ${conn.host}" +
                                if (conn.shareOrPath.isNotBlank() &&
                                    conn.protocol == RemoteProtocol.SMB
                                ) " / ${conn.shareOrPath}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    PillButton(
                        label = "Connect",
                        filled = true,
                        onClick = { connect(conn, saveFirst = false) }
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    PillButton(label = "More", onClick = { optionsFor = conn })
                }
            }
        }

        // ---------- (b) add connection ----------
        item { SectionTitle(if (editingId == null) "Add connection" else "Edit connection") }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            label = "SMB",
                            filled = protocol == RemoteProtocol.SMB,
                            onClick = { protocol = RemoteProtocol.SMB; formError = null }
                        )
                        PillButton(
                            label = "SFTP",
                            filled = protocol == RemoteProtocol.SFTP,
                            onClick = { protocol = RemoteProtocol.SFTP; formError = null }
                        )
                        PillButton(
                            label = "WebDAV",
                            filled = protocol == RemoteProtocol.WEBDAV,
                            onClick = { protocol = RemoteProtocol.WEBDAV; formError = null }
                        )
                    }
                    if (editingId != null) {
                        Text(
                            "Editing \"$editingName\". Save & Connect keeps the changes; " +
                                "Connect only uses them once.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    NetField(
                        value = name,
                        onChange = { name = it },
                        label = "Name (optional)"
                    )
                    when (protocol) {
                        RemoteProtocol.SMB -> {
                            NetField(
                                value = host,
                                onChange = { host = it },
                                label = "Server address",
                                supporting = "For example 192.168.1.5 or 192.168.1.5/share"
                            )
                            NetField(
                                value = share,
                                onChange = { share = it },
                                label = "Share name"
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Guest", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Connect without a username or password",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Switch(checked = guest, onCheckedChange = { guest = it })
                            }
                            NetField(
                                value = username,
                                onChange = { username = it },
                                label = "Username",
                                enabled = !guest,
                                supporting = "Windows domain? Use DOMAIN\\user"
                            )
                            NetField(
                                value = password,
                                onChange = { password = it },
                                label = "Password",
                                password = true,
                                enabled = !guest
                            )
                        }
                        RemoteProtocol.SFTP -> {
                            NetField(
                                value = host,
                                onChange = { host = it },
                                label = "Server address",
                                supporting = "For example 192.168.1.5"
                            )
                            NetField(
                                value = port,
                                onChange = { port = it.filter { c -> c.isDigit() } },
                                label = "Port (blank = 22)",
                                keyboard = KeyboardType.Number
                            )
                            NetField(
                                value = username,
                                onChange = { username = it },
                                label = "Username"
                            )
                            NetField(
                                value = password,
                                onChange = { password = it },
                                label = "Password",
                                password = true,
                                supporting = "Leave blank when using a key file"
                            )
                            NetField(
                                value = keyPath,
                                onChange = { keyPath = it },
                                label = "Private key file path (optional)",
                                supporting = "For example /storage/emulated/0/Download/id_rsa"
                            )
                            NetField(
                                value = remotePath,
                                onChange = { remotePath = it },
                                label = "Start folder (optional)"
                            )
                        }
                        RemoteProtocol.WEBDAV -> {
                            NetField(
                                value = host,
                                onChange = { host = it },
                                label = "WebDAV address",
                                supporting = "For example https://example.com/remote.php/dav/files/user"
                            )
                            NetField(
                                value = username,
                                onChange = { username = it },
                                label = "Username"
                            )
                            NetField(
                                value = password,
                                onChange = { password = it },
                                label = "Password",
                                password = true
                            )
                            NetField(
                                value = remotePath,
                                onChange = { remotePath = it },
                                label = "Start folder (optional)"
                            )
                        }
                    }
                    formError?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        PillButton(
                            label = "Save & Connect",
                            filled = true,
                            onClick = {
                                buildConnection()?.let { connect(it, saveFirst = true) }
                            }
                        )
                        PillButton(
                            label = "Connect only",
                            onClick = {
                                buildConnection()?.let { connect(it, saveFirst = false) }
                            }
                        )
                        if (editingId != null || name.isNotBlank() || host.isNotBlank()) {
                            PillButton(label = "Clear", onClick = { clearForm() })
                        }
                    }
                    Text(
                        "Saved passwords are encrypted on this phone and never shown.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // ---------- (c) WiFi share ----------
        item { SectionTitle("WiFi share") }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        if (wifiRunning) "Sharing over WiFi" else "Share a folder to a PC browser (read-only)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    FolderRow(
                        folder = if (wifiRunning) (wifiServed ?: wifiFolder) else wifiFolder,
                        changeEnabled = !wifiRunning,
                        onChange = { pickWifiFolder = true }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("PIN protection", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "The PC must enter this PIN first",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = wifiPinEnabled,
                            onCheckedChange = { wifiPinEnabled = it },
                            enabled = !wifiRunning
                        )
                    }
                    if (wifiPinEnabled) {
                        NetField(
                            value = wifiPin,
                            onChange = { wifiPin = it.filter { c -> c.isDigit() }.take(8) },
                            label = "PIN (4–8 digits)",
                            password = true,
                            keyboard = KeyboardType.NumberPassword,
                            enabled = !wifiRunning
                        )
                    }
                    if (wifiRunning && wifiAddress != null) {
                        Text(wifiAddress!!, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Open this address in a browser on the same Wi-Fi, " +
                                "or scan the code with the PC/phone camera." +
                                if (wifiPinProtected) {
                                    " The PC will be asked for the PIN."
                                } else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                        qr?.let { bitmap ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White)
                                    .padding(12.dp)
                            ) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "QR code for $wifiAddress",
                                    modifier = Modifier.size(220.dp)
                                )
                            }
                        }
                    }
                    wifiError?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (wifiRunning) {
                        PillButton(
                            label = "Stop sharing",
                            destructive = true,
                            onClick = {
                                HttpShareService.stop(context)
                                wifiRunning = false
                                wifiAddress = null
                            }
                        )
                    } else {
                        PillButton(
                            label = "Start sharing",
                            filled = true,
                            onClick = { startWifiShare() }
                        )
                    }
                    Text(
                        "Runs as a foreground service with a notification, so " +
                            "sharing continues while Files is in the background.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // ---------- (d) FTP ----------
        item { SectionTitle("FTP share") }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        when {
                            ftpRunning && ftpClient -> "FTP running — a PC is connected"
                            ftpRunning -> "FTP running — waiting for a PC"
                            else -> "Read-only FTP for a PC file manager"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    FolderRow(
                        folder = if (ftpRunning) (ftpServed ?: ftpFolder) else ftpFolder,
                        changeEnabled = !ftpRunning,
                        onChange = { pickFtpFolder = true }
                    )
                    if (ftpRunning && ftpAddress != null) {
                        Text(ftpAddress!!, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Open this address in a PC file manager or FTP client " +
                                "on the same Wi-Fi. No account needed. Files can be " +
                                "downloaded, not changed.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    ftpError?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (ftpRunning) {
                        PillButton(
                            label = "Stop FTP",
                            destructive = true,
                            onClick = {
                                FtpService.stop(context)
                                ftpRunning = false
                                ftpClient = false
                                ftpAddress = null
                            }
                        )
                    } else {
                        PillButton(
                            label = "Start FTP",
                            filled = true,
                            onClick = { startFtp() }
                        )
                    }
                }
            }
        }

        } // end Network-only sections
        if (downloadsOnly) { // V1.5.36 Download tab only
        // ---------- (e) downloads ----------
        item { SectionTitle("Downloads") }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NetField(
                        value = downloadUrl,
                        onChange = { downloadUrl = it },
                        label = "Download link",
                        supporting = "Direct file, YouTube/TikTok/Facebook/Instagram/X page link, or magnet link — saved to Download"
                    )
                    downloadError?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(label = if (extracting) "Extracting…" else "Add", filled = true, onClick = { if (!extracting) addDownload() })
                        if (downloads.any {
                                it.state.name in listOf("DONE", "FAILED", "CANCELLED")
                            }
                        ) {
                            PillButton(
                                label = "Clear finished",
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            FilesDownloads.clearFinished()
                                        }
                                        refreshDownloads()
                                    }
                                }
                            )
                        }
                    }
                    if (downloads.isEmpty()) {
                        Text(
                            "No downloads yet. Paste a link and tap Add — " +
                                "downloads keep running in the background.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        items(downloads, key = { it.id }) { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        item.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val stateName = item.state.name
                    Text(
                        downloadStateWord(stateName) +
                            if (item.totalBytes > 0) {
                                " • ${NetworkPaths.humanBytes(item.doneBytes)} of " +
                                    NetworkPaths.humanBytes(item.totalBytes)
                            } else if (item.doneBytes > 0) {
                                " • ${NetworkPaths.humanBytes(item.doneBytes)}"
                            } else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (stateName == "RUNNING" || stateName == "QUEUED" ||
                        stateName == "PAUSED"
                    ) {
                        if (item.totalBytes > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (item.doneBytes.toFloat() / item.totalBytes.toFloat())
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (stateName == "RUNNING") {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    item.error?.takeIf { it.isNotBlank() }?.let { error ->
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    item.sha256?.takeIf { it.isNotBlank() }?.let { sha ->
                        Text(
                            "SHA-256 ${sha.take(16)}…",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (stateName == "DONE") {
                            PillButton(label = "Open", filled = true, onClick = {
                                val f = File(item.destPath)
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context, context.packageName + ".fileprovider", f)
                                val mime = android.webkit.MimeTypeMap.getSingleton()
                                    .getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
                                runCatching { context.startActivity(android.content.Intent(
                                    android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            })
                        }
                        if (stateName == "RUNNING" || stateName == "QUEUED") {
                            PillButton(
                                label = "Pause",
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            FilesDownloads.pause(item.id)
                                        }
                                        refreshDownloads()
                                    }
                                }
                            )
                        }
                        if (stateName == "PAUSED" || stateName == "FAILED") {
                            PillButton(
                                label = "Resume",
                                filled = true,
                                onClick = {
                                    withNotificationPermission {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                FilesDownloads.resume(context, item.id)
                                            }
                                            refreshDownloads()
                                        }
                                    }
                                }
                            )
                        }
                        if (stateName == "RUNNING" || stateName == "QUEUED" ||
                            stateName == "PAUSED"
                        ) {
                            PillButton(
                                label = "Cancel",
                                destructive = true,
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            FilesDownloads.cancel(item.id)
                                        }
                                        refreshDownloads()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        } // end Download-only sections
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    extractResult?.let { result ->
        FilesAlertDialog(
            onDismissRequest = { extractResult = null },
            title = { Text(result.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose download — No watermark / Normal / Audio only. Saved to Download.", style = MaterialTheme.typography.bodySmall)
                    result.options.forEachIndexed { index, opt ->
                        PillButton(label = opt.label, filled = index == 0 && !opt.audioOnly,
                            modifier = Modifier.fillMaxWidth(), onClick = {
                                extractResult = null; downloadUrl = ""
                                withNotificationPermission {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            FilesDownloads.enqueue(context, opt.url,
                                                DownloadNaming.fileName(result.title, opt.ext),
                                                opt.headers, opt.companionUrl)
                                        }
                                        refreshDownloads()
                                    }
                                }
                            })
                    }
                }
            },
            confirmButton = { PillButton(label = "Cancel", onClick = { extractResult = null }) }
        )
    }

    // ---- dialogs ----
    optionsFor?.let { conn ->
        FilesAlertDialog(
            onDismissRequest = { optionsFor = null },
            title = { Text(conn.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${conn.protocol.name} • ${conn.host}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    PillButton(
                        label = "Connect",
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            optionsFor = null
                            connect(conn, saveFirst = false)
                        }
                    )
                    PillButton(
                        label = "Edit",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            optionsFor = null
                            editConnection(conn)
                        }
                    )
                    PillButton(
                        label = "Delete",
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            optionsFor = null
                            deleteFor = conn
                        }
                    )
                }
            },
            confirmButton = {
                PillButton(label = "Close", onClick = { optionsFor = null })
            }
        )
    }

    deleteFor?.let { conn ->
        FilesAlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("Delete connection?") },
            text = {
                Text(
                    "\"${conn.name}\" and its saved password will be removed " +
                        "from this phone. Files on the server are not touched."
                )
            },
            confirmButton = {
                PillButton(
                    label = "Delete",
                    destructive = true,
                    filled = true,
                    onClick = {
                        deleteFor = null
                        if (editingId == conn.id) clearForm()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                ConnectionStore.delete(context, conn.id)
                            }
                            reloadSaved()
                        }
                    }
                )
            },
            dismissButton = {
                PillButton(label = "Keep", onClick = { deleteFor = null })
            }
        )
    }

    if (pickWifiFolder) {
        FolderPickerDialog(
            title = "Folder to share",
            onPick = {
                wifiFolder = it
                pickWifiFolder = false
            },
            onDismiss = { pickWifiFolder = false }
        )
    }
    if (pickFtpFolder) {
        FolderPickerDialog(
            title = "Folder for FTP",
            onPick = {
                ftpFolder = it
                pickFtpFolder = false
            },
            onDismiss = { pickFtpFolder = false }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge)
}

/** Masked-or-plain single-line field used by every Network form. */
@Composable
private fun NetField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
    supporting: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        enabled = enabled,
        label = { Text(label) },
        supportingText = supporting?.let { text ->
            @Composable { Text(text) }
        },
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier
    )
}

@Composable
private fun FolderRow(folder: File, changeEnabled: Boolean, onChange: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(24.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp)
        ) {
            Text(
                folder.name.ifBlank { "Internal storage" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                folder.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (changeEnabled) {
            PillButton(label = "Change", onClick = onChange)
        }
    }
}

/**
 * Simple folder picker: the standard storage folders, then one
 * level of subfolders inside the tapped one. "Use this folder"
 * picks the standard folder itself; tapping a subfolder picks it.
 */
@Composable
private fun FolderPickerDialog(
    title: String,
    onPick: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val root = remember { FileRepository.internalStorageRoot() }
    val bases = remember {
        listOf(
            "Internal storage" to root,
            "Download" to File(root, "Download"),
            "Documents" to File(root, "Documents"),
            "Pictures" to File(root, "Pictures"),
            "Music" to File(root, "Music"),
            "Movies" to File(root, "Movies")
        )
    }
    var current by remember { mutableStateOf<File?>(null) }
    var currentExists by remember { mutableStateOf(false) }
    var subfolders by remember { mutableStateOf<List<File>>(emptyList()) }

    LaunchedEffect(current) {
        val dir = current
        if (dir == null) {
            subfolders = emptyList()
            currentExists = false
        } else {
            val (exists, subs) = withContext(Dispatchers.IO) {
                dir.isDirectory to (dir.listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith(".") }
                    ?.sortedBy { it.name.lowercase() }
                    ?: emptyList())
            }
            currentExists = exists
            subfolders = subs
        }
    }

    FilesAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val dir = current
                if (dir == null) {
                    bases.forEach { (label, file) ->
                        FolderChoiceRow(label = label, path = file.absolutePath) {
                            current = file
                        }
                    }
                } else {
                    Text(
                        dir.absolutePath,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (currentExists) {
                        PillButton(
                            label = "Use this folder",
                            filled = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onPick(dir) }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (subfolders.isEmpty()) {
                            Text(
                                "No subfolders inside.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        subfolders.forEach { sub ->
                            FolderChoiceRow(label = sub.name, path = sub.absolutePath) {
                                onPick(sub)
                            }
                        }
                    } else {
                        Text(
                            "This folder does not exist on the phone yet.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) {
                    PillButton(label = "Back", onClick = { current = null })
                }
                PillButton(label = "Cancel", onClick = onDismiss)
            }
        }
    )
}

@Composable
private fun FolderChoiceRow(label: String, path: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.padding(start = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                path,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun downloadStateWord(stateName: String): String = when (stateName) {
    "QUEUED" -> "Queued"
    "RUNNING" -> "Downloading"
    "PAUSED" -> "Paused"
    "DONE" -> "Done"
    "FAILED" -> "Failed"
    "CANCELLED" -> "Cancelled"
    else -> stateName
}

/** Render [text] as a QR bitmap (zxing core). Null on encode failure. */
private fun qrBitmap(text: String, sizePx: Int = 640): Bitmap? = try {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val row = y * sizePx
        for (x in 0 until sizePx) {
            pixels[row + x] = if (matrix.get(x, y)) {
                android.graphics.Color.BLACK
            } else {
                android.graphics.Color.WHITE
            }
        }
    }
    Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
} catch (e: Exception) {
    null
}
