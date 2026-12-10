package com.hizvoice.filemanger.ui.share

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Share tab — universal sharing only.
 * NO Mi Drop / Xiaomi Share, NO FileDash — this is a universal app,
 * not limited to one OEM. See the locked plan.
 */
@Composable
fun ShareScreen() {
    var message by remember { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Share", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Universal sharing — works on any Android 11+ phone, any brand.",
            modifier = Modifier.padding(vertical = 8.dp)
        )

        ShareCard(
            title = "Quick Share",
            body = "Share files with nearby Android phones. TODO V1: wire to the system Quick Share / Nearby Share flow."
        ) { message = "Quick Share wiring is a V1 TODO." }

        ShareCard(
            title = "System share sheet",
            body = "Share with any app on the phone — Messages, email, Drive, and more."
        ) { message = "System share sheet wiring is a V1 TODO — use ACTION_SEND with FileProvider." }

        ShareCard(
            title = "FTP / web-share to PC",
            body = "Start a local FTP server and open the phone from a PC browser. No account, no cloud."
        ) { message = "FTP / web-share server is a V1 TODO." }

        message?.let { Text(it, modifier = Modifier.padding(top = 12.dp)) }
    }
}

@Composable
private fun ShareCard(title: String, body: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
            Button(onClick = onClick) { Text("Use $title") }
        }
    }
}
