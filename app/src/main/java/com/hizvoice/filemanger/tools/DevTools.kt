package com.hizvoice.filemanger.tools

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.Deflater

/**
 * Developer tools engine (V1.0.8): checksums, archive creation,
 * batch rename planning, split/merge, mount-table parsing.
 * Pure JVM logic so every piece is unit-testable; UI lives in
 * ui/tools/ToolsDialogs.kt.
 */
object DevTools {

    // ---- Checksums -------------------------------------------------

    val CHECKSUM_ALGORITHMS = listOf("MD5", "SHA-1", "SHA-256")

    fun checksum(file: File, algorithm: String,
                 isCancelled: () -> Boolean = { false },
                 onProgress: (Long, Long) -> Unit = { _, _ -> }): String {
        val digest = MessageDigest.getInstance(algorithm)
        val total = file.length()
        var done = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                if (isCancelled()) throw InterruptedException("cancelled")
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                done += read
                onProgress(done, total)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Extract a hex digest of [expectedLength] from pasted text or a
     *  .sha256/.md5 sidecar line ("<hash>  <filename>"). */
    fun parseExpectedHash(text: String, expectedLength: Int): String? {
        val token = Regex("[0-9a-fA-F]{$expectedLength}")
            .find(text.trim())?.value ?: return null
        return token.lowercase()
    }

    fun hashLength(algorithm: String): Int = when (algorithm) {
        "MD5" -> 32
        "SHA-1" -> 40
        else -> 64
    }

    // ---- Archive creation ------------------------------------------

    enum class CreateFormat { ZIP_DEFLATE, ZIP_STORE, TAR_GZ }

    data class CreateResult(val files: Int, val bytes: Long, val cancelled: Boolean)

    /**
     * Pack [sources] (files/folders, recursive) into [dest].
     * Entry names are relative to each source's parent so a folder
     * keeps its own name as the top entry.
     */
    fun createArchive(
        sources: List<File>,
        dest: File,
        format: CreateFormat,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): CreateResult {
        val entries = mutableListOf<Pair<File, String>>()
        var total = 0L
        for (source in sources) {
            val parent = source.parentFile
            fun walk(file: File) {
                val rel = if (parent != null) {
                    file.absolutePath.removePrefix(parent.absolutePath)
                        .trimStart('/')
                } else file.name
                entries.add(file to rel)
                if (file.isDirectory) {
                    file.listFiles()?.sortedBy { it.name.lowercase() }
                        ?.forEach { walk(it) }
                } else {
                    total += file.length()
                }
            }
            walk(source)
        }
        var files = 0
        var done = 0L
        dest.parentFile?.mkdirs()
        val rawOut = BufferedOutputStream(FileOutputStream(dest), 128 * 1024)
        try {
            when (format) {
                CreateFormat.ZIP_DEFLATE, CreateFormat.ZIP_STORE -> {
                    ZipArchiveOutputStream(rawOut).use { zip ->
                        if (format == CreateFormat.ZIP_STORE) {
                            zip.setMethod(ZipArchiveOutputStream.STORED)
                        } else {
                            zip.setMethod(ZipArchiveOutputStream.DEFLATED)
                            zip.setLevel(Deflater.DEFAULT_COMPRESSION)
                        }
                        for ((file, rel) in entries) {
                            if (isCancelled()) {
                                return CreateResult(files, done, true)
                            }
                            val name = if (file.isDirectory) "$rel/" else rel
                            val entry = ZipArchiveEntry(name)
                            entry.method = if (
                                format == CreateFormat.ZIP_STORE
                            ) {
                                ZipArchiveEntry.STORED
                            } else {
                                ZipArchiveEntry.DEFLATED
                            }
                            entry.time = file.lastModified()
                            if (!file.isDirectory) {
                                if (format == CreateFormat.ZIP_STORE) {
                                    entry.size = file.length()
                                    entry.crc = crc32(file)
                                }
                                zip.putArchiveEntry(entry)
                                done += copyInto(file, zip, isCancelled) {
                                    onProgress(rel, done + it, total)
                                }
                                zip.closeArchiveEntry()
                                files++
                            } else {
                                if (format == CreateFormat.ZIP_STORE) {
                                    entry.size = 0
                                    entry.crc = 0
                                }
                                zip.putArchiveEntry(entry)
                                zip.closeArchiveEntry()
                            }
                        }
                    }
                }
                CreateFormat.TAR_GZ -> {
                    TarArchiveOutputStream(
                        GzipCompressorOutputStream(rawOut)
                    ).use { tar ->
                        tar.setLongFileMode(
                            TarArchiveOutputStream.LONGFILE_POSIX
                        )
                        for ((file, rel) in entries) {
                            if (isCancelled()) {
                                return CreateResult(files, done, true)
                            }
                            val entry = TarArchiveEntry(
                                file, if (file.isDirectory) "$rel/" else rel
                            )
                            tar.putArchiveEntry(entry)
                            if (!file.isDirectory) {
                                done += copyInto(file, tar, isCancelled) {
                                    onProgress(rel, done + it, total)
                                }
                                files++
                            }
                            tar.closeArchiveEntry()
                        }
                    }
                }
            }
        } catch (e: InterruptedException) {
            dest.delete()
            return CreateResult(files, done, true)
        }
        return CreateResult(files, done, false)
    }

    private fun crc32(file: File): Long {
        val crc = java.util.zip.CRC32()
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                crc.update(buffer, 0, read)
            }
        }
        return crc.value
    }

    private fun copyInto(
        file: File,
        out: java.io.OutputStream,
        isCancelled: () -> Boolean,
        onChunk: (Long) -> Unit
    ): Long {
        var copied = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                if (isCancelled()) throw InterruptedException("cancelled")
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                copied += read
                onChunk(copied)
            }
        }
        return copied
    }

    // ---- Batch rename ----------------------------------------------

    data class RenamePlan(val file: File, val newName: String) {
        val changed: Boolean get() = newName != file.name
    }

    /**
     * Plan a batch rename. Modes combine in order: find/replace
     * (literal or regex) on the base name, then an optional pattern
     * with {name}, {n} (number, zero-padded to [padWidth]) and
     * {ext} placeholders. Extension is preserved unless the pattern
     * uses {ext} explicitly.
     */
    fun planBatchRename(
        files: List<File>,
        find: String = "",
        replace: String = "",
        useRegex: Boolean = false,
        pattern: String = "",
        startNumber: Int = 1,
        padWidth: Int = 3
    ): List<RenamePlan> {
        val regex = if (useRegex && find.isNotEmpty()) {
            try { Regex(find) } catch (_: Exception) { null }
        } else null
        return files.mapIndexed { index, file ->
            val dot = file.name.lastIndexOf('.')
            val base = if (dot > 0 && !file.isDirectory) {
                file.name.substring(0, dot)
            } else file.name
            val ext = if (dot > 0 && !file.isDirectory) {
                file.name.substring(dot + 1)
            } else ""
            var newBase = base
            if (find.isNotEmpty()) {
                newBase = if (regex != null) {
                    regex.replace(newBase, replace)
                } else {
                    newBase.replace(find, replace)
                }
            }
            val number = (startNumber + index).toString()
                .padStart(padWidth.coerceAtLeast(1), '0')
            val newName = if (pattern.isNotBlank()) {
                var result = pattern
                    .replace("{name}", newBase)
                    .replace("{n}", number)
                if (result.contains("{ext}")) {
                    result = result.replace("{ext}", ext)
                    result.trimEnd('.')
                } else if (ext.isNotEmpty()) {
                    "$result.$ext"
                } else result
            } else {
                if (ext.isNotEmpty()) "$newBase.$ext" else newBase
            }
            RenamePlan(file, newName.replace('/', '_').trim())
        }
    }

    /** Problems that must block applying a plan: blank names,
     *  duplicates inside the plan, collisions with untouched files. */
    fun renameProblems(plans: List<RenamePlan>): List<String> {
        val problems = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (plan in plans) {
            if (plan.newName.isBlank()) {
                problems.add("${plan.file.name}: new name is blank")
            }
            val key = (plan.file.parentFile?.absolutePath ?: "") +
                "/" + plan.newName.lowercase()
            if (!seen.add(key)) {
                problems.add("Duplicate new name: ${plan.newName}")
            }
            val dest = File(plan.file.parentFile, plan.newName)
            if (plan.changed && dest.exists() &&
                plans.none { it.file.absolutePath == dest.absolutePath }
            ) {
                problems.add("${plan.newName} already exists")
            }
        }
        return problems
    }

    /** Apply via two-phase rename so swaps inside the set work. */
    fun applyBatchRename(plans: List<RenamePlan>): Int {
        val changed = plans.filter { it.changed }
        val temps = changed.map { plan ->
            val temp = File(
                plan.file.parentFile,
                ".files-rename-${System.nanoTime()}-${plan.file.name}"
            )
            plan to temp
        }
        var renamed = 0
        for ((plan, temp) in temps) {
            if (!plan.file.renameTo(temp)) return renamed
        }
        for ((plan, temp) in temps) {
            if (temp.renameTo(File(plan.file.parentFile, plan.newName))) {
                renamed++
            } else {
                temp.renameTo(plan.file)
            }
        }
        return renamed
    }

    // ---- Split / merge ---------------------------------------------

    /** Split [file] into [partSize]-byte parts named name.001, .002… */
    fun splitFile(
        file: File,
        partSize: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<File> {
        require(partSize > 0) { "Part size must be positive" }
        val parts = mutableListOf<File>()
        val total = file.length()
        var done = 0L
        var index = 1
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (done < total) {
                if (isCancelled()) throw InterruptedException("cancelled")
                val part = File(
                    file.parentFile,
                    "${file.name}.%03d".format(index++)
                )
                var remaining = minOf(partSize, total - done)
                FileOutputStream(part).use { out ->
                    while (remaining > 0) {
                        if (isCancelled()) {
                            throw InterruptedException("cancelled")
                        }
                        val read = input.read(
                            buffer, 0,
                            minOf(buffer.size.toLong(), remaining).toInt()
                        )
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        remaining -= read
                        done += read
                        onProgress(done, total)
                    }
                }
                parts.add(part)
            }
        }
        return parts
    }

    /** Parts of a split set, sorted, when [file] looks like name.001. */
    fun splitParts(file: File): List<File> {
        val match = Regex("^(.*)\\.(\\d{3})$").find(file.name)
            ?: return emptyList()
        val base = match.groupValues[1]
        val parent = file.parentFile ?: return emptyList()
        return parent.listFiles()
            ?.filter {
                Regex("^${Regex.escape(base)}\\.(\\d{3})$")
                    .matches(it.name)
            }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    fun mergeParts(
        parts: List<File>,
        dest: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Long {
        val total = parts.sumOf { it.length() }
        var done = 0L
        FileOutputStream(dest).use { out ->
            val buffer = ByteArray(128 * 1024)
            for (part in parts) {
                FileInputStream(part).use { input ->
                    while (true) {
                        if (isCancelled()) {
                            throw InterruptedException("cancelled")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                    }
                }
            }
        }
        return done
    }

    // ---- Mount table (remount RW) ----------------------------------

    data class MountInfo(
        val mountPoint: String,
        val fsType: String,
        val readOnly: Boolean
    )

    val REMOUNT_PARTITIONS = listOf(
        "/system", "/vendor", "/product", "/system_ext", "/odm"
    )

    /** Parse /proc/mounts content into mount-point -> info. */
    fun parseMounts(content: String): Map<String, MountInfo> {
        val result = linkedMapOf<String, MountInfo>()
        for (line in content.lines()) {
            val fields = line.trim().split(Regex("\\s+"))
            if (fields.size < 4) continue
            val mountPoint = fields[1]
                .replace("\\040", " ")
            val options = fields[3].split(",")
            result[mountPoint] = MountInfo(
                mountPoint = mountPoint,
                fsType = fields[2],
                readOnly = "ro" in options
            )
        }
        return result
    }
}
