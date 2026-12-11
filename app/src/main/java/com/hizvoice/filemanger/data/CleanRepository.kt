package com.hizvoice.filemanger.data

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** One junk candidate found by the Clean scan. */
data class JunkItem(
    val file: File,
    val sizeBytes: Long,
    val group: JunkGroup
) {
    val sizeText: String get() = FileEntry.formatSize(sizeBytes)
}

enum class JunkGroup(val label: String, val checkedByDefault: Boolean) {
    APP_CACHE("App caches", true),
    TEMP_FILES("Temporary files", true),
    THUMBNAILS("Thumbnail caches", true),
    EMPTY_FOLDERS("Empty folders", true),
    LARGE_OLD("Large old files (over 100 MB, untouched 90+ days)", false)
}

/** One set of identical files (same size + same SHA-256). */
data class DuplicateGroup(
    val sizeBytes: Long,
    val files: List<File>
) {
    val wastedBytes: Long get() = sizeBytes * (files.size - 1)
}

/**
 * Clean scans (V1.0): real junk scan + hash-based duplicate finder.
 *
 * Safety rules: only user storage is scanned (internal + SD roots from
 * FileRepository.storageVolumes), the Recycle Bin is never a junk
 * source, nothing is deleted by the scan itself — the UI sends chosen
 * items to the Recycle Bin, so every clean is reversible for 30 days.
 * Walks are capped so a huge library cannot hang the scan forever.
 */
object CleanRepository {

    private const val SCAN_CAP = 40_000
    private const val LARGE_OLD_BYTES = 100L * 1024 * 1024
    private const val LARGE_OLD_AGE_MS = 90L * 86_400_000L
    private val TEMP_EXTENSIONS = setOf("tmp", "temp", "part", "crdownload", "download")

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * Junk scan. [onProgress] receives a short status line per phase.
     * Groups: app caches (Android/data/<pkg>/cache), thumbnail caches,
     * temporary files, empty folders, large old files.
     */
    fun scanJunk(roots: List<File>, onProgress: (String) -> Unit = {}): List<JunkItem> {
        val items = mutableListOf<JunkItem>()
        val now = System.currentTimeMillis()
        var scanned = 0

        for (root in roots) {
            // App caches: <root>/Android/data/<pkg>/cache
            onProgress("Scanning app caches…")
            val androidData = File(root, "Android/data")
            androidData.listFiles()?.forEach { pkgDir ->
                val cache = File(pkgDir, "cache")
                if (cache.isDirectory) {
                    val size = dirSize(cache)
                    if (size > 0) items += JunkItem(cache, size, JunkGroup.APP_CACHE)
                }
            }

            onProgress("Scanning storage…")
            fun walk(dir: File, depth: Int) {
                if (depth > 6 || scanned >= SCAN_CAP) return
                val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
                var hasFiles = false
                for (child in children) {
                    if (scanned >= SCAN_CAP) return
                    if (child.name == TrashRepository.TRASH_DIR_NAME) continue
                    if (child.isDirectory) {
                        if (child.name == ".thumbnails") {
                            val size = dirSize(child)
                            if (size > 0) items += JunkItem(child, size, JunkGroup.THUMBNAILS)
                            hasFiles = true
                            continue
                        }
                        if (child.name == "cache" && dir.name != "data") {
                            // Non-Android/data caches already covered above;
                            // still walk generic cache folders as junk.
                            val size = dirSize(child)
                            if (size > 0) items += JunkItem(child, size, JunkGroup.APP_CACHE)
                            hasFiles = true
                            continue
                        }
                        walk(child, depth + 1)
                        if (child.walkTopDown().any { it.isFile }) hasFiles = true
                    } else {
                        hasFiles = true
                        scanned++
                        val ext = child.extension.lowercase()
                        when {
                            ext in TEMP_EXTENSIONS ->
                                items += JunkItem(child, child.length(), JunkGroup.TEMP_FILES)
                            child.length() > LARGE_OLD_BYTES &&
                                now - child.lastModified() > LARGE_OLD_AGE_MS ->
                                items += JunkItem(child, child.length(), JunkGroup.LARGE_OLD)
                        }
                    }
                }
                // Empty folder: no files anywhere below, not a root itself.
                if (!hasFiles && depth > 0 && dir != root) {
                    val empty = dir.walkTopDown().none { it.isFile }
                    if (empty) items += JunkItem(dir, 0L, JunkGroup.EMPTY_FOLDERS)
                }
            }
            walk(root, 0)
        }
        onProgress("Done")
        return items
    }

    private fun partialHash(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val head = ByteArray(64 * 1024)
            val headRead = input.read(head)
            if (headRead > 0) digest.update(head, 0, headRead)
            val size = file.length()
            if (size > 128 * 1024) {
                input.skip(size - 128 * 1024)
                val tail = ByteArray(64 * 1024)
                val tailRead = input.read(tail)
                if (tailRead > 0) digest.update(tail, 0, tailRead)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    private fun fullHash(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    /**
     * Duplicate finder: group by size, narrow with a head+tail partial
     * hash, confirm with full SHA-256. Files under 1 KB are ignored
     * (thousands of identical marker files are not useful duplicates).
     */
    fun findDuplicates(roots: List<File>, onProgress: (String) -> Unit = {}): List<DuplicateGroup> {
        onProgress("Collecting files…")
        val bySize = mutableMapOf<Long, MutableList<File>>()
        var scanned = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 6 || scanned >= SCAN_CAP) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (scanned >= SCAN_CAP) return
                if (child.name == TrashRepository.TRASH_DIR_NAME) continue
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else if (child.length() >= 1024 && !child.name.startsWith(".")) {
                    scanned++
                    bySize.getOrPut(child.length()) { mutableListOf() } += child
                }
            }
        }
        roots.forEach { walk(it, 0) }

        val groups = mutableListOf<DuplicateGroup>()
        val candidates = bySize.filter { it.value.size > 1 }
        var checked = 0
        for ((size, files) in candidates) {
            checked++
            onProgress("Checking duplicates $checked/${candidates.size}…")
            val byPartial = files.groupBy { partialHash(it) }
            for ((partial, partialFiles) in byPartial) {
                if (partial == null || partialFiles.size < 2) continue
                val byFull = partialFiles.groupBy { fullHash(it) }
                for ((full, fullFiles) in byFull) {
                    if (full != null && fullFiles.size > 1) {
                        groups += DuplicateGroup(
                            size,
                            fullFiles.sortedByDescending { it.lastModified() }
                        )
                    }
                }
            }
        }
        onProgress("Done")
        return groups.sortedByDescending { it.wastedBytes }
    }
}
