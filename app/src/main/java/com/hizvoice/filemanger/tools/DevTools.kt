package com.hizvoice.filemanger.tools

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.tukaani.xz.LZMA2Options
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
import com.hizvoice.filemanger.archive.SevenZipNative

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

    enum class CreateFormat { ZIP_DEFLATE, ZIP_STORE, TAR_GZ, SEVEN_Z }

    data class CreateResult(val files: Int, val bytes: Long, val cancelled: Boolean, val parts: Int = 1)

    /** V1.5.27 7-Zip options. Honest library limits (commons-compress
     *  1.23): AES-256 content encryption yes, filename/header
     *  encryption NO (header stays readable), solid blocks NO
     *  (one folder per file), ISO/WIM/CAB/DMG read NO, SFX NO.
     *  Level/dictionary/split/update/test/benchmark are ours. */
    data class SevenZOptions(
        val level: Int = 5, val dictMb: Int = 16,
        val splitMb: Int = 0, val update: Boolean = false,
        // V1.5.28 real 7zz: header/filename encryption, solid
        // blocks, self-extracting (.exe) — native engine only.
        val headerEncrypt: Boolean = false,
        val solid: Boolean = true,
        val sfx: Boolean = false
    )
    data class TestResult(val entries: Int, val bytes: Long)
    data class BenchResult(val mbPerSec: Double, val ratioPercent: Double, val millis: Long)

    /** Integrity test: read every entry fully (CRC checked by the
     *  library). 7z direct; other kinds via extract-to-temp. */
    fun testArchive(file: File, password: CharArray? = null,
                    isCancelled: () -> Boolean = { false }): TestResult {
        if (SevenZipNative.available()) {
            val (n, b) = SevenZipNative.test(file, password, isCancelled)
            return TestResult(n, b)
        }
        var entries = 0; var bytes = 0L
        SevenZFile(file, password).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (isCancelled()) throw InterruptedException("cancelled")
                if (!e.isDirectory) {
                    val buf = ByteArray(128 * 1024)
                    while (true) { val n = z.read(buf); if (n <= 0) break; bytes += n }
                    entries++
                }
            }
        }
        return TestResult(entries, bytes)
    }

    /** LZMA2 benchmark on 8 MiB mixed text/random data. */
    fun benchmark7z(level: Int = 5, dictMb: Int = 16): BenchResult {
        val data = ByteArray(8 * 1024 * 1024)
        val rnd = java.util.Random(42)
        val words = "the quick brown fox files archive compression ".toByteArray()
        for (i in data.indices) data[i] = if (i % 3 == 0) rnd.nextInt(256).toByte() else words[i % words.size]
        val opts = LZMA2Options(level.coerceIn(1, 9)).apply { setDictSize(dictMb.coerceIn(1, 64) * 1024 * 1024) }
        var outBytes = 0L
        val counting = object : java.io.OutputStream() {
            override fun write(b: Int) { outBytes++ }
            override fun write(b: ByteArray, off: Int, len: Int) { outBytes += len }
        }
        val t0 = System.nanoTime()
        org.tukaani.xz.XZOutputStream(counting, opts).use { it.write(data) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        return BenchResult(
            (data.size / 1048576.0) / (ms.coerceAtLeast(1) / 1000.0),
            outBytes * 100.0 / data.size, ms)
    }

    /** Split [file] into .001/.002... parts of [partBytes]; deletes
     *  the original, returns part count. */
    fun splitVolumes(file: File, partBytes: Long): Int {
        if (partBytes <= 0 || file.length() <= partBytes) return 1
        var part = 1; var remaining = file.length()
        FileInputStream(file).use { input ->
            val buf = ByteArray(256 * 1024)
            while (remaining > 0) {
                val out = File(file.parentFile, file.name + ".%03d".format(part))
                var left = minOf(partBytes, remaining)
                FileOutputStream(out).use { o ->
                    while (left > 0) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        o.write(buf, 0, n); left -= n; remaining -= n
                    }
                }
                part++
            }
        }
        file.delete()
        return part - 1
    }

    /**
     * Pack [sources] (files/folders, recursive) into [dest].
     * Entry names are relative to each source's parent so a folder
     * keeps its own name as the top entry.
     */
    fun createArchive(
        sources: List<File>,
        dest: File,
        format: CreateFormat,
        // V1.4.3: optional AES-256 password, SEVEN_Z only
        // (commons-compress SevenZOutputFile password ctor, 1.23+).
        password: CharArray? = null,
        sevenZ: SevenZOptions = SevenZOptions(),
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): CreateResult {
        // V1.5.27 update mode: existing 7z entries extracted to a
        // temp folder and merged under the new sources (new wins).
        var updateTemp: File? = null
        val effectiveSources = if (format == CreateFormat.SEVEN_Z && sevenZ.update && dest.exists()) {
            val tmp = java.nio.file.Files.createTempDirectory("files-7z-update").toFile()
            updateTemp = tmp
            val pw0 = password?.takeIf { it.isNotEmpty() }
            SevenZFile(dest, pw0).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath)) continue
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { o ->
                            val buf = ByteArray(128 * 1024)
                            while (true) { val n = z.read(buf); if (n <= 0) break; o.write(buf, 0, n) }
                        }
                    }
                }
            }
            val newNames = sources.map { it.name }.toSet()
            val kept = tmp.listFiles()?.filter { it.name !in newNames } ?: emptyList()
            kept + sources
        } else sources
        val entries = mutableListOf<Pair<File, String>>()
        var total = 0L
        for (source in effectiveSources) {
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
        // V1.5.28: real 7zz engine for 7z (header encrypt, solid,
        // SFX, split, update). Commons fallback if not bundled.
        if (format == CreateFormat.SEVEN_Z && SevenZipNative.available()) {
            val pw = password?.takeIf { it.isNotEmpty() }
            if (!sevenZ.update && dest.exists()) dest.delete()
            val args = mutableListOf("a", "-t7z", "-y",
                "-mx=" + sevenZ.level.coerceIn(0, 9),
                "-md=" + sevenZ.dictMb.coerceIn(1, 64) + "m",
                if (sevenZ.solid) "-ms=on" else "-ms=off")
            if (pw != null) {
                args += "-p" + String(pw)
                if (sevenZ.headerEncrypt) args += "-mhe=on"
            }
            if (sevenZ.splitMb > 0) args += "-v" + sevenZ.splitMb + "m"
            if (sevenZ.sfx) SevenZipNative.sfxModule()?.let { args += "-sfx" + it.absolutePath }
            args += dest.absolutePath
            effectiveSources.forEach { args += it.absolutePath }
            val r = SevenZipNative.run(args, isCancelled) { line ->
                val pct = Regex("""(\d+)%""").find(line)?.groupValues?.get(1)?.toLongOrNull()
                if (pct != null) onProgress(dest.name, pct, 100)
            }
            updateTemp?.deleteRecursively()
            if (isCancelled()) return CreateResult(0, 0, true)
            if (r.exitCode != 0) throw IllegalStateException(
                "7zz create failed (${r.exitCode}): " +
                    r.output.lineSequence().lastOrNull { it.isNotBlank() })
            val partCount = if (sevenZ.splitMb > 0)
                dest.parentFile?.listFiles()?.count {
                    it.name.startsWith(dest.name + ".") } ?: 1 else 1
            return CreateResult(
                entries.count { !it.first.isDirectory },
                if (dest.exists()) dest.length() else 0L, false,
                maxOf(1, partCount))
        }
        try {
            when (format) {
                CreateFormat.SEVEN_Z -> {
                    // SevenZOutputFile needs random access to the
                    // destination file itself (no stream wrapper).
                    val pw = password?.takeIf { it.isNotEmpty() }
                    val szOpts = sevenZ
                    SevenZOutputFile(dest, pw).use { sevenZ ->
                        sevenZ.setContentMethods(listOf(
                            if (szOpts.level <= 0) SevenZMethodConfiguration(SevenZMethod.COPY)
                            else SevenZMethodConfiguration(SevenZMethod.LZMA2,
                                LZMA2Options(szOpts.level.coerceIn(1, 9)).apply {
                                    setDictSize(szOpts.dictMb.coerceIn(1, 64) * 1024 * 1024)
                                })))
                        for ((file, rel) in entries) {
                            if (isCancelled()) {
                                return CreateResult(files, done, true)
                            }
                            val entry = sevenZ.createArchiveEntry(file, rel)
                            sevenZ.putArchiveEntry(entry)
                            if (!file.isDirectory) {
                                done += copyInto(
                                    file,
                                    object : java.io.OutputStream() {
                                        override fun write(b: Int) =
                                            sevenZ.write(b)
                                        override fun write(
                                            b: ByteArray, off: Int, len: Int
                                        ) = sevenZ.write(b, off, len)
                                    },
                                    isCancelled
                                ) { onProgress(rel, done + it, total) }
                                files++
                            }
                            sevenZ.closeArchiveEntry()
                        }
                    }
                }
                CreateFormat.ZIP_DEFLATE, CreateFormat.ZIP_STORE -> {
                    ZipArchiveOutputStream(
                        BufferedOutputStream(FileOutputStream(dest), 128 * 1024)
                    ).use { zip ->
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
                        GzipCompressorOutputStream(
                            BufferedOutputStream(
                                FileOutputStream(dest), 128 * 1024
                            )
                        )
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
        updateTemp?.deleteRecursively()
        val parts = if (format == CreateFormat.SEVEN_Z && sevenZ.splitMb > 0)
            splitVolumes(dest, sevenZ.splitMb * 1024L * 1024L) else 1
        return CreateResult(files, done, false, parts)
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

    // ---- Group files (V1.0.8, real implementation) -----------------

    enum class FileGroup(val folderName: String) {
        MUSIC("Music"), VIDEOS("Videos"), PICTURES("Pictures"),
        DOCUMENTS("Documents"), DOWNLOADS("Downloads")
    }

    data class GroupCandidate(val file: File, val group: FileGroup)

    private val GROUP_EXTENSIONS: Map<FileGroup, Set<String>> = mapOf(
        FileGroup.MUSIC to setOf(
            "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma"
        ),
        FileGroup.VIDEOS to setOf(
            "mp4", "mkv", "avi", "mov", "webm", "3gp", "ts", "m4v"
        ),
        FileGroup.PICTURES to setOf(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "avif"
        ),
        FileGroup.DOCUMENTS to setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "md", "odt", "csv", "rtf", "epub"
        ),
        FileGroup.DOWNLOADS to setOf(
            "zip", "tar", "gz", "xz", "bz2", "7z", "rar", "apk",
            "xapk", "apks", "bin", "img", "iso"
        )
    )

    fun groupFor(file: File): FileGroup? {
        val ext = file.extension.lowercase()
        return GROUP_EXTENSIONS.entries
            .firstOrNull { ext in it.value }?.key
    }

    /**
     * Scattered files = loose files in the storage root and in
     * Download/ that belong in a type folder and are not already
     * there. Hidden files and folders are never touched.
     */
    fun scanGroupCandidates(root: File): List<GroupCandidate> {
        val targets = FileGroup.entries.map {
            File(root, it.folderName).absolutePath
        }.toSet()
        val scanDirs = listOf(root, File(root, "Download"))
        val result = mutableListOf<GroupCandidate>()
        for (dir in scanDirs) {
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!child.isFile || child.name.startsWith(".")) continue
                val group = groupFor(child) ?: continue
                val destDir = File(root, group.folderName)
                if (child.parentFile?.absolutePath ==
                    destDir.absolutePath
                ) continue
                if (child.parentFile?.absolutePath in targets &&
                    dir == root
                ) continue
                result.add(GroupCandidate(child, group))
            }
        }
        return result.sortedWith(
            compareBy({ it.group.ordinal }, { it.file.name.lowercase() })
        )
    }

    data class GroupMoveResult(
        val moved: List<Pair<File, File>>,
        val cancelled: Boolean
    )

    /** Move candidates into root/<Group>/ with collision rename. */
    fun groupMove(
        root: File,
        candidates: List<GroupCandidate>,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> }
    ): GroupMoveResult {
        val moved = mutableListOf<Pair<File, File>>()
        candidates.forEachIndexed { index, candidate ->
            if (isCancelled()) return GroupMoveResult(moved, true)
            val destDir = File(root, candidate.group.folderName)
            destDir.mkdirs()
            var dest = File(destDir, candidate.file.name)
            if (dest.exists()) {
                val dot = candidate.file.name.lastIndexOf('.')
                val base = if (dot > 0) {
                    candidate.file.name.substring(0, dot)
                } else candidate.file.name
                val ext = if (dot > 0) {
                    candidate.file.name.substring(dot)
                } else ""
                var i = 1
                while (dest.exists()) {
                    dest = File(destDir, "$base ($i)$ext")
                    i++
                }
            }
            val ok = candidate.file.renameTo(dest) || run {
                // Cross-filesystem fallback: copy + delete.
                try {
                    candidate.file.inputStream().use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    candidate.file.delete()
                } catch (_: Exception) {
                    dest.delete()
                    false
                }
            }
            if (ok) moved.add(candidate.file to dest)
            onProgress(candidate.file.name, index + 1, candidates.size)
        }
        return GroupMoveResult(moved, false)
    }

    /** Undo a group move: put every file back where it came from. */
    fun groupUndo(moved: List<Pair<File, File>>): Int {
        var restored = 0
        for ((original, current) in moved.asReversed()) {
            if (!current.exists() || original.exists()) continue
            original.parentFile?.mkdirs()
            if (current.renameTo(original)) restored++
        }
        return restored
    }
}
