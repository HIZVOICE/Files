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
 * No copied GPL code: plain java.io.File + MediaStore-free listing for V1.
 * TODO V1: add MediaStore for fast Recent / categories on large libraries,
 * and a Rust/C++ core for fast search if needed.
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

    val sizeText: String
        get() = formatSize(sizeBytes)

    companion object {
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

    fun internalStorageRoot(): File =
        Environment.getExternalStorageDirectory()

    fun downloadsDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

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
    fun listDir(dir: File, sort: SortOrder = SortOrder.NAME): List<FileEntry> {
        val files = try {
            dir.listFiles() ?: return emptyList()
        } catch (_: SecurityException) {
            return emptyList()
        }
        val entries = files
            .filter { !it.name.startsWith(".") }
            .map { FileEntry(it) }
        return sortEntries(entries, sort)
    }

    fun sortEntries(entries: List<FileEntry>, sort: SortOrder): List<FileEntry> = when (sort) {
        SortOrder.NAME -> entries.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        SortOrder.SIZE -> entries.sortedByDescending { it.sizeBytes }
        SortOrder.DATE_NEWEST -> entries.sortedByDescending { it.lastModified }
        SortOrder.DATE_OLDEST -> entries.sortedBy { it.lastModified }
    }

    /** Recent files under a root, newest first. Capped — do not walk the whole
     *  phone on the main thread in V1; V2 moves this to a worker / Rust core. */
    fun recentFiles(root: File, limit: Int = 50): List<FileEntry> {
        val found = mutableListOf<FileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 2 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else {
                    found += FileEntry(child)
                }
                if (found.size >= limit) return
            }
        }
        walk(root, 0)
        return found.sortedByDescending { it.lastModified }.take(limit)
    }

    fun search(root: File, query: String, limit: Int = 100): List<FileEntry> {
        if (query.isBlank()) return emptyList()
        val lower = query.lowercase()
        val found = mutableListOf<FileEntry>()
        // Fallback walk for non-indexed files (MediaStore is primary).
        // Depth 8 reaches Android/media/<pkg>/...; cache dirs are skipped.
        fun walk(dir: File, depth: Int) {
            if (depth > 8 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (child.name.lowercase().contains(lower)) found += FileEntry(child)
                if (child.isDirectory && !child.name.startsWith(".") &&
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
        limit: Int = 300
    ): List<FileEntry> {
        if (category == FileCategory.DOWNLOADS) {
            return listDir(downloadsDir(), sort).filter { !it.isDirectory }.take(limit)
        }
        val found = mutableListOf<FileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || found.size >= limit) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else if (child.extension.lowercase(Locale.ROOT) in category.extensions) {
                    found += FileEntry(child)
                }
                if (found.size >= limit) return
            }
        }
        roots.forEach { walk(it, 0) }
        return sortEntries(found, sort).take(limit)
    }

    /** Per-category file counts for the Browse grid (bounded walk, IO thread). */
    fun categoryCounts(roots: List<File>, scanCap: Int = 8000): Map<FileCategory, Int> {
        val counts = FileCategory.values().associateWith { 0 }.toMutableMap()
        var scanned = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || scanned >= scanCap) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (scanned >= scanCap) return
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else {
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
            listDir(downloadsDir()).count { !it.isDirectory }
        return counts
    }
}
