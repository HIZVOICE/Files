package com.hizvoice.filemanger.ui.reader

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * PDF reader (V1.0) on android.graphics.pdf.PdfRenderer.
 * Pages render to bitmaps at the current zoom (fit-width × zoom,
 * capped so a huge page cannot OOM), scrolled in a LazyColumn.
 * Zoom buttons re-render at higher resolution; page indicator
 * follows the first visible page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(file: File, onBack: () -> Unit) {
    val rendererState = remember(file) {
        try {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            Result.success(descriptor to PdfRenderer(descriptor))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    DisposableEffect(file) {
        onDispose {
            rendererState.getOrNull()?.let { (descriptor, renderer) ->
                try { renderer.close() } catch (_: Exception) { }
                try { descriptor.close() } catch (_: Exception) { }
            }
        }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val pageCount = rendererState.getOrNull()?.second?.pageCount ?: 0
    var currentPage by remember { mutableIntStateOf(1) }
    androidx.compose.runtime.LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex }
            .collect { currentPage = it + 1 }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(file.name, maxLines = 1)
                        if (pageCount > 0) {
                            Text(
                                "Page $currentPage of $pageCount",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { zoom = (zoom - 0.5f).coerceAtLeast(1f) },
                        enabled = zoom > 1f
                    ) { Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out") }
                    IconButton(
                        onClick = { zoom = (zoom + 0.5f).coerceAtMost(3f) },
                        enabled = zoom < 3f
                    ) { Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in") }
                }
            )
        }
    ) { padding ->
        val failure = rendererState.exceptionOrNull()
        val renderer = rendererState.getOrNull()?.second
        when {
            failure != null -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Could not open this PDF: ${failure.message ?: "unknown error"}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            }
            renderer == null -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                items((0 until pageCount).toList()) { index ->
                    PdfPage(renderer, index, zoom)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(renderer: PdfRenderer, index: Int, zoom: Float) {
    val density = LocalDensity.current
    val screenWidthPx = with(density) {
        LocalConfiguration.current.screenWidthDp.dp.roundToPx()
    }
    val bitmap by produceState<Bitmap?>(initialValue = null, index, zoom) {
        value = withContext(Dispatchers.IO) {
            try {
                renderer.openPage(index).use { page ->
                    val targetWidth = (screenWidthPx * zoom).toInt().coerceAtMost(2400)
                    val scale = targetWidth.toFloat() / page.width
                    val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            } catch (_: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Page ${index + 1}",
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        )
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.width(12.dp))
            Text("Rendering page ${index + 1}…", style = MaterialTheme.typography.bodyMedium)
        }
    }
}
