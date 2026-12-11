package com.hizvoice.filemanger.ui.rom

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.rom.PayloadBin
import com.hizvoice.filemanger.rom.PayloadInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * payload.bin reader screen (V1.0): header facts + partition list
 * (name, size, SHA-256 prefix). Extraction is not in V1.0 — applying
 * payload operations needs brotli/xz decoding and, for delta
 * payloads, the source partitions; the screen says so plainly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PayloadScreen(file: File, onBack: () -> Unit) {
    val info by produceState<PayloadInfo?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) { PayloadBin.parse(file) }
    }
    val loaded = info

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            item {
                when {
                    loaded == null -> {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "Reading payload manifest…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    else -> {
                        Text("OTA payload", style = MaterialTheme.typography.headlineSmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Format version: ${loaded.formatVersion}")
                                Text("Type: ${if (loaded.isDelta) "Delta (needs source partitions)" else "Full payload"}")
                                Text("Block size: ${loaded.blockSize}")
                                Text("Manifest size: ${FileEntry.formatSize(loaded.manifestSize)}")
                                Text("Partitions: ${loaded.partitions.size}")
                                Text("Total partition size: ${FileEntry.formatSize(loaded.totalPartitionBytes)}")
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "Partition extraction is not in V1.0 — it needs brotli/xz " +
                                "operation decoding (and source partitions for deltas). " +
                                "This screen verifies the payload and lists what it carries.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Partitions", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
            if (loaded != null) {
                items(loaded.partitions) { partition ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(partition.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                FileEntry.formatSize(partition.sizeBytes),
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (partition.hashHex.isNotEmpty()) {
                                Text(
                                    "SHA-256: ${partition.hashHex.take(16)}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
