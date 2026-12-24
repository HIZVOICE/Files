package com.hizvoice.filemanger.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Own, clean-room file backend for Files.
 * Plain java.io.File listing for folder browsing; MediaStoreRepository
 * covers categories / Recent / Search across the whole volume.
 *
 * V1.0 hidden-file rule (verified at every surface): dot files and dot
 * folders are excluded by default from Browse lists, Recent, Search,
 * category lists and category counts. Settings → "Show hidden files"
 * (Settings.showHidden) reveals them. The Trash folder
 * (.FilesTrash) is always excluded from Recent/Search/categories so
 * deleted files never resurface as if they were live.
 */
data class FileEntry(
    val file: File,
    val name: String = file.name,
    val isDirectory: Boolean = file.isDirectory,
    val sizeBytes: Long = if (file.isDirectory) 0L else file.length(),
    val lastModified: Long = file.lastModified(),
    val extension: String = file.extension.lowercase(Locale.ROOT)
) {
    val dateText: String
        get() = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(lastModified))

    /** Exact date + time for Properties. */
    val dateTimeText: String
        get() = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
            .format(Date(lastModified))

    /** Relative label for rows: "Just now", "5 min ago", … */
    val relativeDateText: String
        get() = formatRelativeTime(lastModified, System.currentTimeMillis())

    val sizeText: String
        get() = formatSize(sizeBytes)

    companion object {
        /**
         * Relative timestamp (V1.0.7): <1 min "Just now", minutes,
         * hours, "Yesterday" (24–48 h), days up to a week, then the
         * plain date. Future timestamps (clock skew) read "Just now".
         */
        fun formatRelativeTime(modifiedMs: Long, nowMs: Long): String {
            if (modifiedMs <= 0L) return "—"
            val diff = nowMs - modifiedMs
            val minute = 60_000L
            val hour = 60 * minute
            val day = 24 * hour
            return when {
                diff < minute -> "Just now"
                diff < hour -> {
                    val mins = diff / minute
                    if (mins == 1L) "1 min ago" else "$mins min ago"
                }
                diff < day -> {
                    val hours = diff / hour
                    if (hours == 1L) "1 hour ago" else "$hours hours ago"
                }
                diff < 2 * day -> "Yesterday"
                diff < 7 * day -> "${diff / day} days ago"
                else -> SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
                    .format(Date(modifiedMs))
            }
        }

        fun formatSize(bytes: Long): String {
            // Decimal (SI) units, matching Android Settings.
            // Input is already in bytes (StatFs.totalBytes / availableBytes,
            // File.length()). Never multiply by block size here.
            // Verified mappings:
            //   512 B            -> "512 B"
            //   1_500 B          -> "1.5 KB"
            //   3_400_000 B      -> "3.4 MB"
            //   105_500_000_000  -> "105.5 GB"
            if (bytes < 1000) return "${bytes.coerceAtLeast(0)} B"
            val units = arrayOf("KB", "MB", "GB", "TB", "PB")
            var value = bytes.toDouble()
            var unit = -1
            while (value >= 1000 && unit < units.size - 1) {
                value /= 1000
                unit++
            }
            return "%.1f %s".format(value, units[unit])
        }
    }
}

enum class FileCategory(val label: String, val extensions: Set<String>) {
    IMAGES("Images", setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")),
    VIDEOS("Videos", setOf("mp4", "mkv", "webm", "mov", "avi", "3gp")),
    AUDIO("Audio", setOf("mp3", "flac", "wav", "ogg", "m4a", "aac")),
    DOCUMENTS("Documents", setOf("pdf", "txt", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "md")),
    DOWNLOADS("Downloads", emptySet()),
    APKS("APKs", setOf("apk", "xapk", "apks", "apkm")),
    ARCHIVES("Archives", setOf("zip", "7z", "rar", "tar", "gz", "xz", "bz2"))
}

enum class SortOrder { NAME, SIZE, DATE_NEWEST, DATE_OLDEST }

/** One storage volume shown on Browse home (internal or removable SD). */
data class StorageInfo(
    val label: String,
    val root: File,
    val totalBytes: Long,
    val freeBytes: Long,
    val isRemovable: Boolean
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes > 0) (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    val freeText: String get() = "${FileEntry.formatSize(freeBytes)} free of ${FileEntry.formatSize(totalBytes)}"
    val usedText: String get() = "${FileEntry.formatSize(usedBytes)} used of ${FileEntry.formatSize(totalBytes)}"
}

object FileRepository {

    /**
     * V1.5.14: Recent hides any file below 1 MB (1 MiB = 1024*1024
     * bytes) — small pictures flooded it even outside the Android
     * folder. Supersedes the old 1 KB floor, Recent only; Browse,
     * Categories, Search and the player still show small files.
     */
    const val RECENT_MIN_BYTES = 1024L * 1024L

    /**
     * V1.5.13: true when any path segment is an "Android" folder
     * (case-insensitive) — internal /storage/emulated/0/Android/...,
     * SD-card /storage/<id>/Android/... and any deeper Android folder.
     * Recent hides these (WhatsApp media under Android/media/... flooded
     * it with small pictures); Browse/categories/search are unaffected.
     */
    fun isInAndroidFolder(path: String): Boolean =
        path.split('/', '\\').any { it.equals("Android", ignoreCase = true) }

    fun isInAndroidFolder(file: File): Boolean = isInAndroidFolder(file.absolutePath)

    fun internalStorageRoot(): File =
        Environment.getExternalStorageDirectory()

    fun downloadsDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    /** True for dot files/folders (".thumbnails", ".0.jpg", ...). */
    fun isHiddenName(name: String): Boolean = name.startsWith(".")

    /** True when any path segment is hidden or the file lives in the trash. */
    fun isHiddenPath(file: File): Boolean {
        var current: File? = file
        while (current != null) {
            val name = current.name
            if (name == TrashRepository.TRASH_DIR_NAME) return true
            if (name.startsWith(".")) return true
            current = current.parentFile
        }
        return false
    }

    private fun isInTrash(file: File): Boolean {
        var current: File? = file
        while (current != null) {
            if (current.name == TrashRepository.TRASH_DIR_NAME) return true
            current = current.parentFile
        }
        return false
    }

    /**
     * Internal storage first, then removable volumes (SD cards) when present.
     * Sizes come from StatFs so the cards show current remaining storage.
     */
    fun storageVolumes(context: Context): List<StorageInfo> {
        val volumes = mutableListOf<StorageInfo>()
        val primary = internalStorageRoot()
        volumes += storageInfo("Internal storage", primary, isRemovable = false)
        val storageManager = context.getSystemService(StorageManager::class.java)
        storageManager?.storageVolumes?.forEach { volume ->
            if (!volume.isRemovable) return@forEach
            val dir = volume.directory ?: return@forEach
            if (dir.absolutePath == primary.absolutePath) return@forEach
            val label = volume.getDescription(context)?.takeIf { it.isNotBlank() } ?: "External storage"
            volumes += storageInfo(label, dir, isRemovable = true)
        }
        // V1.5.34 fallback: some ROMs report a removable
        // volume with a null/unreadable directory, so the
        // card showed but could not open. Scan /storage for
        // real mounted volumes (not emulated/self) and add
        // any the StorageManager list missed.
        try {
            File("/storage").listFiles()?.forEach { dir ->
                if (!dir.isDirectory) return@forEach
                if (dir.name == "emulated" || dir.name == "self") {
                    return@forEach
                }
                if (volumes.any {
                        it.root.absolutePath == dir.absolutePath
                    }
                ) return@forEach
                val info = storageInfo("SD card", dir, isRemovable = true)
                if (info.totalBytes > 0) volumes += info
            }
        } catch (_: Exception) { }
        return volumes
    }

    private fun storageInfo(label: String, root: File, isRemovable: Boolean): StorageInfo {
        val stat = try { StatFs(root.path) } catch (_: IllegalArgumentException) { null }
        return StorageInfo(
            label = label,
            root = root,
            totalBytes = stat?.totalBytes ?: 0L,
            freeBytes = stat?.availableBytes ?: 0L,
            isRemovable = isRemovable
        )
    }

    /** List one folder, sorted. Returns empty list (not a crash) if unreadable. */
    fun listDir(dir: File, sort: SortOrder = SortOrder.NAME, showHidden: Boolean = false): List<FileEntry> {
        val files = try {
            dir.listFiles() ?: return emptyList()
        } catch (_: SecurityException) {
            return emptyList()
        }
        val entries = files
            .filter { showHidden || !isHiddenName(it.name) }
            .map { FileEntry(it) }
        return sortEntries(entries, sort)
    }

    fun sortEntries(entries: List<FileEntry>, sort: SortOrder): List<FileEntry> = when (sort) {
        SortOrder.NAME -> entries.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        SortOrder.SIZE -> entries.sortedByDescending { it.sizeBytes }
        SortOrder.DATE_NEWEST -> entries.sortedByDescending { it.lastModified }
        SortOrder.DATE_OLDEST -> entries.sortedBy { it.lastModified }
    }

    /**
     * Recent files under a root, newest first. Files under 1 MB
     * (1 MiB, V1.5.14) and hidden files are excluded; the trash
     * never contributes.
     */
    fun recentFiles(root: File, limit: Int = 50, showHidden: Boolean = false): List<FileEntry> {
        val found = mutableListOf<FileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 2 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (child.isDirectory) {
                    // V1.5.13: never walk into an Android folder for
                    // Recent (WhatsApp flood); Browse still can.
                    if (child.name != TrashRepository.TRASH_DIR_NAME &&
                        !child.name.equals("Android", ignoreCase = true) &&
                        (showHidden || !isHiddenName(child.name))
                    ) walk(child, depth + 1)
                } else if (child.length() >= RECENT_MIN_BYTES &&
                    (showHidden || !isHiddenName(child.name))
                ) {
                    found += FileEntry(child)
                }
                if (found.size >= limit) return
            }
        }
        walk(root, 0)
        return found.sortedByDescending { it.lastModified }.take(limit)
    }

    fun search(root: File, query: String, limit: Int = 100, showHidden: Boolean = false): List<FileEntry> {
        if (query.isBlank()) return emptyList()
        val lower = query.lowercase()
        val found = mutableListOf<FileEntry>()
        // Fallback walk for non-indexed files (MediaStore is primary).
        // Depth 8 reaches Android/media/<pkg>/...; cache dirs are skipped.
        fun walk(dir: File, depth: Int) {
            if (depth > 8 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                val hidden = isHiddenName(child.name)
                if (child.name.lowercase().contains(lower) &&
                    (showHidden || !hidden) && !isInTrash(child)
                ) found += FileEntry(child)
                if (child.isDirectory && child.name != TrashRepository.TRASH_DIR_NAME &&
                    (showHidden || !hidden) &&
                    child.name != "cache" && child.name != ".thumbnails"
                ) walk(child, depth + 1)
                if (found.size >= limit) return
            }
        }
        walk(root, 0)
        return found
    }

    /** All files of one category across the given roots (bounded walk). */
    fun filesByCategory(
        roots: List<File>,
        category: FileCategory,
        sort: SortOrder = SortOrder.DATE_NEWEST,
        limit: Int = 300,
        showHidden: Boolean = false
    ): List<FileEntry> {
        if (category == FileCategory.DOWNLOADS) {
            return listDir(downloadsDir(), sort, showHidden).filter { !it.isDirectory }.take(limit)
        }
        val found = mutableListOf<FileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name != TrashRepository.TRASH_DIR_NAME &&
                        (showHidden || !isHiddenName(child.name))
                    ) walk(child, depth + 1)
                } else if (child.extension.lowercase(Locale.ROOT) in category.extensions &&
                    (showHidden || !isHiddenName(child.name))
                ) {
                    found += FileEntry(child)
                }
                if (found.size >= limit) return
            }
        }
        roots.forEach { walk(it, 0) }
        return sortEntries(found, sort).take(limit)
    }

    /** Per-category file counts for the Browse grid (bounded walk, IO thread). */
    fun categoryCounts(roots: List<File>, scanCap: Int = 8000, showHidden: Boolean = false): Map<FileCategory, Int> {
        val counts = FileCategory.values().associateWith { 0 }.toMutableMap()
        var scanned = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || scanned >= scanCap) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (scanned >= scanCap) return
                if (child.isDirectory) {
                    if (child.name != TrashRepository.TRASH_DIR_NAME &&
                        (showHidden || !isHiddenName(child.name))
                    ) walk(child, depth + 1)
                } else if (showHidden || !isHiddenName(child.name)) {
                    scanned++
                    val ext = child.extension.lowercase(Locale.ROOT)
                    FileCategory.values().forEach { category ->
                        if (ext in category.extensions) counts[category] = (counts[category] ?: 0) + 1
                    }
                }
            }
        }
        roots.forEach { walk(it, 0) }
        counts[FileCategory.DOWNLOADS] =
            listDir(downloadsDir(), showHidden = showHidden).count { !it.isDirectory }
        return counts
    }

    /** Total bytes per category (bounded walk fallback, V1.1.0). */
    fun categorySizes(roots: List<File>, scanCap: Int = 8000, showHidden: Boolean = false): Map<FileCategory, Long> {
        val sizes = FileCategory.values().associateWith { 0L }.toMutableMap()
        var scanned = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || scanned >= scanCap) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (scanned >= scanCap) return
                if (child.isDirectory) {
                    if (child.name != TrashRepository.TRASH_DIR_NAME &&
                        (showHidden || !isHiddenName(child.name))
                    ) walk(child, depth + 1)
                } else if (showHidden || !isHiddenName(child.name)) {
                    scanned++
                    val ext = child.extension.lowercase(Locale.ROOT)
                    FileCategory.values().forEach { category ->
                        if (ext in category.extensions) {
                            sizes[category] = (sizes[category] ?: 0L) + child.length()
                        }
                    }
                }
            }
        }
        roots.forEach { walk(it, 0) }
        sizes[FileCategory.DOWNLOADS] =
            listDir(downloadsDir(), showHidden = showHidden)
                .filter { !it.isDirectory }.sumOf { it.sizeBytes }
        return sizes
    }
}
