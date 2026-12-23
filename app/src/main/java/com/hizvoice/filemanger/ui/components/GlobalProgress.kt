package com.hizvoice.filemanger.ui.components

import com.hizvoice.filemanger.ui.theme.glassEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.download.DownloadState
import com.hizvoice.filemanger.download.FilesDownloads
import java.util.concurrent.atomic.AtomicLong

/**
 * V1.5.20 global progress circle (Hizvoice): every long
 * action — move/copy/delete/restore/extract/zip/Vault
 * send/download — shows as a small bottom-corner circle
 * with % and a filling ring. The screen stays fully usable
 * while work runs; no blocking progress dialogs. Multiple
 * jobs count on the circle; tapping expands the job list
 * with per-job cancel where the engine supports it.
 *
 * Sources: [BackgroundTasks] (paste/extract/zip/checksum/
 * payload/…) plus this registry for operations that report
 * through OperationProgressState (delete/restore/Vault).
 */
object GlobalProgress {
    data class Job(
        val id: Long,
        val title: String,
        val detail: String = "",
        val fraction: Float? = null,
        val failures: List<String> = emptyList(),
        val onCancel: (() -> Unit)? = null
    )

    val jobs = mutableStateMapOf<Long, Job>()
    private val nextId = AtomicLong(1)

    fun start(title: String, onCancel: (() -> Unit)? = null): Long {
        val id = nextId.getAndIncrement()
        jobs[id] = Job(id, title, onCancel = onCancel)
        return id
    }

    fun update(
        id: Long,
        detail: String,
        fraction: Float?
    ) {
        jobs[id]?.let {
            jobs[id] = it.copy(
                detail = detail,
                fraction = fraction?.coerceIn(0f, 1f)
            )
        }
    }

    fun finish(id: Long, failures: List<String> = emptyList()) {
        if (failures.isEmpty()) {
            jobs.remove(id)
        } else {
            // V1.5.22: failed jobs auto-expire, never stick forever.
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed({ jobs.remove(id) }, 60_000)
            jobs[id]?.let {
                jobs[id] = it.copy(
                    fraction = 1f,
                    detail = "${failures.size} item(s) failed",
                    failures = failures,
                    onCancel = null
                )
            }
        }
    }

    fun dismiss(id: Long) {
        jobs.remove(id)
    }
}

@Composable
fun GlobalProgressCircle(modifier: Modifier = Modifier) {
    // Downloads live outside snapshot state: poll while
    // composed so the circle tracks them too.
    var tick by androidx.compose.runtime.remember {
        mutableStateOf(0)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(700)
            tick++
        }
    }
    val downloadJobs = if (tick >= 0) {
        try {
            FilesDownloads.items().filter {
                it.state == DownloadState.RUNNING ||
                    it.state == DownloadState.QUEUED
            }
        } catch (_: Exception) { emptyList() }
    } else emptyList()
    val taskJobs = BackgroundTasks.tasks.values
        .filter { it.status == TaskStatus.RUNNING }
        .sortedBy { it.id }
    val localJobs = GlobalProgress.jobs.values.sortedBy { it.id }
    val total = taskJobs.size + localJobs.size + downloadJobs.size
    if (total == 0) return
    var expanded by androidx.compose.runtime.remember {
        mutableStateOf(false)
    }
    val fractions = taskJobs.mapNotNull {
        if (it.totalBytes > 0) {
            (it.doneBytes.toFloat() / it.totalBytes).coerceIn(0f, 1f)
        } else null
    } + localJobs.mapNotNull { it.fraction } +
        downloadJobs.mapNotNull {
            if (it.totalBytes > 0) {
                (it.doneBytes.toFloat() / it.totalBytes)
                    .coerceIn(0f, 1f)
            } else null
        }
    val overall = if (fractions.isEmpty()) null
        else fractions.average().toFloat()
    Box(modifier.fillMaxSize()) {
        if (expanded) {
            Card(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 96.dp)
                    .fillMaxWidth(0.86f)
            ) {
                Column(
                    Modifier.padding(12.dp)
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Working — $total job(s)",
                        style = MaterialTheme.typography.titleSmall
                    )
                    taskJobs.forEach { task ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    task.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    task.detail.ifBlank { "Working…" } +
                                        if (task.totalBytes > 0) {
                                            " • ${task.percent}%"
                                        } else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            PillButton(
                                "Cancel",
                                destructive = true,
                                onClick = {
                                    BackgroundTasks.cancel(task.id)
                                }
                            )
                        }
                    }
                    downloadJobs.forEach { dl ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Download ${dl.fileName}",
                                    style = MaterialTheme.typography
                                        .bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    if (dl.totalBytes > 0) {
                                        "${(dl.doneBytes * 100 / dl.totalBytes)}%"
                                    } else "Downloading…",
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                )
                            }
                            PillButton(
                                "Cancel",
                                destructive = true,
                                onClick = {
                                    try {
                                        FilesDownloads.cancel(dl.id)
                                    } catch (_: Exception) { }
                                }
                            )
                        }
                    }
                    localJobs.forEach { job ->
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        job.title,
                                        style = MaterialTheme.typography
                                            .bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        job.detail.ifBlank { "Working…" } +
                                            (job.fraction?.let {
                                                " • ${(it * 100).toInt()}%"
                                            } ?: ""),
                                        style = MaterialTheme.typography
                                            .bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val cancel = job.onCancel
                                if (cancel != null) {
                                    PillButton(
                                        "Cancel",
                                        destructive = true,
                                        onClick = cancel
                                    )
                                } else if (job.failures.isNotEmpty()) {
                                    PillButton(
                                        "OK",
                                        filled = true,
                                        onClick = {
                                            GlobalProgress.dismiss(job.id)
                                        }
                                    )
                                }
                            }
                            job.failures.forEach { name ->
                                Text(
                                    "• $name",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    PillButton(
                        "Close",
                        filled = true,
                        onClick = { expanded = false }
                    )
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 84.dp)
                .size(56.dp)
                .clip(CircleShape)
                .glassEdge(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { expanded = !expanded },
            contentAlignment = Alignment.Center
        ) {
            if (overall != null) {
                CircularProgressIndicator(
                    progress = { overall },
                    modifier = Modifier.size(52.dp),
                    strokeWidth = 4.dp
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(52.dp),
                    strokeWidth = 4.dp
                )
            }
            Text(
                when {
                    total > 1 -> "$total"
                    overall != null -> "${(overall * 100).toInt()}%"
                    else -> "…"
                },
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
