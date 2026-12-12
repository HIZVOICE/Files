package com.hizvoice.filemanger.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hizvoice.filemanger.media.PlaybackHistory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/** Smart Cleaner (V1.4.0) suggestion categories, in display/priority order. */
enum class SmartCategory(val label: String) {
    DUPLICATES("Duplicate files"),
    WATCHED("Watched movies"),
    SIMILAR_PHOTOS("Similar photos"),
    OLD_DOWNLOADS("Old downloads"),
    CHAT_MEDIA("WhatsApp / Telegram media"),
    BIG_FILES("Big files"),
    LEFTOVERS("Empty & leftover folders")
}

/**
 * One Smart Cleaner suggestion. [keep] marks the copy the user should
 * hold on to (newest duplicate, largest of a similar set); the UI
 * shows it but never pre-checks it for cleaning.
 */
data class SmartSuggestion(
    val file: File,
    val sizeBytes: Long,
    val category: SmartCategory,
    val reason: String,
    val keep: Boolean = false
)

/**
 * Smart Cleaner engine (V1.4.0): finds files the user probably no
 * longer needs — duplicates, watched movies, similar photos, stale
 * downloads, chat-app media, big files and leftover folders.
 *
 * Safety rules: the scan never deletes anything, it only returns
 * suggestions (the UI sends chosen items to the Trash, so every
 * clean is reversible). The Trash itself is never scanned, hidden
 * folders are skipped except WhatsApp `.Statuses`, and the walk is
 * capped so a huge library cannot hang the scan forever. A file is
 * suggested at most once: when several categories claim the same
 * path, the earliest category in [SmartCategory] order wins.
 */
object SmartCleaner {

    private const val WALK_CAP = 60_000
    private const val MAX_DEPTH = 8
    private const val SIMILAR_CAP = 1_500
    private const val SIMILAR_THRESHOLD = 6
    private const val CHAT_CAP_PER_ROOT = 200
    private const val BIG_FILE_BYTES = 100L * 1024 * 1024
    private const val BIG_FILE_CAP = 50
    private const val EMPTY_FOLDER_CAP = 100
    private const val DAY_MS = 86_400_000L
    private const val APK_OLD_MS = 7 * DAY_MS
    private const val ARCHIVE_OLD_MS = 30 * DAY_MS

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "flv", "wmv", "mpg", "mpeg"
    )
    private val MEDIA_EXTENSIONS = IMAGE_EXTENSIONS + VIDEO_EXTENSIONS + setOf(
        "gif", "heic", "bmp", "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac"
    )
    private val VOICE_EXTENSIONS = setOf("opus", "ogg")
    private val APK_EXTENSIONS = setOf("apk", "xapk", "apks")
    private val ARCHIVE_EXTENSIONS = setOf("zip", "7z", "rar", "tar")

    private data class ChatCandidate(val file: File, val rootIndex: Int, val reason: String)

    // ---- Pure helpers (unit-tested) ------------------------------------

    /**
     * 64-bit difference hash: sample [gray] (row-major grayscale,
     * [width] x [height]) down to a 9x8 grid and set one bit per
     * horizontally adjacent pair that gets darker left-to-right.
     * Visually similar images produce hashes a few bits apart.
     */
    fun dHash(gray: IntArray, width: Int, height: Int): Long {
        if (width <= 0 || height <= 0 || gray.isEmpty()) return 0L
        fun sample(gx: Int, gy: Int): Int {
            // Center of each of the 9x8 cells; exact pixels at 9x8.
            val x = ((2 * gx + 1) * width / 18).coerceIn(0, width - 1)
            val y = ((2 * gy + 1) * height / 16).coerceIn(0, height - 1)
            val index = y * width + x
            return if (index in gray.indices) gray[index] else 0
        }
        var hash = 0L
        var bit = 63
        for (gy in 0 until 8) {
            for (gx in 0 until 8) {
                if (sample(gx, gy) > sample(gx + 1, gy)) {
                    hash = hash or (1L shl bit)
                }
                bit--
            }
        }
        return hash
    }

    /** Number of differing bits between two dHashes. */
    fun hammingDistance(a: Long, b: Long): Int =
        java.lang.Long.bitCount(a xor b)

    /**
     * Group files whose hashes are within [threshold] bits of each
     * other (union-find, so grouping is transitive: A~B and B~C put
     * all three in one group even if A and C are further apart).
     * Only groups of 2+ are returned, members in input order,
     * groups ordered by their first member's input position.
     */
    fun groupSimilar(
        hashes: List<Pair<File, Long>>,
        threshold: Int = SIMILAR_THRESHOLD
    ): List<List<File>> {
        val parent = IntArray(hashes.size) { it }
        fun find(i: Int): Int {
            var root = i
            while (parent[root] != root) root = parent[root]
            var node = i
            while (parent[node] != root) {
                val next = parent[node]
                parent[node] = root
                node = next
            }
            return root
        }
        for (i in hashes.indices) {
            for (j in i + 1 until hashes.size) {
                if (hammingDistance(hashes[i].second, hashes[j].second) <= threshold) {
                    val ri = find(i)
                    val rj = find(j)
                    if (ri != rj) parent[rj] = ri
                }
            }
        }
        return hashes.indices
            .groupBy { find(it) }
            .values
            .filter { it.size >= 2 }
            .sortedBy { it.first() }
            .map { indices -> indices.map { hashes[it].first } }
    }

    /** Category order as declared in [SmartCategory], biggest first within. */
    fun rank(suggestions: List<SmartSuggestion>): List<SmartSuggestion> =
        suggestions.sortedWith(
            compareBy<SmartSuggestion> { it.category.ordinal }
                .thenByDescending { it.sizeBytes }
        )

    /**
     * One suggestion per absolute path. Priority is category order
     * (enum order); keep=true items still claim their path, so a
     * "keep" duplicate blocks the same file appearing as, say, a
     * big file. Relative order within a category is preserved.
     */
    internal fun dedupeByPath(list: List<SmartSuggestion>): List<SmartSuggestion> {
        val seen = mutableSetOf<String>()
        return list
            .sortedBy { it.category.ordinal }
            .filter { seen.add(it.file.absolutePath) }
    }

    // ---- Scan -----------------------------------------------------------

    /**
     * Full Smart Cleaner scan over [roots]. Blocking; call from a
     * background thread. [onProgress] receives a short status line
     * per phase. Returns ranked suggestions; deletes nothing.
     */
    fun scan(
        context: Context,
        roots: List<File>,
        onProgress: (String) -> Unit = {}
    ): List<SmartSuggestion> {
        val now = System.currentTimeMillis()
        val suggestions = mutableListOf<SmartSuggestion>()
        val installed = installedPackages(context)
        val history = PlaybackHistory.entries(context)
        val historyByPath = history.associateBy { it.path }

        // 1. Exact duplicates (hash-verified by CleanRepository).
        onProgress("Finding duplicates…")
        val duplicateGroups = try {
            CleanRepository.findDuplicates(roots) { phase ->
                if (phase != "Done") onProgress(phase)
            }
        } catch (_: Exception) {
            emptyList()
        }
        for (group in duplicateGroups) {
            val sorted = group.files.sortedByDescending { it.lastModified() }
            val newest = sorted.firstOrNull() ?: continue
            suggestions += SmartSuggestion(
                newest, group.sizeBytes, SmartCategory.DUPLICATES,
                "Keep — newest copy", keep = true
            )
            for (copy in sorted.drop(1)) {
                suggestions += SmartSuggestion(
                    copy, group.sizeBytes, SmartCategory.DUPLICATES,
                    "Exact duplicate of ${newest.name}"
                )
            }
        }

        // 2. Movies watched to (nearly) the end.
        onProgress("Checking watched movies…")
        for (entry in history) {
            val file = File(entry.path)
            if (!file.isFile) continue
            if (file.extension.lowercase(Locale.ROOT) !in VIDEO_EXTENSIONS) continue
            val pct = if (entry.durationMs > 0) {
                (entry.maxPositionMs * 100 / entry.durationMs).coerceIn(0, 100)
            } else {
                100L
            }
            if (!entry.finished && pct < 90) continue
            suggestions += SmartSuggestion(
                file, file.length(), SmartCategory.WATCHED,
                "Watched $pct% · ${formatDate(entry.lastPlayedMs)}"
            )
        }

        // One capped walk feeds similar photos, old downloads, chat
        // media, big files and empty folders.
        onProgress("Scanning storage…")
        val images = mutableListOf<File>()
        val bigFiles = mutableListOf<File>()
        val chatCandidates = mutableListOf<ChatCandidate>()
        val downloadFiles = mutableListOf<File>()
        val emptyDirs = mutableListOf<File>()
        var scanned = 0
        val visitedDirs = mutableSetOf<String>()

        fun classify(file: File, root: File, rootIndex: Int) {
            val ext = file.extension.lowercase(Locale.ROOT)
            val size = file.length()
            if (ext in IMAGE_EXTENSIONS) images += file
            if (size >= BIG_FILE_BYTES) bigFiles += file

            val segments = file.absolutePath.split('/')
            val chatReason = when {
                "WhatsApp Voice Notes" in segments && ext in VOICE_EXTENSIONS ->
                    "WhatsApp voice note"
                ".Statuses" in segments && ext in MEDIA_EXTENSIONS ->
                    "WhatsApp status"
                ext in MEDIA_EXTENSIONS && isTelegramMedia(segments) ->
                    "Telegram media"
                else -> null
            }
            if (chatReason != null) {
                chatCandidates += ChatCandidate(file, rootIndex, chatReason)
            }

            if ((ext in APK_EXTENSIONS || ext in ARCHIVE_EXTENSIONS || isCompoundTar(file)) &&
                isInDownload(file, root)
            ) {
                downloadFiles += file
            }
        }

        // Returns true when the subtree holds any file (or anything we
        // refused to look inside), so empty-folder claims stay honest.
        fun walk(dir: File, depth: Int, root: File, rootIndex: Int): Boolean {
            val children = try {
                dir.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: return true
            var hasContent = false
            for (child in children) {
                if (scanned >= WALK_CAP) return true
                if (child.name == TrashRepository.TRASH_DIR_NAME) {
                    hasContent = true
                    continue
                }
                if (child.isDirectory) {
                    if (child.name.startsWith(".") && child.name != ".Statuses") {
                        hasContent = true
                        continue
                    }
                    // App-private trees: leftover package folders are
                    // handled separately below; walking them here would
                    // flood the results with app-internal files and
                    // burn the walk cap.
                    if (isAppPrivateDir(child, root)) {
                        hasContent = true
                        continue
                    }
                    val canonical = try {
                        child.canonicalPath
                    } catch (_: Exception) {
                        child.absolutePath
                    }
                    if (!visitedDirs.add(canonical)) {
                        hasContent = true
                        continue
                    }
                    if (depth >= MAX_DEPTH) {
                        val grandChildren = try {
                            child.listFiles()
                        } catch (_: SecurityException) {
                            null
                        }
                        if (!grandChildren.isNullOrEmpty()) hasContent = true
                        continue
                    }
                    if (walk(child, depth + 1, root, rootIndex)) hasContent = true
                } else if (child.isFile) {
                    hasContent = true
                    scanned++
                    classify(child, root, rootIndex)
                } else {
                    hasContent = true
                }
            }
            if (!hasContent && depth > 0 && dir != root) emptyDirs += dir
            return hasContent
        }
        roots.forEachIndexed { index, root ->
            if (root.isDirectory) walk(root, 0, root, index)
        }

        // 3. Similar photos by perceptual hash (dHash).
        onProgress("Comparing similar photos…")
        val recentImages = images
            .sortedByDescending { it.lastModified() }
            .take(SIMILAR_CAP)
        val hashes = mutableListOf<Pair<File, Long>>()
        recentImages.forEachIndexed { index, file ->
            if (index > 0 && index % 250 == 0) {
                onProgress("Comparing similar photos $index/${recentImages.size}…")
            }
            decodeHash(file)?.let { hashes += file to it }
        }
        for (group in groupSimilar(hashes, SIMILAR_THRESHOLD)) {
            val keepFile = group.maxWithOrNull(
                compareBy<File> { it.length() }.thenBy { it.lastModified() }
            ) ?: continue
            suggestions += SmartSuggestion(
                keepFile, keepFile.length(), SmartCategory.SIMILAR_PHOTOS,
                "Keep — largest of ${group.size} similar", keep = true
            )
            for (file in group) {
                if (file == keepFile) continue
                suggestions += SmartSuggestion(
                    file, file.length(), SmartCategory.SIMILAR_PHOTOS,
                    "Similar to ${keepFile.name}"
                )
            }
        }

        // 4. Stale downloads: installed APKs and old/extracted archives.
        onProgress("Checking old downloads…")
        for (file in downloadFiles) {
            val ext = file.extension.lowercase(Locale.ROOT)
            val ageMs = now - file.lastModified()
            when {
                ext in APK_EXTENSIONS && ageMs > APK_OLD_MS -> {
                    val pkg = archivePackageName(context, file) ?: continue
                    if (pkg in installed) {
                        suggestions += SmartSuggestion(
                            file, file.length(), SmartCategory.OLD_DOWNLOADS,
                            "Already installed: $pkg"
                        )
                    }
                }
                ext in ARCHIVE_EXTENSIONS || isCompoundTar(file) -> {
                    val base = archiveBaseName(file)
                    val extracted = file.parentFile
                        ?.let { File(it, base).isDirectory } == true
                    if (extracted || ageMs > ARCHIVE_OLD_MS) {
                        suggestions += SmartSuggestion(
                            file, file.length(), SmartCategory.OLD_DOWNLOADS,
                            if (extracted) {
                                "Archive, extracted folder exists"
                            } else {
                                "Old archive in Download"
                            }
                        )
                    }
                }
            }
        }

        // 5. Chat-app media, largest first, capped per storage root.
        onProgress("Checking chat media…")
        for ((_, candidates) in chatCandidates.groupBy { it.rootIndex }) {
            candidates
                .sortedByDescending { it.file.length() }
                .take(CHAT_CAP_PER_ROOT)
                .forEach { candidate ->
                    suggestions += SmartSuggestion(
                        candidate.file, candidate.file.length(),
                        SmartCategory.CHAT_MEDIA, candidate.reason
                    )
                }
        }

        // 6. Big files (top 50 after de-duplication, below).
        onProgress("Finding big files…")
        for (file in bigFiles.sortedByDescending { it.length() }) {
            var reason = "Big file · modified ${formatDate(file.lastModified())}"
            historyByPath[file.absolutePath]?.let { entry ->
                reason += " · last watched ${formatDate(entry.lastPlayedMs)}"
            }
            suggestions += SmartSuggestion(
                file, file.length(), SmartCategory.BIG_FILES, reason
            )
        }

        // 7. Leftover app folders + empty folders.
        onProgress("Checking leftover folders…")
        val leftoverDirs = mutableListOf<File>()
        if (installed.isNotEmpty()) {
            for (root in roots) {
                for (parentName in listOf("Android/data", "Android/obb")) {
                    val parent = File(root, parentName)
                    val pkgDirs = try {
                        parent.listFiles()
                    } catch (_: SecurityException) {
                        null
                    } ?: continue
                    for (pkgDir in pkgDirs) {
                        if (!pkgDir.isDirectory) continue
                        val pkg = pkgDir.name
                        // Package names contain a dot; anything else in
                        // these folders is not ours to judge.
                        if (pkg.startsWith(".") || '.' !in pkg) continue
                        if (pkg in installed) continue
                        leftoverDirs += pkgDir
                        suggestions += SmartSuggestion(
                            pkgDir, recursiveSize(pkgDir), SmartCategory.LEFTOVERS,
                            "App not installed: $pkg"
                        )
                    }
                }
            }
        }
        val emptyPaths = emptyDirs.mapTo(mutableSetOf()) { it.absolutePath }
        val topmostEmpty = emptyDirs.filter { dir ->
            val path = dir.absolutePath
            // A leftover package folder already covers everything in
            // it, and an empty parent covers its empty children.
            val inLeftover = leftoverDirs.any {
                path == it.absolutePath || path.startsWith(it.absolutePath + "/")
            }
            var ancestor = dir.parentFile
            var hasEmptyAncestor = false
            while (ancestor != null && !hasEmptyAncestor) {
                if (ancestor.absolutePath in emptyPaths) hasEmptyAncestor = true
                ancestor = ancestor.parentFile
            }
            !inLeftover && !hasEmptyAncestor
        }
        topmostEmpty
            .sortedWith(compareBy<File> { it.absolutePath.count { c -> c == '/' } }
                .thenBy { it.absolutePath })
            .take(EMPTY_FOLDER_CAP)
            .forEach { dir ->
                suggestions += SmartSuggestion(
                    dir, 0L, SmartCategory.LEFTOVERS, "Empty folder"
                )
            }

        onProgress("Done")
        val deduped = dedupeByPath(suggestions)
        var bigKept = 0
        val capped = deduped.filter { suggestion ->
            if (suggestion.category != SmartCategory.BIG_FILES) {
                true
            } else {
                bigKept++
                bigKept <= BIG_FILE_CAP
            }
        }
        return rank(capped)
    }

    // ---- Scan internals -------------------------------------------------

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    @Suppress("DEPRECATION")
    private fun installedPackages(context: Context): Set<String> = try {
        context.packageManager
            .getInstalledPackages(0)
            .mapTo(mutableSetOf()) { it.packageName }
    } catch (_: Exception) {
        emptySet()
    }

    /** <root>/Android/data or <root>/Android/obb itself (not descended). */
    private fun isAppPrivateDir(dir: File, root: File): Boolean {
        val parent = dir.parentFile ?: return false
        return (dir.name == "data" || dir.name == "obb") &&
            parent.name == "Android" &&
            parent.parentFile?.absolutePath == root.absolutePath
    }

    private fun isInDownload(file: File, root: File): Boolean {
        if (root.name.equals("Download", ignoreCase = true) ||
            root.name.equals("Downloads", ignoreCase = true)
        ) {
            return true
        }
        val relative = file.absolutePath
            .removePrefix(root.absolutePath)
            .trimStart('/')
        val firstSegment = relative.substringBefore('/')
        return firstSegment.equals("Download", ignoreCase = true) ||
            firstSegment.equals("Downloads", ignoreCase = true)
    }

    /** /Telegram/Telegram Video/…, Android/media/org.telegram…/Telegram/… */
    private fun isTelegramMedia(segments: List<String>): Boolean {
        for (i in segments.indices) {
            if (segments[i] == "Telegram" &&
                i + 1 < segments.size &&
                segments[i + 1].startsWith("Telegram ")
            ) {
                return true
            }
        }
        return false
    }

    private fun isCompoundTar(file: File): Boolean {
        val name = file.name.lowercase(Locale.ROOT)
        return name.endsWith(".tar.gz") || name.endsWith(".tar.bz2") ||
            name.endsWith(".tar.xz")
    }

    private fun archiveBaseName(file: File): String {
        val name = file.name
        val lower = name.lowercase(Locale.ROOT)
        for (suffix in listOf(".tar.gz", ".tar.bz2", ".tar.xz")) {
            if (lower.endsWith(suffix)) return name.dropLast(suffix.length)
        }
        return file.nameWithoutExtension
    }

    /**
     * Package name of an .apk, or of the base.apk inside an
     * .xapk/.apks bundle (extracted to cache, then parsed).
     */
    @Suppress("DEPRECATION")
    private fun archivePackageName(context: Context, file: File): String? {
        val pm: PackageManager = context.packageManager
        if (file.extension.lowercase(Locale.ROOT) == "apk") {
            return try {
                pm.getPackageArchiveInfo(file.absolutePath, 0)?.packageName
            } catch (_: Exception) {
                null
            }
        }
        var temp: File? = null
        return try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                val base = entries.firstOrNull {
                    it.name.substringAfterLast('/').equals("base.apk", ignoreCase = true)
                } ?: entries.firstOrNull {
                    it.name.lowercase(Locale.ROOT).endsWith(".apk")
                } ?: return null
                val cache = File(
                    context.cacheDir,
                    "smartcleaner-${file.absolutePath.hashCode()}.apk"
                )
                temp = cache
                zip.getInputStream(base).use { input ->
                    cache.outputStream().use { output -> input.copyTo(output) }
                }
                pm.getPackageArchiveInfo(cache.absolutePath, 0)?.packageName
            }
        } catch (_: Exception) {
            null
        } finally {
            temp?.delete()
        }
    }

    /**
     * Decode [file] sampled down, scale to 9x8 grayscale and dHash
     * it. Null when the image cannot be decoded.
     */
    private fun decodeHash(file: File): Long? {
        var bitmap: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while ((bounds.outWidth / (sampleSize * 2) >= 36 &&
                    bounds.outHeight / (sampleSize * 2) >= 32) ||
                maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= 512
            ) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
                ?: return null
            bitmap = decoded
            val scaledBitmap = Bitmap.createScaledBitmap(decoded, 9, 8, true)
            scaled = scaledBitmap
            val pixels = IntArray(9 * 8)
            scaledBitmap.getPixels(pixels, 0, 9, 0, 0, 9, 8)
            val gray = IntArray(pixels.size) { i ->
                val pixel = pixels[i]
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                (r * 299 + g * 587 + b * 114) / 1000
            }
            dHash(gray, 9, 8)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            if (scaled != null && scaled !== bitmap) scaled.recycle()
            bitmap?.recycle()
        }
    }

    private fun recursiveSize(dir: File): Long {
        var total = 0L
        var counted = 0
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty() && counted < 100_000) {
            val current = stack.removeLast()
            val children = try {
                current.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.addLast(child)
                } else if (child.isFile) {
                    total += child.length()
                    counted++
                }
            }
        }
        return total
    }
}
