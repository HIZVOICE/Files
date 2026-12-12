package com.hizvoice.filemanger.tasks

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.ui.components.PillButton

/**
 * Contextual POST_NOTIFICATIONS gate for background tasks — same
 * pattern as FtpScreen / NetworkScreen: when a long operation is
 * about to start (so its progress/completion notifications can
 * show), ask once if needed, then run the action either way.
 * Denied permission never blocks the work or Hide; Android just
 * drops the notifications.
 *
 * Usage: val withNotifications = rememberNotificationGate()
 *        withNotifications { startTheTask() }
 */
@Composable
fun rememberNotificationGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        val action = pending.value
        pending.value = null
        action?.invoke()
    }
    return remember(context) {
        { action: () -> Unit ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !Permissions.hasNotifications(context)
            ) {
                // One prompt at a time: a second start tap while the
                // system dialog is up is ignored, the first runs
                // when the prompt is answered.
                if (pending.value == null) {
                    pending.value = action
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                action()
            }
        }
    }
}

/**
 * Shared modal progress dialog for a background task: word pills
 * Hide (dialog goes away, work continues with notification
 * progress — the app is fully usable) and Cancel (cooperative
 * cancel via [BackgroundTasks.cancel]).
 */
@Composable
fun TaskProgressDialog(
    state: BackgroundTaskState,
    onHide: () -> Unit,
    onCancel: () -> Unit,
    cancellable: Boolean = true
) {
    AlertDialog(
        onDismissRequest = { },
        title = { Text(state.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { TaskProgressContent(state) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(label = "Hide", onClick = onHide, filled = true)
                if (cancellable) {
                    PillButton(
                        label = "Cancel",
                        onClick = onCancel,
                        destructive = true
                    )
                }
            }
        }
    )
}

/** Progress bar + detail line, shared by dialog and inline rows. */
@Composable
fun TaskProgressContent(state: BackgroundTaskState) {
    Column {
        Text(
            state.detail.ifBlank { "Working…" },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (state.totalBytes > 0) {
            LinearProgressIndicator(
                progress = {
                    (state.doneBytes.toFloat() / state.totalBytes.toFloat())
                        .coerceIn(0f, 1f)
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "${FileEntry.formatSize(state.doneBytes)} of " +
                    FileEntry.formatSize(state.totalBytes) +
                    " • ${state.percent}%",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (state.doneBytes > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    FileEntry.formatSize(state.doneBytes),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

/**
 * Inline (non-modal) progress row for screens that show progress
 * in place (payload, storage analyzer, dual pane): same Hide /
 * Cancel word pills. Hide collapses the row; the notification
 * becomes the progress display.
 */
@Composable
fun TaskProgressRow(
    state: BackgroundTaskState,
    onHide: () -> Unit,
    onCancel: () -> Unit,
    cancellable: Boolean = true
) {
    Column {
        TaskProgressContent(state)
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(label = "Hide", onClick = onHide, filled = true)
            if (cancellable) {
                PillButton(
                    label = "Cancel",
                    onClick = onCancel,
                    destructive = true
                )
            }
        }
    }
}
