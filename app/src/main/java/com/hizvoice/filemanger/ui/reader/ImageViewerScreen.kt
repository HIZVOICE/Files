package com.hizvoice.filemanger.ui.reader

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import androidx.compose.foundation.layout.Arrangement
import com.hizvoice.filemanger.ui.components.PillButton
import android.content.Intent
import android.media.ExifInterface
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Undo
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.heavy.VaultMoveOutcome
import com.hizvoice.filemanger.ui.theme.SystemBarOverride
import com.hizvoice.filemanger.ui.theme.applySystemBarAppearance
import com.hizvoice.filemanger.ui.theme.forceShowSystemBarsOnDark
import com.hizvoice.filemanger.ui.theme.isAppDarkTheme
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
 * pan, swipe between the current list's images, Share/Delete/
 * Properties word actions, EXIF basics in Properties.
 *
 * V1.5.4 (phone verdict: filmstrip/title overlapped the action
 * bar and the header underneath, no swipe): chrome is fully
 * opaque black; layout is a strict column — top bar, pager
 * (weight), filmstrip, action bar — so nothing can overlap.
 * Swipe vs zoom: the pager's HorizontalPager owns horizontal
 * drags while unzoomed (transformable canPan=false at scale 1);
 * once pinch/double-tap zoomed, pan owns the drag. Filmstrip
 * syncs + auto-scrolls to the current photo; Delete/Bookmark/
 * Share/Properties/Tools all act on the current page.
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
    onFilesChanged: () -> Unit = {},
    // V1.5.5 Vault (bottom-left icon, same spot as the
    // player): FilesApp shows the Vault unlock/setup overlay
    // on top of the viewer and reports the outcome back;
    // cancelling the unlock never calls it.
    onMoveToVault: (File, (VaultMoveOutcome) -> Unit) -> Unit =
        { _, _ -> },
    onToast: (String) -> Unit = {},
    // V1.5.6 Vault private-folder viewing: queue files are
    // decrypted temps in app-private storage. No Share /
    // Bookmark / Delete / Tools / Vault-move on the temp, and
    // Coil disk+memory caches are disabled so no decrypted
    // copy survives in a cache.
    vaultMode: Boolean = false,
    // V1.5.6 Undo small icon bottom-center (see PlayerScreen).
    undoAvailable: Boolean = false,
    undoDescription: String = "Undo",
    onUndo: () -> Unit = {}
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
    // Black surface: status bar visible with white icons
    // whatever the app/system theme (V1.5.6 root-cause fix,
    // same as the player); restore theme appearance on exit.
    val activity = context as? android.app.Activity
    androidx.compose.runtime.DisposableEffect(Unit) {
        SystemBarOverride.darkSurfaceActive = true
        activity?.window?.let { forceShowSystemBarsOnDark(it) }
        onDispose {
            SystemBarOverride.darkSurfaceActive = false
            activity?.window?.let { window ->
                applySystemBarAppearance(
                    window, darkBackground = isAppDarkTheme(context)
                )
            }
        }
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
        val wasOnly = images.size <= 1
        val wasLast = deletedIndex >= images.lastIndex
        images = images.filterIndexed { index, _ -> index != deletedIndex }
        when {
            wasOnly -> onBack()
            // Deleting the last photo steps to the previous one
            // (V1.5.3 exited the viewer here). Otherwise the pager
            // keeps the same page index, now the next photo.
            wasLast -> scope.launch {
                pagerState.scrollToPage((deletedIndex - 1).coerceAtLeast(0))
            }
        }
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

    // V1.5.5 Vault (bottom-left icon): move the current photo
    // to the Vault (unlock/setup first via FilesApp), advance
    // to the next photo (previous when last, origin when
    // only — same ladder as Delete), Undo extracts it back to
    // its original path and shows it again.
    fun vaultCurrent() {
        val target = current
        val vaultIndex = pagerState.currentPage
        onMoveToVault(target) { outcome ->
            onFilesChanged()
            if (!outcome.moved || !outcome.originalRemoved) {
                onToast(outcome.message)
                return@onMoveToVault
            }
            val removedIndex = images.indexOfFirst {
                it.absolutePath == target.absolutePath
            }
            val wasOnly = images.size <= 1
            val wasLast = removedIndex >= images.lastIndex
            if (removedIndex >= 0) {
                images = images.filterIndexed { index, _ ->
                    index != removedIndex
                }
            }
            when {
                wasOnly || images.isEmpty() -> onBack()
                wasLast && removedIndex >= 0 -> scope.launch {
                    pagerState.scrollToPage(
                        (removedIndex - 1).coerceAtLeast(0)
                    )
                }
            }
            val undoRestore = outcome.undoRestore
            onUndoSnackbar(outcome.message) {
                if (undoRestore != null) {
                    scope.launch {
                        val restored = withContext(Dispatchers.IO) {
                            undoRestore()
                        }
                        onFilesChanged()
                        if (restored != null && !viewerDisposed) {
                            val insertAt = vaultIndex
                                .coerceIn(0, images.size)
                            images = images.toMutableList()
                                .apply { add(insertAt, restored) }
                            pagerState.scrollToPage(insertAt)
                        } else if (restored == null) {
                            onToast(
                                "Could not restore ${target.name} " +
                                    "from Vault"
                            )
                        }
                    }
                }
            }
        }
    }

    // Filmstrip sync: keep the current thumb centred-ish as the
    // pager settles (also after Delete/undo reshuffles the list).
    val filmstripState = rememberLazyListState()
    val filmstripCenterOffset = with(LocalDensity.current) {
        (-160).dp.roundToPx()
    }
    LaunchedEffect(pagerState.currentPage, images.size) {
        if (images.size > 1) {
            filmstripState.animateScrollToItem(
                pagerState.currentPage.coerceIn(0, images.lastIndex),
                scrollOffset = filmstripCenterOffset
            )
        }
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = {
                    Text(
                        "${current.name}  " +
                            "(${pagerState.currentPage + 1}/${images.size})",
                        maxLines = 1,
                        softWrap = false,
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
                }
            )
        },
        bottomBar = {
            // Strict column on opaque black: filmstrip sits ABOVE
            // the action bar in layout flow — overlap impossible.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .navigationBarsPadding()
            ) {
                if (images.size > 1) {
                    LazyRow(
                        state = filmstripState,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        itemsIndexed(
                            images,
                            key = { index, file ->
                                "$index-${file.absolutePath}"
                            }
                        ) { index, file ->
                            val isCurrent = index == pagerState.currentPage
                            AsyncImage(
                                model = if (vaultMode) {
                                    ImageRequest.Builder(context)
                                        .data(file)
                                        .diskCachePolicy(
                                            CachePolicy.DISABLED
                                        )
                                        .memoryCachePolicy(
                                            CachePolicy.DISABLED
                                        )
                                        .build()
                                } else {
                                    file
                                },
                                contentDescription = file.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(
                                        width = if (isCurrent) 2.dp else 1.dp,
                                        color = if (isCurrent) {
                                            Color.White
                                        } else {
                                            Color.DarkGray
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .clickable {
                                        scope.launch {
                                            pagerState.animateScrollToPage(index)
                                        }
                                    }
                            )
                        }
                    }
                }
            // V1.5.5: Vault icon pinned bottom-left (same spot
            // as the player), outside the scrollable pill row
            // so it is always visible; pills scroll beside it.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 1f)
                    )
            ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp)
            ) {
            if (vaultMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 4.dp, end = 8.dp)
                ) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "Vault",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        "Vault",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            } else {
                IconButton(onClick = { vaultCurrent() }) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "Move to Vault"
                    )
                }
            }
            // Scrollable intrinsic-width pills: labels never truncate
            // ("Properties" -> "Propert" on narrow screens, V1.2.0 fix).
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                if (!vaultMode) PillButton(label = "Share", filled = true, onClick = {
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
                if (!vaultMode) PillButton(
                    label = if (bookmarked) "Bookmarked" else "Bookmark",
                    filled = bookmarked,
                    onClick = {
                        bookmarked = Settings.toggleBookmark(
                            context, current.absolutePath
                        )
                    }
                )
                if (!vaultMode) PillButton(
                    label = "Delete",
                    destructive = true,
                    onClick = { deleteCurrent() }
                )
                PillButton(
                    label = "Properties",
                    onClick = { showProperties = true }
                )
                if (!vaultMode) PillButton(
                    label = "Tools",
                    onClick = { showTools = true }
                )
            }
            }
            // Undo (V1.5.6): small round icon bottom-center in
            // the Vault icon row, no blocking text.
            if (undoAvailable) {
                IconButton(
                    onClick = onUndo,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(44.dp)
                        .clip(
                            androidx.compose.foundation.shape
                                .CircleShape
                        )
                        .background(
                            MaterialTheme.colorScheme
                                .surfaceContainerHigh
                        )
                ) {
                    Icon(
                        Icons.Filled.Undo,
                        contentDescription = undoDescription
                    )
                }
            }
            }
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
                // getOrNull: after Delete the page count shrinks
                // under the pager for a frame — never index crash.
                val file = images.getOrNull(page)
                if (file != null) {
                    ZoomableImage(file = file, vaultMode = vaultMode)
                } else {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                }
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
        FilesAlertDialog(
            onDismissRequest = { showProperties = false },
            title = { Text("Properties") },
            text = {
                Column {
                    Text("Name: ${current.name}")
                    if (!vaultMode) Text("Path: ${current.absolutePath}")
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
        FilesAlertDialog(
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImage(file: File, vaultMode: Boolean = false) {
    var scale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
    var offset by remember(file.absolutePath) {
        mutableStateOf(Offset.Zero)
    }
    var viewSize by remember(file.absolutePath) {
        mutableStateOf(IntSize.Zero)
    }
    // canPan=false at scale 1 is the swipe/zoom treaty: single-
    // finger horizontal drags fall through to the HorizontalPager
    // (next/previous photo), pinch still zooms, and once zoomed
    // pan owns the drag until zoom returns to 1.
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 8f)
        offset = if (scale <= 1f) {
            Offset.Zero
        } else {
            val maxX = (scale - 1f) * viewSize.width / 2f
            val maxY = (scale - 1f) * viewSize.height / 2f
            Offset(
                (offset.x + panChange.x).coerceIn(-maxX, maxX),
                (offset.y + panChange.y).coerceIn(-maxY, maxY)
            )
        }
    }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val context = LocalContext.current
        AsyncImage(
            model = if (vaultMode) {
                ImageRequest.Builder(context)
                    .data(file)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build()
            } else {
                file
            },
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewSize = it }
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
                .transformable(
                    state = transformState,
                    canPan = { scale > 1.01f }
                )
                .pointerInput(file.absolutePath) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.01f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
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
