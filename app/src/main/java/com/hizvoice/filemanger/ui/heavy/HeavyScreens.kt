package com.hizvoice.filemanger.ui.heavy

import android.net.Uri
import android.os.Environment
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.ui.components.GlobalProgress
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.heavy.ApkEditor
import com.hizvoice.filemanger.heavy.BootPart
import com.hizvoice.filemanger.heavy.DexClass
import com.hizvoice.filemanger.heavy.DexFile
import com.hizvoice.filemanger.heavy.ErofsImage
import com.hizvoice.filemanger.heavy.Ext4Image
import com.hizvoice.filemanger.heavy.FsEntry
import com.hizvoice.filemanger.heavy.ImgKind
import com.hizvoice.filemanger.heavy.InfoLine
import com.hizvoice.filemanger.heavy.ShellRunner
import com.hizvoice.filemanger.heavy.Vault
import com.hizvoice.filemanger.heavy.VaultMoveOutcome
import com.hizvoice.filemanger.heavy.copyRange
import com.hizvoice.filemanger.heavy.createModuleZip
import com.hizvoice.filemanger.heavy.detectKind
import com.hizvoice.filemanger.heavy.dtbInfo
import com.hizvoice.filemanger.heavy.dtboInfo
import com.hizvoice.filemanger.heavy.extractSuperPartition
import com.hizvoice.filemanger.heavy.f2fsInfo
import com.hizvoice.filemanger.heavy.inspectModuleZip
import com.hizvoice.filemanger.heavy.parseBoot
import com.hizvoice.filemanger.heavy.parseSuper
import com.hizvoice.filemanger.heavy.rawToSparse
import com.hizvoice.filemanger.heavy.readBytesCapped
import com.hizvoice.filemanger.heavy.repackBoot
import com.hizvoice.filemanger.heavy.scatterInfo
import com.hizvoice.filemanger.heavy.sha256Hex
import com.hizvoice.filemanger.heavy.sparseInfo
import com.hizvoice.filemanger.heavy.sparseToRaw
import com.hizvoice.filemanger.heavy.vbmetaInfo
import com.hizvoice.filemanger.heavy.vendorBootInfo
import com.hizvoice.filemanger.system.loadApkDetails
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.player.PlayerScreen
import com.hizvoice.filemanger.ui.player.isMediaFile
import com.hizvoice.filemanger.ui.reader.ImageViewerScreen
import com.hizvoice.filemanger.ui.reader.PdfReaderScreen
import com.hizvoice.filemanger.ui.reader.TextReaderScreen
import com.hizvoice.filemanger.ui.reader.isImageFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeavyTopBar(title: String, onBack: () -> Unit) {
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
private fun Line(key: String, value: String) {
    // Fixed-width key column + weighted value: a long value (e.g. the
    // kernel version string) wraps inside its own column instead of
    // overlapping the lines below it.
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            key, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(128.dp).padding(end = 12.dp)
        )
        Text(
            value, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun downloadDir() = File(
    Environment.getExternalStorageDirectory(), "Download"
).apply { mkdirs() }

private fun copyUriToCache(context: android.content.Context, uri: Uri): File? {
    val name = uri.lastPathSegment?.substringAfterLast('/') ?: "picked"
    val dest = File(context.cacheDir, "pick-${System.currentTimeMillis()}-$name")
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { input.copyTo(it) }
        }
        dest
    } catch (e: Exception) {
        null
    }
}

/**
 * V1.5.3 vault Add files: copy a picked document into cache
 * under its real display name (OpenableColumns), so the vault
 * item keeps the original name instead of a pick-<ts>- prefix.
 * Each pick gets its own cache folder, so duplicate names in
 * one multi-pick never overwrite each other before encrypting.
 */
private fun copyPickedToCache(
    context: android.content.Context,
    uri: Uri
): File? {
    var displayName: String? = null
    try {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(
                    android.provider.OpenableColumns.DISPLAY_NAME
                )
                if (idx >= 0) displayName = cursor.getString(idx)
            }
        }
    } catch (e: Exception) {
        // Fall through to the URI segment below.
    }
    val name = (displayName
        ?: uri.lastPathSegment?.substringAfterLast('/')
        ?: "picked").replace('/', '_').ifBlank { "picked" }
    val dir = File(
        context.cacheDir,
        "vault-pick-${System.nanoTime()}"
    ).apply { mkdirs() }
    val dest = File(dir, name)
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { input.copyTo(it) }
        } ?: return null
        dest
    } catch (e: Exception) {
        null
    }
}

// -------------------------------------------------------- dev format view

/**
 * Read-only guarantee: opening an image here NEVER writes, extracts,
 * converts, repacks or duplicates anything. The LaunchedEffects below
 * only detect/parse and fill UI state. Every file write in this
 * screen (extract part/partition/file, repack, sparse conversion,
 * picker cache copy) runs solely from an explicit user tap.
 */
@Composable
fun DevFormatScreen(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf<ImgKind?>(null) }
    var lines by remember { mutableStateOf<List<InfoLine>>(emptyList()) }
    var parts by remember { mutableStateOf<List<BootPart>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var fsPath by remember { mutableStateOf<List<Pair<String, Long>>>(emptyList()) }
    var fsEntries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var newKernel by remember { mutableStateOf<File?>(null) }
    var newRamdisk by remember { mutableStateOf<File?>(null) }

    val kernelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) scope.launch {
        newKernel = withContext(Dispatchers.IO) { copyUriToCache(context, uri) }
        message = "Kernel replacement: ${newKernel?.name}"
    } }
    val ramdiskPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) scope.launch {
        newRamdisk = withContext(Dispatchers.IO) { copyUriToCache(context, uri) }
        message = "Ramdisk replacement: ${newRamdisk?.name}"
    } }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            val detected = detectKind(file)
            val resultLines = mutableListOf<InfoLine>()
            val resultParts = mutableListOf<BootPart>()
            try {
                when (detected) {
                    ImgKind.BOOT -> {
                        val info = parseBoot(file)
                        resultLines += InfoLine("Header", "v${info.headerVersion}, page ${info.pageSize}")
                        resultLines += InfoLine("Kernel", "${info.kernelSize} bytes")
                        info.kernelVersion?.let { resultLines += InfoLine("Kernel version", it) }
                        resultLines += InfoLine("Ramdisk", "${info.ramdiskSize} bytes, ${info.ramdiskFormat}")
                        resultLines += InfoLine("Ramdisk files", info.ramdiskFiles.size.toString())
                        info.ramdiskFiles.take(30).forEach {
                            resultLines += InfoLine("  rd", it)
                        }
                        if (info.cmdline.isNotBlank()) {
                            resultLines += InfoLine("Cmdline", info.cmdline)
                        }
                        if (info.name.isNotBlank()) resultLines += InfoLine("Name", info.name)
                        resultLines += InfoLine("OS", info.osVersion)
                        info.dtbModel?.let { resultLines += InfoLine("DTB model", it) }
                        resultLines += InfoLine(
                            "AVB footer",
                            if (info.avbFooter) "present, original ${info.avbOriginalSize} bytes"
                            else "none"
                        )
                        resultParts += info.parts
                    }
                    ImgKind.VENDOR_BOOT -> {
                        val (l, p) = vendorBootInfo(file); resultLines += l; resultParts += p
                    }
                    ImgKind.DTBO -> {
                        val (l, p) = dtboInfo(file); resultLines += l; resultParts += p
                    }
                    ImgKind.DTB -> resultLines += dtbInfo(file)
                    ImgKind.VBMETA -> resultLines += vbmetaInfo(file)
                    ImgKind.SUPER -> resultLines += parseSuper(file).lines
                    ImgKind.SPARSE -> resultLines += sparseInfo(file)
                    ImgKind.EXT4 -> {
                        resultLines += Ext4Image(file).info()
                        fsEntries = Ext4Image(file).listDir()
                    }
                    ImgKind.EROFS -> {
                        resultLines += ErofsImage(file).info()
                        fsEntries = ErofsImage(file).listDir()
                    }
                    ImgKind.F2FS -> resultLines += f2fsInfo(file)
                    ImgKind.MODULE_ZIP, ImgKind.RECOVERY_ZIP -> {
                        val info = inspectModuleZip(file)
                        info.props.forEach { (k, v) -> resultLines += InfoLine(k, v) }
                        resultLines += InfoLine("Files in zip", info.fileCount.toString())
                        resultLines += InfoLine("Scripts", info.scripts.joinToString(", "))
                        resultLines += InfoLine("WebUI", if (info.hasWebroot) "yes" else "no")
                        if (info.anykernel) {
                            resultLines += InfoLine("Type", "AnyKernel3 kernel zip")
                        }
                        info.danger.forEach {
                            resultLines += InfoLine("⚠ Danger", it)
                        }
                        info.updaterScript?.let {
                            resultLines += InfoLine("updater-script", it)
                        }
                    }
                    ImgKind.SCATTER -> resultLines += scatterInfo(file)
                    else -> resultLines += InfoLine(
                        "Format", "not recognized by magic bytes"
                    )
                }
            } catch (e: Exception) {
                resultLines += InfoLine("Parse error", e.message ?: e.toString())
            }
            withContext(Dispatchers.Main) {
                kind = detected; lines = resultLines; parts = resultParts
            }
        }
    }

    Scaffold(topBar = {
        HeavyTopBar("${kind?.label ?: "Image"} — ${file.name}", onBack)
    }) { padding ->
        if (kind == null) {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Line("File", "${file.name} • ${FileEntry.formatSize(file.length())}")
                Spacer(Modifier.height(8.dp))
            }
            items(lines) { Line(it.key, it.value) }
            if (parts.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text("Extract parts", style = MaterialTheme.typography.titleMedium)
                }
                items(parts) { part ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${part.name} • ${FileEntry.formatSize(part.size)}",
                            Modifier.weight(1f)
                        )
                        PillButton("Extract", enabled = !busy, onClick = {
                            scope.launch {
                                busy = true
                                message = withContext(Dispatchers.IO) {
                                    try {
                                        val dest = File(
                                            downloadDir(),
                                            "${file.nameWithoutExtension}-${part.name}.img"
                                        )
                                        copyRange(file, part.offset, part.size, dest)
                                        "Extracted ${dest.name} (${sha256Hex(dest).take(16)}…)"
                                    } catch (e: Exception) {
                                        "Extract failed: ${e.message}"
                                    }
                                }
                                busy = false
                            }
                        })
                    }
                }
            }
            if (kind == ImgKind.BOOT) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text("Repack", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Replace kernel and/or ramdisk, rebuild same header " +
                            "format, hashes shown before/after. Output goes to Download.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Pick kernel") { kernelPicker.launch(arrayOf("*/*")) }
                        PillButton("Pick ramdisk") { ramdiskPicker.launch(arrayOf("*/*")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    PillButton("Repack boot image", filled = true, enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            message = withContext(Dispatchers.IO) {
                                try {
                                    val dest = File(
                                        downloadDir(),
                                        "${file.nameWithoutExtension}-repacked.img"
                                    )
                                    val (before, after) = repackBoot(
                                        file, dest, newKernel, newRamdisk
                                    )
                                    "Repacked ${dest.name}\nbefore $before\nafter  $after"
                                } catch (e: Exception) {
                                    "Repack failed: ${e.message}"
                                }
                            }
                            busy = false
                        }
                    })
                }
            }
            if (kind == ImgKind.SPARSE) {
                item {
                    Spacer(Modifier.height(12.dp))
                    PillButton("Convert sparse → raw", filled = true, enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            message = withContext(Dispatchers.IO) {
                                try {
                                    val dest = File(
                                        downloadDir(),
                                        "${file.nameWithoutExtension}-raw.img"
                                    )
                                    sparseToRaw(file, dest)
                                    "Raw image ${dest.name}, SHA-256 ${sha256Hex(dest)}"
                                } catch (e: Exception) {
                                    "Convert failed: ${e.message}"
                                }
                            }
                            busy = false
                        }
                    })
                }
            }
            if (kind == ImgKind.EXT4 || kind == ImgKind.EROFS ||
                kind == ImgKind.SUPER || kind == ImgKind.BOOT
            ) {
                item {
                    Spacer(Modifier.height(8.dp))
                    PillButton("Convert raw → sparse", enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            message = withContext(Dispatchers.IO) {
                                try {
                                    val dest = File(
                                        downloadDir(),
                                        "${file.nameWithoutExtension}-sparse.img"
                                    )
                                    rawToSparse(file, dest)
                                    "Sparse image ${dest.name}, SHA-256 ${sha256Hex(dest)}"
                                } catch (e: Exception) {
                                    "Convert failed: ${e.message}"
                                }
                            }
                            busy = false
                        }
                    })
                }
            }
            if (kind == ImgKind.SUPER) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text("Logical partitions", style = MaterialTheme.typography.titleMedium)
                }
                item {
                    var partitions by remember {
                        mutableStateOf<List<com.hizvoice.filemanger.heavy.SuperPartition>>(emptyList())
                    }
                    LaunchedEffect(file.absolutePath) {
                        partitions = withContext(Dispatchers.IO) {
                            try { parseSuper(file).partitions } catch (e: Exception) {
                                emptyList()
                            }
                        }
                    }
                    Column {
                        partitions.forEach { partition ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${partition.name} • " +
                                        FileEntry.formatSize(partition.sizeBytes),
                                    Modifier.weight(1f)
                                )
                                PillButton("Extract", enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        message = withContext(Dispatchers.IO) {
                                            try {
                                                val dest = File(
                                                    downloadDir(), "${partition.name}.img"
                                                )
                                                extractSuperPartition(file, partition, dest)
                                                "Extracted ${dest.name} " +
                                                    "(${sha256Hex(dest).take(16)}…)"
                                            } catch (e: Exception) {
                                                "Extract failed: ${e.message}"
                                            }
                                        }
                                        busy = false
                                    }
                                })
                            }
                        }
                    }
                }
            }
            if (kind == ImgKind.EXT4 || kind == ImgKind.EROFS) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Browse /" + fsPath.joinToString("/") { it.first },
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (fsPath.isNotEmpty()) {
                        PillButton("Up", onClick = {
                            scope.launch {
                                val newPath = fsPath.dropLast(1)
                                fsPath = newPath
                                fsEntries = withContext(Dispatchers.IO) {
                                    try {
                                        val inode = newPath.lastOrNull()?.second
                                        if (kind == ImgKind.EXT4) {
                                            Ext4Image(file).listDir(inode ?: 2)
                                        } else {
                                            ErofsImage(file).listDir(
                                                inode ?: ErofsImage(file).let { 0 }
                                            )
                                        }
                                    } catch (e: Exception) {
                                        message = e.message; emptyList()
                                    }
                                }
                            }
                        })
                    }
                }
                items(fsEntries) { entry ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = entry.isDir) {
                                scope.launch {
                                    fsPath = fsPath + (entry.name to entry.inode)
                                    fsEntries = withContext(Dispatchers.IO) {
                                        try {
                                            if (kind == ImgKind.EXT4) {
                                                Ext4Image(file).listDir(entry.inode)
                                            } else {
                                                ErofsImage(file).listDir(entry.inode)
                                            }
                                        } catch (e: Exception) {
                                            message = e.message; emptyList()
                                        }
                                    }
                                }
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            (if (entry.isDir) "📁 " else "📄 ") + entry.name +
                                if (entry.isDir) "" else
                                    " • ${FileEntry.formatSize(entry.size)}",
                            Modifier.weight(1f)
                        )
                        if (!entry.isDir) {
                            PillButton("Extract", enabled = !busy, onClick = {
                                scope.launch {
                                    busy = true
                                    message = withContext(Dispatchers.IO) {
                                        try {
                                            val dest = File(downloadDir(), entry.name)
                                            if (kind == ImgKind.EXT4) {
                                                Ext4Image(file).extract(entry.inode, dest)
                                            } else {
                                                ErofsImage(file).extract(entry.inode, dest)
                                            }
                                            "Extracted ${dest.name} to Download"
                                        } catch (e: Exception) {
                                            "Extract failed: ${e.message}"
                                        }
                                    }
                                    busy = false
                                }
                            })
                        }
                    }
                }
            }
            message?.let { msg ->
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(msg, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

// -------------------------------------------------------------------- DEX

@Composable
fun DexScreen(file: File, onBack: () -> Unit) {
    var dex by remember { mutableStateOf<DexFile?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf("Classes") }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<DexClass?>(null) }
    var disasm by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            try {
                // V1.5.4: DEX parser needs a byte array, so cap the
                // load with a clear error instead of OOM on a huge
                // classes.dex. 48 MiB covers real-world dex files.
                val bytes = if (file.extension.equals("apk", true)) {
                    java.util.zip.ZipFile(file).use { zip ->
                        val entry = zip.getEntry("classes.dex")
                            ?: throw IllegalStateException("no classes.dex in APK")
                        zip.getInputStream(entry).use { input ->
                            input.readBytesCapped(
                                48 * 1024 * 1024, "classes.dex",
                                "too large to browse here"
                            )
                        }
                    }
                } else {
                    file.inputStream().use { input ->
                        input.readBytesCapped(
                            48 * 1024 * 1024, "DEX file",
                            "too large to browse here"
                        )
                    }
                }
                withContext(Dispatchers.Main) { dex = DexFile(bytes) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = e.message }
            }
        }
    }

    Scaffold(topBar = { HeavyTopBar("DEX — ${file.name}", onBack) }) { padding ->
        val d = dex
        when {
            error != null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                Text("DEX parse failed: $error")
            }
            d == null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }
            selected != null -> {
                val cls = selected!!
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                ) {
                    item {
                        PillButton("← Classes") { selected = null; disasm = emptyList() }
                        Spacer(Modifier.height(8.dp))
                        Text(cls.descriptor, style = MaterialTheme.typography.titleMedium)
                        cls.superDescriptor?.let { Line("extends", it) }
                        Spacer(Modifier.height(8.dp))
                        Text("Fields (${cls.fields.size})",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    items(cls.fields) {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace)
                    }
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text("Methods (${cls.methods.size}) — tap for disassembly",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    items(cls.methods) { method ->
                        Text(
                            method, style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    val off = method.substringAfter("@0x", "")
                                        .toIntOrNull(16)
                                    disasm = if (off != null) {
                                        d.disassemble(off)
                                    } else {
                                        listOf("(abstract/native — no code)")
                                    }
                                }
                                .padding(vertical = 4.dp)
                        )
                    }
                    if (disasm.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(12.dp))
                            Text("Disassembly (smali-ish)",
                                style = MaterialTheme.typography.titleSmall)
                        }
                        items(disasm) {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace)
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
            else -> Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Line("DEX version", d.version)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Classes", "Strings").forEach { t ->
                        PillButton(t, filled = tab == t) { tab = t }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text("Search") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (tab == "Classes") {
                    val classes = remember(d, query) {
                        d.classes().filter {
                            query.isBlank() ||
                                it.descriptor.contains(query, ignoreCase = true)
                        }
                    }
                    Text("${classes.size} classes",
                        style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(classes.take(2000)) { cls ->
                            Text(
                                cls.descriptor,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { selected = cls }
                                    .padding(vertical = 6.dp)
                            )
                        }
                    }
                } else {
                    val strings = remember(d, query) {
                        d.allStrings().filter {
                            query.isBlank() || it.contains(query, ignoreCase = true)
                        }
                    }
                    Text("${strings.size} strings",
                        style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(strings.take(2000)) {
                            Text(
                                it, style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------- APK editor

@Composable
fun ApkEditorScreen(file: File, onBack: () -> Unit, onOpenDex: (File) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var label by remember { mutableStateOf("") }
    var versionName by remember { mutableStateOf("") }
    var versionCode by remember { mutableStateOf("") }
    var originalLabel by remember { mutableStateOf("") }
    var originalVersionName by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var replacement by remember { mutableStateOf<Pair<String, File>?>(null) }
    var replacePath by remember { mutableStateOf("") }

    val replacePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            val picked = withContext(Dispatchers.IO) { copyUriToCache(context, uri) }
            if (picked != null && replacePath.isNotBlank()) {
                replacement = replacePath.trim() to picked
                message = "Will replace $replacePath with ${picked.name}"
            } else {
                message = "Type the entry path first (e.g. res/drawable/icon.png)"
            }
        }
    }

    LaunchedEffect(file.absolutePath) {
        val details = withContext(Dispatchers.IO) { loadApkDetails(context, file) }
        label = details.appName; originalLabel = details.appName
        versionName = details.versionName; originalVersionName = details.versionName
        versionCode = details.versionCode.toString()
    }

    Scaffold(topBar = { HeavyTopBar("APK editor — ${file.name}", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            Text(
                "Edit manifest basics, replace a resource entry, rebuild, " +
                    "zipalign stored entries and re-sign with the Files key. " +
                    "Label stored as a resource reference cannot be edited; " +
                    "resources.arsc values are not edited.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(label, { label = it }, label = { Text("App label") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(versionName, { versionName = it },
                label = { Text("Version name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(versionCode, { versionCode = it },
                label = { Text("Version code") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(replacePath, { replacePath = it },
                label = { Text("Replace entry path (optional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            PillButton("Pick replacement file") {
                replacePicker.launch(arrayOf("*/*"))
            }
            Spacer(Modifier.height(16.dp))
            PillButton("Rebuild + re-sign", filled = true, enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    message = withContext(Dispatchers.IO) {
                        try {
                            val dest = File(
                                downloadDir(),
                                "${file.nameWithoutExtension}-edited.apk"
                            )
                            val result = ApkEditor.rebuild(
                                context, file, dest,
                                newLabelPair = if (label != originalLabel) {
                                    "$originalLabel=$label"
                                } else null,
                                newVersionNamePair =
                                    if (versionName != originalVersionName) {
                                        "$originalVersionName=$versionName"
                                    } else null,
                                newVersionCode = versionCode.toIntOrNull(),
                                replacements = replacement?.let {
                                    mapOf(it.first to it.second)
                                } ?: emptyMap()
                            )
                            "Built ${dest.name} (${FileEntry.formatSize(dest.length())})\n" +
                                "SHA-256 ${sha256Hex(dest)}\n" +
                                result.notes.joinToString("\n")
                        } catch (e: Exception) {
                            "Rebuild failed: ${e.message}"
                        }
                    }
                    busy = false
                }
            })
            Spacer(Modifier.height(12.dp))
            PillButton("Open classes.dex in DEX viewer") { onOpenDex(file) }
            Spacer(Modifier.height(12.dp))
            PillButton("Export signing keystore") {
                scope.launch {
                    message = withContext(Dispatchers.IO) {
                        try {
                            ApkEditor.ensureKey(context)
                            val dest = File(downloadDir(), "files-signing.p12")
                            ApkEditor.keystoreFile(context).copyTo(dest, overwrite = true)
                            "Keystore exported to Download/files-signing.p12 " +
                                "(password: files, alias: files)"
                        } catch (e: Exception) {
                            "Export failed: ${e.message}"
                        }
                    }
                }
            }
            message?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// --------------------------------------------------------------- terminal

@Composable
fun TerminalScreen(startDir: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cwd by remember { mutableStateOf(startDir) }
    var root by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf("") }
    var output by remember {
        mutableStateOf(
            "Files terminal — sh shell, no PTY (interactive programs " +
                "won't work). cwd follows cd.\n"
        )
    }
    var history by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    Scaffold(topBar = { HeavyTopBar("Terminal", onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PillButton(if (root) "Root shell" else "User shell", filled = root) {
                    if (!root && !Settings.rootEnabled(context)) {
                        output += "\nEnable Root in Settings first."
                    } else {
                        root = !root
                    }
                }
                PillButton("Copy output") {
                    clipboard.setText(
                        androidx.compose.ui.text.AnnotatedString(output)
                    )
                }
                PillButton("Clear") { output = "" }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${if (root) "#" else "$"} ${cwd.absolutePath}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    output, style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (history.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    history.takeLast(8).forEach { h ->
                        PillButton(h.take(24)) { command = h }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    command, { command = it },
                    label = { Text("Command") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                PillButton("Run", filled = true, enabled = !busy && command.isNotBlank(),
                    onClick = {
                        val cmd = command.trim()
                        command = ""
                        history = history + cmd
                        output += "\n${if (root) "#" else "$"} $cmd\n"
                        if (cmd == "cd" || cmd.startsWith("cd ")) {
                            val target = cmd.removePrefix("cd").trim()
                                .ifBlank { Environment.getExternalStorageDirectory().absolutePath }
                            val resolved = if (target.startsWith("/")) {
                                File(target)
                            } else {
                                File(cwd, target)
                            }
                            cwd = try {
                                resolved.canonicalFile
                            } catch (e: Exception) {
                                resolved
                            }
                            output += "cwd ${cwd.absolutePath}\n"
                        } else {
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    try {
                                        ShellRunner.run(cmd, cwd, root)
                                    } catch (e: Exception) {
                                        "error: ${e.message}"
                                    }
                                }
                                output += result + "\n"
                                busy = false
                            }
                        }
                    })
            }
        }
    }
}

// ------------------------------------------------------------------ vault

private object BiometricWrap {
    private const val ALIAS = "files-vault-wrap"
    private fun key(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(
                    android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE
                )
                // Per-use authentication: every wrap/unwrap needs a
                // fresh strong biometric, and enrolling a new
                // fingerprint invalidates the key.
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        return generator.generateKey()
    }

    fun encryptCipher(): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key())
        }

    fun decryptCipher(iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        }

    fun deleteKey() {
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(ALIAS)
        } catch (e: Exception) {
            // Best effort: a stale key only fails future prompts,
            // which clear the stored wrap anyway.
        }
    }
}

private fun Vault.CredentialType.vaultLabel(): String = when (this) {
    Vault.CredentialType.PIN -> "PIN"
    Vault.CredentialType.PATTERN -> "Pattern"
    Vault.CredentialType.PASSWORD -> "Password"
}

private fun vaultEntryValid(type: Vault.CredentialType, entry: String): Boolean =
    when (type) {
        Vault.CredentialType.PIN ->
            entry.length in 4..8 && entry.all { it.isDigit() }
        Vault.CredentialType.PATTERN -> entry.length >= 4
        Vault.CredentialType.PASSWORD -> entry.length >= 4
    }

/**
 * Credential-type dropdown. PIN is the default for new vaults and is
 * always shown bold; the selected type is bold with a tick too.
 */
@Composable
private fun VaultCredTypeDropdown(
    selected: Vault.CredentialType,
    enabled: Boolean = true,
    onSelected: (Vault.CredentialType) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clickable(enabled = enabled) { expanded = true }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                selected.vaultLabel(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
            )
            Text("  ▾", style = MaterialTheme.typography.titleMedium)
        }
        androidx.compose.material3.DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            Vault.CredentialType.values().forEach { type ->
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Text(
                            (if (type == selected) "✓ " else "") +
                                type.vaultLabel(),
                            fontWeight = if (
                                type == Vault.CredentialType.PIN ||
                                type == selected
                            ) {
                                androidx.compose.ui.text.font.FontWeight.Bold
                            } else {
                                androidx.compose.ui.text.font.FontWeight.Normal
                            }
                        )
                    },
                    onClick = {
                        expanded = false
                        if (type != selected) onSelected(type)
                    }
                )
            }
        }
    }
}

/**
 * Bold PIN pad: 4-8 digits, entry is the digit string itself.
 * V1.5.2: pad pushed down, centered narrow column (248dp) so no
 * key touches the screen edge, each key a round pill with a
 * background and pressed state (phone screenshot: 1/4/7/C clipped).
 */
@Composable
private fun VaultPinPad(entry: String, onEntryChange: (String) -> Unit) {
    val dots = (0 until maxOf(entry.length, 4)).joinToString(" ") { i ->
        if (i < entry.length) "●" else "○"
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(40.dp))
        Text(
            dots,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(bottom = 16.dp)
        )
        listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("C", "0", "⌫")
        ).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { key ->
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    Box(
                        Modifier.size(72.dp).clip(CircleShape)
                            .background(
                                if (pressed) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = null
                            ) {
                                when (key) {
                                    "C" -> onEntryChange("")
                                    "⌫" ->
                                        onEntryChange(entry.dropLast(1))
                                    else -> if (entry.length < 8) {
                                        onEntryChange(entry + key)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            key,
                            style = if (key.length == 1 &&
                                key[0].isDigit()
                            ) {
                                MaterialTheme.typography.headlineMedium
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            fontWeight =
                                androidx.compose.ui.text.font.FontWeight.Bold,
                            color = if (pressed) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        Text(
            "4–8 digits.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/**
 * 3x3 pattern grid. Entry is the dot indices in draw order
 * ("01258"). A new touch starts a new pattern; dots skipped over
 * in a straight line are inserted, as in Android's pattern lock.
 */
@Composable
private fun VaultPatternGrid(
    entry: String,
    onEntryChange: (String) -> Unit,
    onTooShort: () -> Unit
) {
    val currentOnEntryChange by
        androidx.compose.runtime.rememberUpdatedState(onEntryChange)
    val currentOnTooShort by
        androidx.compose.runtime.rememberUpdatedState(onTooShort)
    var dragPos by remember {
        mutableStateOf<androidx.compose.ui.geometry.Offset?>(null)
    }
    val primary = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurfaceVariant
    val selected = entry.mapNotNull { ch ->
        (ch - '0').takeIf { it in 0..8 }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    androidx.compose.foundation.Canvas(
        Modifier.widthIn(max = 300.dp).fillMaxWidth().height(300.dp).pointerInput(Unit) {
            // seq is the gesture-local source of truth; the entry
            // state only catches up on recomposition.
            var seq = ""
            var wasPressed = false
            fun centre(index: Int) = androidx.compose.ui.geometry.Offset(
                (index % 3 + 0.5f) * size.width / 3f,
                (index / 3 + 0.5f) * size.height / 3f
            )
            fun hit(pos: androidx.compose.ui.geometry.Offset): Int? {
                val col = (pos.x / (size.width / 3f)).toInt().coerceIn(0, 2)
                val row = (pos.y / (size.height / 3f)).toInt().coerceIn(0, 2)
                val index = row * 3 + col
                val c = centre(index)
                val dx = pos.x - c.x
                val dy = pos.y - c.y
                val radius = minOf(size.width, size.height) / 6f * 0.85f
                return if (dx * dx + dy * dy <= radius * radius) index
                else null
            }
            fun append(index: Int) {
                if (seq.contains('0' + index)) return
                val last = seq.lastOrNull()?.let { it - '0' }
                if (last != null) {
                    val lr = last / 3
                    val lc = last % 3
                    val nr = index / 3
                    val nc = index % 3
                    if ((lr + nr) % 2 == 0 && (lc + nc) % 2 == 0) {
                        val mid = (lr + nr) / 2 * 3 + (lc + nc) / 2
                        if (mid != last && mid != index &&
                            !seq.contains('0' + mid)
                        ) {
                            seq += '0' + mid
                        }
                    }
                }
                seq += '0' + index
                currentOnEntryChange(seq)
            }
            awaitPointerEventScope {
                while (true) {
                    // Initial pass + consume so the scrolling parent
                    // column cannot steal the draw.
                    val event = awaitPointerEvent(
                        androidx.compose.ui.input.pointer.PointerEventPass.Initial
                    )
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.pressed) {
                        change.consume()
                        if (!wasPressed) {
                            seq = ""
                            currentOnEntryChange("")
                        }
                        dragPos = change.position
                        hit(change.position)?.let { append(it) }
                    } else if (wasPressed) {
                        change.consume()
                        dragPos = null
                        if (seq.length in 1..3) {
                            seq = ""
                            currentOnEntryChange("")
                            currentOnTooShort()
                        }
                    }
                    wasPressed = change.pressed
                }
            }
        }
    ) {
        fun centre(index: Int) = androidx.compose.ui.geometry.Offset(
            (index % 3 + 0.5f) * size.width / 3f,
            (index / 3 + 0.5f) * size.height / 3f
        )
        selected.zipWithNext().forEach { (a, b) ->
            drawLine(
                color = primary, start = centre(a), end = centre(b),
                strokeWidth = 4.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
        val drag = dragPos
        if (drag != null && selected.isNotEmpty()) {
            drawLine(
                color = primary, start = centre(selected.last()), end = drag,
                strokeWidth = 4.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
        for (index in 0..8) {
            if (index in selected) {
                drawCircle(
                    color = primary, radius = 12.dp.toPx(),
                    center = centre(index)
                )
            } else {
                drawCircle(
                    color = idle, radius = 10.dp.toPx(),
                    center = centre(index),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.dp.toPx()
                    )
                )
            }
        }
    }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Draw at least 4 dots.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (entry.isNotEmpty()) {
            PillButton("Clear") { onEntryChange("") }
        }
    }
}

@Composable
private fun VaultCredentialEntry(
    type: Vault.CredentialType,
    entry: String,
    onEntryChange: (String) -> Unit,
    onPatternTooShort: () -> Unit = {}
) {
    when (type) {
        Vault.CredentialType.PIN -> VaultPinPad(entry, onEntryChange)
        Vault.CredentialType.PATTERN ->
            VaultPatternGrid(entry, onEntryChange, onPatternTooShort)
        Vault.CredentialType.PASSWORD -> Box(
            Modifier.fillMaxWidth().padding(top = 24.dp),
            contentAlignment = Alignment.Center
        ) { OutlinedTextField(
            entry, onEntryChange,
            label = { Text("Password") }, singleLine = true,
            visualTransformation =
                androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions =
                androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType =
                        androidx.compose.ui.text.input.KeyboardType.Password
                ),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth()
        ) }
    }
}

private enum class VaultViewerKind { MEDIA, IMAGE, PDF, TEXT }

private data class VaultViewerState(
    val kind: VaultViewerKind,
    val queue: List<File>,
    val start: File
)

private val VAULT_TEXT_EXTENSIONS = setOf(
    "txt", "md", "log", "sh", "prop", "ini", "cfg", "conf", "csv",
    "yml", "yaml", "toml", "kt", "java", "c", "h", "cpp", "py",
    "js", "html", "css", "bat", "cmd", "ps1", "json", "xml",
    "srt", "vtt", "properties", "env"
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(
    onBack: () -> Unit,
    // V1.5.21 Move to Vault from Browse/Recent/Bookmarks/
    // player/photo: files waiting to move in. This screen is
    // a PIN/setup PROMPT ONLY for a pending move — the Vault
    // list never renders here (V1.5.20 encrypted inside this
    // screen, exposing the unlocked list until done). On
    // unlock the encrypt is handed to a background job
    // (progress circle, cancel there) and the prompt closes
    // instantly back to the exact origin screen. Back before
    // unlocking cancels — originals untouched until each
    // encrypt verifies inside Vault.moveIn.
    pendingMoveFiles: List<File> = emptyList(),
    onMoveDone: () -> Unit = {},
    // Prompt handed the move to the background job: caller
    // closes the prompt only (origin screen returns at once).
    onPendingMoveStarted: () -> Unit = {},
    // V1.5.5 player/photo single-file outcome, now delivered
    // when the background job finishes (advance + Undo).
    onPendingMoveResult: ((VaultMoveOutcome) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("vault_bio", android.content.Context.MODE_PRIVATE)
    }
    // State, not a one-off remember: after creating a vault and
    // locking again this must still say the vault exists, or the
    // setup screen would offer to overwrite the verifier.
    var exists by remember { mutableStateOf(Vault.exists(context)) }
    var storedType by remember { mutableStateOf(Vault.credentialType(context)) }
    // New vaults default to PIN (bold in the dropdown); existing
    // vaults preselect their stored type — legacy vaults have no
    // type file, so they preselect Password and unlock as before.
    var credType by remember {
        mutableStateOf(
            if (exists) storedType else Vault.CredentialType.PIN
        )
    }
    var entry by remember { mutableStateOf("") }
    // Non-null during setup/change confirm phase: the first entry,
    // waiting to be repeated.
    var pendingEntry by remember { mutableStateOf<String?>(null) }
    var unlocked by remember { mutableStateOf<CharArray?>(null) }
    var items by remember { mutableStateOf<List<Vault.Item>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var wrongAttempts by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    // Fingerprint is opt-in, default OFF. Legacy vaults that already
    // wrapped a credential count as opted in.
    var bioEnabled by remember {
        mutableStateOf(
            prefs.contains("wrapped") &&
                prefs.getBoolean("enabled", true)
        )
    }
    var bioOptInSetup by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    // V1.5.3 add/move progress: (done, total, current name).
    var transferProgress by remember {
        mutableStateOf<Triple<Int, Int, String>?>(null)
    }
    // V1.5.6 private-folder viewing: decrypted-temp viewer
    // state + decrypt progress (done, total, name).
    var vaultViewer by remember { mutableStateOf<VaultViewerState?>(null) }
    var openingProgress by remember {
        mutableStateOf<Triple<Int, Int, String>?>(null)
    }
    var showVaultSettings by remember { mutableStateOf(false) }
    var menuItem by remember { mutableStateOf<Vault.Item?>(null) }
    var propsItem by remember { mutableStateOf<Vault.Item?>(null) }
    var changeType by remember { mutableStateOf(credType) }
    var changeEntry by remember { mutableStateOf("") }
    var changePending by remember { mutableStateOf<String?>(null) }
    val biometricAvailable = remember {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun wipeVaultTemp() {
        // Thread, not the composition scope: exit/dispose must
        // still wipe after this screen leaves composition.
        Thread { Vault.wipeTemp(context.applicationContext) }.start()
    }

    fun closeVaultViewer() {
        vaultViewer = null
        wipeVaultTemp()
    }

    fun lock() {
        // Locking (button, background, screen-off) stops any
        // vault playback by disposing the viewer and wipes
        // every decrypted temp copy.
        vaultViewer = null
        wipeVaultTemp()
        unlocked?.fill('\u0000')
        unlocked = null
        entry = ""
        pendingEntry = null
        changing = false
        changeEntry = ""
        changePending = null
        items = emptyList()
    }

    // Auto-lock when the app leaves the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) lock()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // FLAG_SECURE while the Vault screen is open (list,
    // unlock, viewer): screenshots and the recents thumbnail
    // are blocked. Honest trade-off: Hizvoice cannot screenshot
    // the Vault either while it is open — that is the point of
    // a private folder. Cleared on exit; decrypted temps are
    // wiped on exit whatever route was taken.
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        onDispose {
            window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE
            )
            Thread {
                Vault.wipeTemp(context.applicationContext)
            }.start()
        }
    }

    fun refresh(pw: CharArray) {
        scope.launch {
            items = withContext(Dispatchers.IO) { Vault.items(context, pw) }
        }
    }

    // V1.5.21: hand a pending move to the app-scope
    // background runner and close the prompt immediately.
    // The job owns a credential COPY (wiped when it ends);
    // this screen never unlocks, so no Vault list can render
    // and Vault stays locked apart from the job's copy.
    fun startPendingMoveBackground(credential: CharArray) {
        val files = pendingMoveFiles
        val appContext = context.applicationContext
        val pwCopy = credential.copyOf()
        val moveDone = onMoveDone
        val resultCallback = onPendingMoveResult
        BackgroundTasks.start(
            appContext,
            "Move to Vault",
            key = "vault-move:" + System.nanoTime()
        ) { handle ->
            var moved = 0
            var keptOriginal = 0
            var skippedFolders = 0
            var duplicates = 0
            var cancelled = false
            val failedNames = mutableListOf<String>()
            var singleResult: Vault.MoveResult? = null
            var summary = ""
            try {
                val existingNames = try {
                    Vault.items(appContext, pwCopy)
                        .map { it.originalName }.toSet()
                } catch (e: Exception) { emptySet() }
                files.forEachIndexed { index, file ->
                    if (handle.isCancelled()) {
                        cancelled = true
                        return@forEachIndexed
                    }
                    handle.progress(
                        file.name, index.toLong(),
                        files.size.toLong()
                    )
                    when {
                        file.isDirectory -> skippedFolders++
                        !file.isFile -> failedNames += file.name
                        else -> {
                            if (file.name in existingNames) {
                                duplicates++
                            }
                            val result = try {
                                Vault.moveIn(appContext, pwCopy, file)
                            } catch (e: Exception) { null }
                            if (result != null) singleResult = result
                            when {
                                result == null ->
                                    failedNames += file.name
                                result.originalRemoved -> moved++
                                else -> keptOriginal++
                            }
                        }
                    }
                }
                if (handle.isCancelled()) cancelled = true
                handle.progress(
                    "Done", files.size.toLong(),
                    files.size.toLong()
                )
                summary = buildString {
                    append(
                        if (files.size == 1 && moved == 1) {
                            "Moved to Vault"
                        } else {
                            "Moved $moved file(s) to Vault"
                        }
                    )
                    if (duplicates > 0) {
                        append("; $duplicates duplicate name(s) " +
                            "kept as separate vault items")
                    }
                    if (keptOriginal > 0) {
                        append("; $keptOriginal original(s) could " +
                            "not be removed (vault copy is safe, " +
                            "original kept)")
                    }
                    if (skippedFolders > 0) {
                        append("; $skippedFolders folder(s) " +
                            "skipped (vault holds files — " +
                            "compress a folder first)")
                    }
                    if (failedNames.isNotEmpty()) {
                        append("; could not move: " +
                            failedNames.joinToString(", ") +
                            " (originals untouched)")
                    }
                    if (cancelled) {
                        append("; cancelled — remaining " +
                            "originals untouched")
                    }
                }
                if (cancelled) handle.noteCancelled()
                if (moved == 0 && keptOriginal == 0 &&
                    failedNames.isNotEmpty()
                ) {
                    handle.noteFailed()
                }
                // Outcome + toast on Main; the origin screen
                // may have been left meanwhile — FilesApp
                // guards that (toast only, no forced nav).
                withContext(Dispatchers.Main) {
                    moveDone()
                    val callback = resultCallback
                    if (callback != null && files.size == 1) {
                        val file = files.single()
                        val result = singleResult
                        callback(when {
                            cancelled && result == null ->
                                VaultMoveOutcome(
                                    file, false, false,
                                    "Move to Vault cancelled — " +
                                        "${file.name} kept in place",
                                    null
                                )
                            result == null -> VaultMoveOutcome(
                                file, false, false,
                                "Could not move ${file.name} " +
                                    "to Vault",
                                null
                            )
                            !result.originalRemoved ->
                                VaultMoveOutcome(
                                    file, true, false,
                                    "Vault copy saved, but the " +
                                        "original could not be " +
                                        "removed — kept in place",
                                    null
                                )
                            else -> {
                                val undoPw = pwCopy.copyOf()
                                val item = result.item
                                VaultMoveOutcome(
                                    file, true, true,
                                    "Moved ${file.name} to Vault",
                                    {
                                        try {
                                            Vault.restoreMove(
                                                appContext, undoPw,
                                                item, file
                                            )
                                        } catch (e: Exception) {
                                            null
                                        } finally {
                                            undoPw.fill('\u0000')
                                        }
                                    }
                                )
                            }
                        })
                    } else {
                        android.widget.Toast.makeText(
                            appContext, summary,
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                pwCopy.fill('\u0000')
            }
            summary.ifBlank { "Moved to Vault" }
        }
        entry = ""
        pendingEntry = null
        onPendingMoveStarted()
    }

    fun clearBio() {
        prefs.edit().remove("wrapped").remove("iv")
            .putBoolean("enabled", false).apply()
        bioEnabled = false
    }

    // Wrap the credential for fingerprint unlock. Only ever called
    // with the credential in hand (just created, unlocked, or just
    // changed) — fingerprint never replaces the base credential.
    fun enableBio(credential: CharArray) {
        val activity = context as? FragmentActivity
        if (activity == null) {
            message = "Fingerprint unlock unavailable here"
            return
        }
        try {
            val cipher = BiometricWrap.encryptCipher()
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult
                    ) {
                        try {
                            val c = result.cryptoObject?.cipher
                            val wrapped = c?.doFinal(
                                String(credential).toByteArray(Charsets.UTF_8)
                            )
                            if (c != null && wrapped != null) {
                                prefs.edit()
                                    .putString(
                                        "wrapped",
                                        Base64.encodeToString(
                                            wrapped, Base64.DEFAULT
                                        )
                                    )
                                    .putString(
                                        "iv",
                                        Base64.encodeToString(
                                            c.iv, Base64.DEFAULT
                                        )
                                    )
                                    .putBoolean("enabled", true)
                                    .apply()
                                bioEnabled = true
                                message = "Fingerprint unlock enabled"
                            }
                        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException
                        ) {
                            BiometricWrap.deleteKey()
                            clearBio()
                            message = "Fingerprint enrolment changed — " +
                                "turn fingerprint unlock on again"
                        } catch (e: Exception) {
                            message = "Enable failed: ${e.message}"
                        }
                    }

                    override fun onAuthenticationFailed() {
                        error = "Fingerprint not recognised — try again"
                    }

                    override fun onAuthenticationError(
                        code: Int, msg: CharSequence
                    ) {
                        message = msg.toString()
                    }
                }
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Enable fingerprint unlock")
                    .setNegativeButtonText("Cancel")
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG
                    )
                    .build(),
                BiometricPrompt.CryptoObject(cipher)
            )
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException
        ) {
            BiometricWrap.deleteKey()
            clearBio()
            message = "Fingerprint enrolment changed — " +
                "turn fingerprint unlock on again"
        } catch (e: Exception) {
            message = "Enable failed: ${e.message}"
        }
    }

    fun bioUnlock() {
        val activity = context as? FragmentActivity
        if (activity == null) {
            message = "Fingerprint unlock unavailable here"
            return
        }
        try {
            val iv = Base64.decode(prefs.getString("iv", ""), Base64.DEFAULT)
            val cipher = BiometricWrap.decryptCipher(iv)
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult
                    ) {
                        try {
                            val wrapped = Base64.decode(
                                prefs.getString("wrapped", ""),
                                Base64.DEFAULT
                            )
                            val plain = result.cryptoObject?.cipher
                                ?.doFinal(wrapped)
                            if (plain != null) {
                                val candidate =
                                    String(plain, Charsets.UTF_8)
                                        .toCharArray()
                                scope.launch {
                                    if (withContext(Dispatchers.IO) {
                                            Vault.unlock(context, candidate)
                                        }
                                    ) {
                                        wrongAttempts = 0
                                        error = null
                                        if (pendingMoveFiles
                                                .isNotEmpty()
                                        ) {
                                            startPendingMoveBackground(
                                                candidate
                                            )
                                            candidate.fill('\u0000')
                                        } else {
                                            unlocked = candidate
                                            refresh(candidate)
                                        }
                                    } else {
                                        // Credential changed since the
                                        // wrap: drop it, never retry it.
                                        clearBio()
                                        message = "Stored fingerprint unlock " +
                                            "was stale and has been removed; " +
                                            "use your " +
                                            storedType.vaultLabel().lowercase()
                                    }
                                }
                            }
                        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException
                        ) {
                            BiometricWrap.deleteKey()
                            clearBio()
                            message = "Fingerprint enrolment changed; " +
                                "use your " +
                                storedType.vaultLabel().lowercase() +
                                " and turn fingerprint unlock on again"
                        } catch (e: Exception) {
                            message = "Fingerprint unlock failed: ${e.message}"
                        }
                    }

                    override fun onAuthenticationFailed() {
                        error = "Fingerprint not recognised — try again"
                    }

                    override fun onAuthenticationError(
                        code: Int, msg: CharSequence
                    ) {
                        message = msg.toString()
                    }
                }
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock vault")
                    .setNegativeButtonText(
                        "Use " + storedType.vaultLabel().lowercase()
                    )
                    .setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG
                    )
                    .build(),
                BiometricPrompt.CryptoObject(cipher)
            )
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException
        ) {
            BiometricWrap.deleteKey()
            clearBio()
            message = "Fingerprint enrolment changed; use your " +
                storedType.vaultLabel().lowercase() +
                " and turn fingerprint unlock on again"
        } catch (e: Exception) {
            message = "Fingerprint unlock failed: ${e.message}"
        }
    }

    fun submit() {
        if (busy || !vaultEntryValid(credType, entry)) return
        if (!exists && pendingEntry == null) {
            pendingEntry = entry
            entry = ""
            error = null
            return
        }
        if (!exists && pendingEntry != entry) {
            pendingEntry = null
            entry = ""
            error = "Entries don't match — start again"
            return
        }
        val wasExisting = exists
        val type = credType
        val optInBio = bioOptInSetup
        busy = true
        scope.launch {
            val candidate = entry.toCharArray()
            val ok = withContext(Dispatchers.IO) {
                if (wasExisting) {
                    Vault.unlock(context, candidate)
                } else {
                    Vault.create(context, candidate, type); true
                }
            }
            busy = false
            if (ok) {
                exists = true
                storedType = type
                entry = ""
                pendingEntry = null
                wrongAttempts = 0
                error = null
                if (pendingMoveFiles.isNotEmpty()) {
                    // Prompt-only: background job + instant
                    // close, list never renders. Fingerprint
                    // opt-in during setup-with-move is deferred
                    // to Vault settings (no unlocked screen).
                    if (!wasExisting && optInBio) {
                        android.widget.Toast.makeText(
                            context,
                            "Vault created — turn fingerprint " +
                                "unlock on in Vault settings",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    startPendingMoveBackground(candidate)
                    candidate.fill('\u0000')
                } else {
                    unlocked = candidate
                    message = if (wasExisting) null
                        else "Vault created"
                    refresh(candidate)
                    if (!wasExisting && optInBio &&
                        biometricAvailable
                    ) {
                        enableBio(candidate)
                    }
                }
            } else {
                candidate.fill('\u0000')
                wrongAttempts++
                entry = ""
                error = "Wrong " + type.vaultLabel().lowercase() +
                    " — attempt $wrongAttempts. Try again."
            }
        }
    }

    fun submitChange(pw: CharArray) {
        if (busy || !vaultEntryValid(changeType, changeEntry)) return
        if (changePending == null) {
            changePending = changeEntry
            changeEntry = ""
            error = null
            return
        }
        if (changePending != changeEntry) {
            changePending = null
            changeEntry = ""
            error = "Entries don't match — start again"
            return
        }
        val type = changeType
        val wasBioEnabled = bioEnabled
        busy = true
        scope.launch {
            val candidate = changeEntry.toCharArray()
            val result = withContext(Dispatchers.IO) {
                try {
                    Vault.changeCredential(context, pw, candidate, type)
                        .let { if (it) null else "Current credential rejected" }
                } catch (e: Exception) {
                    "Change failed: ${e.message}"
                }
            }
            busy = false
            if (result == null) {
                // The old wrap holds the old credential: drop it
                // before anything can use it, then re-wrap the new
                // credential if fingerprint was on.
                clearBio()
                pw.fill('\u0000')
                unlocked = candidate
                credType = type
                storedType = type
                changing = false
                changeEntry = ""
                changePending = null
                error = null
                message = "Credential changed to " +
                    type.vaultLabel().lowercase() +
                    "; every item was re-encrypted"
                refresh(candidate)
                if (wasBioEnabled && biometricAvailable) {
                    enableBio(candidate)
                }
            } else {
                candidate.fill('\u0000')
                changePending = null
                changeEntry = ""
                error = result
            }
        }
    }

    // V1.5.3: Add files picker (multi-select). Picked files are
    // copied in encrypted; originals are untouched (that is the
    // difference from Move to Vault). Real display names are
    // kept, duplicate names become separate vault items.
    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val pw = unlocked
        if (uris.isNotEmpty() && pw != null) scope.launch {
            val vaultJob = GlobalProgress.start("Add to Vault")
            busy = true
            var added = 0
            var failed = 0
            uris.forEachIndexed { index, uri ->
                transferProgress = Triple(index, uris.size, "picked file ${index + 1}")
                GlobalProgress.update(vaultJob, "picked file ${index + 1}", if (uris.isEmpty()) null else index.toFloat() / uris.size)
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val picked = copyPickedToCache(context, uri)
                            ?: return@withContext false
                        Vault.add(context, pw, picked)
                        picked.delete()
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
                if (ok) added++ else failed++
            }
            transferProgress = null
            GlobalProgress.finish(vaultJob)
            busy = false
            message = "Added $added file(s) to vault " +
                "(originals untouched)" +
                if (failed > 0) "; $failed could not be read" else ""
            refresh(pw)
        }
    }

    // V1.5.6: tap an item = open it INSIDE the Vault. The
    // item (plus its same-kind queue for media/images) is
    // decrypted streaming into app-private vault-tmp and the
    // existing player/viewers play that temp — never extracted
    // to Download. Queue cap: decrypting a whole huge vault to
    // play one video would waste storage/time, so past ~1 GB
    // total (or 100 items) the queue is previous/tapped/next.
    fun openVaultItem(item: Vault.Item) {
        val pw = unlocked ?: return
        if (busy || vaultViewer != null) return
        val probe = File(item.originalName)
        val kind = when {
            isMediaFile(probe) -> VaultViewerKind.MEDIA
            isImageFile(probe) -> VaultViewerKind.IMAGE
            probe.extension.lowercase() == "pdf" -> VaultViewerKind.PDF
            probe.extension.lowercase() in VAULT_TEXT_EXTENSIONS ->
                VaultViewerKind.TEXT
            else -> null
        }
        if (kind == null) {
            message = "No built-in viewer for ${item.originalName} " +
                "inside the Vault yet — Extract to Download to " +
                "open it with another app."
            return
        }
        val sameKind = items.filter { other ->
            val f = File(other.originalName)
            when (kind) {
                VaultViewerKind.MEDIA -> isMediaFile(f)
                VaultViewerKind.IMAGE -> isImageFile(f)
                else -> other.storedName == item.storedName
            }
        }
        val totalSize = sameKind.sumOf { it.size }
        val queueItems = if (sameKind.size > 100 ||
            totalSize > 1_000_000_000L
        ) {
            val index = sameKind.indexOfFirst {
                it.storedName == item.storedName
            }.coerceAtLeast(0)
            sameKind.subList(
                (index - 1).coerceAtLeast(0),
                minOf(sameKind.size, index + 2)
            )
        } else {
            sameKind
        }
        scope.launch {
            busy = true
            error = null
            try {
                val session = File(
                    Vault.tempDir(context),
                    "session-${System.nanoTime()}"
                )
                val files = mutableListOf<File>()
                for ((index, queueItem) in queueItems.withIndex()) {
                    // Locked/backgrounded mid-decrypt: abort and
                    // wipe rather than leaving plaintext behind.
                    if (unlocked == null) {
                        wipeVaultTemp()
                        return@launch
                    }
                    openingProgress = Triple(
                        index, queueItems.size, queueItem.originalName
                    )
                    files += withContext(Dispatchers.IO) {
                        Vault.decryptToTemp(
                            context, pw, queueItem,
                            File(session, index.toString())
                        )
                    }
                }
                val startIndex = queueItems.indexOfFirst {
                    it.storedName == item.storedName
                }.coerceAtLeast(0)
                if (unlocked != null) {
                    vaultViewer = VaultViewerState(
                        kind, files, files[startIndex]
                    )
                } else {
                    wipeVaultTemp()
                }
            } catch (e: Exception) {
                message = "Could not open ${item.originalName} " +
                    "in the Vault: ${e.message}"
                wipeVaultTemp()
            } finally {
                openingProgress = null
                busy = false
            }
        }
    }

    Scaffold(topBar = { HeavyTopBar("Vault", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            val pw = unlocked
            if (pendingMoveFiles.isNotEmpty()) {
                Text(
                    if (exists) {
                        "Unlock to move ${pendingMoveFiles.size} " +
                            "item(s) into the vault. Originals are " +
                            "removed only after each file is safely " +
                            "encrypted."
                    } else {
                        "Set up your vault to move " +
                            "${pendingMoveFiles.size} item(s) into it."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))
            }
            transferProgress?.let { (done, total, name) ->
                Text(
                    "Encrypting ${done + 1} of $total: $name",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
            }
            openingProgress?.let { (done, total, name) ->
                Text(
                    "Decrypting ${done + 1} of $total: $name",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
            }
            if (pw == null || pendingMoveFiles.isNotEmpty()) {
                Text(
                    when {
                        exists -> "Vault is locked. AES-256-GCM, " +
                            "credential never stored."
                        pendingEntry != null ->
                            "Enter it again to confirm."
                        else -> "Create your vault. PIN is the default, " +
                            "or choose pattern or password. Forgotten " +
                            "credential = data lost, by design."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                VaultCredTypeDropdown(
                    selected = credType,
                    enabled = !busy
                ) { type ->
                    credType = type
                    entry = ""
                    pendingEntry = null
                    error = null
                }
                if (exists && credType != storedType) {
                    Text(
                        "This vault was set up with a " +
                            storedType.vaultLabel().lowercase() + ".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                VaultCredentialEntry(
                    type = credType,
                    entry = entry,
                    onEntryChange = {
                        entry = it
                        error = null
                    },
                    onPatternTooShort = {
                        error = "Pattern needs at least 4 dots"
                    }
                )
                if (!exists && pendingEntry == null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Fingerprint unlock",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                            )
                            Text(
                                if (biometricAvailable) {
                                    "Off by default. If on, you'll confirm " +
                                        "with your fingerprint after creating " +
                                        "the vault; your " +
                                        credType.vaultLabel().lowercase() +
                                        " is still always required to " +
                                        "enable or change it."
                                } else {
                                    "No strong fingerprint is enrolled " +
                                        "on this device."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = bioOptInSetup,
                            enabled = biometricAvailable,
                            onCheckedChange = { bioOptInSetup = it }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    PillButton(
                        when {
                            exists -> "Unlock"
                            pendingEntry == null -> "Continue"
                            else -> "Create vault"
                        },
                        filled = true,
                        enabled = !busy &&
                            vaultEntryValid(credType, entry),
                        onClick = { submit() }
                    )
                    if (!exists && pendingEntry != null) {
                        PillButton("Start over", enabled = !busy) {
                            pendingEntry = null
                            entry = ""
                            error = null
                        }
                    }
                }
                if (exists && bioEnabled && biometricAvailable) {
                    Spacer(Modifier.height(12.dp))
                    PillButton("Unlock with fingerprint", onClick = {
                        bioUnlock()
                    })
                } else if (exists && bioEnabled && !biometricAvailable) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Fingerprint unlock is on, but no strong " +
                            "fingerprint is enrolled on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Add files", filled = true, enabled = !busy) {
                        addPicker.launch(arrayOf("*/*"))
                    }
                    PillButton("Lock", enabled = !busy) { lock() }
                    PillButton(if (showVaultSettings) "Hide settings" else "Vault settings", enabled = !busy) {
                        showVaultSettings = !showVaultSettings
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (showVaultSettings) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Fingerprint unlock",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                        Text(
                            when {
                                !biometricAvailable ->
                                    "No strong fingerprint is enrolled " +
                                        "on this device."
                                bioEnabled ->
                                    "On. Your " +
                                        storedType.vaultLabel().lowercase() +
                                        " still works and is required to " +
                                        "change this."
                                else ->
                                    "Off by default. Turning it on " +
                                        "requires your " +
                                        storedType.vaultLabel().lowercase() +
                                        " (you're unlocked now) plus a " +
                                        "fingerprint confirmation."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = bioEnabled,
                        enabled = biometricAvailable && !busy,
                        onCheckedChange = { on ->
                            if (on) {
                                enableBio(pw)
                            } else {
                                clearBio()
                                message = "Fingerprint unlock disabled"
                            }
                        }
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (!changing) {
                    PillButton("Change credential") {
                        changeType = storedType
                        changeEntry = ""
                        changePending = null
                        error = null
                        changing = true
                    }
                } else {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                if (changePending == null) {
                                    "New credential — every vault item " +
                                        "is re-encrypted under it."
                                } else {
                                    "Enter it again to confirm."
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(8.dp))
                            VaultCredTypeDropdown(
                                selected = changeType,
                                enabled = !busy
                            ) { type ->
                                changeType = type
                                changeEntry = ""
                                changePending = null
                                error = null
                            }
                            Spacer(Modifier.height(8.dp))
                            VaultCredentialEntry(
                                type = changeType,
                                entry = changeEntry,
                                onEntryChange = {
                                    changeEntry = it
                                    error = null
                                },
                                onPatternTooShort = {
                                    error = "Pattern needs at least 4 dots"
                                }
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.spacedBy(
                                        8.dp, Alignment.CenterHorizontally
                                    )
                            ) {
                                PillButton(
                                    if (changePending == null) {
                                        "Continue"
                                    } else {
                                        "Change credential"
                                    },
                                    filled = true,
                                    enabled = !busy && vaultEntryValid(
                                        changeType, changeEntry
                                    ),
                                    onClick = { submitChange(pw) }
                                )
                                PillButton("Cancel", enabled = !busy) {
                                    changing = false
                                    changeEntry = ""
                                    changePending = null
                                    error = null
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Tap a file to play/open it inside the Vault — " +
                        "it is decrypted only into private app " +
                        "storage, never to Download. Leaving the " +
                        "viewer, locking, exiting the Vault or " +
                        "turning the screen off stops playback, " +
                        "locks the Vault and wipes the decrypted " +
                        "copy. Screenshots are blocked while the " +
                        "Vault is open. Extract stays optional.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                }
                if (items.isEmpty()) {
                    Text("Vault is empty.", style = MaterialTheme.typography.bodyMedium)
                }
                // V1.5.20 Vault makeover: compact list rows
                // like Browse; tap opens in the matching
                // in-Vault player/viewer; long-press or ⋮
                // opens Remove / Extract / Delete / Properties.
                items.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .combinedClickable(
                                enabled = !busy,
                                onClick = { openVaultItem(item) },
                                onLongClick = { menuItem = item }
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.originalName,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            Text(
                                "encrypted ${FileEntry.formatSize(item.size)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box {
                            PillButton("⋮", enabled = !busy) {
                                menuItem = item
                            }
                            DropdownMenu(
                                expanded = menuItem?.storedName ==
                                    item.storedName,
                                onDismissRequest = { menuItem = null }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Open") },
                                    onClick = {
                                        menuItem = null
                                        openVaultItem(item)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Remove from Vault") },
                                    onClick = {
                                        menuItem = null
                                        scope.launch {
                                            val job = GlobalProgress.start(
                                                "Remove from Vault"
                                            )
                                            message = withContext(Dispatchers.IO) {
                                                try {
                                                    val dest = Vault.extract(
                                                        context, pw, item,
                                                        downloadDir()
                                                    )
                                                    Vault.delete(context, item)
                                                    "Removed ${dest.name} to Download"
                                                } catch (e: Exception) {
                                                    "Remove failed: ${e.message}"
                                                }
                                            }
                                            GlobalProgress.finish(job)
                                            refresh(pw)
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Extract to Download") },
                                    onClick = {
                                        menuItem = null
                                        scope.launch {
                                            val job = GlobalProgress.start(
                                                "Extract from Vault"
                                            )
                                            message = withContext(Dispatchers.IO) {
                                                try {
                                                    val dest = Vault.extract(
                                                        context, pw, item,
                                                        downloadDir()
                                                    )
                                                    "Extracted ${dest.name} to Download"
                                                } catch (e: Exception) {
                                                    "Extract failed: ${e.message}"
                                                }
                                            }
                                            GlobalProgress.finish(job)
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Properties") },
                                    onClick = {
                                        menuItem = null
                                        propsItem = item
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete") },
                                    onClick = {
                                        menuItem = null
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                Vault.delete(context, item)
                                            }
                                            refresh(pw)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                propsItem?.let { item ->
                    AlertDialog(
                        onDismissRequest = { propsItem = null },
                        title = { Text(item.originalName) },
                        text = {
                            Text(
                                "Encrypted size: " +
                                    FileEntry.formatSize(item.size) +
                                    "\nStored as: ${item.storedName}" +
                                    "\nOpens inside the Vault; " +
                                    "Extract copies it to Download."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { propsItem = null }) {
                                Text("OK")
                            }
                        }
                    )
                }
            }
            error?.let {
                Spacer(Modifier.height(16.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
            }
            message?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    // V1.5.6 vault viewer overlay: existing player/viewers on
    // the decrypted temp queue, vault-scoped. Back closes the
    // viewer (wipe temps, stay in the unlocked vault list);
    // lock/background/screen-off dispose it via lock().
    vaultViewer?.let { viewer ->
        BackHandler { closeVaultViewer() }
        Box(
            Modifier.fillMaxSize().background(
                MaterialTheme.colorScheme.surface.copy(alpha = 1f)
            )
        ) {
            when (viewer.kind) {
                VaultViewerKind.MEDIA -> PlayerScreen(
                    queue = viewer.queue,
                    startFile = viewer.start,
                    onBack = { closeVaultViewer() },
                    vaultMode = true,
                    onToast = { message = it }
                )
                VaultViewerKind.IMAGE -> ImageViewerScreen(
                    queue = viewer.queue,
                    startFile = viewer.start,
                    onBack = { closeVaultViewer() },
                    vaultMode = true,
                    onToast = { message = it }
                )
                VaultViewerKind.PDF -> PdfReaderScreen(
                    file = viewer.start,
                    onBack = { closeVaultViewer() }
                )
                VaultViewerKind.TEXT -> TextReaderScreen(
                    file = viewer.start,
                    onBack = { closeVaultViewer() }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- scripts

@Composable
fun ScriptsScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var scripts by remember { mutableStateOf<List<File>>(emptyList()) }
    var argPath by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newBody by remember {
        mutableStateOf("#!/bin/sh\n# \$1 = selected file path\necho \"file: \$1\"\nls -l \"\$1\"\n")
    }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            scripts = withContext(Dispatchers.IO) { ShellRunner.listScripts() }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Scaffold(topBar = { HeavyTopBar("Scripts", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            Text(
                "User scripts live in ${ShellRunner.scriptsDir().absolutePath}. " +
                    "Run passes the file path below as \$1.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(argPath, { argPath = it },
                label = { Text("Selected file path (\$1)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            if (scripts.isEmpty()) Text("No scripts yet — create one below.")
            scripts.forEach { script ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(script.name, Modifier.weight(1f))
                    PillButton("Run", filled = true, enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            output = withContext(Dispatchers.IO) {
                                try {
                                    ShellRunner.run(
                                        "sh ${com.hizvoice.filemanger.root.RootShell.quote(script.absolutePath)}" +
                                            " ${com.hizvoice.filemanger.root.RootShell.quote(argPath)}",
                                        downloadDir(), root = false
                                    )
                                } catch (e: Exception) {
                                    "error: ${e.message}"
                                }
                            }
                            busy = false
                        }
                    })
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    PillButton("Delete", destructive = true, onClick = {
                        script.delete(); refresh()
                    })
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Create script", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newName, { newName = it },
                label = { Text("Name (e.g. hash.sh)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newBody, { newBody = it },
                label = { Text("Script") }, minLines = 4,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            PillButton("Save script", filled = true, enabled = newName.isNotBlank(),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            val name = if (newName.endsWith(".sh")) {
                                newName
                            } else {
                                "$newName.sh"
                            }
                            File(ShellRunner.scriptsDir(), name)
                                .writeText(newBody.replace("\r\n", "\n"))
                        }
                        output = "Saved ${newName}"
                        refresh()
                    }
                })
            if (output.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text("Output", style = MaterialTheme.typography.titleMedium)
                Text(output, style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace)
            }
        }
    }
}

// --------------------------------------------------------- module creator

@Composable
fun ModuleCreatorScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf("my.module") }
    var name by remember { mutableStateOf("My Module") }
    var version by remember { mutableStateOf("1.0") }
    var versionCode by remember { mutableStateOf("1") }
    var author by remember { mutableStateOf("HIZVOICE") }
    var description by remember { mutableStateOf("") }
    var service by remember {
        mutableStateOf("#!/bin/sh\n# runs at late_start service\n")
    }
    var postFs by remember { mutableStateOf("") }
    var customize by remember {
        mutableStateOf("#!/bin/sh\nui_print \"- Installing \$MODID\"\n")
    }
    var message by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { HeavyTopBar("Module creator", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            Text(
                "Creates a Magisk/KernelSU module zip in Download " +
                    "(module.prop at root, LF line endings).",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            @Composable
            fun field(label: String, value: String, onChange: (String) -> Unit) {
                OutlinedTextField(value, onChange, label = { Text(label) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }
            field("Module id", id) { id = it }
            field("Name", name) { name = it }
            field("Version", version) { version = it }
            field("Version code", versionCode) { versionCode = it }
            field("Author", author) { author = it }
            field("Description", description) { description = it }
            OutlinedTextField(customize, { customize = it },
                label = { Text("customize.sh") }, minLines = 3,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(service, { service = it },
                label = { Text("service.sh") }, minLines = 3,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(postFs, { postFs = it },
                label = { Text("post-fs-data.sh (optional)") }, minLines = 2,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            PillButton("Create module zip", filled = true, onClick = {
                scope.launch {
                    message = withContext(Dispatchers.IO) {
                        try {
                            val dest = File(downloadDir(), "$id-$version.zip")
                            createModuleZip(
                                dest, id.trim(), name, version,
                                versionCode.toIntOrNull() ?: 1, author,
                                description, service, postFs, customize
                            )
                            "Created ${dest.name} in Download\n" +
                                "SHA-256 ${sha256Hex(dest)}"
                        } catch (e: Exception) {
                            "Create failed: ${e.message}"
                        }
                    }
                }
            })
            message?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// ---------------------------------------------------------- office viewer

@Composable
fun OfficeScreen(file: File, onBack: () -> Unit) {
    var doc by remember { mutableStateOf<com.hizvoice.filemanger.heavy.OfficeDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            try {
                val parsed = com.hizvoice.filemanger.heavy.readOffice(file)
                withContext(Dispatchers.Main) { doc = parsed }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = e.message }
            }
        }
    }

    Scaffold(topBar = { HeavyTopBar("${file.extension.uppercase()} — ${file.name}", onBack) }) { padding ->
        val d = doc
        when {
            error != null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                Text("Office parse failed: $error")
            }
            d == null -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }
            else -> Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
            ) {
                if (d.sections.size > 1) {
                    Row(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        d.sections.forEachIndexed { i, (name, _) ->
                            PillButton(name, filled = section == i) { section = i }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Search in document") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (query.isNotBlank()) {
                    val count = Regex(Regex.escape(query), RegexOption.IGNORE_CASE)
                        .findAll(d.allText).count()
                    Text(
                        "$count match(es) in whole document",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.height(8.dp))
                val blocks = d.sections.getOrNull(section)?.second ?: emptyList()
                val shown = if (query.isBlank()) blocks else blocks.filter { block ->
                    when (block) {
                        is com.hizvoice.filemanger.heavy.OfficeBlock.Heading ->
                            block.text.contains(query, ignoreCase = true)
                        is com.hizvoice.filemanger.heavy.OfficeBlock.Para ->
                            block.text.contains(query, ignoreCase = true)
                        is com.hizvoice.filemanger.heavy.OfficeBlock.Table ->
                            block.rows.any { row ->
                                row.any { it.contains(query, ignoreCase = true) }
                            }
                    }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(shown) { block ->
                        when (block) {
                            is com.hizvoice.filemanger.heavy.OfficeBlock.Heading ->
                                Text(
                                    block.text,
                                    style = if (block.level <= 1) {
                                        MaterialTheme.typography.headlineSmall
                                    } else {
                                        MaterialTheme.typography.titleLarge
                                    },
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            is com.hizvoice.filemanger.heavy.OfficeBlock.Para ->
                                Text(
                                    block.text,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            is com.hizvoice.filemanger.heavy.OfficeBlock.Table ->
                                Card(
                                    Modifier.fillMaxWidth()
                                        .padding(vertical = 8.dp)
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        block.rows.forEach { row ->
                                            Text(
                                                row.joinToString("  |  "),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}
