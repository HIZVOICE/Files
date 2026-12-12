package com.hizvoice.filemanger.ui.system

import com.hizvoice.filemanger.ui.components.PillButton
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.system.ApkDetails
import com.hizvoice.filemanger.system.InstalledApp
import com.hizvoice.filemanger.system.QueryResult
import com.hizvoice.filemanger.system.backupAppApks
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.system.databaseTables
import com.hizvoice.filemanger.system.isWriteQuery
import com.hizvoice.filemanger.system.loadApkDetails
import com.hizvoice.filemanger.system.loadInstalledApps
import com.hizvoice.filemanger.system.openDatabase
import com.hizvoice.filemanger.system.rootAppAction
import com.hizvoice.filemanger.system.runSelect
import com.hizvoice.filemanger.system.tableSchema
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun drawableBitmap(drawable: Drawable?): Bitmap? {
    if (drawable == null) return null
    return try {
        val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96
        val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bmp
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SystemTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title, maxLines = 1) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        }
    )
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(130.dp)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---- APK viewer -------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkViewerScreen(
    file: File,
    onBack: () -> Unit,
    onInstallBundle: (File) -> Unit,
    onEditApk: (File) -> Unit = {},
    onOpenDex: (File) -> Unit = {}
) {
    val context = LocalContext.current
    var details by remember { mutableStateOf<ApkDetails?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(file.absolutePath) {
        details = withContext(Dispatchers.IO) { loadApkDetails(context, file) }
    }
    Scaffold(topBar = { SystemTopBar("APK viewer", onBack) }) { padding ->
        val d = details
        if (d == null) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                drawableBitmap(d.icon)?.let {
                    Image(it.asImageBitmap(), contentDescription = null, Modifier.size(56.dp))
                    Spacer(Modifier.width(12.dp))
                }
                Column {
                    Text(d.appName, style = MaterialTheme.typography.titleLarge)
                    Text(d.packageName, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(12.dp))
            d.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            InfoRow("File", "${file.name} • ${FileEntry.formatSize(file.length())}")
            InfoRow("Version", "${d.versionName} (${d.versionCode})")
            InfoRow("Min SDK", if (d.minSdk > 0) d.minSdk.toString() else "—")
            InfoRow("Target SDK", if (d.targetSdk > 0) d.targetSdk.toString() else "—")
            if (d.isBundle) {
                InfoRow("Bundle splits", d.splitNames.joinToString(", ").ifBlank { "none" })
            }
            d.certSha256.forEachIndexed { i, fp ->
                InfoRow("Cert SHA-256 ${i + 1}", fp)
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (!Permissions.canInstallUnknownApps(context)) {
                        message = "Allow Files to install unknown apps, then tap Install again."
                        context.startActivity(Permissions.installUnknownAppsIntent(context))
                    } else if (d.isBundle) {
                        onInstallBundle(file)
                    } else {
                        try {
                            val uri = FileProvider.getUriForFile(
                                context, "${context.packageName}.fileprovider", file
                            )
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "application/vnd.android.package-archive")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            )
                        } catch (e: Exception) {
                            message = "Install failed: ${e.message}"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (d.isBundle) "Install bundle" else "Install") }
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            if (!d.isBundle) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Edit APK") { onEditApk(file) }
                    PillButton("DEX viewer") { onOpenDex(file) }
                }
            }
            Spacer(Modifier.height(16.dp))
            SectionList("Permissions (${d.permissions.size})", d.permissions)
            SectionList("Activities (${d.activities.size})", d.activities)
            SectionList("Services (${d.services.size})", d.services)
            SectionList("Receivers (${d.receivers.size})", d.receivers)
            SectionList("Providers (${d.providers.size})", d.providers)
        }
    }
}

@Composable
private fun SectionList(title: String, items: List<String>) {
    if (items.isEmpty()) return
    var expanded by remember(title) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { expanded = !expanded }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(if (expanded) "Hide" else "Show", style = MaterialTheme.typography.labelLarge)
    }
    if (expanded) {
        items.forEach {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
    HorizontalDivider()
}

// ---- App manager ------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootEnabled = remember { Settings.rootEnabled(context) }
    val withNotifications = rememberNotificationGate()
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("User") }
    var selected by remember { mutableStateOf<InstalledApp?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmAction by remember { mutableStateOf<Pair<String, InstalledApp>?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        apps = withContext(Dispatchers.IO) { loadInstalledApps(context) }
    }
    val shown = (apps ?: emptyList()).filter {
        (filter == "All" || (filter == "User") != it.isSystem) &&
            (query.isBlank() || it.name.contains(query, true) ||
                it.packageName.contains(query, true))
    }

    Scaffold(topBar = { SystemTopBar("App manager", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("User", "System", "All").forEach { f ->
                    PillButton(
                        label = f,
                        onClick = { filter = f },
                        filled = filter == f
                    )
                }
                Text(
                    "${shown.size} apps",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
            }
            if (apps == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(shown, key = { it.packageName }) { app ->
                        Card(
                            Modifier.fillMaxWidth().clickable { selected = app }
                        ) {
                            Row(
                                Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                drawableBitmap(app.icon)?.let {
                                    Image(
                                        it.asImageBitmap(), contentDescription = null,
                                        Modifier.size(40.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(app.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${app.packageName} • ${app.versionName}" +
                                            if (!app.enabled) " • disabled" else "",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Text(
                                    FileEntry.formatSize(app.apkBytes),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(app.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InfoRow("Package", app.packageName)
                    InfoRow("Version", app.versionName)
                    InfoRow("Type", if (app.isSystem) "System" else "User")
                    InfoRow("APK size", FileEntry.formatSize(app.apkBytes))
                    InfoRow("Splits", app.splitDirs.size.toString())
                    Spacer(Modifier.height(8.dp))
                    val actions = mutableListOf("Backup APK", "App info", "Uninstall")
                    if (rootEnabled) {
                        actions += if (app.enabled) "Disable (root)" else "Enable (root)"
                        actions += listOf("Clear cache (root)", "Clear data (root)")
                    }
                    actions.forEach { label ->
                        PillButton(
                            label = label,
                            onClick = {
                                when (label) {
                                    "Backup APK" -> {
                                        // V1.2.0: background task —
                                        // leaving this screen no
                                        // longer cancels the copy;
                                        // completion notification
                                        // carries the destination.
                                        // backupAppApks has no
                                        // progress/cancel poll, so
                                        // progress is indeterminate.
                                        val dest = File(
                                            FileRepository.downloadsDir(),
                                            "FilesAppBackup"
                                        )
                                        val target = app
                                        withNotifications {
                                            BackgroundTasks.start(
                                                context = context,
                                                title = "Backup APK " +
                                                    target.name,
                                                key = "apkbackup:" +
                                                    target.packageName
                                            ) { handle ->
                                                handle.progress(
                                                    target.packageName,
                                                    0L, -1L
                                                )
                                                val n = backupAppApks(
                                                    target, dest
                                                )
                                                handle.throwIfCancelled()
                                                "Backed up $n APK file(s) to " +
                                                    "Download/FilesAppBackup/" +
                                                    "${target.packageName}/"
                                            }
                                            message = "Backing up " +
                                                "${target.name} in the " +
                                                "background…"
                                        }
                                        selected = null
                                    }
                                    "App info" -> {
                                        context.startActivity(
                                            Intent(
                                                AndroidSettings
                                                    .ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${app.packageName}")
                                            )
                                        )
                                        selected = null
                                    }
                                    "Uninstall" -> {
                                        context.startActivity(
                                            Intent(
                                                Intent.ACTION_DELETE,
                                                Uri.parse("package:${app.packageName}")
                                            )
                                        )
                                        selected = null
                                    }
                                    else -> {
                                        val action = when {
                                            label.startsWith("Disable") -> "disable"
                                            label.startsWith("Enable") -> "enable"
                                            label.startsWith("Clear cache") -> "clear-cache"
                                            else -> "clear-data"
                                        }
                                        confirmAction = action to app
                                        selected = null
                                    }
                                }
                            },
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    if (!rootEnabled) {
                        Text(
                            "Enable root mode in Settings for disable/clear actions.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null }) { Text("Close") }
            }
        )
    }

    confirmAction?.let { (action, app) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text("Confirm $action") },
            text = { Text("$action ${app.name} (${app.packageName}) via root?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    scope.launch {
                        message = withContext(Dispatchers.IO) {
                            rootAppAction(action, app.packageName)
                        }
                        refreshKey++
                    }
                }) { Text("Do it") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("Cancel") }
            }
        )
    }
}

// ---- SQLite viewer ----------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SqliteViewerScreen(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootEnabled = remember { Settings.rootEnabled(context) }
    var tables by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var isCopy by remember { mutableStateOf(false) }
    var selectedTable by remember { mutableStateOf<String?>(null) }
    var schema by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<QueryResult?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var confirmWrite by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun loadTable(table: String, pageIndex: Int) {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    val (db, _, copy) = openDatabase(context, file, rootEnabled, true)
                    isCopy = copy
                    db.use {
                        schema = tableSchema(it, table)
                        runSelect(
                            it,
                            "SELECT * FROM \"${table.replace("\"", "\"\"")}\"",
                            limit = 100, offset = pageIndex * 100
                        )
                    }
                }
                result = r
                error = null
            } catch (e: Exception) {
                error = e.message ?: "Query failed"
            }
        }
    }

    LaunchedEffect(file.absolutePath) {
        try {
            tables = withContext(Dispatchers.IO) {
                val (db, _, copy) = openDatabase(context, file, rootEnabled, true)
                isCopy = copy
                db.use { databaseTables(it) }
            }
        } catch (e: Exception) {
            error = e.message ?: "Could not open database"
            tables = emptyList()
        }
    }

    Scaffold(topBar = { SystemTopBar(file.name, onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            if (isCopy) {
                Text(
                    "Opened from a cache copy (original not readable). " +
                        "Writes apply to the copy only.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
            Text("Tables", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            val tableList = tables
            if (tableList == null) {
                CircularProgressIndicator()
            } else if (tableList.isEmpty()) {
                Text("No tables found.")
            } else {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tableList.forEach { table ->
                        PillButton(label = table, onClick = {
                                selectedTable = table
                                page = 0
                                loadTable(table, 0)
                            }, filled = selectedTable == table)
                    }
                }
            }
            if (schema.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("Schema", style = MaterialTheme.typography.titleMedium)
                Text(
                    schema,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            result?.let { r ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Rows (page ${page + 1}, ${r.rows.size} shown)",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (page > 0) {
                                page--
                                selectedTable?.let { loadTable(it, page) }
                            }
                        },
                        enabled = page > 0
                    ) { Text("Prev") }
                    TextButton(
                        onClick = {
                            page++
                            selectedTable?.let { loadTable(it, page) }
                        },
                        enabled = r.rows.size >= 100
                    ) { Text("Next") }
                }
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    Text(
                        r.columns.joinToString(" | "),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    HorizontalDivider()
                    r.rows.forEach { row ->
                        Text(
                            row.joinToString(" | "),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Query", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("SELECT … (writes ask first)") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val sql = query.trim()
                    if (sql.isBlank()) return@Button
                    if (isWriteQuery(sql)) {
                        confirmWrite = sql
                    } else {
                        scope.launch {
                            try {
                                result = withContext(Dispatchers.IO) {
                                    val (db, _, _) =
                                        openDatabase(context, file, rootEnabled, true)
                                    db.use { runSelect(it, sql) }
                                }
                                selectedTable = null
                                schema = ""
                                error = null
                            } catch (e: Exception) {
                                error = e.message ?: "Query failed"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Run query") }
            Spacer(Modifier.height(24.dp))
        }
    }

    confirmWrite?.let { sql ->
        AlertDialog(
            onDismissRequest = { confirmWrite = null },
            title = { Text("Write query") },
            text = {
                Text(
                    "This modifies the database" +
                        (if (isCopy) " copy" else "") + ":\n\n$sql"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWrite = null
                    scope.launch {
                        message = try {
                            withContext(Dispatchers.IO) {
                                val (db, _, _) =
                                    openDatabase(context, file, rootEnabled, false)
                                db.use { it.execSQL(sql) }
                            }
                            "Write applied."
                        } catch (e: Exception) {
                            "Write failed: ${e.message}"
                        }
                    }
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { confirmWrite = null }) { Text("Cancel") }
            }
        )
    }
}
