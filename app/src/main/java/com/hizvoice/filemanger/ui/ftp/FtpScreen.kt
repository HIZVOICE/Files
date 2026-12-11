package com.hizvoice.filemanger.ui.ftp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.share.FtpServer
import kotlinx.coroutines.delay

/**
 * FTP screen (V0.1.4) — opened from the FTP chip in Categories.
 * FTP moved out of the per-file Share sheet: one server serving the
 * internal storage root (read-only) for PC access on the same Wi-Fi.
 *
 * Limitation (stated in the UI): the server runs in-process without a
 * foreground service, so keep Files open while transferring.
 * TODO V1: foreground service + notification.
 */
@Composable
fun FtpScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var running by remember { mutableStateOf(FtpServer.isRunning) }
    var clientConnected by remember { mutableStateOf(FtpServer.clientConnected) }
    var address by remember {
        mutableStateOf(
            if (FtpServer.isRunning) {
                FtpServer.localIpAddress()?.let { "ftp://$it:${FtpServer.PORT}" }
            } else null
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    fun startServer() {
        val ip = FtpServer.start(FileRepository.internalStorageRoot())
        if (ip != null) {
            address = "ftp://$ip:${FtpServer.PORT}"
            running = true
            error = null
        } else {
            error = "No Wi-Fi address found — connect to Wi-Fi and try again."
        }
    }

    // V0.1.6: notifications are requested contextually here (FTP start),
    // not on a welcome screen. Denied permission does not block the
    // server — it just runs without notifications.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startServer() }

    // Refresh the status line while the screen is open.
    LaunchedEffect(Unit) {
        while (true) {
            running = FtpServer.isRunning
            clientConnected = FtpServer.clientConnected
            if (running && address == null) {
                address = FtpServer.localIpAddress()?.let { "ftp://$it:${FtpServer.PORT}" }
            }
            delay(1000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("FTP share", style = MaterialTheme.typography.headlineSmall)
        }

        Spacer(modifier = Modifier.height(16.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Wifi,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(
                            if (running) "Server running" else "Server stopped",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            when {
                                running && clientConnected -> "A PC is connected"
                                running -> "Waiting for a PC to connect"
                                else -> "Read-only access to internal storage"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (running && address != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(address!!, style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Open this address in a PC file manager or FTP client on the same Wi-Fi. " +
                            "No account needed. Files can be downloaded, not changed.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                error?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (running) {
                    OutlinedButton(onClick = {
                        FtpServer.stop()
                        running = false
                        clientConnected = false
                        address = null
                    }) { Text("Stop server") }
                } else {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !Permissions.hasNotifications(context)
                        ) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startServer()
                        }
                    }) { Text("Start server") }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            "Keep Files open while transferring — the server runs inside the app, " +
                "so Android may stop it if Files is closed or pushed out of memory. " +
                "Leaving this screen does not stop the server; tap Stop server when done.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
