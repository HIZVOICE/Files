package com.hizvoice.filemanger.ui.heavy

import android.net.Uri
import android.os.Environment
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hizvoice.filemanger.data.FileEntry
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
import com.hizvoice.filemanger.heavy.copyRange
import com.hizvoice.filemanger.heavy.createModuleZip
import com.hizvoice.filemanger.heavy.detectKind
import com.hizvoice.filemanger.heavy.dtboInfo
import com.hizvoice.filemanger.heavy.extractSuperPartition
import com.hizvoice.filemanger.heavy.f2fsInfo
import com.hizvoice.filemanger.heavy.inspectModuleZip
import com.hizvoice.filemanger.heavy.parseBoot
import com.hizvoice.filemanger.heavy.parseSuper
import com.hizvoice.filemanger.heavy.rawToSparse
import com.hizvoice.filemanger.heavy.repackBoot
import com.hizvoice.filemanger.heavy.scatterInfo
import com.hizvoice.filemanger.heavy.sha256Hex
import com.hizvoice.filemanger.heavy.sparseInfo
import com.hizvoice.filemanger.heavy.sparseToRaw
import com.hizvoice.filemanger.heavy.vbmetaInfo
import com.hizvoice.filemanger.heavy.vendorBootInfo
import com.hizvoice.filemanger.system.loadApkDetails
import com.hizvoice.filemanger.ui.components.PillButton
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
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            key, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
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

// -------------------------------------------------------- dev format view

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
                val bytes = if (file.extension.equals("apk", true)) {
                    java.util.zip.ZipFile(file).use { zip ->
                        val entry = zip.getEntry("classes.dex")
                            ?: throw IllegalStateException("no classes.dex in APK")
                        zip.getInputStream(entry).readBytes()
                    }
                } else {
                    file.readBytes()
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
                .setUserAuthenticationRequired(true)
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
}

@Composable
fun VaultScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var unlocked by remember { mutableStateOf<CharArray?>(null) }
    var items by remember { mutableStateOf<List<Vault.Item>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    val exists = remember { Vault.exists(context) }
    val prefs = remember {
        context.getSharedPreferences("vault_bio", android.content.Context.MODE_PRIVATE)
    }
    val biometricAvailable = remember {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    // Auto-lock when the app leaves the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                unlocked = null
                password = ""
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun refresh(pw: CharArray) {
        scope.launch {
            items = withContext(Dispatchers.IO) { Vault.items(context, pw) }
        }
    }

    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pw = unlocked
        if (uri != null && pw != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    val picked = copyUriToCache(context, uri)
                        ?: return@withContext "Could not read picked file"
                    Vault.add(context, pw, picked)
                    "Added ${picked.name} to vault (original untouched)"
                } catch (e: Exception) {
                    "Add failed: ${e.message}"
                }
            }
            refresh(pw)
        }
    }

    Scaffold(topBar = { HeavyTopBar("Vault", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            val pw = unlocked
            if (pw == null) {
                Text(
                    if (exists) {
                        "Vault is locked. AES-256-GCM, password never stored."
                    } else {
                        "Create a vault password (min 4 characters). " +
                            "Forgotten password = data lost, by design."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    password, { password = it },
                    label = { Text("Password / PIN") }, singleLine = true,
                    visualTransformation =
                        androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                PillButton(
                    if (exists) "Unlock" else "Create vault",
                    filled = true, enabled = password.length >= 4,
                    onClick = {
                        scope.launch {
                            val candidate = password.toCharArray()
                            val ok = withContext(Dispatchers.IO) {
                                if (exists) {
                                    Vault.unlock(context, candidate)
                                } else {
                                    Vault.create(context, candidate); true
                                }
                            }
                            if (ok) {
                                unlocked = candidate
                                password = ""
                                message = null
                                refresh(candidate)
                            } else {
                                message = "Wrong password"
                            }
                        }
                    }
                )
                if (exists && biometricAvailable &&
                    prefs.contains("wrapped")
                ) {
                    Spacer(Modifier.height(12.dp))
                    PillButton("Unlock with biometrics", onClick = {
                        val activity = context as? FragmentActivity
                        if (activity == null) {
                            message = "Biometric unlock unavailable here"
                            return@PillButton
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
                                                        unlocked = candidate
                                                        refresh(candidate)
                                                    } else {
                                                        message = "Stored unlock stale; use password"
                                                    }
                                                }
                                            }
                                        } catch (e: Exception) {
                                            message = "Biometric unlock failed: ${e.message}"
                                        }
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
                                    .setAllowedAuthenticators(
                                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                    )
                                    .build(),
                                BiometricPrompt.CryptoObject(cipher)
                            )
                        } catch (e: Exception) {
                            message = "Biometric unlock failed: ${e.message}"
                        }
                    })
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Add file", filled = true) {
                        addPicker.launch(arrayOf("*/*"))
                    }
                    PillButton("Lock") { unlocked = null }
                    if (biometricAvailable) {
                        PillButton("Enable biometric", onClick = {
                            val activity = context as? FragmentActivity
                            if (activity == null) {
                                message = "Biometric unavailable here"
                                return@PillButton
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
                                                    String(pw).toByteArray(Charsets.UTF_8)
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
                                                        .apply()
                                                    message = "Biometric unlock enabled"
                                                }
                                            } catch (e: Exception) {
                                                message = "Enable failed: ${e.message}"
                                            }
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
                                        .setTitle("Enable biometric unlock")
                                        .setAllowedAuthenticators(
                                            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                                BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                        )
                                        .build(),
                                    BiometricPrompt.CryptoObject(cipher)
                                )
                            } catch (e: Exception) {
                                message = "Enable failed: ${e.message}"
                            }
                        })
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (items.isEmpty()) {
                    Text("Vault is empty.", style = MaterialTheme.typography.bodyMedium)
                }
                items.forEach { item ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(item.originalName,
                                style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "encrypted ${FileEntry.formatSize(item.size)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton("Extract to Download", onClick = {
                                    scope.launch {
                                        message = withContext(Dispatchers.IO) {
                                            try {
                                                val dest = Vault.extract(
                                                    context, pw, item, downloadDir()
                                                )
                                                "Extracted ${dest.name} to Download"
                                            } catch (e: Exception) {
                                                "Extract failed: ${e.message}"
                                            }
                                        }
                                    }
                                })
                                PillButton("Delete", destructive = true, onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            Vault.delete(context, item)
                                        }
                                        refresh(pw)
                                    }
                                })
                            }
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
