package com.hizvoice.filemanger.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * V1.5.15 delete/trash/restore progress (Hizvoice: files "just
 * gone without any information on user screen"). One shared
 * state + dialog for every delete-class surface: Browse and
 * Recent move-to-trash, Trash restore / delete-forever / empty,
 * Clean tools move-to-trash.
 *
 * Display rule: a small instant operation never flashes a
 * dialog (the caller's completion snackbar/message is its
 * feedback, with Undo where applicable); many items, a large
 * total size, or anything still running after a short grace
 * period shows the progress dialog with count, current file
 * and bytes. Failures are never silent: they stay in the
 * dialog as a named list until the user closes it.
 */
object OperationProgressRules {
    const val MANY_ITEMS = 4
    const val LARGE_BYTES = 5L * 1024 * 1024
    const val GRACE_MS = 350L

    fun showImmediately(totalItems: Int, totalBytes: Long): Boolean =
        totalItems >= MANY_ITEMS || totalBytes >= LARGE_BYTES

    fun shouldShow(
        totalItems: Int,
        totalBytes: Long,
        elapsedMs: Long
    ): Boolean = showImmediately(totalItems, totalBytes) ||
        elapsedMs >= GRACE_MS

    /** 0..1 by bytes when sizes are known, else by item count. */
    fun fraction(
        doneItems: Int,
        totalItems: Int,
        doneBytes: Long,
        totalBytes: Long
    ): Float = when {
        totalBytes > 0L ->
            (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
        totalItems > 0 ->
            (doneItems.toFloat() / totalItems).coerceIn(0f, 1f)
        else -> 0f
    }
}

/** Progress callback shape shared with TrashRepository. */
typealias OperationReport = (
    currentName: String,
    doneItems: Int,
    totalItems: Int,
    doneBytes: Long,
    totalBytes: Long
) -> Unit

class OperationProgressState {
    data class Snapshot(
        val title: String,
        val currentName: String = "",
        val doneItems: Int = 0,
        val totalItems: Int = 0,
        val doneBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val running: Boolean = true,
        val failures: List<String> = emptyList()
    )

    var snapshot by mutableStateOf<Snapshot?>(null)
        private set
    var dialogVisible by mutableStateOf(false)
        private set

    /**
     * Run [block] (IO work; call it with withContext inside if
     * needed) while reporting progress. [report] may be called
     * from a background thread. Returns the block's result.
     * Call [finish] afterwards with any failure names: empty
     * failures clear the dialog (caller shows its completion
     * message/Undo), non-empty keep it open listing them.
     */
    suspend fun <T> run(
        title: String,
        totalItems: Int,
        totalBytes: Long = 0L,
        block: suspend (OperationReport) -> T
    ): T = coroutineScope {
        snapshot = Snapshot(
            title = title,
            totalItems = totalItems,
            totalBytes = totalBytes
        )
        dialogVisible = OperationProgressRules
            .showImmediately(totalItems, totalBytes)
        val grace = launch {
            delay(OperationProgressRules.GRACE_MS)
            if (snapshot?.running == true) dialogVisible = true
        }
        try {
            block { name, done, total, doneBytes, totalB ->
                snapshot = Snapshot(
                    title = title,
                    currentName = name,
                    doneItems = done,
                    totalItems = total,
                    doneBytes = doneBytes,
                    totalBytes = totalB,
                    running = true
                )
            }
        } finally {
            grace.cancel()
        }
    }

    fun finish(failures: List<String>) {
        val current = snapshot ?: return
        if (failures.isEmpty()) {
            snapshot = null
            dialogVisible = false
        } else {
            snapshot = current.copy(
                running = false,
                failures = failures,
                doneItems = current.totalItems
            )
            dialogVisible = true
        }
    }

    fun dismiss() {
        snapshot = null
        dialogVisible = false
    }
}

@Composable
fun rememberOperationProgress(): OperationProgressState =
    remember { OperationProgressState() }

@Composable
fun OperationProgressDialog(state: OperationProgressState) {
    val snapshot = state.snapshot ?: return
    if (!state.dialogVisible) return
    AlertDialog(
        // While running there is no safe cancel (a half-moved
        // batch must finish); failures wait for an explicit OK.
        onDismissRequest = { if (!snapshot.running) state.dismiss() },
        title = { Text(snapshot.title) },
        text = {
            Column {
                if (snapshot.running) {
                    if (snapshot.currentName.isNotBlank()) {
                        Text(
                            snapshot.currentName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    LinearProgressIndicator(
                        progress = {
                            OperationProgressRules.fraction(
                                snapshot.doneItems,
                                snapshot.totalItems,
                                snapshot.doneBytes,
                                snapshot.totalBytes
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        buildString {
                            append(
                                "${snapshot.doneItems} of " +
                                    "${snapshot.totalItems} item(s)"
                            )
                            if (snapshot.totalBytes > 0L) {
                                append(
                                    " · " +
                                        FileEntry.formatSize(
                                            snapshot.doneBytes
                                        ) + " of " +
                                        FileEntry.formatSize(
                                            snapshot.totalBytes
                                        )
                                )
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "${snapshot.failures.size} item(s) could not " +
                            "be processed:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        snapshot.failures.forEach { name ->
                            Text(
                                "• $name",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!snapshot.running) {
                TextButton(onClick = { state.dismiss() }) {
                    Text("OK")
                }
            }
        }
    )
}
