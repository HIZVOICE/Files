package com.hizvoice.filemanger.root

import android.content.Context
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.SortOrder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Root-aware file operations (V1.0.3). Every entry point here is
 * gated by the caller on Settings.rootEnabled — root is never used
 * silently, and normal user-storage operations keep using plain
 * java.io.File unless the path actually requires root.
 *
 * A path "needs root" when it lives outside the user storage roots
 * (e.g. /sys/fs/pstore, /data/adb, /proc) or the app cannot read /
 * write it directly. Copying FROM a protected path to user storage
 * fixes ownership/permissions afterwards so the copy is readable
 * and sendable (the pstore use case).
 */
object RootFiles {

    /** True when [file] sits under one of the user storage [roots]. */
    fun isUnderUserStorage(file: File, roots: List<File>): Boolean {
        val path = file.absolutePath
        return roots.any { root ->
            path == root.absolutePath || path.startsWith(root.absolutePath + "/")
        }
    }

    /** True when reading/listing [file] requires the root shell. */
    fun needsRoot(file: File, roots: List<File>): Boolean {
        if (!isUnderUserStorage(file, roots)) return true
        // User storage, but the app cannot read it (e.g. restricted
        // Android/data corners): fall back to root for this path.
        return file.exists() && !file.canRead()
    }

    /** True when writing into [dir] requires the root shell. */
    fun destNeedsRoot(dir: File, roots: List<File>): Boolean {
        if (!isUnderUserStorage(dir, roots)) return true
        return dir.exists() && !dir.canWrite()
    }

    fun smartExists(file: File, roots: List<File>, rootEnabled: Boolean): Boolean =
        if (rootEnabled && !isUnderUserStorage(file, roots)) {
            RootShell.exists(file.absolutePath)
        } else {
            file.exists()
        }

    fun smartIsDirectory(file: File, roots: List<File>, rootEnabled: Boolean): Boolean =
        if (rootEnabled && needsRoot(file, roots)) {
            RootShell.isDirectory(file.absolutePath)
        } else {
            file.isDirectory
        }

    /**
     * Lists [dir], using the root shell when the path needs it or
     * the plain listing fails (null from listFiles). Falls back to
     * an empty list — never a crash — when neither path works.
     */
    fun listDirSmart(
        dir: File,
        sort: SortOrder,
        showHidden: Boolean,
        rootEnabled: Boolean,
        roots: List<File>
    ): List<FileEntry> {
        if (rootEnabled && needsRoot(dir, roots)) {
            return rootList(dir, sort, showHidden) ?: emptyList()
        }
        val plain = try {
            dir.listFiles()
        } catch (_: SecurityException) {
            null
        }
        if (plain != null) return FileRepository.listDir(dir, sort, showHidden)
        if (rootEnabled) return rootList(dir, sort, showHidden) ?: emptyList()
        return emptyList()
    }

    private fun rootList(dir: File, sort: SortOrder, showHidden: Boolean): List<FileEntry>? {
        val listed = RootShell.listDir(dir.absolutePath) ?: return null
        val visible = listed.filter { showHidden || !FileRepository.isHiddenName(it.name) }
        return FileRepository.sortEntries(visible, sort)
    }

    /** Byte total for paste progress, root-aware. */
    fun totalSize(file: File, roots: List<File>, rootEnabled: Boolean): Long =
        if (rootEnabled && needsRoot(file, roots)) {
            RootShell.totalSize(file.absolutePath)
        } else if (file.isDirectory) {
            file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else {
            file.length()
        }

    private fun uniqueDest(destDir: File, name: String, roots: List<File>, rootEnabled: Boolean): File {
        var candidate = File(destDir, name)
        if (!smartExists(candidate, roots, rootEnabled)) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (smartExists(candidate, roots, rootEnabled)) {
            candidate = File(destDir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return candidate
    }

    private suspend fun copyOneFile(
        src: File,
        dest: File,
        roots: List<File>,
        rootEnabled: Boolean,
        onChunk: suspend (Long) -> Unit
    ): Boolean {
        val useRoot = rootEnabled &&
            (needsRoot(src, roots) || destNeedsRoot(dest.parentFile ?: dest, roots))
        if (useRoot) {
            val fix = isUnderUserStorage(dest, roots)
            val ok = RootShell.copyFile(src.absolutePath, dest.absolutePath, fix)
            if (ok) onChunk(totalSize(dest, roots, rootEnabled).coerceAtLeast(0))
            return ok
        }
        return try {
            FileInputStream(src).use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        onChunk(read.toLong())
                    }
                }
            }
            dest.setLastModified(src.lastModified())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun mkdirSmart(dir: File, roots: List<File>, rootEnabled: Boolean): Boolean =
        if (rootEnabled && destNeedsRoot(dir, roots)) {
            RootShell.mkdirs(dir.absolutePath)
        } else {
            dir.mkdirs() || dir.isDirectory
        }

    private fun removeSmart(file: File, roots: List<File>, rootEnabled: Boolean): Boolean =
        if (rootEnabled && needsRoot(file, roots)) {
            RootShell.remove(file.absolutePath)
        } else {
            file.deleteRecursively()
        }

    /**
     * Paste engine for root-involved copies/moves (mirrors the
     * normal pasteFiles semantics: collision-safe "name (1).ext",
     * per-file progress, partial cleanup on cancel). Moves try a
     * root `mv` first, then copy + delete. Progress is reported as
     * (currentName, copiedBytes, totalBytes).
     */
    suspend fun pasteRoot(
        sources: List<File>,
        destDir: File,
        move: Boolean,
        roots: List<File>,
        rootEnabled: Boolean,
        onProgress: suspend (String, Long, Long) -> Unit
    ): String {
        val total = sources.sumOf { totalSize(it, roots, rootEnabled) }.coerceAtLeast(1)
        var copied = 0L
        var done = 0
        var skipped = 0
        var sourceKept = 0

        suspend fun copyTree(src: File, dest: File): Boolean {
            coroutineContext.ensureActive()
            if (!smartIsDirectory(src, roots, rootEnabled)) {
                onProgress(src.name, copied, total)
                val ok = copyOneFile(src, dest, roots, rootEnabled) { chunk ->
                    copied += chunk
                    onProgress(src.name, copied, total)
                }
                return ok
            }
            if (!mkdirSmart(dest, roots, rootEnabled)) return false
            val children = listDirSmart(src, SortOrder.NAME, showHidden = true, rootEnabled, roots)
            var allOk = true
            for (child in children) {
                if (!copyTree(child.file, File(dest, child.name))) allOk = false
            }
            return allOk
        }

        for (src in sources) {
            if (!smartExists(src, roots, rootEnabled)) { skipped++; continue }
            if (move && src.parentFile?.absolutePath == destDir.absolutePath) { skipped++; continue }
            val dest = uniqueDest(destDir, src.name, roots, rootEnabled)
            onProgress(src.name, copied, total)
            try {
                val srcSize = totalSize(src, roots, rootEnabled)
                if (move && rootEnabled &&
                    RootShell.move(
                        src.absolutePath, dest.absolutePath,
                        fixDestPerms = isUnderUserStorage(dest, roots)
                    )
                ) {
                    copied += srcSize
                    done++
                    onProgress(src.name, copied, total)
                    continue
                }
                val ok = copyTree(src, dest)
                if (!ok) {
                    removeSmart(dest, roots, rootEnabled)
                    skipped++
                    continue
                }
                if (move) {
                    if (removeSmart(src, roots, rootEnabled)) done++
                    else { done++; sourceKept++ }
                } else {
                    done++
                }
                onProgress(src.name, copied, total)
            } catch (e: CancellationException) {
                removeSmart(dest, roots, rootEnabled)
                throw e
            } catch (_: Exception) {
                removeSmart(dest, roots, rootEnabled)
                skipped++
            }
        }
        val verb = if (move) "Moved" else "Copied"
        val keptNote = if (sourceKept > 0) " ($sourceKept source(s) could not be removed)" else ""
        return if (skipped == 0) "$verb $done item(s)$keptNote"
        else "$verb $done item(s), $skipped skipped$keptNote"
    }

    /**
     * Copies a protected file into the app cache (readable, mode
     * fixed) so built-in viewers and the share sheet can use it.
     * Returns the cache copy, or null on failure.
     */
    fun copyToCache(context: Context, file: File): File? {
        val cacheDir = File(context.cacheDir, "rootshare")
        cacheDir.mkdirs()
        var dest = File(cacheDir, file.name)
        var i = 1
        val base = file.name.substringBeforeLast('.', file.name)
        val ext = file.name.substringAfterLast('.', "")
        while (dest.exists()) {
            dest = File(cacheDir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        val ok = RootShell.copyFile(file.absolutePath, dest.absolutePath, fixDestPerms = true)
        return if (ok && dest.exists()) dest else null
    }

    /** Permanent root delete; returns how many items were removed. */
    fun deletePermanent(files: List<File>): Int =
        files.count { RootShell.remove(it.absolutePath) }
}
