package com.hizvoice.filemanger.ui.heavy

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import com.hizvoice.filemanger.data.FileEntry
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
 * Flash to partition is not offered here; flashing runs
 * through the V1.5.46 .sh runner with full preview.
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
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            // Header row (design reference: Files by Google /
            // MiXplorer / HyperOS sheets) in Files' own style:
            // icon tile + name + size, actions grouped below,
            // thumb-zone bottom sheet, compact.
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
                            describe,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        maxLines = 3
                    )
                }
            }
            val convertActions = actions.filter {
                it == KitchenActions.Action.SPARSE_TO_RAW ||
                    it == KitchenActions.Action.RAW_TO_SPARSE
            }
            val mainActions = actions - convertActions.toSet()
            fun runAction(action: KitchenActions.Action) {
                // V1.5.46: outputs under FilesKitchen/ in
                // internal storage, never Download root.
                val storage =
                    Environment.getExternalStorageDirectory()
                message = "${action.label} running in background…"
                BackgroundTasks.start(
                    context,
                    "Kitchen ${action.label} ${file.name}",
                    key = "kitchen-menu-${file.name}-" + action.name
                ) { handle ->
                    val summary = KitchenActions.run(
                        action, file, storage,
                        isCancelled = { handle.isCancelled() }
                    ) { detail, done, total ->
                        handle.progress(detail, done, total)
                    }
                    message = summary
                    summary
                }
            }
            if (mainActions.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "Kitchen",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    mainActions.forEach { action ->
                        PillButton(
                            label = action.label,
                            filled = action ==
                                KitchenActions.Action
                                    .DISABLE_VERIFICATION ||
                                action ==
                                KitchenActions.Action.REPACK_SIGN,
                            onClick = { runAction(action) }
                        )
                    }
                }
            }
            if (convertActions.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    "Convert",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    convertActions.forEach { action ->
                        PillButton(
                            label = action.label,
                            onClick = { runAction(action) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            PillButton(
                label = "Close",
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss
            )
            message?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
                // Output/Project path -> Open folder action.
                val outPath = it.lineSequence()
                    .firstOrNull { line ->
                        line.startsWith("Output: ") ||
                            line.startsWith("Project: ")
                    }?.substringAfter(": ")?.trim()
                if (outPath != null) {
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
                            onDismiss()
                        }
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
