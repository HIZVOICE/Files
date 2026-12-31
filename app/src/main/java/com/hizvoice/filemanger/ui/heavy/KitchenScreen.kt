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
    val kitchenRoot = remember {
        File(download, "FilesKitchen").apply { mkdirs() }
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
            kitchenRoot.listFiles()
                ?.filter { it.isDirectory && File(it, "kitchen.txt").isFile }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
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
                    "Projects live in Download/FilesKitchen. " +
                    "Inspired by MIO-KITCHEN (ColdWindScholar); " +
                    "this is Files' own implementation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    val projectDir = File(
                        kitchenRoot,
                        src.nameWithoutExtension + "-kitchen"
                    )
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
                            message = summary
                            selectedProject = projectDir
                            refreshNonce++
                        }
                        summary
                    }
                })
            }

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
                        val dest = File(
                            download,
                            project.name.removeSuffix("-kitchen") +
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
                                        "fs_config.txt + file_contexts.txt regenerated from tree/."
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
                    "descriptor editing are not wired; ext4 repack " +
                    "via mke2fs does not apply SELinux contexts; " +
                    "EROFS compressed-layout unpack needs " +
                    "extract.erofs bundled; super repack needs " +
                    "lpmake bundled; boot repack does not re-sign AVB. " +
                    "A missing tool fails by name, never silently.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
