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

/**
 * Archive viewer/extractor engine (V1.0.5).
 *
 * Supported: .zip (ZIP64, via commons-compress ZipFile), .tar,
 * .tar.gz/.tgz, .tar.xz/.txz, .tar.bz2/.tbz2 (streaming tar), and
 * .7z (commons-compress SevenZFile; LZMA via the tukaani xz dep
 * already shipped for payload extraction). .rar has no clean
 * pure-Java reader and stays an honest "not supported yet" in the
 * UI layer.
 *
 * Extraction is streaming (64 KB buffer, Long offsets/sizes) so a
 * 1.9 GB ROM zip extracts without loading entries into memory.
 * Zip-slip protection: every entry's canonical destination must
 * stay inside the destination folder; escaping entries (../,
 * absolute paths) and link entries (tar symlink/hardlink, zip
 * unix symlink) are blocked and counted, never written.
 * Collisions rename like the copy engine: "name (1).ext".
 */
enum class ArchiveKind { ZIP, TAR, TAR_GZ, TAR_XZ, TAR_BZ2, SEVEN_Z }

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
            name.endsWith(".zip") -> ArchiveKind.ZIP
            name.endsWith(".tar.gz") || name.endsWith(".tgz") -> ArchiveKind.TAR_GZ
            name.endsWith(".tar.xz") || name.endsWith(".txz") -> ArchiveKind.TAR_XZ
            name.endsWith(".tar.bz2") || name.endsWith(".tbz2") -> ArchiveKind.TAR_BZ2
            name.endsWith(".tar") -> ArchiveKind.TAR
            name.endsWith(".7z") -> ArchiveKind.SEVEN_Z
            else -> null
        }
    }

    fun isArchive(file: File): Boolean = kindFor(file) != null

    /** Base name without archive extensions, for the extract folder. */
    fun baseName(file: File): String {
        var name = file.name
        val lower = name.lowercase()
        for (ext in listOf(".tar.gz", ".tar.xz", ".tar.bz2", ".tgz", ".txz",
            ".tbz2", ".zip", ".tar", ".7z")) {
            if (lower.endsWith(ext)) {
                name = name.dropLast(ext.length)
                break
            }
        }
        return name.ifBlank { "archive" }
    }

    private fun normalize(path: String): String =
        path.replace('\\', '/').trimStart('/')

    fun listEntries(file: File): List<ArchiveEntryInfo> {
        val kind = kindFor(file) ?: throw IllegalArgumentException("Not an archive: ${file.name}")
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
            ArchiveKind.SEVEN_Z -> SevenZFile(file).use { sevenZ ->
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
        isCancelled: () -> Boolean = { false },
        onProgress: (entryName: String, doneBytes: Long, totalBytes: Long) -> Unit =
            { _, _, _ -> }
    ): ExtractResult {
        val kind = kindFor(file) ?: throw IllegalArgumentException("Not an archive: ${file.name}")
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
            ArchiveKind.SEVEN_Z -> SevenZFile(file).use { sevenZ ->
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
