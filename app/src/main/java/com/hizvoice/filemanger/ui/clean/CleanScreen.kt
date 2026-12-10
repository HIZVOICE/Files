package com.hizvoice.filemanger.ui.clean

import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry

/**
 * Clean tab — V1 starter screen.
 * Storage bar is real (StatFs). Junk / duplicates / recycle bin are
 * placeholders with clear TODOs — do NOT claim they clean yet.
 */
@Composable
fun CleanScreen() {
    var message by remember { mutableStateOf<String?>(null) }
    val stat = remember { StatFs(Environment.getExternalStorageDirectory().path) }
    val total = stat.totalBytes
    val free = stat.availableBytes
    val used = total - free
    val usedFraction = if (total > 0) used.toFloat() / total else 0f

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Clean", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Storage: ${FileEntry.formatSize(used)} used of ${FileEntry.formatSize(total)}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        LinearProgressIndicator(
            progress = { usedFraction },
            modifier = Modifier.fillMaxWidth()
        )

        CleanerCard(
            title = "Junk files",
            body = "Cache and temporary files. TODO V1: real junk scan (cache, temp, logs).",
            button = "Scan junk"
        ) { message = "Junk scan is a V1 TODO — no files are deleted yet." }

        CleanerCard(
            title = "Duplicates",
            body = "Same file in more than one place. TODO V1: hash-based duplicate finder.",
            button = "Find duplicates"
        ) { message = "Duplicate finder is a V1 TODO." }

        CleanerCard(
            title = "Recycle Bin — 30 days",
            body = "Deleted files stay here for 30 days, then are removed. TODO V1: real bin that restores to the original folder.",
            button = "Open Recycle Bin"
        ) { message = "Recycle Bin is a V1 TODO." }

        CleanerCard(
            title = "Group scattered files",
            body = "All music into Music, video into Video, documents and text into their folders. TODO V1: preview the grouping before moving anything.",
            button = "Group files"
        ) { message = "Auto-grouping is a V1 TODO — it will always show a preview first." }

        message?.let { Text(it, modifier = Modifier.padding(top = 12.dp)) }
    }
}

@Composable
private fun CleanerCard(title: String, body: String, button: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
            Button(onClick = onClick) { Text(button) }
        }
    }
}
