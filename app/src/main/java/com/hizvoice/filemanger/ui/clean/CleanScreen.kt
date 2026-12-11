package com.hizvoice.filemanger.ui.clean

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileRepository

/**
 * Clean tab.
 * Storage summary is real (shared StatFs helper in FileRepository).
 * The four tools are placeholders for now — taps explain that honestly
 * and never delete anything yet.
 * TODO V1: real junk scan, hash-based duplicates, 30-day Recycle Bin,
 * auto-grouping with preview.
 */
private data class CleanTool(
    val title: String,
    val subtitle: String,
    val detail: String,
    val actionLabel: String,
    val resultMessage: String,
    val icon: ImageVector
)

private val cleanTools = listOf(
    CleanTool(
        title = "Junk files",
        subtitle = "Cache & temporary files",
        detail = "Finds cache, temporary files and logs you can safely remove to free up space.",
        actionLabel = "Scan junk",
        resultMessage = "Junk scanning is coming in a later update — nothing is deleted yet.",
        icon = Icons.Filled.CleaningServices
    ),
    CleanTool(
        title = "Duplicates",
        subtitle = "Same file, many places",
        detail = "Finds identical copies of the same file so you can keep one and remove the rest.",
        actionLabel = "Find duplicates",
        resultMessage = "The duplicate finder is coming in a later update.",
        icon = Icons.Filled.ContentCopy
    ),
    CleanTool(
        title = "Recycle Bin",
        subtitle = "Deleted files, 30 days",
        detail = "Deleted files stay here for 30 days and can be restored to their original folder.",
        actionLabel = "Open Recycle Bin",
        resultMessage = "The Recycle Bin is coming in a later update.",
        icon = Icons.Filled.RestoreFromTrash
    ),
    CleanTool(
        title = "Group files",
        subtitle = "Tidy scattered files",
        detail = "Moves music into Music, videos into Video, and documents into their folders — always with a preview first.",
        actionLabel = "Group files",
        resultMessage = "Auto-grouping is coming in a later update — it will always show a preview first.",
        icon = Icons.Filled.Folder
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanScreen(onBarVisibilityChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<CleanTool?>(null) }
    val storage = remember {
        FileRepository.storageVolumes(context).firstOrNull()
    }
    val scrollState = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(scrollState) {
        var last = 0
        androidx.compose.runtime.snapshotFlow { scrollState.value }.collect { value ->
            when {
                value == 0 -> onBarVisibilityChange(true)
                value > last -> onBarVisibilityChange(false)
                value < last -> onBarVisibilityChange(true)
            }
            last = value
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Clean", style = MaterialTheme.typography.headlineMedium)

        Spacer(Modifier.height(12.dp))

        // Slim storage summary — same shared helper/formatter as Browse.
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        storage?.label ?: "Internal storage",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        storage?.usedText ?: "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { storage?.usedFraction ?: 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    storage?.freeText ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Compact 2-column tile grid — all four tools in about half the screen.
        cleanTools.chunked(2).forEach { rowTools ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowTools.forEach { tool ->
                    CleanTile(
                        tool = tool,
                        modifier = Modifier.weight(1f)
                    ) { selected = tool }
                }
                if (rowTools.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }

        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }

    selected?.let { tool ->
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ToolIcon(tool.icon)
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(tool.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            tool.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(tool.detail, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        message = tool.resultMessage
                        selected = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tool.actionLabel) }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun CleanTile(tool: CleanTool, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier
            .height(118.dp)
            .clickable { onClick() },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            ToolIcon(tool.icon)
            Spacer(Modifier.height(10.dp))
            Text(
                tool.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToolIcon(icon: ImageVector) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(40.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
