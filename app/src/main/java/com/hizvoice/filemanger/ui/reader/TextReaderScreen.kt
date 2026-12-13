package com.hizvoice.filemanger.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.editor.ChunkedLines
import com.hizvoice.filemanger.editor.readLinesCapped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Built-in text reader — .txt / .md / notes.
 *
 * V1.5.4: was `file.readText()` in composition (whole file on the
 * main thread, one giant Text — the 1.2 MB ANR class). Now lines
 * stream in 64 KB chunks off the main thread with progress into a
 * virtualized LazyColumn, capped preview for huge files, soft
 * word-wrap on by default (toggle in the top bar), opaque chrome
 * so the title never overlaps/bleeds over the list underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextReaderScreen(file: File, onBack: () -> Unit) {
    var content by remember { mutableStateOf<ChunkedLines?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var wrap by remember { mutableStateOf(true) }

    LaunchedEffect(file.absolutePath) {
        val result: Pair<ChunkedLines?, String?> =
            withContext(Dispatchers.IO) {
            try {
                readLinesCapped(file) { read, total ->
                    if (total > 0) {
                        progress = (read.toFloat() / total).coerceIn(0f, 1f)
                    }
                } to null
            } catch (e: Exception) {
                null to "Could not open this file: ${e.message}"
            }
        }
        content = result.first
        error = result.second
        progress = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        file.name, maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { wrap = !wrap }) {
                        Text(if (wrap) "Wrap ✓" else "Wrap")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 1f))
        ) {
            val loaded = content
            when {
                error != null -> Text(
                    error!!,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp)
                )
                loaded == null -> Column(Modifier.padding(16.dp)) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(8.dp))
                    Text(
                        progress?.let {
                            "Loading… ${(it * 100).toInt()}%"
                        } ?: "Loading…"
                    )
                }
                else -> {
                    if (loaded.truncated) {
                        Text(
                            "Preview capped at ${loaded.lines.size} lines — " +
                                "open in Hex view for the rest of the file.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 6.dp
                            )
                        )
                    }
                    val gutterWidth =
                        (loaded.lines.size.toString().length * 8 + 16).dp
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(
                            loaded.lines,
                            key = { index, _ -> index }
                        ) { index, line ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    "${index + 1}",
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    ),
                                    modifier = Modifier.width(gutterWidth)
                                )
                                Text(
                                    line.ifEmpty { " " },
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    softWrap = wrap,
                                    overflow = if (wrap) {
                                        TextOverflow.Clip
                                    } else {
                                        TextOverflow.Visible
                                    },
                                    modifier = if (wrap) {
                                        Modifier.weight(1f)
                                    } else {
                                        Modifier.horizontalScroll(
                                            rememberScrollState()
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
