package com.hizvoice.filemanger.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.util.Size
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size as CoilSize
import com.hizvoice.filemanger.data.FileEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/**
 * Round selection checkbox (V1.0.2): circular outline when unchecked,
 * filled circle with a check when selected. Replaces the square
 * Material Checkbox everywhere selection appears (file rows, junk
 * scan, duplicate finder).
 */
@Composable
fun RoundCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(40.dp)
            .toggleable(value = checked, role = Role.Checkbox) { onCheckedChange(it) }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (checked) primary else Color.Transparent)
                .border(2.dp, if (checked) primary else outline, CircleShape)
        ) {
            if (checked) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

// Extension sets are deliberately wider than the category/player
// sets: MediaStore's Audio/Video collections surface every audio /
// video MIME type (amr/wma/midi voice notes, ts/mpeg captures, ...),
// and a type the visual does not recognise must still get its type
// icon, never a blank card. Thumbnail/artwork extraction failing
// for an exotic container degrades to that same icon (layered
// behind every bitmap branch below).
private val IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp",
    "avif", "svg", "ico", "tif", "tiff", "dng"
)
private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "webm", "mov", "avi", "3gp", "3gpp", "m4v",
    "mpg", "mpeg", "wmv", "flv", "ts", "m2ts"
)
private val AUDIO_EXTENSIONS = setOf(
    "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus",
    "wma", "amr", "aiff", "aif", "mid", "midi", "mka", "weba", "caf"
)
private val ARCHIVE_EXTENSIONS = setOf(
    "zip", "7z", "rar", "tar", "gz", "xz", "bz2", "tgz", "iso", "jar"
)
private val APK_EXTENSIONS = setOf("apk", "xapk", "apks", "apkm")
private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "log", "json", "xml", "csv", "ini", "cfg", "conf",
    "sh", "prop", "yml", "yaml", "toml", "kt", "java", "c", "h",
    "cpp", "py", "js", "html", "css", "rc", "fstab"
)
private val OFFICE_EXTENSIONS = setOf(
    "doc", "docx", "ppt", "pptx", "xls", "xlsx", "odt", "ods", "odp",
    "rtf", "epub"
)

/**
 * Image types that never get a Coil thumbnail (V1.4.0 crash fix):
 * type icon only. These decoders either have no reliable
 * downsampling path (bmp is uncompressed — a 100 MP bmp decodes
 * at full size before any resize), no decoder in the bundled
 * Coil setup at all (svg needs coil-svg, which is not a
 * dependency), or heavy native decode paths (heic/heif/avif/dng/
 * tiff) where one exotic or corrupt file in a 300-item grid can
 * abort/OOM the process on a 4 GB phone. The file still opens in
 * the viewer on tap; only the grid thumbnail is skipped.
 */
private val NO_THUMBNAIL_IMAGE_EXTENSIONS = setOf(
    "svg", "heic", "heif", "avif", "dng", "tif", "tiff", "ico", "bmp"
)

/** Thumbnail decode target for every visual branch. */
private const val THUMBNAIL_PX = 192

/**
 * Native thumbnail extraction (ThumbnailUtils /
 * MediaMetadataRetriever / APK archive parse) is capped at two
 * concurrent calls (V1.4.0 crash fix). Before, every visible grid
 * cell launched its own Dispatchers.IO job, so ~15 native
 * extractor sessions ran at once on first category open — exactly
 * the burst that can abort or OOM a 4 GB phone when one file in
 * the burst is corrupt. Queued cells that scroll away are
 * cancelled while waiting, so the cap costs no stale work.
 */
private val thumbnailSemaphore = Semaphore(2)

/** Above this, a video gets the type icon only (no native churn). */
private const val MAX_VIDEO_THUMBNAIL_BYTES = 4L * 1024 * 1024 * 1024

/** Above this, audio gets the type icon only (no artwork probe). */
private const val MAX_ARTWORK_FILE_BYTES = 200L * 1024 * 1024

/** Embedded artwork larger than this is not decoded at all. */
private const val MAX_ARTWORK_BYTES = 8 * 1024 * 1024

private fun typeIcon(entry: FileEntry): ImageVector = when {
    entry.isDirectory -> Icons.Filled.Folder
    entry.extension in IMAGE_EXTENSIONS -> Icons.Filled.Image
    entry.extension in VIDEO_EXTENSIONS -> Icons.Filled.VideoFile
    entry.extension in AUDIO_EXTENSIONS -> Icons.Filled.Audiotrack
    entry.extension == "pdf" -> Icons.Filled.PictureAsPdf
    entry.extension in ARCHIVE_EXTENSIONS -> Icons.Filled.Archive
    entry.extension in APK_EXTENSIONS -> Icons.Filled.Android
    entry.extension in TEXT_EXTENSIONS -> Icons.Filled.Article
    entry.extension in OFFICE_EXTENSIONS -> Icons.Filled.Description
    else -> Icons.Filled.InsertDriveFile
}

/**
 * Shared Coil loader for image thumbnails (async + cached).
 * Caches are capped well below Coil's defaults (V1.4.0 crash
 * fix): memory at 10% of heap instead of 25%, disk at 50 MB.
 * Thumbnails are 192px, so the smaller caches still hold
 * thousands of them, and the heap headroom matters more than
 * cache hit rate on a 4 GB phone already holding the category
 * list, the artwork/video caches and Compose itself.
 */
private var thumbnailLoaderInstance: ImageLoader? = null

private fun thumbnailLoader(context: Context): ImageLoader =
    thumbnailLoaderInstance ?: ImageLoader.Builder(context.applicationContext)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context.applicationContext, 0.10)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(
                    File(context.cacheDir, "image_thumbnails").toOkioPath()
                )
                .maxSizeBytes(50L * 1024 * 1024)
                .build()
        }
        .build()
        .also { thumbnailLoaderInstance = it }

/**
 * Small in-memory cache of video thumbnails (path -> bitmap,
 * null = none). Frames come from the platform ThumbnailUtils
 * (API 29+; minSdk is 30), decoded off the main thread.
 */
private object VideoThumbCache {
    private const val MAX_ENTRIES = 60
    private val cache = LinkedHashMap<String, Bitmap?>()

    @Synchronized
    fun get(path: String): Bitmap?? = if (cache.containsKey(path)) cache[path] else null

    @Synchronized
    fun has(path: String): Boolean = cache.containsKey(path)

    @Synchronized
    fun put(path: String, bitmap: Bitmap?) {
        cache[path] = bitmap
        while (cache.size > MAX_ENTRIES) {
            cache.remove(cache.keys.first())
        }
    }
}

/**
 * Downscale a decoded bitmap whose longest side exceeds the
 * thumbnail cap. Some extractors treat the requested size as a
 * hint and hand back a much larger frame; caching/drawing that
 * per grid cell is memory the phone does not have. Returns the
 * bitmap unchanged when already within the cap.
 */
private fun capBitmap(bitmap: Bitmap?): Bitmap? {
    if (bitmap == null || bitmap.isRecycled) return null
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= THUMBNAIL_PX * 2) return bitmap
    return try {
        val scale = (THUMBNAIL_PX * 2).toFloat() / longest
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    } catch (_: Throwable) {
        null
    }
}

private fun loadVideoThumbnail(file: File): Bitmap? = try {
    // catch Throwable, not Exception (V1.4.0): the native
    // thumbnailer can throw Errors (OOM, linkage) on exotic or
    // corrupt containers, and an uncaught Error in produceState
    // exits the whole app. A missing thumbnail is an icon.
    capBitmap(
        ThumbnailUtils.createVideoThumbnail(
            file, Size(THUMBNAIL_PX, THUMBNAIL_PX), null
        )
    )
} catch (_: Throwable) {
    null
}

/**
 * Small in-memory cache of embedded audio artwork (path -> bitmap,
 * null = no artwork). Capped so long lists cannot grow it forever.
 */
private object ArtworkCache {
    private const val MAX_ENTRIES = 60
    private val cache = LinkedHashMap<String, Bitmap?>()

    @Synchronized
    fun get(path: String): Bitmap?? = if (cache.containsKey(path)) cache[path] else null

    @Synchronized
    fun has(path: String): Boolean = cache.containsKey(path)

    @Synchronized
    fun put(path: String, bitmap: Bitmap?) {
        cache[path] = bitmap
        while (cache.size > MAX_ENTRIES) {
            cache.remove(cache.keys.first())
        }
    }
}

private fun loadArtwork(file: File): Bitmap? {
    // catch Throwable throughout (V1.4.0): MediaMetadataRetriever
    // is native; on exotic/corrupt audio it can throw Errors
    // (OOM materialising a huge embedded picture, linkage), and
    // an uncaught Error here exits the whole app. No artwork is
    // just the music icon.
    val retriever = try {
        MediaMetadataRetriever()
    } catch (_: Throwable) {
        return null
    }
    val bytes = try {
        retriever.setDataSource(file.absolutePath)
        retriever.embeddedPicture
    } catch (_: Throwable) {
        null
    } finally {
        try {
            retriever.release()
        } catch (_: Throwable) {
            // Release is best-effort; a stuck retriever must not
            // turn a readable file into a blank card.
        }
    }
    if (bytes == null || bytes.isEmpty() || bytes.size > MAX_ARTWORK_BYTES) {
        return null
    }
    return try {
        // Downsample to thumbnail size: embedded covers are often
        // 1000px+ (several MB decoded per card), and a full-size
        // bitmap per grid cell is exactly what a 4 GB phone cannot
        // afford. Bounds first, then a power-of-two sample.
        // Sampling keys off the LONGEST side: the old both-sides
        // condition stopped sampling as soon as one side was
        // short, so a wide cover (8000x500) decoded near-full-size.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longest / (sample * 2) >= THUMBNAIL_PX) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            capBitmap(
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?.takeIf { it.width > 0 && it.height > 0 && !it.isRecycled }
            )
        }
    } catch (_: Throwable) {
        null
    }
}

/**
 * Small in-memory cache of APK app icons (path -> bitmap,
 * null = unparseable). Same cap/shape as the video/artwork caches.
 */
private object ApkIconCache {
    private const val MAX_ENTRIES = 60
    private val cache = LinkedHashMap<String, Bitmap?>()

    @Synchronized
    fun get(path: String): Bitmap?? = if (cache.containsKey(path)) cache[path] else null

    @Synchronized
    fun has(path: String): Boolean = cache.containsKey(path)

    @Synchronized
    fun put(path: String, bitmap: Bitmap?) {
        cache[path] = bitmap
        while (cache.size > MAX_ENTRIES) {
            cache.remove(cache.keys.first())
        }
    }
}

private fun drawableToBitmap(drawable: Drawable): Bitmap? = try {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        // Archive icons can be far larger than a grid cell needs.
        capBitmap(drawable.bitmap)
    } else {
        val size = 144
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        bitmap
    }
} catch (_: Throwable) {
    null
}

/**
 * Real app icon from a plain .apk (archive parse, off the main
 * thread at the call site). Bundles (xapk/apks/apkm) keep the
 * Android type icon: their icon lives in the inner base.apk and
 * extracting it per thumbnail is not worth the IO. Works for
 * Trash copies too — the stored name keeps the .apk extension.
 */
@Suppress("DEPRECATION")
private fun loadApkIcon(context: Context, file: File): Bitmap? = try {
    val pm = context.packageManager
    val info = pm.getPackageArchiveInfo(file.absolutePath, 0)
    val appInfo = info?.applicationInfo
    if (appInfo == null) {
        null
    } else {
        // Archive ApplicationInfo needs source paths for its icon
        // (same fix as SystemTools.loadApkDetails).
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        drawableToBitmap(appInfo.loadIcon(pm))
    }
} catch (_: Throwable) {
    // Archive parsing of a corrupt APK can throw Errors too;
    // the Android type icon is the fallback, never a crash.
    null
}

@Composable
private fun IconBox(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(size * 0.55f)
        )
    }
}

/**
 * Leading visual for a file row (V1.0.2): real thumbnails for
 * images and videos, embedded artwork for audio, the real app
 * icon for plain APKs, and a distinct type icon in a tinted
 * container for everything else. 44dp by default so row height
 * stays consistent; deletion-candidate screens (Junk /
 * Duplicates / Group files / Trash, and Smart Cleaner next)
 * pass a larger [size] so nothing is deleted sight-unseen.
 * Thumbnails load async (Coil / IO dispatcher, all cached);
 * the type icon is layered behind every bitmap branch (image /
 * video / audio artwork / APK icon) while loading, on error and
 * under transparent/blank artwork, so every file type renders
 * something — never a blank card. Audio and video also carry a
 * corner badge (music note / play) over their artwork/frame.
 */
@Composable
fun FileLeadingVisual(
    entry: FileEntry,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(10.dp)
    when {
        entry.isDirectory -> IconBox(Icons.Filled.Folder, modifier, size)

        entry.extension in NO_THUMBNAIL_IMAGE_EXTENSIONS ->
            // Exotic/heavy image types: icon only, no decode.
            // See NO_THUMBNAIL_IMAGE_EXTENSIONS.
            IconBox(Icons.Filled.Image, modifier, size)

        entry.extension in IMAGE_EXTENSIONS -> {
            // Explicit decode size (V1.4.0 crash fix): without it
            // Coil sized the decode from layout constraints, and
            // a grid cell measured before its final size was
            // known could decode a camera photo near-full-size —
            // several of those at once OOM a 4 GB phone. 192px
            // covers the 72dp grid cell at any density this
            // phone class ships. Cache keys carry mtime so a
            // replaced file never serves a stale thumbnail.
            val request = remember(entry.file.absolutePath, entry.lastModified) {
                val cacheKey =
                    "${entry.file.absolutePath}@${entry.lastModified}"
                ImageRequest.Builder(context.applicationContext)
                    .data(Uri.fromFile(entry.file))
                    .size(CoilSize(THUMBNAIL_PX, THUMBNAIL_PX))
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .build()
            }
            Box(modifier = modifier.size(size)) {
                IconBox(Icons.Filled.Image, size = size)
                AsyncImage(
                    model = request,
                    imageLoader = thumbnailLoader(context),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(size)
                        .clip(shape)
                )
            }
        }

        entry.extension in VIDEO_EXTENSIONS -> {
            val path = entry.file.absolutePath
            val thumbnail by produceState<Bitmap?>(
                initialValue = VideoThumbCache.get(path),
                key1 = path
            ) {
                if (!VideoThumbCache.has(path)) {
                    val loaded = if (entry.sizeBytes > MAX_VIDEO_THUMBNAIL_BYTES) {
                        null
                    } else {
                        withContext(Dispatchers.IO) {
                            thumbnailSemaphore.withPermit {
                                loadVideoThumbnail(entry.file)
                            }
                        }
                    }
                    VideoThumbCache.put(path, loaded)
                    value = loaded
                }
            }
            Box(modifier = modifier.size(size)) {
                IconBox(Icons.Filled.VideoFile, size = size)
                val bitmap = thumbnail
                if (bitmap != null && !bitmap.isRecycled &&
                    bitmap.width > 0 && bitmap.height > 0
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(size)
                            .clip(shape)
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.36f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(size * 0.25f)
                    )
                }
            }
        }

        entry.extension in AUDIO_EXTENSIONS -> {
            val path = entry.file.absolutePath
            val artwork by produceState<Bitmap?>(
                initialValue = ArtworkCache.get(path),
                key1 = path
            ) {
                if (!ArtworkCache.has(path)) {
                    val loaded = if (entry.sizeBytes > MAX_ARTWORK_FILE_BYTES) {
                        null
                    } else {
                        withContext(Dispatchers.IO) {
                            thumbnailSemaphore.withPermit {
                                loadArtwork(entry.file)
                            }
                        }
                    }
                    ArtworkCache.put(path, loaded)
                    value = loaded
                }
            }
            // Layered like image/video/APK — NOT if/else. The old
            // if/else was the blank-audio-card bug: a non-null
            // artwork bitmap replaced the music icon entirely, so
            // transparent / white / placeholder embedded art (and
            // art that decodes but renders empty) left a blank
            // card with no fallback. Now the music IconBox always
            // sits behind the art, and the badge below marks the
            // card as audio even under opaque white artwork.
            Box(modifier = modifier.size(size)) {
                IconBox(Icons.Filled.Audiotrack, size = size)
                val bitmap = artwork
                if (bitmap != null && !bitmap.isRecycled &&
                    bitmap.width > 0 && bitmap.height > 0
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(size)
                            .clip(shape)
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.36f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        Icons.Filled.Audiotrack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(size * 0.25f)
                    )
                }
            }
        }

        entry.extension == "apk" -> {
            val path = entry.file.absolutePath
            val icon by produceState<Bitmap?>(
                initialValue = ApkIconCache.get(path),
                key1 = path
            ) {
                if (!ApkIconCache.has(path)) {
                    val loaded = withContext(Dispatchers.IO) {
                        thumbnailSemaphore.withPermit {
                            loadApkIcon(context, entry.file)
                        }
                    }
                    ApkIconCache.put(path, loaded)
                    value = loaded
                }
            }
            Box(modifier = modifier.size(size)) {
                IconBox(Icons.Filled.Android, size = size)
                val bitmap = icon
                if (bitmap != null && !bitmap.isRecycled &&
                    bitmap.width > 0 && bitmap.height > 0
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(size)
                            .clip(shape)
                    )
                }
            }
        }

        else -> IconBox(typeIcon(entry), modifier, size)
    }
}
