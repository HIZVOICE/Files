package com.hizvoice.filemanger.ui.heavy

import android.os.Environment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.heavy.KitchenActions
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.ui.components.PillButton
import java.io.File

/**
 * V1.5.45 context-menu Kitchen sheet: long-press / ⋮ ->
 * Kitchen on a ROM image offers the actions for its
 * magic-byte kind, in Files' own word-pill sheet. Actions
 * run directly on the selected file as background tasks
 * (progress circle + notification), result shown here.
 * Shared by Browse (incl. search/categories), Recent,
 * Bookmarks and Dual Pane via PillMenuOverlay +
 * ActionChipSheet, plus Browse selection Dev.
 *
 * Flash to partition is not offered: no fastboot route is
 * bundled, so it stays deferred rather than half-wired.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun KitchenActionSheet(
    file: File,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var message by remember(file.absolutePath) {
        mutableStateOf<String?>(null)
    }
    val actions = remember(file.absolutePath, file.length()) {
        KitchenActions.actionsFor(file)
    }
    val describe = remember(file.absolutePath, file.length()) {
        KitchenActions.describe(file)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = MaterialTheme.colorScheme
            .surfaceContainerHigh.copy(alpha = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text(
                "Kitchen — ${file.name}",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2
            )
            Spacer(Modifier.height(6.dp))
            Text(
                describe,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actions.forEach { action ->
                    PillButton(
                        label = action.label,
                        filled = action ==
                            KitchenActions.Action.DISABLE_VERIFICATION ||
                            action == KitchenActions.Action.REPACK_SIGN,
                        onClick = {
                            val download = File(
                                Environment
                                    .getExternalStorageDirectory(),
                                "Download"
                            ).apply { mkdirs() }
                            val kitchenRoot = File(
                                download, "FilesKitchen"
                            ).apply { mkdirs() }
                            message = "${action.label} running in " +
                                "background…"
                            BackgroundTasks.start(
                                context,
                                "Kitchen ${action.label} ${file.name}",
                                key = "kitchen-menu-${file.name}-" +
                                    action.name
                            ) { handle ->
                                val summary = KitchenActions.run(
                                    action, file, kitchenRoot, download,
                                    isCancelled = { handle.isCancelled() }
                                ) { detail, done, total ->
                                    handle.progress(detail, done, total)
                                }
                                message = summary
                                summary
                            }
                        }
                    )
                }
                PillButton(label = "Close", onClick = onDismiss)
            }
            message?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
