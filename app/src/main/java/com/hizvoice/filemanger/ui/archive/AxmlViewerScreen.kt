package com.hizvoice.filemanger.ui.archive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.archive.Axml
import com.hizvoice.filemanger.heavy.readBytesCapped
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Standalone Android binary XML viewer (V1.4.3, Task C): decodes
 * a binary .xml file (detected by magic in Browse openFile) to
 * text XML with the own Axml parser. Read-only; text is
 * selectable for copying.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AxmlViewerScreen(file: File, onBack: () -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        try {
            text = withContext(Dispatchers.IO) {
                // Capped streaming read (V1.5.4): the cap is enforced
                // while reading, not just by a length pre-check.
                val bytes = file.inputStream().use { input ->
                    input.readBytesCapped(
                        16 * 1024 * 1024, "File", "too large to decode here"
                    )
                }
                Axml.decode(bytes)
            }
        } catch (e: Exception) {
            error = "Could not decode binary XML: " +
                (e.message ?: e.javaClass.simpleName)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        val decoded = text
        when {
            error != null -> Box(
                Modifier.fillMaxSize().padding(padding),
                Alignment.Center
            ) {
                Text(error!!, modifier = Modifier.padding(24.dp))
            }
            decoded == null -> Box(
                Modifier.fillMaxSize().padding(padding),
                Alignment.Center
            ) { CircularProgressIndicator() }
            else -> SelectionContainer {
                Text(
                    decoded,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                )
            }
        }
    }
}
