package com.hizvoice.filemanger.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/**
 * MediaStore-backed categories / Recent / Search (V0.1.3).
 *
 * The old bounded File walks cut off at depth 3, missing WhatsApp and
 * Telegram media under Android/media/... MediaStore indexes the whole
 * volume, so counts and lists are complete. Folder browsing stays on
 * java.io.File (FileRepository.listDir). DATA paths are readable because
 * Files gates on All Files Access (MANAGE_EXTERNAL_STORAGE); without it
 * queries return empty and callers fall back to the File walks.
 *
 * V1.0: hidden filtering at this surface too — rows whose path contains
 * a dot segment or lives under a .nomedia directory are excluded unless
 * the user enabled Settings → "Show hidden files". Recent also applies
 * the 1 MB (1 MiB) size floor (V1.5.14) so small pictures
 * never list.
 */
object MediaStoreRepository {

    private val PROJECTION = arrayOf(
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED
    )

    private fun isVisible(file: File, showHidden: Boolean, nomediaCache: MutableMap<String, Boolean>): Boolean {
        if (FileRepository.isHiddenPath(file) && !showHidden) return false
        if (showHidden) return true
        // .nomedia directories: media scanner honours them for the media
        // collections, but the Files collection can still surface rows.
        var dir = file.parentFile
        while (dir != null) {
            val key = dir.absolutePath
            val hasNomedia = nomediaCache.getOrPut(key) { File(dir, ".nomedia").exists() }
            if (hasNomedia) return false
            dir = dir.parentFile
        }
        return true
    }

    private fun query(
        context: Context,
        uri: Uri,
        selection: String?,
        args: Array<String>?,
        limit: Int,
        showHidden: Boolean,
        minBytes: Long = 0L,
        excludeAndroidFolder: Boolean = false
    ): List<FileEntry> {
        val out = mutableListOf<FileEntry>()
        val nomediaCache = mutableMapOf<String, Boolean>()
        // MediaStore can hold duplicate rows for one path (stale
        // scan + rescan, SD + internal views of the same file).
        // Duplicates waste thumbnail work and inflate counts, so
        // each absolute path is admitted once, here at the source.
        val seenPaths = HashSet<String>()
        try {
            context.contentResolver.query(
                uri, PROJECTION, selection, args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                while (cursor.moveToNext() && out.size < limit) {
                    // One corrupt/unreadable row must not kill the
                    // whole category list.
                    try {
                        val path = cursor.getString(dataIdx) ?: continue
                        // V1.5.13 Recent only: hide Android-folder
                        // rows (WhatsApp flood) before they can fill
                        // the bounded latest-300 window.
                        if (excludeAndroidFolder &&
                            FileRepository.isInAndroidFolder(path)
                        ) continue
                        if (!seenPaths.add(path)) continue
                        if (sizeIdx >= 0 && cursor.getLong(sizeIdx) < minBytes) continue
                        val file = File(path)
                        if (!file.exists() || !file.isFile) continue
                        if (!isVisible(file, showHidden, nomediaCache)) continue
                        out += FileEntry(file)
                    } catch (_: Throwable) {
                        continue
                    }
                }
            }
        } catch (_: Throwable) {
            // V1.4.0: was SecurityException / IllegalArgumentException
            // only. A provider dying mid-query (CursorWindow /
            // DeadObject / OOM while materialising rows) threw
            // straight through the category load and exited the
            // app. Empty is safe: callers fall back to the bounded
            // File walks, and counts keep their cached values.
            return emptyList()
        }
        return out
    }

    private fun mimeSelection(mimes: List<String>): String =
        "${MediaStore.MediaColumns.MIME_TYPE} IN (${mimes.joinToString(",") { "?" }})"

    private fun mimesFor(category: FileCategory): List<String> = when (category) {
        FileCategory.DOCUMENTS -> listOf(
            "application/pdf", "text/plain", "text/markdown",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
        FileCategory.APKS -> listOf("application/vnd.android.package-archive")
        FileCategory.ARCHIVES -> listOf(
            "application/zip", "application/x-7z-compressed",
            "application/x-rar-compressed", "application/vnd.rar",
            "application/x-tar", "application/gzip", "application/x-gzip",
            "application/x-xz", "application/x-bzip2", "application/x-compressed"
        )
        else -> emptyList()
    }

    private fun uriFor(category: FileCategory): Uri = when (category) {
        FileCategory.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        FileCategory.VIDEOS -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        FileCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> MediaStore.Files.getContentUri("external")
    }

    private fun selectionFor(category: FileCategory): Pair<String?, Array<String>?> = when (category) {
        FileCategory.DOWNLOADS ->
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("Download/%")
        FileCategory.DOCUMENTS, FileCategory.APKS, FileCategory.ARCHIVES -> {
            val mimes = mimesFor(category)
            mimeSelection(mimes) to mimes.toTypedArray()
        }
        else -> null to null
    }

    fun category(
        context: Context,
        category: FileCategory,
        limit: Int = 300,
        showHidden: Boolean = false
    ): List<FileEntry> {
        val (selection, args) = selectionFor(category)
        // distinctBy is belt-and-braces over query()'s seen-paths
        // guard: category lists feed the grid directly, and a
        // duplicate path must never reach it.
        return query(context, uriFor(category), selection, args, limit, showHidden)
            .distinctBy { it.file.absolutePath }
    }

    /** Counts honour the same hidden rule as the lists they label. */
    fun counts(context: Context, showHidden: Boolean = false): Map<FileCategory, Int> =
        countsAndSizes(context, showHidden).mapValues { it.value.first }

    /**
     * Count + total bytes per category in one query pass each
     * (V1.1.0 tile subtitle: "26 files • 26 MB"). Sizes come from
     * the MediaStore SIZE column via FileEntry lengths.
     */
    fun countsAndSizes(
        context: Context,
        showHidden: Boolean = false
    ): Map<FileCategory, Pair<Int, Long>> =
        FileCategory.values().associateWith { category ->
            val (selection, args) = selectionFor(category)
            val rows = query(
                context, uriFor(category), selection, args, COUNT_SCAN_CAP, showHidden
            )
            rows.size to rows.sumOf { it.sizeBytes }
        }

    private const val COUNT_SCAN_CAP = 100_000

    fun recent(context: Context, limit: Int = 50, showHidden: Boolean = false): List<FileEntry> =
        query(
            context, MediaStore.Files.getContentUri("external"),
            "${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL", null, limit,
            showHidden, minBytes = FileRepository.RECENT_MIN_BYTES,
            excludeAndroidFolder = true
        ).distinctBy { it.file.absolutePath }

    fun search(context: Context, queryText: String, limit: Int = 100, showHidden: Boolean = false): List<FileEntry> {
        if (queryText.isBlank()) return emptyList()
        return query(
            context, MediaStore.Files.getContentUri("external"),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("%$queryText%"), limit, showHidden
        ).distinctBy { it.file.absolutePath }
    }
}
