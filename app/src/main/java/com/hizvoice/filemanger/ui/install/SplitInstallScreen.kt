package com.hizvoice.filemanger.ui.install

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.install.InstallEvent
import com.hizvoice.filemanger.install.InstallEvents
import com.hizvoice.filemanger.install.SplitInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Split-APK install screen (V1.0): runs SplitInstaller for an
 * .xapk/.apks/.apkm bundle and shows live progress + result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitInstallScreen(file: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val event by InstallEvents.events.collectAsState()

    LaunchedEffect(file) {
        InstallEvents.reset()
        withContext(Dispatchers.IO) { SplitInstaller.install(context, file) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Install", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            Text(file.name, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(16.dp))
            when (val current = event) {
                is InstallEvent.Idle -> {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Preparing…")
                }
                is InstallEvent.Working -> {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(current.message)
                }
                is InstallEvent.Success -> {
                    Text(
                        current.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onBack) { Text("Done") }
                }
                is InstallEvent.Failure -> {
                    Text(
                        current.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onBack) { Text("Back") }
                }
            }
        }
    }
}
