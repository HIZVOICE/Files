package com.hizvoice.filemanger.archive

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import com.hizvoice.filemanger.heavy.readBytesCapped

/**
 * Archive viewer/extractor engine (V1.0.5).
 *
 * Supported: .zip (ZIP64, via commons-compress ZipFile), .tar,
 * .tar.gz/.tgz, .tar.xz/.txz, .tar.bz2/.tbz2 (streaming tar), and
 * .7z (commons-compress SevenZFile; LZMA via the tukaani xz dep
 * already shipped for payload extraction), split .7z.001 volumes
 * (parts concatenated to a temp file — commons-compress has no
 * multi-volume API), and .rar via junrar (UnRAR licence, NOT GPL:
 * free to distribute, extraction only, may not be used to
 * re-create the RAR compression algorithm; junrar 8.x reads
 * RAR4 + RAR5). Password-protected 7z/RAR: password is threaded
 * through list/extract; the UI prompts when opening fails or
 * extraction reports a password error.
 *
 * Extraction is streaming (64 KB buffer, Long offsets/sizes) so a
 * 1.9 GB ROM zip extracts without loading entries into memory.
 * Zip-slip protection: every entry's canonical destination must
 * stay inside the destination folder; escaping entries (../,
 * absolute paths) and link entries (tar symlink/hardlink, zip
 * unix symlink) are blocked and counted, never written.
 * Collisions rename like the copy engine: "name (1).ext".
 */
enum class ArchiveKind { ZIP, TAR, TAR_GZ, TAR_XZ, TAR_BZ2, SEVEN_Z, RAR, ISO, WIM, CAB, DMG }

data class ArchiveEntryInfo(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMs: Long
)

data class ExtractResult(
    val extractedFiles: Int,
    val extractedBytes: Long,
    val blockedEntries: Int,
    val cancelled: Boolean
)

object ArchiveSupport {

    fun kindFor(file: File): ArchiveKind? {
        val name = file.name.lowercase()
        return when {
            name.endsWith(".zip") || name.endsWith(".apk") -> ArchiveKind.ZIP
            name.endsWith(".tar.gz") || name.endsWith(".tgz") -> ArchiveKind.TAR_GZ
            name.endsWith(".tar.xz") || name.endsWith(".txz") -> ArchiveKind.TAR_XZ
            name.endsWith(".tar.bz2") || name.endsWith(".tbz2") -> ArchiveKind.TAR_BZ2
            name.endsWith(".tar") -> ArchiveKind.TAR
            name.endsWith(".7z") || SEVEN_Z_PART.containsMatchIn(name) -> ArchiveKind.SEVEN_Z
            name.endsWith(".rar") -> ArchiveKind.RAR
            name.endsWith(".iso") -> ArchiveKind.ISO
            name.endsWith(".wim") || name.endsWith(".swm") || name.endsWith(".esd") -> ArchiveKind.WIM
            name.endsWith(".cab") -> ArchiveKind.CAB
            name.endsWith(".dmg") -> ArchiveKind.DMG
            else -> null
        }
    }

    fun isArchive(file: File): Boolean = kindFor(file) != null

    /** True for formats that may need a password (7z / RAR). */
    fun mayNeedPassword(file: File): Boolean =
        kindFor(file) in setOf(ArchiveKind.SEVEN_Z, ArchiveKind.RAR)

    /** Base name without archive extensions, for the extract folder. */
    fun baseName(file: File): String {
        var name = file.name
        val lower = name.lowercase()
        val part = SEVEN_Z_PART.find(lower)
        val rarPart = RAR_PART.find(lower)
        when {
            part != null -> name = name.dropLast(part.value.length)
            rarPart != null -> name = name.dropLast(rarPart.value.length)
            else -> for (ext in listOf(".tar.gz", ".tar.xz", ".tar.bz2", ".tgz",
                ".txz", ".tbz2", ".zip", ".tar", ".7z", ".rar", ".apk", ".iso", ".wim", ".cab", ".dmg")) {
                if (lower.endsWith(ext)) {
                    name = name.dropLast(ext.length)
                    break
                }
            }
        }
        return name.ifBlank { "archive" }
    }

    private val SEVEN_Z_PART = Regex("""\.7z\.(\d{3})$""")
    private val RAR_PART = Regex("""\.part\d+\.rar$""")

    /**
     * Resolve split volumes to one readable file.
     *
     * .7z.001: commons-compress cannot read multi-volume 7z, so
     * the contiguous parts (.001, .002, ...) next to [file] are
     * concatenated into a temp file (deleted by the caller via
     * [ResolvedArchive.close]). A lone .001 is read as-is.
     * .7z.002+ / .part2.rar: honest error naming the first part.
     * RAR parts are handled by junrar's FileVolumeManager, so
     * .part1.rar passes through unchanged.
     */
    class ResolvedArchive(val file: File, private val temp: File?) :
        java.io.Closeable {
        override fun close() {
            temp?.delete()
        }
    }

    fun resolve(file: File): ResolvedArchive {
        val name = file.name.lowercase()
        SEVEN_Z_PART.find(name)?.let { match ->
            val partNo = match.groupValues[1].toInt()
            if (partNo != 1) {
                throw IllegalArgumentException(
                    "This is part $partNo of a split 7z archive. " +
                        "Open ${file.name.dropLast(3)}001 instead " +
                        "(all parts must be in the same folder)."
                )
            }
            val prefix = file.name.dropLast(3) // keeps trailing dot
            val parent = file.parentFile
            val parts = mutableListOf(file)
            var next = 2
            while (true) {
                val candidate = File(
                    parent, prefix + next.toString().padStart(3, '0')
                )
                if (!candidate.isFile) break
                parts.add(candidate)
                next++
            }
            if (parts.size == 1) return ResolvedArchive(file, null)
            val temp = File.createTempFile("files-split7z-", ".7z")
            try {
                FileOutputStream(temp).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    for (partFile in parts) {
                        FileInputStream(partFile).use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                temp.delete()
                throw e
            }
            return ResolvedArchive(temp, temp)
        }
        RAR_PART.find(name)?.let { match ->
            val partNo = match.value.removePrefix(".part")
                .removeSuffix(".rar").toIntOrNull() ?: 1
            if (partNo != 1) {
                throw IllegalArgumentException(
                    "This is part $partNo of a split RAR archive. " +
                        "Open the .part1.rar file instead " +
                        "(all parts must be in the same folder)."
                )
            }
        }
        return ResolvedArchive(file, null)
    }

    private fun normalize(path: String): String =
        path.replace('\\', '/').trimStart('/')

    fun listEntries(
        file: File,
        password: CharArray? = null
    ): List<ArchiveEntryInfo> = resolve(file).use { resolved ->
        listEntriesResolved(resolved.file, kindFor(file), password)
    }

    private fun listEntriesResolved(
        file: File,
        kind: ArchiveKind?,
        password: CharArray?
    ): List<ArchiveEntryInfo> {
        val kind = kind ?: throw IllegalArgumentException("Not an archive: ${file.name}")
        if (kind in setOf(ArchiveKind.ISO, ArchiveKind.WIM, ArchiveKind.CAB, ArchiveKind.DMG)) {
            if (!SevenZipNative.available())
                throw IllegalStateException("7zz engine not bundled for ${file.name}")
            return SevenZipNative.list(file, password)
        }
        // Header-encrypted 7z: commons-compress cannot read the
        // header; real 7zz can. Native first, commons fallback.
        if (kind == ArchiveKind.SEVEN_Z && SevenZipNative.available()) {
            runCatching { return SevenZipNative.list(file, password) }
        }
        val result = mutableListOf<ArchiveEntryInfo>()
        when (kind) {
            ArchiveKind.ZIP -> ZipFile(file).use { zip ->
                val entries = zip.entries
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    result.add(
                        ArchiveEntryInfo(
                            path = normalize(e.name),
                            isDirectory = e.isDirectory,
                            size = if (e.isDirectory) 0L else e.size.coerceAtLeast(0L),
                            modifiedMs = e.lastModifiedDate?.time ?: 0L
                        )
                    )
                }
            }
            ArchiveKind.RAR -> openRar(file, password).use { rar ->
                for (header in rar.fileHeaders) {
                    result.add(
                        ArchiveEntryInfo(
                            path = normalize(header.fileName),
                            isDirectory = header.isDirectory,
                            size = if (header.isDirectory) 0L
                            else header.fullUnpackSize.coerceAtLeast(0L),
                            modifiedMs = 0L
                        )
                    )
                }
            }
            ArchiveKind.SEVEN_Z -> SevenZFile(file, password).use { sevenZ ->
                while (true) {
                    val e = sevenZ.nextEntry ?: break
                    result.add(
                        ArchiveEntryInfo(
                            path = normalize(e.name),
                            isDirectory = e.isDirectory,
                            size = if (e.isDirectory) 0L else e.size.coerceAtLeast(0L),
                            // getLastModifiedDate() throws when the
                            // entry carries no timestamp (commons-
                            // compress 1.21) — guard with has*.
                            modifiedMs = if (e.hasLastModifiedDate) {
                                e.lastModifiedDate.time
                            } else {
                                0L
                            }
                        )
                    )
                }
            }
            else -> openTar(file, kind).use { tar ->
                while (true) {
                    val e = tar.nextTarEntry ?: break
                    result.add(
                        ArchiveEntryInfo(
                            path = normalize(e.name),
                            isDirectory = e.isDirectory,
                            size = if (e.isDirectory) 0L else e.size.coerceAtLeast(0L),
                            modifiedMs = e.modTime?.time ?: 0L
                        )
                    )
                }
            }
        }
        return result
    }

    private fun openTar(file: File, kind: ArchiveKind): TarArchiveInputStream {
        val raw: InputStream = BufferedInputStream(FileInputStream(file), 64 * 1024)
        val decoded: InputStream = when (kind) {
            ArchiveKind.TAR_GZ -> GzipCompressorInputStream(raw)
            ArchiveKind.TAR_XZ -> XZCompressorInputStream(raw)
            ArchiveKind.TAR_BZ2 -> BZip2CompressorInputStream(raw)
            else -> raw
        }
        return TarArchiveInputStream(decoded)
    }

    /**
     * Extract entries to [destDir].
     *
     * @param selected null = all entries; otherwise entry paths to
     *   include (a selected folder includes everything under it).
     * @param stripPrefix archive-internal prefix removed from output
     *   paths ("extract here" from inside a folder).
     * @param totalBytes expected total for progress, -1 if unknown.
     */
    fun extract(
        file: File,
        destDir: File,
        selected: Set<String>? = null,
        stripPrefix: String = "",
        totalBytes: Long = -1L,
        password: CharArray? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (entryName: String, doneBytes: Long, totalBytes: Long) -> Unit =
            { _, _, _ -> }
    ): ExtractResult = resolve(file).use { resolved ->
        extractResolved(
            resolved.file, kindFor(file), destDir, selected,
            stripPrefix, totalBytes, password, isCancelled, onProgress
        )
    }

    private fun extractResolved(
        file: File,
        kind: ArchiveKind?,
        destDir: File,
        selected: Set<String>?,
        stripPrefix: String,
        totalBytes: Long,
        password: CharArray?,
        isCancelled: () -> Boolean,
        onProgress: (String, Long, Long) -> Unit
    ): ExtractResult {
        val kind = kind ?: throw IllegalArgumentException("Not an archive: ${file.name}")
        if (kind in setOf(ArchiveKind.ISO, ArchiveKind.WIM, ArchiveKind.CAB, ArchiveKind.DMG)) {
            if (!SevenZipNative.available())
                throw IllegalStateException("7zz engine not bundled for ${file.name}")
            return SevenZipNative.extract(file, destDir, password, selected, isCancelled, onProgress)
        }
        destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        var extractedFiles = 0
        var extractedBytes = 0L
        var blocked = 0
        var doneBytes = 0L

        fun included(path: String): Boolean {
            if (selected == null) return true
            return selected.any { sel ->
                val s = sel.trimEnd('/')
                path == s || path.startsWith("$s/")
            }
        }

        // Returns the safe output file, or null when the entry must
        // be blocked (zip-slip / absolute / empty after stripping).
        fun outputFor(entryPath: String): File? {
            var rel = normalize(entryPath)
            if (stripPrefix.isNotEmpty()) {
                val prefix = stripPrefix.trimEnd('/') + "/"
                if (!rel.startsWith(prefix)) return null
                rel = rel.removePrefix(prefix)
            }
            if (rel.isBlank() || rel == "." || rel == "..") return null
            // Reject drive-absolute and any escaping segment up front;
            // the canonical check below is the real guard.
            if (rel.length >= 2 && rel[1] == ':') return null
            val out = File(destCanonical, rel)
            val canonical = out.canonicalFile
            val root = destCanonical.path
            if (canonical.path != root &&
                !canonical.path.startsWith(root + File.separator)
            ) {
                return null
            }
            return canonical
        }

        fun uniqueDest(dest: File): File {
            if (!dest.exists()) return dest
            val parent = dest.parentFile
            val name = dest.name
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var i = 1
            while (true) {
                val candidate = File(parent, "$base ($i)$ext")
                if (!candidate.exists()) return candidate
                i++
            }
        }

        // Stream one entry to disk. Returns false when cancelled
        // (partial file removed).
        fun writeEntry(
            entryPath: String,
            input: InputStream,
            readChunk: (ByteArray) -> Int
        ): Boolean {
            val out = outputFor(entryPath)
            if (out == null) {
                blocked++
                // Drain so streaming formats stay aligned.
                val buf = ByteArray(64 * 1024)
                while (readChunk(buf) > 0) {
                    if (isCancelled()) return false
                }
                return true
            }
            out.parentFile?.mkdirs()
            val target = uniqueDest(out)
            val buffer = ByteArray(64 * 1024)
            var entryDone = 0L
            try {
                FileOutputStream(target).use { fos ->
                    while (true) {
                        if (isCancelled()) {
                            fos.close()
                            target.delete()
                            return false
                        }
                        val read = readChunk(buffer)
                        if (read <= 0) break
                        fos.write(buffer, 0, read)
                        entryDone += read
                        doneBytes += read
                        onProgress(entryPath, doneBytes, totalBytes)
                    }
                }
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            extractedFiles++
            extractedBytes += entryDone
            return true
        }

        fun handleDirectory(entryPath: String) {
            val out = outputFor(entryPath)
            if (out == null) {
                // A directory entry for the strip prefix itself is
                // expected, not an attack; only count real escapes.
                if (normalize(entryPath).contains("..")) blocked++
                return
            }
            out.mkdirs()
        }

        var cancelled = false
        when (kind) {
            ArchiveKind.ZIP -> ZipFile(file).use { zip ->
                val entries = zip.entries
                while (entries.hasMoreElements() && !cancelled) {
                    if (isCancelled()) { cancelled = true; break }
                    val e = entries.nextElement()
                    val path = normalize(e.name)
                    if (!included(path)) continue
                    if (e.isDirectory) {
                        handleDirectory(path)
                        continue
                    }
                    // Unix symlink entries must never be written.
                    if (e.unixMode and 0xF000 == 0xA000) {
                        blocked++
                        continue
                    }
                    val input = zipEntryInputStream(zip, e)
                    if (!writeEntry(path, input) { buf -> input.read(buf) }) {
                        cancelled = true
                    }
                    input.close()
                }
            }
            ArchiveKind.RAR -> openRar(file, password).use { rar ->
                for (header in rar.fileHeaders) {
                    if (cancelled) break
                    if (isCancelled()) { cancelled = true; break }
                    val path = normalize(header.fileName)
                    if (header.isDirectory) {
                        if (included(path)) handleDirectory(path)
                        continue
                    }
                    if (!included(path)) {
                        // Solid archives: decode skipped entries to a
                        // discarding sink (V1.5.4: NOT a
                        // ByteArrayOutputStream — that buffered the
                        // whole skipped entry in RAM) so later
                        // entries stay in sync.
                        rar.extractFile(header, object : OutputStream() {
                            override fun write(b: Int) {}
                            override fun write(b: ByteArray, off: Int, len: Int) {}
                        })
                        continue
                    }
                    // junrar writes whole entries; stage via temp
                    // file so writeEntry progress/cancel applies.
                    val tmp = File.createTempFile("files-rar-", ".tmp")
                    try {
                        java.io.FileOutputStream(tmp).use { out ->
                            rar.extractFile(header, out)
                        }
                        val input = tmp.inputStream()
                        if (!writeEntry(path, input) { buf -> input.read(buf) }) {
                            cancelled = true
                        }
                        input.close()
                    } finally {
                        tmp.delete()
                    }
                }
            }
            ArchiveKind.SEVEN_Z -> SevenZFile(file, password).use { sevenZ ->
                while (!cancelled) {
                    if (isCancelled()) { cancelled = true; break }
                    val e = sevenZ.nextEntry ?: break
                    val path = normalize(e.name)
                    if (e.isDirectory) {
                        if (included(path)) handleDirectory(path)
                        continue
                    }
                    if (!included(path)) {
                        // SevenZ is sequential: drain skipped entries.
                        val buf = ByteArray(64 * 1024)
                        while (sevenZ.read(buf) > 0) {
                            if (isCancelled()) { cancelled = true; break }
                        }
                        continue
                    }
                    val input = object : InputStream() {
                        override fun read(): Int {
                            val one = ByteArray(1)
                            val n = sevenZ.read(one)
                            return if (n <= 0) -1 else one[0].toInt() and 0xFF
                        }
                    }
                    if (!writeEntry(path, input) { buf -> sevenZ.read(buf) }) {
                        cancelled = true
                    }
                }
            }
            else -> openTar(file, kind).use { tar ->
                while (!cancelled) {
                    if (isCancelled()) { cancelled = true; break }
                    val e = tar.nextTarEntry ?: break
                    val path = normalize(e.name)
                    if (e.isDirectory) {
                        if (included(path)) handleDirectory(path)
                        continue
                    }
                    if (!included(path)) continue
                    // Tar symlink/hardlink entries are blocked: they
                    // can point outside the destination.
                    if (e.isSymbolicLink || e.isLink) {
                        blocked++
                        continue
                    }
                    if (!writeEntry(path, tar) { buf -> tar.read(buf) }) {
                        cancelled = true
                    }
                }
            }
        }

        return ExtractResult(extractedFiles, extractedBytes, blocked, cancelled)
    }


    /**
     * Open a RAR archive with junrar. Password null/empty opens
     * unencrypted archives; encrypted-header archives throw here,
     * content-encrypted ones throw on extract — the UI prompts
     * for a password in both cases.
     */
    private fun openRar(
        file: File,
        password: CharArray?
    ): com.github.junrar.Archive {
        val pw = password?.takeIf { it.isNotEmpty() }?.let { String(it) }
        return if (pw == null) {
            com.github.junrar.Archive(file)
        } else {
            com.github.junrar.Archive(file, pw)
        }
    }

    /**
     * Read one entry's bytes (capped at [maxBytes]) for in-archive
     * preview — e.g. tapping a .xml inside an APK/zip decodes it
     * as AXML without extracting. Throws if the entry is missing
     * or larger than the cap.
     */
    fun readEntryBytes(
        file: File,
        entryPath: String,
        password: CharArray? = null,
        maxBytes: Int = 8 * 1024 * 1024
    ): ByteArray = resolve(file).use { resolved ->
        val target = normalize(entryPath)
        val kind = kindFor(file)
            ?: throw IllegalArgumentException("Not an archive: ${file.name}")
        // Already capped before V1.5.4; now via the shared helper,
        // which also tolerates streams that return 0-byte reads
        // instead of silently truncating the preview.
        fun capped(input: InputStream): ByteArray =
            input.readBytesCapped(maxBytes, "Entry", "extract it instead")
        when (kind) {
            ArchiveKind.ZIP -> ZipFile(resolved.file).use { zip ->
                val entries = zip.entries
                var found: ByteArray? = null
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!e.isDirectory && normalize(e.name) == target) {
                        found = zipEntryInputStream(zip, e).use { capped(it) }
                        break
                    }
                }
                found ?: throw IllegalArgumentException("Entry not found: $entryPath")
            }
            ArchiveKind.SEVEN_Z ->
                SevenZFile(resolved.file, password).use { sevenZ ->
                    var found: ByteArray? = null
                    while (true) {
                        val e = sevenZ.nextEntry ?: break
                        if (e.isDirectory) continue
                        if (normalize(e.name) == target) {
                            val input = object : InputStream() {
                                override fun read(): Int {
                                    val one = ByteArray(1)
                                    val n = sevenZ.read(one)
                                    return if (n <= 0) -1
                                    else one[0].toInt() and 0xFF
                                }
                                override fun read(
                                    b: ByteArray, off: Int, len: Int
                                ): Int {
                                    val chunk = ByteArray(len)
                                    val n = sevenZ.read(chunk)
                                    if (n > 0) {
                                        System.arraycopy(chunk, 0, b, off, n)
                                    }
                                    return n
                                }
                            }
                            found = capped(input)
                            break
                        }
                        val buf = ByteArray(64 * 1024)
                        while (sevenZ.read(buf) > 0) { /* drain */ }
                    }
                    found ?: throw IllegalArgumentException(
                        "Entry not found: $entryPath"
                    )
                }
            ArchiveKind.RAR -> openRar(resolved.file, password).use { rar ->
                var found: ByteArray? = null
                for (header in rar.fileHeaders) {
                    if (header.isDirectory) continue
                    if (normalize(header.fileName) == target) {
                        val out = java.io.ByteArrayOutputStream()
                        var overflow = false
                        val sink = object : OutputStream() {
                            override fun write(b: Int) =
                                write(byteArrayOf(b.toByte()))
                            override fun write(
                                b: ByteArray, off: Int, len: Int
                            ) {
                                if (out.size() + len > maxBytes) {
                                    overflow = true
                                    throw InterruptedException("too large")
                                }
                                out.write(b, off, len)
                            }
                        }
                        try {
                            rar.extractFile(header, sink)
                        } catch (_: InterruptedException) {
                            // overflow flag decides below
                        }
                        if (overflow) {
                            throw IllegalArgumentException(
                                "Entry is larger than " +
                                    "${maxBytes / (1024 * 1024)} MB — extract it instead"
                            )
                        }
                        found = out.toByteArray()
                        break
                    }
                    // Solid archives: decode skipped entries to a sink.
                    rar.extractFile(header, object : OutputStream() {
                        override fun write(b: Int) {}
                        override fun write(b: ByteArray, off: Int, len: Int) {}
                    })
                }
                found ?: throw IllegalArgumentException(
                    "Entry not found: $entryPath"
                )
            }
            else -> openTar(resolved.file, kind).use { tar ->
                var found: ByteArray? = null
                while (true) {
                    val e = tar.nextTarEntry ?: break
                    if (!e.isDirectory && normalize(e.name) == target) {
                        found = capped(tar)
                        break
                    }
                }
                found ?: throw IllegalArgumentException(
                    "Entry not found: $entryPath"
                )
            }
        }
    }

    /**
     * Entry stream with extra zip compression methods wired by hand
     * (V1.0.8): commons-compress 1.21 ZipFile.getInputStream throws
     * "Unsupported compression method 95 (XZ)" for LSPosed-style
     * zips. Methods handled here via the raw entry stream:
     * 95 = XZ (tukaani), 12 = bzip2, 14 = LZMA. Everything else
     * (stored/deflate) keeps the library path.
     */
    private fun zipEntryInputStream(
        zip: ZipFile,
        entry: org.apache.commons.compress.archivers.zip.ZipArchiveEntry
    ): InputStream {
        return when (entry.method) {
            95 -> XZCompressorInputStream(
                BufferedInputStream(zip.getRawInputStream(entry), 64 * 1024)
            )
            12 -> BZip2CompressorInputStream(
                BufferedInputStream(zip.getRawInputStream(entry), 64 * 1024)
            )
            14 -> lzmaZipStream(zip.getRawInputStream(entry))
            else -> zip.getInputStream(entry)
        }
    }

    /**
     * Zip LZMA (method 14) framing: 2-byte version, 2-byte size of
     * LZMA properties, then the 5 property bytes, then raw LZMA1.
     * tukaani's LZMAInputStream wants the properties + dictionary
     * size parsed from those 5 bytes.
     */
    private fun lzmaZipStream(raw: InputStream): InputStream {
        val header = ByteArray(4)
        var read = 0
        while (read < 4) {
            val n = raw.read(header, read, 4 - read)
            if (n <= 0) throw java.io.IOException("Truncated LZMA zip entry")
            read += n
        }
        val propsSize = (header[2].toInt() and 0xFF) or
            ((header[3].toInt() and 0xFF) shl 8)
        val props = ByteArray(propsSize)
        read = 0
        while (read < propsSize) {
            val n = raw.read(props, read, propsSize - read)
            if (n <= 0) throw java.io.IOException("Truncated LZMA properties")
            read += n
        }
        if (propsSize < 5) throw java.io.IOException("Bad LZMA properties")
        val dictSize = (props[1].toInt() and 0xFF) or
            ((props[2].toInt() and 0xFF) shl 8) or
            ((props[3].toInt() and 0xFF) shl 16) or
            ((props[4].toInt() and 0xFF) shl 24)
        // tukaani 1.10: (in, uncompressedSize, propsByte, dictSize)
        return org.tukaani.xz.LZMAInputStream(
            BufferedInputStream(raw, 64 * 1024),
            -1L,
            props[0],
            dictSize.coerceAtLeast(4096)
        )
    }
}
