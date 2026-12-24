package com.hizvoice.filemanger.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** One item sitting in the Trash. */
data class TrashItem(
    val id: String,
    val trashedFile: File,
    val originalPath: String,
    val deletedAtMillis: Long,
    val sizeBytes: Long,
    val isDirectory: Boolean
) {
    val name: String get() = File(originalPath).name
    val daysLeft: Long
        get() = TrashRetention.daysLeft(
            deletedAtMillis, System.currentTimeMillis(),
            TrashRepository.retentionDays
        )
    val sizeText: String get() = FileEntry.formatSize(sizeBytes)
}

/**
 * Trash (V1.0): Delete moves items here instead of destroying
 * them. Items keep their original path + delete time in a small TSV
 * metadata file and auto-purge after the chosen retention
 * (V1.5.29: 7/15/30 days in Settings, default 15).
 *
 * Storage: /storage/emulated/0/.FilesTrash (dot folder, so it stays
 * out of normal listings; FileRepository also excludes it from
 * Recent/Search/categories explicitly). Same-volume renames make
 * trashing instant for internal storage; cross-volume (SD) falls
 * back to copy + delete.
 */
object TrashRepository {

    const val TRASH_DIR_NAME = ".FilesTrash"

    /** Current retention; Settings configures it at app start
     *  and on change, so countdowns everywhere recompute. */
    @Volatile var retentionDays: Int = TrashRetention.DEFAULT_DAYS
        private set
    fun configureRetention(days: Int) {
        retentionDays = TrashRetention.normalize(days)
    }
    private const val META_FILE = "trash_meta.tsv"

    fun trashDir(): File = File(FileRepository.internalStorageRoot(), TRASH_DIR_NAME)

    private fun metaFile(): File = File(trashDir(), META_FILE)

    private fun sanitize(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    /** Recursive size (0 for unreadable); progress totals use it. */
    fun totalSize(file: File): Long {
        if (!file.isDirectory) return file.length()
        // Manual stack walk: walkTopDown can silently yield nothing
        // on unreadable subfolders, which read as a false 0 B.
        var sum = 0L
        val stack = ArrayDeque<File>()
        stack.add(file)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = try { dir.listFiles() } catch (_: Exception) { null }
                ?: continue
            for (child in children) {
                if (child.isDirectory) stack.add(child) else sum += child.length()
            }
        }
        return sum
    }

    private fun copyRecursively(src: File, dest: File): Boolean = try {
        if (src.isDirectory) {
            dest.mkdirs()
            src.listFiles()?.forEach { child ->
                if (!copyRecursively(child, File(dest, child.name))) return false
            }
            true
        } else {
            dest.parentFile?.mkdirs()
            FileInputStream(src).use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output, 64 * 1024) }
            }
            dest.setLastModified(src.lastModified())
            true
        }
    } catch (_: Exception) {
        false
    }

    private fun moveFile(src: File, dest: File): Boolean {
        dest.parentFile?.mkdirs()
        if (src.renameTo(dest)) return true
        if (!copyRecursively(src, dest)) {
            dest.deleteRecursively()
            return false
        }
        return src.deleteRecursively()
    }

    private fun uniqueDest(destDir: File, name: String): File {
        var candidate = File(destDir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (candidate.exists()) {
            candidate = File(destDir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return candidate
    }

    private fun readMeta(): MutableList<TrashItem> {
        val meta = metaFile()
        if (!meta.exists()) return mutableListOf()
        val items = mutableListOf<TrashItem>()
        try {
            meta.readLines().forEach { line ->
                val parts = line.split('\t')
                if (parts.size < 5) return@forEach
                val id = parts[0]
                val deletedAt = parts[1].toLongOrNull() ?: return@forEach
                val originalPath = parts[2]
                val size = parts[3].toLongOrNull() ?: 0L
                val isDir = parts[4] == "1"
                val stored = File(trashDir(), id)
                if (stored.exists()) {
                    items += TrashItem(id, stored, originalPath, deletedAt, size, isDir)
                }
            }
        } catch (_: Exception) {
            // Corrupt metadata: treat bin as empty rather than crash.
        }
        return items
    }

    private fun writeMeta(items: List<TrashItem>) {
        try {
            trashDir().mkdirs()
            metaFile().writeText(
                items.joinToString("\n") { item ->
                    listOf(
                        item.id,
                        item.deletedAtMillis.toString(),
                        sanitize(item.originalPath),
                        item.sizeBytes.toString(),
                        if (item.isDirectory) "1" else "0"
                    ).joinToString("\t")
                }
            )
        } catch (_: Exception) {
        }
    }

    /**
     * V1.5.3: move one file into the bin and return its entry,
     * so player/photo Delete can offer Undo (restore) in a
     * snackbar. Null when the file could not be trashed.
     */
    fun moveToTrashItem(file: File): TrashItem? {
        if (!file.exists()) return null
        if (file.absolutePath.startsWith(trashDir().absolutePath)) return null
        trashDir().mkdirs()
        val id = "${System.currentTimeMillis()}_u__${sanitize(file.name)}"
        val dest = File(trashDir(), id)
        val size = totalSize(file)
        val isDir = file.isDirectory
        if (!moveFile(file, dest)) return null
        val item = TrashItem(
            id, dest, file.absolutePath,
            System.currentTimeMillis(), size, isDir
        )
        writeMeta(readMeta() + item)
        return item
    }

    /** Moves [files] into the bin. Returns how many were trashed. */
    fun moveToTrash(files: List<File>): Int =
        moveToTrashWithProgress(files) { _, _, _, _, _ -> }.first.size

    /**
     * V1.5.15: move-to-trash with per-item progress and named
     * failures. Returns (trashed items for Undo, failed files).
     * Progress reports the item about to move, then counts/bytes
     * processed so far. Sizes are measured once up front so the
     * byte total is stable while files disappear.
     */
    fun moveToTrashWithProgress(
        files: List<File>,
        onProgress: (String, Int, Int, Long, Long) -> Unit
    ): Pair<List<TrashItem>, List<File>> {
        if (files.isEmpty()) return emptyList<TrashItem>() to emptyList()
        trashDir().mkdirs()
        val items = readMeta()
        val sizes = files.map { totalSize(it) }
        val totalBytes = sizes.sum()
        val trashed = mutableListOf<TrashItem>()
        val failed = mutableListOf<File>()
        var doneBytes = 0L
        var counter = 0
        try {
        for ((index, file) in files.withIndex()) {
            onProgress(file.name, index, files.size, doneBytes, totalBytes)
            val size = sizes[index]
            val moved = when {
                !file.exists() -> false
                file.absolutePath.startsWith(trashDir().absolutePath) -> false
                else -> {
                    val id = "${System.currentTimeMillis()}_${counter++}__${sanitize(file.name)}"
                    val dest = File(trashDir(), id)
                    val isDir = file.isDirectory
                    if (moveFile(file, dest)) {
                        val item = TrashItem(
                            id, dest, file.absolutePath,
                            System.currentTimeMillis(), size, isDir
                        )
                        items += item
                        trashed += item
                        // V1.5.23: metadata per item — Cancel can
                        // never orphan a moved file.
                        writeMeta(items)
                        true
                    } else false
                }
            }
            if (!moved) failed += file
            doneBytes += size
            onProgress(
                file.name, index + 1, files.size, doneBytes, totalBytes
            )
        }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Cancel: return partial so caller shows Undo for
            // what landed; rest stay untouched in place.
        } finally { writeMeta(items) }
        return trashed to failed
    }

    /**
     * V1.0.3: moves root-path items into the bin with the root
     * shell (mv + permission fix so restores stay readable).
     * Returns (trashedCount, failedFiles) — failures (e.g. /sys
     * pseudo-files that cannot move) are the caller's cue to offer
     * permanent deletion instead.
     */
    fun moveToTrashRoot(files: List<File>): Pair<Int, List<File>> {
        val (trashed, failed) =
            moveToTrashRootWithProgress(files) { _, _, _, _, _ -> }
        return trashed.size to failed
    }

    /** V1.5.15: root move-to-trash with progress; see
     *  [moveToTrashWithProgress]. */
    fun moveToTrashRootWithProgress(
        files: List<File>,
        onProgress: (String, Int, Int, Long, Long) -> Unit
    ): Pair<List<TrashItem>, List<File>> {
        if (files.isEmpty()) return emptyList<TrashItem>() to emptyList()
        trashDir().mkdirs()
        val items = readMeta()
        val sizes = files.map {
            com.hizvoice.filemanger.root.RootShell
                .totalSize(it.absolutePath)
        }
        val totalBytes = sizes.sum()
        val trashed = mutableListOf<TrashItem>()
        val failed = mutableListOf<File>()
        var doneBytes = 0L
        var counter = 0
        try {
        for ((index, file) in files.withIndex()) {
            onProgress(file.name, index, files.size, doneBytes, totalBytes)
            val size = sizes[index]
            var moved = false
            if (com.hizvoice.filemanger.root.RootShell
                    .exists(file.absolutePath)
            ) {
                val id = "${System.currentTimeMillis()}_r${counter++}__${sanitize(file.name)}"
                val dest = File(trashDir(), id)
                val isDir = com.hizvoice.filemanger.root.RootShell
                    .isDirectory(file.absolutePath)
                moved = com.hizvoice.filemanger.root.RootShell.move(
                    file.absolutePath, dest.absolutePath,
                    fixDestPerms = true
                )
                if (moved) {
                    val item = TrashItem(
                        id, dest, file.absolutePath,
                        System.currentTimeMillis(), size, isDir
                    )
                    items += item
                    trashed += item
                    writeMeta(items)
                }
            }
            if (!moved) failed += file
            doneBytes += size
            onProgress(
                file.name, index + 1, files.size, doneBytes, totalBytes
            )
        }
        } catch (_: kotlinx.coroutines.CancellationException) {
        } finally { writeMeta(items) }
        return trashed to failed
    }

    fun list(): List<TrashItem> =
        readMeta()
            .map { item ->
                // V1.0.9: folder entries showed 0 B when the stored
                // size was missing/zero (root-trashed folders, old
                // metadata). Recompute recursively from the stored
                // copy so the real size always shows.
                // Trust the stored copy on disk over old metadata:
                // a folder whose meta flag/size was wrong (pre-V1.0.9
                // entries) still gets its real recursive size. Keep
                // the stored size only if recompute finds nothing
                // but metadata claimed bytes (unreadable copy).
                val actualDir = item.trashedFile.isDirectory
                if (actualDir || item.isDirectory || item.sizeBytes == 0L) {
                    val recomputed = totalSize(item.trashedFile)
                    item.copy(
                        sizeBytes = if (recomputed > 0L) recomputed else item.sizeBytes,
                        isDirectory = actualDir || item.isDirectory
                    )
                } else item
            }
            .sortedByDescending { it.deletedAtMillis }

    fun totalSize(): Long = list().sumOf { it.sizeBytes }

    /** Restores to the original path (collision-safe). True on success. */
    fun restore(item: TrashItem): Boolean {
        val original = File(item.originalPath)
        val parent = original.parentFile ?: return false
        parent.mkdirs()
        val dest = uniqueDest(parent, original.name)
        if (!moveFile(item.trashedFile, dest)) return false
        writeMeta(readMeta().filter { it.id != item.id })
        return true
    }

    fun deleteForever(item: TrashItem): Boolean {
        val ok = item.trashedFile.deleteRecursively()
        writeMeta(readMeta().filter { it.id != item.id })
        return ok
    }

    fun emptyBin(): Int =
        emptyBinWithProgress { _, _, _, _, _ -> }.first

    /** V1.5.15: restore many with progress. Returns
     *  (restored count, failed items). Metadata is rewritten
     *  once at the end, like the batch trash moves. */
    fun restoreWithProgress(
        toRestore: List<TrashItem>,
        onProgress: (String, Int, Int, Long, Long) -> Unit
    ): Pair<Int, List<TrashItem>> {
        if (toRestore.isEmpty()) return 0 to emptyList()
        val totalBytes = toRestore.sumOf { it.sizeBytes }
        var doneBytes = 0L
        var done = 0
        val failed = mutableListOf<TrashItem>()
        val restoredIds = mutableSetOf<String>()
        try {
        for ((index, item) in toRestore.withIndex()) {
            onProgress(
                item.name, index, toRestore.size, doneBytes, totalBytes
            )
            val original = File(item.originalPath)
            val parent = original.parentFile
            var ok = false
            if (parent != null) {
                parent.mkdirs()
                ok = moveFile(
                    item.trashedFile, uniqueDest(parent, original.name)
                )
            }
            if (ok) {
                done++
                restoredIds += item.id
                writeMeta(readMeta().filter { it.id !in restoredIds })
            } else {
                failed += item
            }
            doneBytes += item.sizeBytes
            onProgress(
                item.name, index + 1, toRestore.size,
                doneBytes, totalBytes
            )
        }
        } catch (_: kotlinx.coroutines.CancellationException) {
        } finally {
            if (restoredIds.isNotEmpty()) {
                writeMeta(readMeta().filter { it.id !in restoredIds })
            }
        }
        return done to failed
    }

    /** V1.5.15: permanent delete many with progress. Returns
     *  (deleted count, failed items). Failed items keep their
     *  metadata so they stay listed in the Trash. */
    fun deleteForeverWithProgress(
        toDelete: List<TrashItem>,
        onProgress: (String, Int, Int, Long, Long) -> Unit
    ): Pair<Int, List<TrashItem>> {
        if (toDelete.isEmpty()) return 0 to emptyList()
        val totalBytes = toDelete.sumOf { it.sizeBytes }
        var doneBytes = 0L
        var done = 0
        val failed = mutableListOf<TrashItem>()
        val deletedIds = mutableSetOf<String>()
        try {
        for ((index, item) in toDelete.withIndex()) {
            onProgress(
                item.name, index, toDelete.size, doneBytes, totalBytes
            )
            if (item.trashedFile.deleteRecursively() ||
                !item.trashedFile.exists()
            ) {
                done++
                deletedIds += item.id
                writeMeta(readMeta().filter { it.id !in deletedIds })
            } else {
                failed += item
            }
            doneBytes += item.sizeBytes
            onProgress(
                item.name, index + 1, toDelete.size,
                doneBytes, totalBytes
            )
        }
        } catch (_: kotlinx.coroutines.CancellationException) {
        } finally {
            if (deletedIds.isNotEmpty()) {
                writeMeta(readMeta().filter { it.id !in deletedIds })
            }
        }
        return done to failed
    }

    /** V1.5.15: empty the bin with progress. Returns
     *  (deleted count, failed items); failures keep metadata
     *  instead of the old wipe-everything write. */
    fun emptyBinWithProgress(
        onProgress: (String, Int, Int, Long, Long) -> Unit
    ): Pair<Int, List<TrashItem>> {
        val items = readMeta()
        if (items.isEmpty()) return 0 to emptyList()
        val totalBytes = items.sumOf { it.sizeBytes }
        var doneBytes = 0L
        var done = 0
        val failed = mutableListOf<TrashItem>()
        val remaining = items.toMutableList()
        try {
        for ((index, item) in items.withIndex()) {
            onProgress(item.name, index, items.size, doneBytes, totalBytes)
            if (item.trashedFile.deleteRecursively() ||
                !item.trashedFile.exists()
            ) {
                done++
                remaining.remove(item)
                writeMeta(remaining)
            } else {
                failed += item
            }
            doneBytes += item.sizeBytes
            onProgress(
                item.name, index + 1, items.size, doneBytes, totalBytes
            )
        }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Remaining (incl. current) stay listed in the bin.
        } finally { writeMeta(remaining) }
        return done to failed
    }

    /** Removes entries older than the retention window. Run on app start. */
    fun purgeExpired(nowMs: Long = System.currentTimeMillis()): Int {
        val cutoff = nowMs - retentionDays * 86_400_000L
        val items = readMeta()
        val expired = items.filter { it.deletedAtMillis < cutoff }
        expired.forEach { it.trashedFile.deleteRecursively() }
        if (expired.isNotEmpty()) writeMeta(items.filter { it.deletedAtMillis >= cutoff })
        return expired.size
    }
}

/** V1.5.29 pure retention logic (unit-tested). */
object TrashRetention {
    val CHOICES = listOf(7, 15, 30)
    const val DEFAULT_DAYS = 15
    fun normalize(days: Int): Int =
        if (days in CHOICES) days else DEFAULT_DAYS
    fun daysLeft(deletedAtMs: Long, nowMs: Long, retentionDays: Int): Long {
        val ageDays = (nowMs - deletedAtMs).coerceAtLeast(0L) / 86_400_000L
        return (normalize(retentionDays) - ageDays).coerceAtLeast(0L)
    }
    fun isExpired(deletedAtMs: Long, nowMs: Long, retentionDays: Int): Boolean =
        deletedAtMs < nowMs - normalize(retentionDays) * 86_400_000L
}
