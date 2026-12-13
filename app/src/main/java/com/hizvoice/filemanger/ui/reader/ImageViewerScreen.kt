package com.hizvoice.filemanger.ui.reader

import androidx.compose.foundation.layout.Arrangement
import com.hizvoice.filemanger.ui.components.PillButton
import android.content.Intent
import android.media.ExifInterface
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.TrashRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Image extensions with a built-in viewer (V1.0.8). */
val IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif",
    "avif", "svg"
)

fun isImageFile(file: File): Boolean =
    file.extension.lowercase() in IMAGE_EXTENSIONS

/**
 * Full-screen image viewer (V1.0.8): Coil rendering, pinch zoom +
 * pan (double-tap resets via zoom back to 1), swipe between the
 * current list's images, Share/Delete/Properties word actions,
 * EXIF basics in Properties.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageViewerScreen(
    queue: List<File>,
    startFile: File,
    onBack: () -> Unit,
    // V1.5.3: FilesApp-owned Undo snackbar + origin refresh
    // (same Delete behaviour as the player).
    onUndoSnackbar: (String, () -> Unit) -> Unit = { _, _ -> },
    onFilesChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf(queue.ifEmpty { listOf(startFile) }) }
    val startIndex = remember {
        images.indexOfFirst {
            it.absolutePath == startFile.absolutePath
        }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = startIndex,
        pageCount = { images.size }
    )
    val current = images.getOrNull(pagerState.currentPage) ?: startFile
    var showProperties by remember { mutableStateOf(false) }
    var viewerDisposed by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewerDisposed = true }
    }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var showTools by remember { mutableStateOf(false) }
    // V1.5.1 bookmark toggle: keyed on the current image's path
    // so it reflects the image after swiping.
    var bookmarked by remember(current.absolutePath) {
        mutableStateOf(current.absolutePath in Settings.bookmarks(context))
    }

    // V1.5.3 Delete (existing bottom pill, aligned with the
    // player): straight to the Recycle Bin, NO confirm dialog,
    // Undo in the snackbar, advance to the next photo; deleting
    // the last/only photo returns to the origin list.
    fun deleteCurrent() {
        val target = current
        val deletedIndex = pagerState.currentPage
        val isLast = deletedIndex >= images.lastIndex
        images = images.filterIndexed { index, _ -> index != deletedIndex }
        if (isLast) onBack()
        // Otherwise the pager keeps the same page index, which
        // is now the next photo.
        scope.launch {
            val trashed = withContext(Dispatchers.IO) {
                TrashRepository.moveToTrashItem(target)
            }
            onFilesChanged()
            if (trashed != null) {
                onUndoSnackbar("Moved ${target.name} to Recycle Bin") {
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            TrashRepository.restore(trashed)
                        }
                        onFilesChanged()
                        if (restored && !viewerDisposed) {
                            val insertAt = deletedIndex
                                .coerceIn(0, images.size)
                            images = images.toMutableList()
                                .apply { add(insertAt, target) }
                            pagerState.scrollToPage(insertAt)
                        }
                    }
                }
            } else {
                onUndoSnackbar(
                    "Could not move ${target.name} to Recycle Bin"
                ) { }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "${current.name}  " +
                            "(${pagerState.currentPage + 1}/${images.size})",
                        maxLines = 1
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        },
        bottomBar = {
            // Scrollable intrinsic-width pills: labels never truncate
            // ("Properties" -> "Propert" on narrow screens, V1.2.0 fix).
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                PillButton(label = "Share", filled = true, onClick = {
                    try {
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            current
                        )
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        context.startActivity(
                            Intent.createChooser(intent, "Share image")
                        )
                    } catch (e: Exception) {
                        infoMessage = "Share failed: ${e.message}"
                    }
                })
                // Label + filled state are the feedback (no
                // dialog to dismiss while browsing photos).
                PillButton(
                    label = if (bookmarked) "Bookmarked" else "Bookmark",
                    filled = bookmarked,
                    onClick = {
                        bookmarked = Settings.toggleBookmark(
                            context, current.absolutePath
                        )
                    }
                )
                PillButton(
                    label = "Delete",
                    destructive = true,
                    onClick = { deleteCurrent() }
                )
                PillButton(
                    label = "Properties",
                    onClick = { showProperties = true }
                )
                PillButton(
                    label = "Tools",
                    onClick = { showTools = true }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                ZoomableImage(file = images[page])
            }
        }
    }

    if (showTools) {
        com.hizvoice.filemanger.ui.editor.ImageToolsDialog(
            file = current,
            onDismiss = { showTools = false },
            onDone = { infoMessage = it }
        )
    }

    if (showProperties) {
        var exifText by remember(current.absolutePath) {
            mutableStateOf("Reading…")
        }
        LaunchedEffect(current.absolutePath) {
            exifText = withContext(Dispatchers.IO) {
                readExifBasics(current)
            }
        }
        AlertDialog(
            onDismissRequest = { showProperties = false },
            title = { Text("Properties") },
            text = {
                Column {
                    Text("Name: ${current.name}")
                    Text("Path: ${current.absolutePath}")
                    Text("Size: ${FileEntry.formatSize(current.length())}")
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(exifText)
                }
            },
            confirmButton = {
                TextButton(onClick = { showProperties = false }) {
                    Text("Close")
                }
            }
        )
    }

    infoMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { infoMessage = null }) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun ZoomableImage(file: File) {
    var scale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
    var offset by remember(file.absolutePath) {
        mutableStateOf(Offset.Zero)
    }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 8f)
        offset = if (scale <= 1f) Offset.Zero else offset + panChange
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = file,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
                .transformable(state = transformState)
        )
    }
}

private fun readExifBasics(file: File): String {
    return try {
        val exif = ExifInterface(file.absolutePath)
        val width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
        val height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
        val date = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
        val make = exif.getAttribute(ExifInterface.TAG_MAKE)
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)
        val iso = exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)
        val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
        val fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
        buildString {
            if (width > 0 && height > 0) {
                append("Dimensions: $width × $height\n")
            }
            if (!date.isNullOrBlank()) append("Taken: $date\n")
            if (!make.isNullOrBlank() || !model.isNullOrBlank()) {
                append("Camera: ${listOfNotNull(make, model).joinToString(" ")}\n")
            }
            if (!iso.isNullOrBlank()) append("ISO: $iso\n")
            if (!exposure.isNullOrBlank()) append("Exposure: $exposure s\n")
            if (!fNumber.isNullOrBlank()) append("Aperture: f/$fNumber\n")
            if (isEmpty()) append("No EXIF data.")
        }.trim()
    } catch (_: Exception) {
        "No EXIF data."
    }
}
