package com.hizvoice.filemanger.ui.heavy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.heavy.KitchenNative
import com.hizvoice.filemanger.heavy.ScriptRunner
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.terminal.AdbManager
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V1.5.46 .sh flashing runner sheet. Tap a .sh (or ⋮ ->
 * Run script) lands here first — never auto-runs. Preview
 * shows every command with flashing/destructive lines
 * highlighted, the USB OTG target warning, and a live
 * fastboot/adb device check. Explicit Run confirm starts
 * /system/bin/sh with set -e (stop on first error),
 * fastboot/adb + Kitchen tools in PATH, cwd = script
 * folder, live log, Stop kills the script.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ScriptRunSheet(
    file: File,
    onDismiss: () -> Unit,
    onView: () -> Unit = {},
    onEdit: () -> Unit = {}
) {
    val context = LocalContext.current
    val preview = remember(file.absolutePath, file.length()) {
        runCatching {
            ScriptRunner.preview(file.readText())
        }.getOrNull()
    }
    var deviceLine by remember(file.absolutePath) {
        mutableStateOf("Checking fastboot/adb devices…")
    }
    var running by remember { mutableStateOf(false) }
    var exitCode by remember { mutableStateOf<Int?>(null) }
    var stopped by remember { mutableStateOf(false) }
    var logFile by remember { mutableStateOf<File?>(null) }
    val log = remember { mutableStateListOf<String>() }
    val processRef = remember {
        java.util.concurrent.atomic.AtomicReference<Process?>(null)
    }
    val logScroll = rememberScrollState()

    LaunchedEffect(file.absolutePath) {
        deviceLine = withContext(Dispatchers.IO) {
            val fb = runCatching {
                if (KitchenNative.available("fastboot")) {
                    ScriptRunner.parseFastbootDevices(
                        KitchenNative.run(
                            "fastboot", listOf("devices")
                        ).output
                    )
                } else emptyList()
            }.getOrDefault(emptyList())
            val adb = runCatching {
                ScriptRunner.parseAdbDevices(
                    AdbManager.devices(context)
                )
            }.getOrDefault(emptyList())
            when {
                fb.isNotEmpty() ->
                    "Fastboot device found: ${fb.joinToString()}"
                adb.isNotEmpty() ->
                    "ADB device found: ${adb.joinToString()} " +
                        "(no fastboot device)"
                else ->
                    "No fastboot/adb device found — connect the " +
                        "target phone by USB OTG in fastboot mode."
            }
        }
    }
    LaunchedEffect(log.size) {
        if (log.isNotEmpty()) {
            logScroll.animateScrollTo(logScroll.maxValue)
        }
    }

    fun runScript() {
        if (running) return
        running = true
        exitCode = null
        stopped = false
        log.clear()
        Thread {
            var code = -1
            // V1.5.46: log under FilesKitchen/Out/<script>/,
            // never Download root, never overwriting.
            val outLog = runCatching {
                com.hizvoice.filemanger.heavy.KitchenOutputs
                    .scriptLogFile(
                        android.os.Environment
                            .getExternalStorageDirectory(), file
                    )
            }.getOrNull()
            android.os.Handler(
                android.os.Looper.getMainLooper()
            ).post { logFile = outLog }
            val logWriter = outLog?.let {
                runCatching {
                    it.bufferedWriter().apply {
                        write("# ${file.absolutePath}\n")
                        write("# started " +
                            java.util.Date() + "\n")
                        flush()
                    }
                }.getOrNull()
            }
            try {
                val binDir = AdbManager.binDir(context)
                val pb = ProcessBuilder(
                    "/system/bin/sh", "-c",
                    ScriptRunner.wrapperCommand(file)
                ).redirectErrorStream(true)
                pb.directory(ScriptRunner.workDirFor(file))
                val env = pb.environment()
                env["PATH"] = ScriptRunner.buildPath(
                    binDir, env["PATH"]
                )
                env.putAll(AdbManager.env(context))
                val proc = pb.start()
                processRef.set(proc)
                proc.inputStream.bufferedReader().forEachLine {
                    runCatching {
                        logWriter?.write(it + "\n")
                        logWriter?.flush()
                    }
                    android.os.Handler(
                        android.os.Looper.getMainLooper()
                    ).post { log.add(it) }
                }
                code = proc.waitFor()
            } catch (e: Exception) {
                android.os.Handler(
                    android.os.Looper.getMainLooper()
                ).post { log.add("runner error: ${e.message}") }
            } finally {
                runCatching {
                    logWriter?.write(
                        "# exit code $code" +
                            if (stopped) " (stopped)\n" else "\n"
                    )
                    logWriter?.close()
                }
                processRef.set(null)
                android.os.Handler(
                    android.os.Looper.getMainLooper()
                ).post {
                    running = false
                    exitCode = code
                }
            }
        }.apply { isDaemon = true; start() }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!running) onDismiss() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true
        ),
        containerColor = MaterialTheme.colorScheme
            .surfaceContainerHigh.copy(alpha = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme
                            .onPrimaryContainer
                    )
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2
                    )
                    Text(
                        "${FileEntry.formatSize(file.length())} • " +
                            "${preview?.lineCount ?: 0} lines • " +
                            file.absolutePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        maxLines = 3
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Target phone must be connected by USB OTG in " +
                    "fastboot/adb mode. This cannot flash the " +
                    "phone Files is running on.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(6.dp))
            Text(
                deviceLine,
                style = MaterialTheme.typography.bodyMedium
            )
            if (preview == null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Could not read this script.",
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        preview.hasDanger ->
                            "${preview.flashingCount} flashing, " +
                                "${preview.destructiveCount} " +
                                "destructive line(s) highlighted. " +
                                "Stops on first error."
                        else ->
                            "No flashing/destructive lines found. " +
                                "Stops on first error."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (preview.hasDanger) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(Modifier.height(10.dp))
                // Command preview, dangerous lines highlighted.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Color.Black.copy(alpha = 0.85f),
                            RoundedCornerShape(12.dp)
                        )
                        .padding(10.dp)
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    preview.lines.forEach { line ->
                        Text(
                            "${line.number}  ${line.text}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = when (line.kind) {
                                ScriptRunner.LineKind.FLASHING,
                                ScriptRunner.LineKind.DESTRUCTIVE ->
                                    Color(0xFFFF8A80)
                                ScriptRunner.LineKind.COMMENT ->
                                    Color(0xFF9E9E9E)
                                ScriptRunner.LineKind.NORMAL ->
                                    Color(0xFFE0E0E0)
                            }
                        )
                    }
                }
            }
            if (log.isNotEmpty() || running || exitCode != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Terminal",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Color.Black,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(10.dp)
                        .heightIn(max = 260.dp)
                        .verticalScroll(logScroll)
                ) {
                    log.forEach {
                        Text(
                            it,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFFB9F6CA)
                        )
                    }
                    if (running) {
                        Text(
                            "running…",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFFFFF59D)
                        )
                    }
                }
                logFile?.let { lf ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Log: ${lf.absolutePath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
                exitCode?.let { code ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when {
                            stopped -> "Stopped by you."
                            code == 0 ->
                                "Finished, exit code 0."
                            else ->
                                "Stopped on error, exit code $code."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (code == 0 && !stopped) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (running) {
                    PillButton(
                        label = "Stop script",
                        filled = true,
                        destructive = true,
                        onClick = {
                            stopped = true
                            processRef.get()?.destroyForcibly()
                        }
                    )
                } else {
                    PillButton(
                        label = if (preview?.hasDanger == true) {
                            "Run script — flash"
                        } else {
                            "Run script"
                        },
                        filled = true,
                        destructive = preview?.hasDanger == true,
                        enabled = preview != null,
                        onClick = { runScript() }
                    )
                    if (logFile != null) {
                        PillButton(
                            label = "Open folder",
                            onClick = {
                                logFile?.parentFile?.let { dir ->
                                    com.hizvoice.filemanger.heavy
                                        .KitchenOutputs
                                        .openFolder(dir)
                                }
                                onDismiss()
                            }
                        )
                    }
                    PillButton(label = "View", onClick = onView)
                    PillButton(label = "Edit", onClick = onEdit)
                    PillButton(label = "Close", onClick = onDismiss)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
