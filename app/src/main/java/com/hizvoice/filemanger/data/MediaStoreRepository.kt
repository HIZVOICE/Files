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
 */
object MediaStoreRepository {

    private val PROJECTION = arrayOf(
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED
    )

    private fun query(
        context: Context,
        uri: Uri,
        selection: String?,
        args: Array<String>?,
        limit: Int
    ): List<FileEntry> {
        val out = mutableListOf<FileEntry>()
        try {
            context.contentResolver.query(
                uri, PROJECTION, selection, args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                while (cursor.moveToNext() && out.size < limit) {
                    val path = cursor.getString(dataIdx) ?: continue
                    val file = File(path)
                    if (file.exists() && file.isFile) out += FileEntry(file)
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        return out
    }

    private fun count(
        context: Context,
        uri: Uri,
        selection: String?,
        args: Array<String>?
    ): Int = try {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns._ID), selection, args, null
        )?.use { it.count } ?: 0
    } catch (_: SecurityException) {
        0
    } catch (_: IllegalArgumentException) {
        0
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

    fun category(context: Context, category: FileCategory, limit: Int = 300): List<FileEntry> {
        val (selection, args) = selectionFor(category)
        return query(context, uriFor(category), selection, args, limit)
    }

    fun counts(context: Context): Map<FileCategory, Int> =
        FileCategory.values().associateWith { category ->
            val (selection, args) = selectionFor(category)
            count(context, uriFor(category), selection, args)
        }

    fun recent(context: Context, limit: Int = 50): List<FileEntry> =
        query(
            context, MediaStore.Files.getContentUri("external"),
            "${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL", null, limit
        )

    fun search(context: Context, queryText: String, limit: Int = 100): List<FileEntry> {
        if (queryText.isBlank()) return emptyList()
        return query(
            context, MediaStore.Files.getContentUri("external"),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("%$queryText%"), limit
        )
    }
}
