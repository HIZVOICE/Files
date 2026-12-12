package com.hizvoice.filemanger.data

import java.io.File
import java.util.Locale

/**
 * Subcategory source tabs inside a category (V1.1.0, Hizvoice
 * reference): Images → All / Camera / Screenshots / WhatsApp /
 * Telegram / … derived from each file's source folder. Same
 * pattern for Video/Audio/Documents/APKs/Archives. Pure logic.
 */
object Subcategories {

    private val KNOWN_ORDER = listOf(
        "Camera", "Screenshots", "WhatsApp", "Telegram", "Signal",
        "Download", "Pictures", "Movies", "Music", "Documents",
        "DCIM", "Other"
    )

    /** Source label for one file path. */
    fun sourceOf(file: File): String {
        val path = file.absolutePath.lowercase(Locale.ROOT)
        val segments = path.split('/').filter { it.isNotEmpty() }
        return when {
            "whatsapp" in segments || path.contains("com.whatsapp") -> "WhatsApp"
            "telegram" in segments || path.contains("org.telegram") -> "Telegram"
            "signal" in segments || path.contains("org.thoughtcrime") -> "Signal"
            segments.any { it == "screenshots" || it == "screenshot" } -> "Screenshots"
            segments.zipWithNext().any { (a, b) -> a == "dcim" && b == "camera" } ||
                segments.lastOrNull() == "camera" -> "Camera"
            "download" in segments || "downloads" in segments -> "Download"
            "pictures" in segments -> "Pictures"
            "movies" in segments -> "Movies"
            "music" in segments -> "Music"
            "documents" in segments -> "Documents"
            "dcim" in segments -> "DCIM"
            else -> {
                // Generic: nearest meaningful parent folder name.
                val parent = file.parentFile?.name
                if (parent.isNullOrBlank() || parent == "0" || parent == "emulated") {
                    "Other"
                } else {
                    parent.replaceFirstChar { it.uppercase(Locale.ROOT) }
                }
            }
        }
    }

    /** (label, count) tabs for a category list, known sources first. */
    fun tabs(entries: List<FileEntry>): List<Pair<String, Int>> {
        val counts = entries.filter { !it.isDirectory }
            .groupingBy { sourceOf(it.file) }.eachCount()
        return counts.entries
            .sortedWith(
                compareBy<Map.Entry<String, Int>> {
                    val idx = KNOWN_ORDER.indexOf(it.key)
                    if (idx >= 0) idx else KNOWN_ORDER.size
                }.thenByDescending { it.value }
            )
            .map { it.key to it.value }
    }

    fun filter(entries: List<FileEntry>, subcategory: String?): List<FileEntry> =
        if (subcategory == null) entries
        else entries.filter { !it.isDirectory && sourceOf(it.file) == subcategory }
}
