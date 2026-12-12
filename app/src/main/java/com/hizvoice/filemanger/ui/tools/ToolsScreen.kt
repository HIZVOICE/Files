package com.hizvoice.filemanger.ui.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.ui.components.ViewModeToggle

private data class ToolTile(
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val action: () -> Unit
)

/**
 * Tools tab (V1.4.1): every power tool as a grid tile with icon —
 * previously buried in the Browse ⋮ menu list. ⋮ now keeps only
 * Sort / View / Settings.
 */
@Composable
fun ToolsScreen(
    onOpenSystem: (String) -> Unit,
    onOpenNetwork: () -> Unit,
    onBrowseRequest: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val rootEnabled = Settings.rootEnabled(context)
    val bookmarkCount = Settings.bookmarks(context).size
    var viewMode by remember { mutableStateOf(Settings.viewMode(context)) }

    val tiles = listOf(
        ToolTile("App manager", "Backup, disable, clear", Icons.Filled.Apps) {
            onOpenSystem("apps")
        },
        ToolTile("Dual pane", "Two folders, copy between", Icons.Filled.Dashboard) {
            onOpenSystem("dual")
        },
        ToolTile("Terminal", "Shell + root shell", Icons.Filled.Terminal) {
            onOpenSystem("terminal")
        },
        ToolTile("Scripts", "Run your shell scripts", Icons.Filled.Code) {
            onOpenSystem("scripts")
        },
        ToolTile("Module creator", "Magisk/KernelSU module zip", Icons.Filled.Extension) {
            onOpenSystem("module")
        },
        ToolTile("Network", "SMB, SFTP, WebDAV, downloads", Icons.Filled.Wifi) {
            onOpenNetwork()
        },
        ToolTile("FTP / WiFi share", "Share over local network", Icons.Filled.FolderShared) {
            onOpenNetwork()
        },
        ToolTile(
            "Bookmarks",
            if (bookmarkCount == 1) "1 pinned item" else "$bookmarkCount pinned items",
            Icons.Filled.Bookmark
        ) { onBrowseRequest("bookmarks") },
        ToolTile(
            "Root",
            if (rootEnabled) "Browse / as root" else "Off — enable in Settings",
            Icons.Filled.AdminPanelSettings
        ) {
            if (rootEnabled) onBrowseRequest("root") else onOpenSettings()
        },
        ToolTile(
            "Remount partitions",
            if (rootEnabled) "Remount RW (root)" else "Needs root mode",
            Icons.Filled.Settings
        ) {
            if (rootEnabled) onBrowseRequest("remount") else onOpenSettings()
        }
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Text(
                "Tools",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            ViewModeToggle(viewMode) { viewMode = it }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (viewMode == ViewMode.GRID) 2 else 1),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(tiles) { tile ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { tile.action() }
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(
                            tile.icon,
                            contentDescription = tile.label,
                            modifier = Modifier.size(28.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            tile.label,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                        Text(
                            tile.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
