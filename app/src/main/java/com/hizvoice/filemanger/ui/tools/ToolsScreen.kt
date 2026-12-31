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
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Build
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
import androidx.compose.ui.unit.dp

private data class ToolTile(
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val action: () -> Unit
)

/**
 * Dev tab (V1.4.1 as Tools, renamed Dev in V1.5.1): every power
 * tool as a grid tile with icon — previously buried in the
 * Browse ⋮ menu list. ⋮ now keeps only Sort / View / Settings.
 * Internal names (ToolsScreen, pin pref) are unchanged.
 */
@Composable
fun ToolsScreen(
    onOpenSystem: (String) -> Unit,
    onOpenNetwork: () -> Unit,
    onOpenDownload: () -> Unit,
    onBrowseRequest: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    // V1.5.0: App manager lives in Browse -> Categories -> APKs
    // (Installed apps tab), Bookmarks lives in Categories, and
    // remounting is automatic with root mode — none of the three
    // is a Dev tile any more. V1.5.1: the Root tile is gone too —
    // root browsing is the Root bottom tab (shown while root
    // mode is on), so onBrowseRequest/onOpenSettings are kept
    // only as wired-but-unused callbacks.
    val tiles = listOf(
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
        ToolTile("Download", "Extractor, torrent, downloads", Icons.Filled.Download) {
            onOpenDownload()
        },
        ToolTile("Network", "SMB, SFTP, WebDAV, share", Icons.Filled.Wifi) {
            onOpenNetwork()
        },
        // V1.5.43: FTP / WiFi share tile removed from Dev
        // (Hizvoice) — both still live inside Network.
        ToolTile("Kitchen", "Unpack / repack ROM images", Icons.Filled.Build) {
            onOpenSystem("kitchen")
        }
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Text(
                "Dev",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2), // V1.4.3: Dev tiles always grid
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
