package com.hizvoice.filemanger.ui.heavy

import android.os.Environment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.heavy.InfoLine
import com.hizvoice.filemanger.heavy.Kitchen
import com.hizvoice.filemanger.heavy.AvbTool
import com.hizvoice.filemanger.heavy.KitchenNative
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.ui.components.PillButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * V1.5.43 Dev → Kitchen. ROM image unpack / edit / repack
 * (boot, vendor_boot, dtbo, super, sparse, ext4, EROFS,
 * payload.bin, logo), MIO-KITCHEN-inspired workflow, own
 * implementation. Work runs as background tasks (progress
 * circle + notification), never blocking the UI. Word pills
 * only, no plain dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KitchenScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val download = remember {
        File(Environment.getExternalStorageDirectory(), "Download")
            .apply { mkdirs() }
    }
    // V1.5.46: dedicated FilesKitchen/ in internal storage;
    // legacy Download/FilesKitchen projects still listed,
    // untouched.
    val storage = remember {
        Environment.getExternalStorageDirectory()
    }
    val kitchenRoot = remember {
        com.hizvoice.filemanger.heavy.KitchenOutputs
            .projectsRoot(storage)
    }
    val legacyRoot = remember {
        File(download, "FilesKitchen")
    }
    var imagePath by remember {
        mutableStateOf(File(download, "boot.img").absolutePath)
    }
    var lines by remember { mutableStateOf<List<InfoLine>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var projects by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedProject by remember { mutableStateOf<File?>(null) }
    var refreshNonce by remember { mutableStateOf(0) }

    LaunchedEffect(refreshNonce) {
        projects = withContext(Dispatchers.IO) {
            listOf(kitchenRoot, legacyRoot).flatMap { root ->
                root.listFiles()?.filter {
                    it.isDirectory &&
                        File(it, "kitchen.txt").isFile
                } ?: emptyList()
            }.sortedByDescending { it.lastModified() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Kitchen", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp)
        ) {
            Text(
                "Unpack a ROM image, edit the folder, repack it. " +
                    "Projects are keyed to the exact source " +
                    "(path+size+mtime) — a same-named image " +
                    "from another folder never reuses a stale " +
                    "project. Projects live in " +
                    "FilesKitchen/Projects, outputs in " +
                    "FilesKitchen/Out/<image> — not Download, " +
                    "written temp-then-rename so a failed job " +
                    "leaves no partial output. " +
                    "Inspired by MIO-KITCHEN (ColdWindScholar); " +
                    "this is Files' own implementation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Boot warning: repacked boot is re-signed with the " +
                    "AOSP test key (avbtool add_hash_footer). It only " +
                    "boots with vbmeta verification disabled (flags 3) " +
                    "or an unlocked bootloader — never as an OEM " +
                    "signature. Repack a vbmeta project to patch its " +
                    "flags, or create a disabled vbmeta below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                imagePath, { imagePath = it },
                label = { Text("Image path (boot/dtbo/super/ext4/erofs/payload…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Inspect", filled = false, onClick = {
                    scope.launch {
                        lines = withContext(Dispatchers.IO) {
                            val f = File(imagePath.trim())
                            if (!f.isFile) {
                                listOf(InfoLine("Error", "No file at ${f.absolutePath}"))
                            } else {
                                Kitchen.infoLines(f)
                            }
                        }
                    }
                })
                PillButton("Unpack", filled = true, onClick = {
                    val src = File(imagePath.trim())
                    if (!src.isFile) {
                        message = "No file at ${src.absolutePath}"
                        return@PillButton
                    }
                    val projectDir = com.hizvoice.filemanger.heavy
                        .KitchenOutputs.newProjectDir(storage, src)
                    message = "Unpacking ${src.name} in background…"
                    BackgroundTasks.start(
                        context,
                        "Kitchen unpack ${src.name}",
                        key = "kitchen-unpack-${src.name}"
                    ) { handle ->
                        val summary = Kitchen.unpack(
                            src, projectDir,
                            isCancelled = { handle.isCancelled() }
                        ) { detail, done, total ->
                            handle.progress(detail, done, total)
                        }
                        withContext(Dispatchers.Main) {
                            message = summary +
                                "\nProject: ${projectDir.absolutePath}"
                            selectedProject = projectDir
                            refreshNonce++
                        }
                        summary
                    }
                })
            }

            Spacer(Modifier.height(10.dp))
            PillButton("Create disabled vbmeta (flags 3)", filled = false, onClick = {
                scope.launch {
                    message = withContext(Dispatchers.IO) {
                        try {
                            val dest = com.hizvoice.filemanger.heavy
                                .KitchenOutputs.outputFile(
                                    storage, "vbmeta",
                                    "vbmeta_disabled.img"
                                )
                            AvbTool.makeDisabledVbmeta(dest)
                            "Created ${dest.absolutePath} " +
                                "(${dest.length()} bytes, flags " +
                                "${AvbTool.vbmetaFlags(dest)} — hashtree + " +
                                "verification disabled). Flash it as " +
                                "vbmeta only if you know your device " +
                                "accepts a blank disabled vbmeta."
                        } catch (e: Exception) {
                            "Create failed: ${e.message}"
                        }
                    }
                }
            })

            if (lines.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        lines.forEach { line ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(
                                    line.key,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(0.38f)
                                )
                                Text(
                                    line.value,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(0.62f)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("Projects", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (projects.isEmpty()) {
                Text(
                    "No Kitchen projects yet. Unpack an image first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                projects.forEach { project ->
                    val kind = remember(project.absolutePath, refreshNonce) {
                        runCatching { Kitchen.readProject(project).kind }
                            .getOrDefault("?")
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        PillButton(
                            "${project.name} ($kind)",
                            filled = selectedProject == project,
                            onClick = { selectedProject = project }
                        )
                    }
                }
            }

            selectedProject?.let { project ->
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Repack", filled = true, onClick = {
                        val dest = com.hizvoice.filemanger.heavy
                            .KitchenOutputs.outputFile(
                                storage,
                                project.name
                                    .removeSuffix("-kitchen")
                                    .replace(
                                        Regex("-\\d+$"), ""
                                    ),
                                project.name
                                    .removeSuffix("-kitchen") +
                                    "-repacked.img"
                            )
                        message = "Repacking ${project.name} in background…"
                        BackgroundTasks.start(
                            context,
                            "Kitchen repack ${project.name}",
                            key = "kitchen-repack-${project.name}"
                        ) { handle ->
                            val summary = Kitchen.repack(
                                project, dest,
                                isCancelled = { handle.isCancelled() }
                            ) { detail, done, total ->
                                handle.progress(detail, done, total)
                            }
                            withContext(Dispatchers.Main) {
                                message = summary +
                                    "\nOutput: ${dest.absolutePath}"
                                refreshNonce++
                            }
                            summary
                        }
                    })
                    PillButton("Regenerate fs_config", filled = false, onClick = {
                        scope.launch {
                            message = withContext(Dispatchers.IO) {
                                try {
                                    val tree = File(project, "tree")
                                    if (!tree.isDirectory) {
                                        "No tree/ in this project — fs_config only applies to ext4/EROFS projects."
                                    } else {
                                        File(project, "fs_config.txt").delete()
                                        File(project, "file_contexts.txt").delete()
                                        Kitchen.writeFsConfigAndContexts(project, tree)
                                        "fs_config.txt + file_contexts.txt regenerated from tree/ (generated/guessed entries; hand edits deleted by this action)."
                                    }
                                } catch (e: Exception) {
                                    "Regenerate failed: ${e.message}"
                                }
                            }
                        }
                    })
                }
            }

            message?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
                val outPath = it.lineSequence()
                    .firstOrNull { line ->
                        line.startsWith("Output: ") ||
                            line.startsWith("Project: ") ||
                            line.startsWith("Created /")
                    }?.substringAfter("Created ")
                    ?.substringBefore(" (")?.trim()
                    ?.removePrefix("Output: ")
                    ?.removePrefix("Project: ")
                if (outPath != null && outPath.startsWith("/")) {
                    Spacer(Modifier.height(10.dp))
                    PillButton(
                        label = "Open folder",
                        filled = true,
                        onClick = {
                            val target = File(outPath)
                            com.hizvoice.filemanger.heavy
                                .KitchenOutputs.openFolder(
                                    if (target.isDirectory) {
                                        target
                                    } else {
                                        target.parentFile ?: target
                                    }
                                )
                            onBack()
                        }
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("Native tools", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            KitchenNative.statusLines().forEach { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Honest limits: payload.bin repack and vbmeta " +
                    "descriptor editing are not wired. ext4 repack " +
                    "is mke2fs + e2fsdroid; EROFS repack is " +
                    "mkfs.erofs with --file-contexts + " +
                    "--fs-config-file. uid/gid/modes/symlinks " +
                    "are saved from the image when the parser " +
                    "reads them, files added after unpack get " +
                    "generated fs_config entries at repack, " +
                    "and contexts are real only when saved " +
                    "from the image — generated/guessed " +
                    "contexts are labelled as such in every " +
                    "result. Boot/vendor_boot/dtbo repack " +
                    "re-signs AVB with the AOSP test key " +
                    "(built-in avbtool) at the confirmed/" +
                    "captured partition size, or a warned " +
                    "explicit default when unknown — never " +
                    "silently the file size; descriptor name " +
                    "comes from image type. vbmeta repack " +
                    "patches flags to 3. Super geometry is " +
                    "captured at unpack and preserved at " +
                    "repack; old projects without it get a " +
                    "plain invented/unverified warning (lpunpack/lpmake). " +
                    "dtbo entry id/rev/custom are preserved; " +
                    "sparse conversion verifies size + CRC32. " +
                    "ROM flashing: tap a flash-all.sh for the " +
                    ".sh runner (preview, then run over USB OTG). " +
                    "A missing tool fails by name, never silently.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
