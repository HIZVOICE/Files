package com.hizvoice.filemanger.ui.clean

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.AutoAwesome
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
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import java.io.File

/**
 * Clean tab (V1.0): storage summary + four tools.
 * Junk scan, Duplicates and Trash are real (CleanToolsScreens);
 * every removal goes to the Trash, never straight to permanent
 * delete. Group files remains an honest placeholder for a later
 * update — it will always preview before moving anything.
 */
private enum class CleanToolKind { SMART, JUNK, DUPLICATES, TRASH, GROUP }

private data class CleanTool(
    val kind: CleanToolKind,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

private val cleanTools = listOf(
    CleanTool(CleanToolKind.SMART, "Smart Cleaner", "Duplicates, big & watched files", Icons.Filled.AutoAwesome),
    CleanTool(CleanToolKind.JUNK, "Junk files", "Cache & temporary files", Icons.Filled.CleaningServices),
    CleanTool(CleanToolKind.DUPLICATES, "Duplicates", "Same file, many places", Icons.Filled.ContentCopy),
    CleanTool(CleanToolKind.TRASH, "Trash", "Deleted files, 30 days", Icons.Filled.RestoreFromTrash),
    CleanTool(CleanToolKind.GROUP, "Group files", "Tidy scattered files", Icons.Filled.Folder)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanScreen(
    onBarVisibilityChange: (Boolean) -> Unit = {},
    onOpenLocation: (File) -> Unit = {}
) {
    val context = LocalContext.current
    var openTool by remember { mutableStateOf<CleanToolKind?>(null) }
    var viewMode by remember { mutableStateOf(Settings.viewMode(context)) }
    val storage = remember {
        FileRepository.storageVolumes(context).firstOrNull()
    }
    val trashSize = remember(openTool) { TrashRepository.totalSize() }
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

    when (openTool) {
        CleanToolKind.SMART -> {
            BackHandler { openTool = null }
            SmartCleanerScreen(
                onBack = { openTool = null },
                onBarVisibilityChange = onBarVisibilityChange
            )
            return
        }
        CleanToolKind.JUNK -> {
            BackHandler { openTool = null }
            JunkScreen(
                onBack = { openTool = null },
                onBarVisibilityChange = onBarVisibilityChange,
                onOpenLocation = onOpenLocation
            )
            return
        }
        CleanToolKind.DUPLICATES -> {
            BackHandler { openTool = null }
            DuplicatesScreen(
                onBack = { openTool = null },
                onBarVisibilityChange = onBarVisibilityChange
            )
            return
        }
        CleanToolKind.TRASH -> {
            BackHandler { openTool = null }
            TrashScreen(
                onBack = { openTool = null },
                onBarVisibilityChange = onBarVisibilityChange
            )
            return
        }
        CleanToolKind.GROUP -> {
            BackHandler { openTool = null }
            GroupFilesScreen(
                onBack = { openTool = null },
                onBarVisibilityChange = onBarVisibilityChange
            )
            return
        }
        else -> { }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "Clean",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f)
            )
            ViewModeToggle(viewMode) { viewMode = it }
        }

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
        cleanTools.chunked(if (viewMode == ViewMode.GRID) 2 else 1).forEach { rowTools ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowTools.forEach { tool ->
                    CleanTile(
                        tool = tool,
                        subtitle = if (tool.kind == CleanToolKind.TRASH && trashSize > 0) {
                            "${FileEntry.formatSize(trashSize)} · 30 days"
                        } else tool.subtitle,
                        modifier = Modifier.weight(1f)
                    ) {
                        openTool = tool.kind
                    }
                }
                if (rowTools.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }
    }

}

@Composable
private fun CleanTile(
    tool: CleanTool,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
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
                subtitle,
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
