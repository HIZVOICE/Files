package com.hizvoice.filemanger.ui.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hizvoice.filemanger.share.FtpServer
import java.io.File
import java.util.Locale

/**
 * Per-file Share (V0.1.1) — replaces the old Share tab.
 *
 * Tapping Share on a file/folder opens this sheet:
 * - "Share via apps": system ACTION_SEND chooser. Quick Share appears
 *   automatically in the system sheet when the phone supports it —
 *   nothing Quick-Share-specific is hardcoded here.
 * - "FTP share": read-only FTP server (see FtpServer) for PC access.
 * - "Copy path": clipboard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    files: List<File>,
    onDismiss: () -> Unit,
    onInfo: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState()
    var ftpAddress by remember { mutableStateOf<String?>(null) }
    var ftpError by remember { mutableStateOf<String?>(null) }

    // Dismissing the sheet stops the FTP server.
    DisposableEffect(Unit) {
        onDispose { FtpServer.stop() }
    }

    val onlyFolders = files.isNotEmpty() && files.all { it.isDirectory }
    val title = when {
        files.size == 1 -> files.first().name
        files.size > 1 -> "${files.size} items"
        else -> "Share"
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                if (files.size == 1) files.first().absolutePath else "Share ${files.size} selected items",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            ListItem(
                headlineContent = { Text("Share via apps") },
                supportingContent = {
                    Text(
                        if (onlyFolders) "Folders can't go through apps — use FTP share"
                        else "Messages, email, Drive, Quick Share if available…"
                    )
                },
                leadingContent = { Icon(Icons.Filled.Share, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )
            if (!onlyFolders) {
                TextButton(onClick = {
                    shareViaApps(context, files) { onInfo(it) }
                    onDismiss()
                }) { Text("Open share sheet") }
            }

            ListItem(
                headlineContent = { Text("FTP share to PC") },
                supportingContent = {
                    Text(
                        when {
                            ftpAddress != null -> "Serving ${ftpRootFor(files).absolutePath}"
                            ftpError != null -> ftpError!!
                            else -> "Read-only FTP on your Wi-Fi — no account, no cloud"
                        }
                    )
                },
                leadingContent = { Icon(Icons.Filled.Wifi, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )
            if (ftpAddress == null) {
                TextButton(onClick = {
                    val ip = FtpServer.start(ftpRootFor(files))
                    if (ip != null) {
                        ftpAddress = "ftp://$ip:${FtpServer.PORT}"
                        ftpError = null
                    } else {
                        ftpError = "No Wi-Fi address found — connect to Wi-Fi and try again."
                    }
                }) { Text("Start FTP server") }
            } else {
                Text(
                    ftpAddress!!,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                Text(
                    "Open this address in a PC file manager or FTP client on the same Wi-Fi. " +
                        "Keep Files open while transferring — closing this sheet stops the server.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = {
                    FtpServer.stop()
                    ftpAddress = null
                }) { Text("Stop FTP server") }
            }

            ListItem(
                headlineContent = { Text("Copy path") },
                supportingContent = { Text("Copy the full path to the clipboard") },
                leadingContent = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val text = files.joinToString("\n") { it.absolutePath }
                clipboard?.setPrimaryClip(ClipData.newPlainText("path", text))
                Toast.makeText(context, "Path copied", Toast.LENGTH_SHORT).show()
                onDismiss()
            }) { Text("Copy") }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun ftpRootFor(files: List<File>): File {
    val first = files.firstOrNull() ?: return File("/")
    return if (files.size == 1 && first.isDirectory) first
    else first.parentFile ?: first
}

private fun shareViaApps(context: Context, files: List<File>, onInfo: (String) -> Unit) {
    val shareable = files.filter { it.isFile }
    if (shareable.isEmpty()) {
        onInfo("Nothing shareable selected — folders go through FTP share.")
        return
    }
    val uris = ArrayList<Uri>()
    try {
        shareable.forEach { file ->
            uris += FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    } catch (e: IllegalArgumentException) {
        onInfo("Could not share: ${e.message}")
        return
    }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeOf(shareable.first())
            putExtra(Intent.EXTRA_STREAM, uris.first())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    context.startActivity(Intent.createChooser(intent, "Share via"))
}

private fun mimeTypeOf(file: File): String {
    val ext = file.extension.lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
}
