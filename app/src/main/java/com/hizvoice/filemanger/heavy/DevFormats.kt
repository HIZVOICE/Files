package com.hizvoice.filemanger.heavy

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/**
 * V1.3.0 Android dev formats — own parsers, magic-byte detection
 * (every system image is ".img"; extension says nothing).
 * References cross-checked: AOSP mkbootimg/bootimg.h + magiskboot
 * (topjohnwu/Magisk), liblp metadata_format.h + lpunpack
 * (AOSP system/extras/partition_tools), libsparse sparse_format.h,
 * ext4 on-disk layout (kernel Documentation/filesystems/ext4),
 * EROFS on-disk layout (kernel Documentation/filesystems/erofs),
 * libavb avb_vbmeta_image.h, dtbo img header (AOSP mkdtboimg).
 * All multi-byte fields little-endian unless noted (dtbo is BE).
 */

enum class ImgKind(val label: String) {
    BOOT("Boot / recovery image"),
    VENDOR_BOOT("Vendor boot image"),
    DTBO("DTBO image"),
    DTB("DTB (device tree)"),
    VBMETA("VBMeta image"),
    SUPER("Super (dynamic partitions)"),
    SPARSE("Sparse image"),
    EXT4("ext4 filesystem image"),
    EROFS("EROFS filesystem image"),
    F2FS("F2FS filesystem image"),
    MODULE_ZIP("Magisk/KernelSU module zip"),
    RECOVERY_ZIP("Recovery flashable zip"),
    SCATTER("MTK scatter file"),
    DEX("DEX file"),
    UNKNOWN("Unknown image")
}

data class InfoLine(val key: String, val value: String)

fun sha256Hex(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

internal class Le(val b: ByteArray) {
    fun u8(o: Int) = b[o].toInt() and 0xFF
    fun u16(o: Int) = u8(o) or (u8(o + 1) shl 8)
    fun u32(o: Int): Long =
        u8(o).toLong() or (u8(o + 1).toLong() shl 8) or
            (u8(o + 2).toLong() shl 16) or (u8(o + 3).toLong() shl 24)
    fun u64(o: Int): Long = u32(o) or (u32(o + 4) shl 32)
    fun str(o: Int, len: Int): String {
        var end = o
        val max = minOf(o + len, b.size)
        while (end < max && b[end].toInt() != 0) end++
        return String(b, o, end - o, Charsets.UTF_8)
    }
}

internal fun putU32(b: ByteArray, o: Int, v: Long) {
    for (i in 0..3) b[o + i] = (v shr (8 * i)).toByte()
}

internal fun putU64(b: ByteArray, o: Int, v: Long) {
    for (i in 0..7) b[o + i] = (v shr (8 * i)).toByte()
}

internal fun alignUp(v: Long, a: Long): Long = if (a <= 0) v else (v + a - 1) / a * a

internal fun readAt(file: File, offset: Long, len: Int): ByteArray {
    RandomAccessFile(file, "r").use { raf ->
        if (offset >= raf.length()) return ByteArray(0)
        val n = minOf(len.toLong(), raf.length() - offset).toInt()
        val buf = ByteArray(n)
        raf.seek(offset)
        raf.readFully(buf)
        return buf
    }
}

/** Stream-copy [size] bytes of [src] at [offset] to [out] (1 MiB chunks). */
internal fun copyRangeTo(src: File, offset: Long, size: Long, out: OutputStream) {
    if (size <= 0) return
    RandomAccessFile(src, "r").use { raf ->
        raf.seek(offset)
        var left = size
        val buf = ByteArray(1 shl 20)
        while (left > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
            left -= n
        }
    }
}

internal fun copyRange(src: File, offset: Long, size: Long, dest: File) {
    dest.parentFile?.mkdirs()
    dest.outputStream().use { out -> copyRangeTo(src, offset, size, out) }
}

/** Write [count] zero bytes in chunks (sparse/hole data). */
internal fun writeZeros(out: OutputStream, count: Long) {
    var left = count
    val zeros = ByteArray(64 * 1024)
    while (left > 0) {
        val n = minOf(left, zeros.size.toLong()).toInt()
        out.write(zeros, 0, n)
        left -= n
    }
}

/**
 * V1.5.4 OOM fix: read a stream fully ONLY up to [maxBytes]; throws a
 * clear [IllegalArgumentException] past the cap instead of allocating
 * the whole file/entry (TWRP .img crash: 89 MB allocation, 256 MB heap).
 * Use for previews/parsers that genuinely need a byte array; anything
 * larger must stream to a file instead.
 */
fun InputStream.readBytesCapped(
    maxBytes: Int,
    what: String = "File",
    hint: String = ""
): ByteArray {
    require(maxBytes >= 0) { "maxBytes must be >= 0" }
    val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val buf = ByteArray(64 * 1024)
    var zeroReads = 0
    while (true) {
        val want = minOf(buf.size, maxBytes - out.size() + 1)
        val n = read(buf, 0, want)
        when {
            n < 0 -> return out.toByteArray()
            n == 0 -> if (++zeroReads > 1000) {
                throw java.io.IOException("stream made no progress reading $what")
            }
            else -> {
                zeroReads = 0
                if (out.size() + n > maxBytes) {
                    throw IllegalArgumentException(
                        "$what is larger than ${maxBytes / (1024 * 1024)} MB" +
                            if (hint.isNotEmpty()) " — $hint" else ""
                    )
                }
                out.write(buf, 0, n)
            }
        }
    }
}

/** Read exactly [len] bytes unless EOF hits first; returns bytes read. */
internal fun InputStream.readFullyCompat(
    buf: ByteArray, off: Int = 0, len: Int = buf.size - off
): Int {
    var total = 0
    var zeroReads = 0
    while (total < len) {
        val n = read(buf, off + total, len - total)
        when {
            n < 0 -> break
            n == 0 -> if (++zeroReads > 1000) break
            else -> { zeroReads = 0; total += n }
        }
    }
    return total
}

/** Skip exactly [count] bytes (decompressing as needed); false on EOF. */
internal fun InputStream.skipFullyCompat(count: Long): Boolean {
    var left = count
    val scratch = ByteArray(64 * 1024)
    while (left > 0) {
        val skipped = skip(left)
        if (skipped > 0) {
            left -= skipped
            continue
        }
        // skip() may refuse (e.g. some decompression streams): read-discard.
        val n = read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
        if (n < 0) return false
        if (n > 0) left -= n
    }
    return true
}

/**
 * Bounded [InputStream] over a byte range of a file, so a part inside
 * a large image (kernel/ramdisk/…) can be streamed or decompressed
 * without loading the part — or the image — into RAM.
 */
internal class RangeInputStream(
    file: File, offset: Long, size: Long
) : InputStream() {
    private val raf = RandomAccessFile(file, "r")
    private var remaining: Long

    init {
        val fileLen = raf.length()
        val start = offset.coerceIn(0, fileLen)
        raf.seek(start)
        remaining = minOf(size, fileLen - start).coerceAtLeast(0)
    }

    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = raf.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining <= 0) return -1
        val n = raf.read(buf, off, minOf(len.toLong(), remaining).toInt())
        if (n > 0) remaining -= n
        return n
    }

    override fun skip(count: Long): Long {
        val n = minOf(count, remaining).coerceAtLeast(0)
        if (n > 0) {
            raf.seek(raf.filePointer + n)
            remaining -= n
        }
        return n
    }

    override fun available(): Int = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()

    override fun close() = raf.close()
}

/** Magic-byte detection. Zip kinds need a central-directory peek. */
fun detectKind(file: File): ImgKind {
    if (!file.isFile || file.length() < 16) return ImgKind.UNKNOWN
    val head = readAt(file, 0, 8192)
    val le = Le(head)
    val magic8 = String(head, 0, minOf(8, head.size), Charsets.US_ASCII)
    when {
        magic8.startsWith("ANDROID!") -> return ImgKind.BOOT
        magic8.startsWith("VNDRBOOT") -> return ImgKind.VENDOR_BOOT
        magic8.startsWith("AVB0") -> return ImgKind.VBMETA
        magic8.startsWith("dex\n") -> return ImgKind.DEX
        head.size >= 4 && le.u32(0) == 0xED26FF3AL -> return ImgKind.SPARSE
        head.size >= 4 && (le.u8(0) == 0xD7 && le.u8(1) == 0xB7 &&
            le.u8(2) == 0xAB && le.u8(3) == 0x1E) -> return ImgKind.DTBO
        // Raw FDT/DTB (e.g. an extracted dtbo_0.img): magic
        // 0xD00DFEED stored big-endian, so bytes D0 0D FE ED.
        head.size >= 4 && (le.u8(0) == 0xD0 && le.u8(1) == 0x0D &&
            le.u8(2) == 0xFE && le.u8(3) == 0xED) -> return ImgKind.DTB
    }
    // Filesystem magics live at offset 1024.
    if (file.length() > 2048) {
        val sb = Le(readAt(file, 1024, 1024))
        when {
            sb.u32(0) == 0xE0F5E1E2L -> return ImgKind.EROFS
            sb.u32(0) == 0xF2F52010L -> return ImgKind.F2FS
            sb.u16(56) == 0xEF53 -> return ImgKind.EXT4
        }
    }
    // Super: LpMetadataGeometry magic at offset 4096.
    if (file.length() > 8192) {
        val g = Le(readAt(file, 4096, 64))
        if (g.u32(0) == 0x616C4467L) return ImgKind.SUPER
    }
    if (file.name.equals("scatter.txt", true) ||
        file.name.contains("scatter", true) && file.extension.equals("txt", true)
    ) return ImgKind.SCATTER
    // Zip family: module.prop at root = module; META-INF update-binary
    // = recovery flashable. Peek only when it really is a zip.
    if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
        return try {
            ZipFile(file).use { zip ->
                val names = zip.entries().toList().map { it.name }
                when {
                    names.any { it == "module.prop" } -> ImgKind.MODULE_ZIP
                    names.any { it == "META-INF/com/google/android/update-binary" } ->
                        ImgKind.RECOVERY_ZIP
                    else -> ImgKind.UNKNOWN
                }
            }
        } catch (e: Exception) {
            ImgKind.UNKNOWN
        }
    }
    return ImgKind.UNKNOWN
}

// ---------------------------------------------------------------- boot

data class BootPart(val name: String, val offset: Long, val size: Long)

data class BootInfo(
    val headerVersion: Int,
    val pageSize: Long,
    val kernelSize: Long,
    val ramdiskSize: Long,
    val secondSize: Long,
    val cmdline: String,
    val name: String,
    val osVersion: String,
    val parts: List<BootPart>,
    val kernelVersion: String?,
    val ramdiskFormat: String,
    val ramdiskFiles: List<String>,
    val dtbModel: String?,
    val avbFooter: Boolean,
    val avbOriginalSize: Long,
    val fileSize: Long
)

private fun osVersionText(v: Long): String {
    if (v == 0L) return "—"
    val a = (v shr 25) and 0x7F
    val b = (v shr 18) and 0x7F
    val c = (v shr 11) and 0x7F
    val year = ((v shr 4) and 0x7F) + 2000
    val month = v and 0xF
    return "Android $a.$b.$c, patch $year-%02d".format(month)
}

fun parseBoot(file: File): BootInfo {
    val head = readAt(file, 0, 4096)
    val le = Le(head)
    require(String(head, 0, 8, Charsets.US_ASCII) == "ANDROID!") { "not a boot image" }
    val versionField = le.u32(40).toInt() // v0-v2 header_version offset
    // v3+ moved header_version to offset 40 as well? No: v3 layout is
    // magic,kernel_size,ramdisk_size,os_version,header_size,reserved[16],
    // header_version@40. v0-v2 header_version is also @40. 
    val version = versionField
    val parts = mutableListOf<BootPart>()
    var pageSize = 4096L
    var kernelSize: Long
    var ramdiskSize: Long
    var secondSize = 0L
    var cmdline: String
    var name = ""
    var osVersion: Long
    if (version >= 3) {
        kernelSize = le.u32(8)
        ramdiskSize = le.u32(12)
        osVersion = le.u32(16)
        cmdline = le.str(44, 1536)
        var off = 4096L
        parts += BootPart("kernel", off, kernelSize); off += alignUp(kernelSize, 4096)
        parts += BootPart("ramdisk", off, ramdiskSize); off += alignUp(ramdiskSize, 4096)
        if (version >= 4) {
            val sigSize = le.u32(44 + 1536)
            if (sigSize > 0) parts += BootPart("signature", off, sigSize)
        }
    } else {
        kernelSize = le.u32(8)
        ramdiskSize = le.u32(16)
        secondSize = le.u32(24)
        pageSize = le.u32(36).takeIf { it > 0 } ?: 2048
        osVersion = le.u32(44)
        name = le.str(48, 16)
        cmdline = (le.str(64, 512) + " " + le.str(608, 1024)).trim()
        var off = pageSize
        parts += BootPart("kernel", off, kernelSize); off += alignUp(kernelSize, pageSize)
        parts += BootPart("ramdisk", off, ramdiskSize); off += alignUp(ramdiskSize, pageSize)
        if (secondSize > 0) {
            parts += BootPart("second", off, secondSize); off += alignUp(secondSize, pageSize)
        }
        if (version >= 1) {
            val dtboSize = le.u32(1632)
            val dtboOff = le.u64(1636)
            if (dtboSize > 0) parts += BootPart("recovery_dtbo", dtboOff, dtboSize)
        }
        if (version >= 2) {
            val dtbSize = le.u32(1648)
            if (dtbSize > 0) {
                val dtbOff = parts.maxOf { it.offset + alignUp(it.size, pageSize) }
                parts += BootPart("dtb", dtbOff, dtbSize)
            }
        }
    }
    val kernel = parts.first { it.name == "kernel" }
    val ramdisk = parts.first { it.name == "ramdisk" }
    val dtb = parts.firstOrNull { it.name == "dtb" || it.name == "recovery_dtbo" }
    // AVB footer: last 64 bytes, magic "AVBf", fields
    // big-endian (libavb avb_footer.h).
    var avbFooter = false
    var avbOriginal = 0L
    AvbTool.parseFooter(file)?.let {
        avbFooter = true
        avbOriginal = it.originalImageSize
    }
    val (rdFormat, rdFiles) = ramdiskListing(file, ramdisk.offset, ramdisk.size)
    return BootInfo(
        headerVersion = version, pageSize = pageSize,
        kernelSize = kernelSize, ramdiskSize = ramdiskSize, secondSize = secondSize,
        cmdline = cmdline, name = name, osVersion = osVersionText(osVersion),
        parts = parts,
        kernelVersion = scanKernelVersion(file, kernel.offset, kernel.size),
        ramdiskFormat = rdFormat, ramdiskFiles = rdFiles,
        dtbModel = dtb?.let { dtbModelString(file, it.offset, it.size) },
        avbFooter = avbFooter, avbOriginalSize = avbOriginal,
        fileSize = file.length()
    )
}

private fun scanKernelVersion(file: File, offset: Long, size: Long): String? {
    // V1.5.4: stream the kernel part in 64 KiB chunks — never load it
    // (a TWRP recovery kernel+ramdisk OOM'd the 256 MB heap). Gzip
    // kernels are scanned decompressed; other compression (lz4/xz)
    // keeps the old behaviour of a raw scan that simply finds nothing.
    // Scan is capped so a corrupt/huge part cannot spin forever.
    val maxScan = 128L * 1024 * 1024
    val head = readAt(file, offset, minOf(size, 2).toInt())
    val isGzip = head.size == 2 &&
        head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()
    return try {
        RangeInputStream(file, offset, size).use { raw ->
            val input: InputStream =
                if (isGzip) GZIPInputStream(raw) else raw
            input.use { scanStreamForKernelVersion(it, maxScan) }
        }
    } catch (e: Exception) {
        null
    }
}

/** Chunked needle search; keeps only a needle-sized tail between chunks. */
internal fun scanStreamForKernelVersion(
    input: InputStream, maxScan: Long
): String? {
    val needle = "Linux version ".toByteArray(Charsets.US_ASCII)
    val chunk = ByteArray(64 * 1024)
    var tail = ByteArray(0)
    var scanned = 0L
    var zeroReads = 0
    while (scanned < maxScan) {
        val want = minOf(chunk.size.toLong(), maxScan - scanned).toInt()
        val n = input.read(chunk, 0, want)
        if (n < 0) return null
        if (n == 0) {
            if (++zeroReads > 1000) return null
            continue
        }
        zeroReads = 0
        scanned += n
        val buf = tail + chunk.copyOf(n)
        var i = 0
        search@ while (i + needle.size <= buf.size) {
            for (j in needle.indices) {
                if (buf[i + j] != needle[j]) { i++; continue@search }
            }
            // Found: capture to NUL/newline or 160 chars. If the line
            // runs past this buffer, read a little more to finish it.
            var end = i
            while (end < buf.size && end - i < 160 &&
                buf[end].toInt() != 0 && buf[end].toInt() != 10
            ) end++
            if (end == buf.size && end - i < 160) {
                val more = ByteArray(160 - (end - i))
                val got = input.readFullyCompat(more)
                val joined = buf.copyOfRange(i, end) + more.copyOf(got)
                var cut = joined.size
                for (k in joined.indices) {
                    if (joined[k].toInt() == 0 || joined[k].toInt() == 10) {
                        cut = k; break
                    }
                }
                return String(joined, 0, cut, Charsets.US_ASCII)
            }
            return String(buf, i, end - i, Charsets.US_ASCII)
        }
        // Keep the last needle-1 bytes so a match spanning chunks is seen.
        tail = buf.copyOfRange(
            maxOf(0, buf.size - (needle.size - 1)), buf.size
        )
    }
    return null
}

/**
 * Ramdisk format + cpio (newc) file listing, gzip or raw.
 * V1.5.4: fully streaming — entries are walked by reading each
 * 110-byte header + name and skipping file data (decompressing as
 * needed), so a 90 MB+ recovery ramdisk lists in O(1) memory.
 * Listing stops after 2000 names or [MAX_RAMDISK_SCAN] decompressed
 * bytes; the format label gains "(truncated)"/"(partial)" then.
 */
fun ramdiskListing(file: File, offset: Long, size: Long): Pair<String, List<String>> {
    if (size <= 0) return "empty" to emptyList()
    val head = readAt(file, offset, minOf(size, 16).toInt())
    val isGzip = head.size > 2 &&
        head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()
    val isRawCpio = head.size > 6 &&
        String(head, 0, 6, Charsets.US_ASCII) == "070701"
    return when {
        isGzip -> {
            val names = mutableListOf<String>()
            try {
                var truncated = false
                RangeInputStream(file, offset, size).use { raw ->
                    GZIPInputStream(raw).use { gz ->
                        truncated = walkCpio(gz, names)
                    }
                }
                (if (truncated) "gzip cpio (truncated)" else "gzip cpio") to names
            } catch (e: Exception) {
                if (names.isEmpty()) "gzip (unreadable)" to emptyList()
                else "gzip cpio (partial)" to names
            }
        }
        isRawCpio -> {
            val names = mutableListOf<String>()
            val truncated = try {
                RangeInputStream(file, offset, size).use { walkCpio(it, names) }
            } catch (e: Exception) {
                false
            }
            (if (truncated) "raw cpio (truncated)" else "raw cpio") to names
        }
        head.size > 4 && Le(head).u32(0) == 0x184D2204L ->
            "lz4 cpio (listing deferred)" to emptyList()
        head.size > 6 && head[0] == 0xFD.toByte() &&
            head[1] == '7'.code.toByte() ->
            "xz cpio (listing deferred)" to emptyList()
        else -> "unknown" to emptyList()
    }
}

private const val MAX_RAMDISK_SCAN = 512L * 1024 * 1024
private const val MAX_RAMDISK_NAMES = 2000

/**
 * Walk a newc cpio stream collecting names into [names].
 * Returns true if listing stopped early (scan cap / name cap).
 * File data is skipped, never buffered.
 */
internal fun walkCpio(input: InputStream, names: MutableList<String>): Boolean {
    val header = ByteArray(110)
    var scanned = 0L
    while (names.size < MAX_RAMDISK_NAMES) {
        if (scanned > MAX_RAMDISK_SCAN) return true
        val got = input.readFullyCompat(header)
        if (got < header.size) return false // EOF / short tail
        scanned += got
        if (String(header, 0, 6, Charsets.US_ASCII) != "070701") return false
        fun hex(o: Int, l: Int) =
            String(header, o, l, Charsets.US_ASCII).toLongOrNull(16) ?: -1
        val fileSize = hex(54, 8)
        val nameSize = hex(94, 8)
        // nameSize includes the trailing NUL; real paths are far
        // below 4 KiB. Anything else is a corrupt header — stop.
        if (fileSize < 0 || nameSize <= 0 || nameSize > 4096) return false
        val nameBytes = ByteArray(nameSize.toInt())
        if (input.readFullyCompat(nameBytes) < nameBytes.size) return false
        scanned += nameBytes.size
        val name = String(nameBytes, 0, nameBytes.size - 1, Charsets.UTF_8)
        if (name == "TRAILER!!!") return false
        names += name
        // Header+name padded to 4, then data padded to 4.
        val namePad = ((110 + nameSize + 3) and 3L.inv()) - (110 + nameSize)
        val dataPad = ((fileSize + 3) and 3L.inv()) - fileSize
        val skip = namePad + fileSize + dataPad
        scanned += skip
        if (scanned > MAX_RAMDISK_SCAN) return true
        if (!input.skipFullyCompat(skip)) return false
    }
    return true
}

private fun dtbModelString(file: File, offset: Long, size: Long): String? {
    val raw = readAt(file, offset, minOf(size, 4L * 1024 * 1024).toInt())
    if (raw.size < 40) return null
    // FDT magic D00DFEED (BE). Model/compatible are plain strings in
    // the structure block; a printable-string scan is enough for info.
    val text = String(raw, Charsets.ISO_8859_1)
    val candidates = Regex("[ -~]{4,}").findAll(text).map { it.value }
        .filter { it.contains(',') || it.contains("MT") || it.contains("mt") }
        .take(4).toList()
    return candidates.joinToString(" · ").ifBlank { null }
}

/** A boot part source: a whole file, or a range inside the source image. */
private class PartSource(val size: Long, val open: () -> InputStream) {
    fun copyTo(out: OutputStream) {
        open().use { input ->
            val buf = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    fun feedDigest(md: MessageDigest) {
        open().use { input ->
            val buf = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n)
                left -= n
            }
        }
        val sz = ByteArray(4); putU32(sz, 0, size); md.update(sz)
    }
}

private fun filePart(file: File) =
    PartSource(file.length()) { file.inputStream().buffered() }

private fun rangePart(src: File, part: BootPart) =
    PartSource(part.size) { RangeInputStream(src, part.offset, part.size) }

private fun emptyPart() =
    PartSource(0) { java.io.ByteArrayInputStream(ByteArray(0)) }

/**
 * Repack boot image replacing kernel and/or ramdisk bytes.
 * Header fields preserved; sizes + v0-v2 SHA-1 id recomputed;
 * AVB footer + vbmeta blob carried over with fixed offsets.
 * Returns SHA-256 of input and output for before/after display.
 */
fun repackBoot(
    src: File, dest: File,
    newKernel: File?, newRamdisk: File?
): Pair<String, String> =
    KitchenOutputs.writeAtomically(dest) { tmp ->
        repackBootTo(src, tmp, newKernel, newRamdisk)
    }

private fun repackBootTo(
    src: File, dest: File,
    newKernel: File?, newRamdisk: File?
): Pair<String, String> {
    // V1.5.4: parts stream file→file / range→file; kernel and
    // ramdisk are never held as byte arrays (TWRP-size images).
    val info = parseBoot(src)
    val before = sha256Hex(src)
    require(info.pageSize in 512L..65536L) {
        "implausible boot page size ${info.pageSize}"
    }
    val header = readAt(src, 0, info.pageSize.toInt().coerceAtLeast(4096))
    require(header.size >= 4096) { "truncated boot header" }
    val kernel = newKernel?.let { filePart(it) }
        ?: rangePart(src, info.parts.first { it.name == "kernel" })
    val ramdisk = newRamdisk?.let { filePart(it) }
        ?: rangePart(src, info.parts.first { it.name == "ramdisk" })
    require(kernel.size <= 0xFFFFFFFFL && ramdisk.size <= 0xFFFFFFFFL) {
        "kernel/ramdisk too large for boot header"
    }
    dest.parentFile?.mkdirs()
    dest.outputStream().buffered().use { out ->
        fun writePadded(part: PartSource, align: Long) {
            part.copyTo(out)
            var pad = alignUp(part.size, align) - part.size
            val zeros = ByteArray(8192)
            while (pad > 0) {
                val n = minOf(pad, zeros.size.toLong()).toInt()
                out.write(zeros, 0, n)
                pad -= n
            }
        }
        if (info.headerVersion >= 3) {
            putU32(header, 8, kernel.size)
            putU32(header, 12, ramdisk.size)
            out.write(header, 0, 4096)
            writePadded(kernel, 4096)
            writePadded(ramdisk, 4096)
            info.parts.firstOrNull { it.name == "signature" }?.let { sig ->
                rangePart(src, sig).copyTo(out)
            }
        } else {
            putU32(header, 8, kernel.size)
            putU32(header, 16, ramdisk.size)
            // SHA-1 id: kernel+size, ramdisk+size, second+size
            // (+recovery_dtbo+size v1, +dtb+size v2), magiskboot style.
            val second = info.parts.firstOrNull { it.name == "second" }
                ?.let { rangePart(src, it) } ?: emptyPart()
            val sha = MessageDigest.getInstance("SHA-1")
            kernel.feedDigest(sha); ramdisk.feedDigest(sha)
            second.feedDigest(sha)
            val extraParts = mutableListOf<Pair<String, PartSource>>()
            if (info.headerVersion >= 1) {
                val dtbo = info.parts.firstOrNull { it.name == "recovery_dtbo" }
                    ?.let { rangePart(src, it) } ?: emptyPart()
                dtbo.feedDigest(sha)
                if (dtbo.size > 0) extraParts += "recovery_dtbo" to dtbo
            }
            if (info.headerVersion >= 2) {
                val dtb = info.parts.firstOrNull { it.name == "dtb" }
                    ?.let { rangePart(src, it) } ?: emptyPart()
                dtb.feedDigest(sha)
                if (dtb.size > 0) extraParts += "dtb" to dtb
            }
            val id = sha.digest()
            System.arraycopy(id, 0, header, 576, minOf(20, id.size))
            // recovery_dtbo_offset must point at its new location.
            val off = info.pageSize + alignUp(kernel.size, info.pageSize) +
                alignUp(ramdisk.size, info.pageSize) +
                alignUp(second.size, info.pageSize)
            if (info.headerVersion >= 1) {
                val dtboOff =
                    if (extraParts.any { it.first == "recovery_dtbo" }) off else 0
                putU64(header, 1636, dtboOff)
            }
            out.write(header, 0, info.pageSize.toInt())
            writePadded(kernel, info.pageSize)
            writePadded(ramdisk, info.pageSize)
            if (second.size > 0) writePadded(second, info.pageSize)
            extraParts.forEach { writePadded(it.second, info.pageSize) }
        }
    }
    // Carry AVB footer + vbmeta blob if present (streamed).
    // Footer fields are big-endian. NOTE: carried signature
    // no longer matches edited data — Kitchen repack
    // re-signs with AvbTool instead; this surface only
    // carries, and its UI says so.
    if (info.avbFooter) {
        val foot = readAt(src, src.length() - 64, 64)
        val vbmetaOff = AvbTool.beU64(foot, 20)
        val vbmetaSize = AvbTool.beU64(foot, 28)
        val dataEnd = dest.length()
        java.io.FileOutputStream(dest, true).buffered().use { out ->
            if (vbmetaSize > 0 && vbmetaOff + vbmetaSize <= src.length() - 64) {
                copyRangeTo(src, vbmetaOff, vbmetaSize, out)
                AvbTool.putBeU64(foot, 12, dataEnd)
                AvbTool.putBeU64(foot, 20, dataEnd)
            } else {
                AvbTool.putBeU64(foot, 12, dataEnd)
            }
            out.write(foot)
        }
    }
    return before to sha256Hex(dest)
}

// ---------------------------------------------------------- vendor_boot

fun vendorBootInfo(file: File): Pair<List<InfoLine>, List<BootPart>> {
    val head = readAt(file, 0, 8192)
    val le = Le(head)
    require(String(head, 0, 8, Charsets.US_ASCII) == "VNDRBOOT") { "not vendor_boot" }
    val version = le.u32(8)
    val pageSize = le.u32(12).takeIf { it > 0 } ?: 4096
    val ramdiskSize = le.u32(24)
    val cmdline = le.str(28, 2048)
    val name = le.str(2084, 16)
    val headerSize = le.u32(2100)
    val dtbSize = le.u32(2104)
    val lines = mutableListOf(
        InfoLine("Header version", version.toString()),
        InfoLine("Page size", pageSize.toString()),
        InfoLine("Name", name.ifBlank { "—" }),
        InfoLine("Cmdline", cmdline.ifBlank { "—" }),
        InfoLine("Vendor ramdisk", "$ramdiskSize bytes"),
        InfoLine("DTB", "$dtbSize bytes")
    )
    val parts = mutableListOf<BootPart>()
    var off = alignUp(headerSize.coerceAtLeast(pageSize), pageSize)
    if (ramdiskSize > 0) {
        parts += BootPart("vendor_ramdisk", off, ramdiskSize)
        off += alignUp(ramdiskSize, pageSize)
    }
    if (dtbSize > 0) {
        parts += BootPart("dtb", off, dtbSize)
        dtbModelString(file, off, dtbSize)?.let { lines += InfoLine("DTB model", it) }
        off += alignUp(dtbSize, pageSize)
    }
    if (version >= 4) {
        val tableSize = le.u32(2116)
        val entryNum = le.u32(2120).toInt()
        val entrySize = le.u32(2124).toInt()
        val bootconfigSize = le.u32(2128)
        lines += InfoLine("Ramdisk table", "$entryNum entries")
        lines += InfoLine("Bootconfig", "$bootconfigSize bytes")
        if (tableSize in 1..(1L shl 20) && entrySize >= 108) {
            val table = Le(readAt(file, off, tableSize.toInt()))
            val rdBase = parts.firstOrNull { it.name == "vendor_ramdisk" }?.offset ?: 0
            for (i in 0 until entryNum) {
                val e = i * entrySize
                if (e + 44 > table.b.size) break
                val size = table.u32(e)
                val offset = table.u32(e + 4)
                val type = table.u32(e + 8)
                val entryName = table.str(e + 12, 32)
                lines += InfoLine(
                    "Fragment ${entryName.ifBlank { i.toString() }}",
                    "type $type, $size bytes @+$offset"
                )
                if (size > 0) parts += BootPart(
                    "fragment_${entryName.ifBlank { i.toString() }}",
                    rdBase + offset, size
                )
            }
            off += alignUp(tableSize, pageSize)
        }
        if (bootconfigSize > 0) parts += BootPart("bootconfig", off, bootconfigSize)
    }
    return lines to parts
}

// ----------------------------------------------------------------- dtbo

/** One dtbo entry's preserved header fields (V1.5.47). */
data class DtboEntryMeta(
    val id: Long, val rev: Long, val custom: List<Long>
)

fun dtboEntryMetas(file: File): List<DtboEntryMeta> {
    val head = readAt(file, 0, 4096)
    fun be32(o: Int): Long =
        ((head[o].toInt() and 0xFF).toLong() shl 24) or
            ((head[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((head[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (head[o + 3].toInt() and 0xFF).toLong()
    val entrySize = be32(12); val count = be32(16).toInt()
    val entriesOff = be32(20)
    val table = readAt(
        file, entriesOff,
        (entrySize * count).toInt().coerceAtMost(1 shl 20)
    )
    fun tbe(o: Int): Long =
        ((table[o].toInt() and 0xFF).toLong() shl 24) or
            ((table[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((table[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (table[o + 3].toInt() and 0xFF).toLong()
    return (0 until count).mapNotNull { i ->
        val e = (i * entrySize).toInt()
        if (e + 32 > table.size) null
        else DtboEntryMeta(
            id = tbe(e + 8), rev = tbe(e + 12),
            custom = (0 until 4).map { tbe(e + 16 + it * 4) }
        )
    }
}

fun dtboHeaderFields(file: File): Triple<Long, Long, Long> {
    // pageSize, version, totalSize
    val head = readAt(file, 0, 32)
    fun be32(o: Int): Long =
        ((head[o].toInt() and 0xFF).toLong() shl 24) or
            ((head[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((head[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (head[o + 3].toInt() and 0xFF).toLong()
    return Triple(be32(24), be32(28), be32(4))
}

fun dtboInfo(file: File): Pair<List<InfoLine>, List<BootPart>> {
    val head = readAt(file, 0, 4096)
    fun be32(o: Int): Long =
        ((head[o].toInt() and 0xFF).toLong() shl 24) or
            ((head[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((head[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (head[o + 3].toInt() and 0xFF).toLong()
    val total = be32(4); val headerSize = be32(8); val entrySize = be32(12)
    val count = be32(16).toInt(); val entriesOff = be32(20)
    val pageSize = be32(24); val version = be32(28)
    val lines = mutableListOf(
        InfoLine("Total size", "$total bytes"),
        InfoLine("Entries", count.toString()),
        InfoLine("Page size", pageSize.toString()),
        InfoLine("Version", version.toString())
    )
    val parts = mutableListOf<BootPart>()
    val table = readAt(file, entriesOff, (entrySize * count).toInt().coerceAtMost(1 shl 20))
    fun tbe(o: Int): Long =
        ((table[o].toInt() and 0xFF).toLong() shl 24) or
            ((table[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((table[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (table[o + 3].toInt() and 0xFF).toLong()
    for (i in 0 until count) {
        val e = (i * entrySize).toInt()
        if (e + 32 > table.size) break
        val size = tbe(e); val offset = tbe(e + 4)
        val id = tbe(e + 8); val rev = tbe(e + 12)
        lines += InfoLine("Entry $i", "id 0x${id.toString(16)} rev $rev, $size bytes")
        dtbModelString(file, offset, size)?.let { lines += InfoLine("Entry $i model", it) }
        if (size > 0) parts += BootPart("dtbo_$i", offset, size)
    }
    return lines to parts
}

// ------------------------------------------------------------------ dtb

/**
 * Raw flattened device tree (FDT) info. All header fields are
 * big-endian u32 (devicetree spec, fdt_header): magic, totalsize,
 * off_dt_struct, off_dt_strings, off_mem_rsvmap, version,
 * last_comp_version, boot_cpuid_phys, size_dt_strings,
 * size_dt_struct. Read-only: parses header + model strings only.
 */
fun dtbInfo(file: File): List<InfoLine> {
    val head = readAt(file, 0, 40)
    require(head.size >= 40) { "truncated DTB header" }
    fun be32(o: Int): Long =
        ((head[o].toInt() and 0xFF).toLong() shl 24) or
            ((head[o + 1].toInt() and 0xFF).toLong() shl 16) or
            ((head[o + 2].toInt() and 0xFF).toLong() shl 8) or
            (head[o + 3].toInt() and 0xFF).toLong()
    require(be32(0) == 0xD00DFEEDL) { "not a DTB (bad FDT magic)" }
    val totalSize = be32(4)
    val structOff = be32(8)
    val stringsOff = be32(12)
    val memRsvOff = be32(16)
    val version = be32(20)
    val lastCompVersion = be32(24)
    val bootCpuid = be32(28)
    val stringsSize = be32(32)
    val structSize = be32(36)
    val lines = mutableListOf(
        InfoLine("Total size", "$totalSize bytes"),
        InfoLine("Version", version.toString()),
        InfoLine("Last compatible version", lastCompVersion.toString()),
        InfoLine("Boot CPU ID", "$bootCpuid (0x${bootCpuid.toString(16)})"),
        InfoLine("Structure block", "offset $structOff, $structSize bytes"),
        InfoLine("Strings block", "offset $stringsOff, $stringsSize bytes"),
        InfoLine("Memory reserve map", "offset $memRsvOff")
    )
    if (totalSize != file.length()) {
        lines += InfoLine("File size", "${file.length()} bytes (header total differs)")
    }
    dtbModelString(file, 0, file.length())?.let {
        lines += InfoLine("Model / compatible", it)
    }
    return lines
}

// --------------------------------------------------------------- vbmeta

fun vbmetaInfo(file: File): List<InfoLine> {
    // AVB vbmeta header + descriptors are big-endian
    // (libavb avb_vbmeta_image.h). V1.5.45 fix: earlier
    // builds read them little-endian at wrong offsets.
    val head = readAt(file, 0, 256)
    val h = AvbTool.parseHeader(head)
    val algoNames = mapOf(
        0L to "NONE", 1L to "SHA256_RSA2048", 2L to "SHA256_RSA4096",
        3L to "SHA256_RSA8192", 4L to "SHA512_RSA2048",
        5L to "SHA512_RSA4096", 6L to "SHA512_RSA8192"
    )
    val lines = mutableListOf(
        InfoLine("Algorithm", algoNames[h.algorithm] ?: h.algorithm.toString()),
        InfoLine("Flags", "${h.flags}" + when {
            h.flags == 3L -> " (hashtree + verification disabled)"
            h.flags == 2L -> " (verification disabled)"
            h.flags == 1L -> " (hashtree disabled)"
            else -> ""
        }),
        InfoLine("Rollback index", h.rollbackIndex.toString()),
        InfoLine("Release", h.release.ifBlank { "—" }),
        InfoLine("Auth block", "${h.authBlockSize} bytes"),
        InfoLine("Aux block", "${h.auxBlockSize} bytes")
    )
    // Descriptors live in the auxiliary block:
    // header 256 + auth + descriptorsOffset.
    val descBase = 256 + h.authBlockSize + h.descriptorsOffset
    if (h.descriptorsSize > 0 && descBase + h.descriptorsSize <= file.length()) {
        val desc = readAt(
            file, descBase,
            h.descriptorsSize.toInt().coerceAtMost(1 shl 20)
        )
        var pos = 0
        var guard = 0
        while (pos + 16 <= desc.size && guard++ < 256) {
            val tag = AvbTool.beU64(desc, pos)
            val following = AvbTool.beU64(desc, pos + 8)
            val body = pos + 16
            when (tag) {
                0L -> { // property: key_size, value_size, key\0value\0
                    if (body + 16 <= desc.size) {
                        val kSize = AvbTool.beU64(desc, body).toInt()
                        val vSize = AvbTool.beU64(desc, body + 8).toInt()
                        if (kSize in 0..4096 && vSize in 0..65536 &&
                            body + 16 + kSize + 1 + vSize <= desc.size
                        ) {
                            val key = String(desc, body + 16, kSize, Charsets.UTF_8)
                            val value = String(
                                desc, body + 17 + kSize, vSize, Charsets.UTF_8
                            )
                            lines += InfoLine("Property $key", value)
                        }
                    }
                }
                1L -> { // hashtree: partition name after 180-byte struct
                    lines += InfoLine("Hashtree descriptor", "$following bytes")
                    if (pos + 180 <= desc.size) {
                        val nameLen = AvbTool.beU32(desc, pos + 104).toInt()
                        if (nameLen in 1..128 && pos + 180 + nameLen <= desc.size) {
                            lines += InfoLine(
                                "Hashtree partition",
                                String(desc, pos + 180, nameLen, Charsets.UTF_8)
                            )
                        }
                    }
                }
                2L -> { // hash: name after 132-byte struct
                    if (pos + 132 <= desc.size) {
                        val nameLen = AvbTool.beU32(desc, pos + 56).toInt()
                        val imgSize = AvbTool.beU64(desc, pos + 16)
                        if (nameLen in 1..128 && pos + 132 + nameLen <= desc.size) {
                            lines += InfoLine(
                                "Hash partition",
                                String(desc, pos + 132, nameLen, Charsets.UTF_8) +
                                    " ($imgSize bytes)"
                            )
                        }
                    }
                }
                3L -> lines += InfoLine("Kernel cmdline descriptor", "$following bytes")
                4L -> { // chain: rollback loc, name len, reserved, name
                    if (pos + 88 <= desc.size) {
                        val nameLen = AvbTool.beU32(desc, pos + 20).toInt()
                        if (nameLen in 1..128 && pos + 88 + nameLen <= desc.size) {
                            lines += InfoLine(
                                "Chain partition",
                                String(desc, pos + 88, nameLen, Charsets.UTF_8)
                            )
                        }
                    }
                }
                else -> lines += InfoLine("Descriptor tag $tag", "$following bytes")
            }
            if (following < 0 || body + following > desc.size) break
            pos = body + following.toInt()
            pos = (pos + 7) and 7.inv() // descriptors are 8-byte aligned
        }
    }
    return lines
}

// ---------------------------------------------------------------- super

data class SuperPartition(
    val name: String, val sizeBytes: Long,
    val extents: List<Pair<Long, Long>>, // sector offset, sectors
    val group: String,
    val attributes: Long = 0
) {
    val readonly: Boolean get() = attributes and 1L != 0L
}

data class SuperGroup(
    val name: String, val maximumSize: Long, val flags: Long = 0
)

data class SuperDevice(
    val name: String, val size: Long,
    val firstSector: Long = 0, val alignment: Long = 0,
    val alignmentOffset: Long = 0, val flags: Long = 0
)

/** Original super geometry captured at unpack (V1.5.47). */
data class SuperGeometry(
    val metadataMaxSize: Long,
    val metadataSlots: Long,
    val logicalBlockSize: Long,
    val devices: List<SuperDevice>,
    val groups: List<SuperGroup>,
    val partitions: List<SuperPartition>
)

data class SuperInfo(
    val lines: List<InfoLine>,
    val partitions: List<SuperPartition>,
    val geometry: SuperGeometry? = null
)

fun parseSuper(file: File): SuperInfo {
    val geo = Le(readAt(file, 4096, 52))
    require(geo.u32(0) == 0x616C4467L) { "not a super image" }
    val metadataMax = geo.u32(40)
    val slotCount = geo.u32(44)
    val logicalBlock = geo.u32(48)
    val headerBase = 8192L
    val head = Le(readAt(file, headerBase, 256))
    require(head.u32(0) == 0x414C5030L) { "super metadata header missing" }
    val major = head.u16(4); val minor = head.u16(6)
    val headerSize = head.u32(8)
    val tablesSize = head.u32(44)
    fun tableDesc(o: Int): Triple<Int, Int, Int> =
        Triple(head.u32(o).toInt(), head.u32(o + 4).toInt(), head.u32(o + 8).toInt())
    val (partOff, partNum, partEntry) = tableDesc(48)
    val (extOff, extNum, extEntry) = tableDesc(60)
    val (grpOff, grpNum, grpEntry) = tableDesc(72)
    val (devOff, devNum, devEntry) = tableDesc(84)
    require(tablesSize in 0..(4L shl 20)) {
        "implausible super metadata tables size $tablesSize"
    }
    val tables = Le(readAt(file, headerBase + headerSize, tablesSize.toInt()))
    data class Extent(val sectors: Long, val type: Long, val target: Long)
    val extents = (0 until extNum).map { i ->
        val e = extOff + i * extEntry
        Extent(tables.u64(e), tables.u32(e + 8), tables.u64(e + 12))
    }
    val groupObjs = (0 until grpNum).map { i ->
        val e = grpOff + i * grpEntry
        SuperGroup(
            tables.str(e, 36), tables.u64(e + 40),
            tables.u32(e + 36)
        )
    }
    val groups = groupObjs.map { it.name to it.maximumSize }
    val deviceObjs = (0 until devNum).map { i ->
        val e = devOff + i * devEntry
        SuperDevice(
            name = tables.str(e + 24, 36),
            size = tables.u64(e + 16),
            firstSector = tables.u64(e),
            alignment = tables.u32(e + 8),
            alignmentOffset = tables.u32(e + 12),
            flags = if (devEntry >= 64) tables.u32(e + 60) else 0
        )
    }
    val devices = deviceObjs.map {
        Triple(it.name, it.size, it.firstSector)
    }
    val partitions = (0 until partNum).map { i ->
        val e = partOff + i * partEntry
        val name = tables.str(e, 36)
        val first = tables.u32(e + 40).toInt()
        val num = tables.u32(e + 44).toInt()
        val groupIdx = tables.u32(e + 48).toInt()
        val exts = (first until minOf(first + num, extents.size))
            .map { extents[it] }
            .filter { it.type == 0L } // linear only
            .map { it.target to it.sectors }
        SuperPartition(
            name = name,
            sizeBytes = exts.sumOf { it.second } * 512,
            extents = exts,
            group = groups.getOrNull(groupIdx)?.first ?: "?",
            attributes = tables.u32(e + 36)
        )
    }
    val lines = mutableListOf(
        InfoLine("Metadata", "v$major.$minor, max $metadataMax, slots $slotCount"),
        InfoLine("Logical block", "$logicalBlock bytes")
    )
    devices.forEach { (name, size, firstSector) ->
        lines += InfoLine("Block device $name", "$size bytes, first sector $firstSector")
    }
    groups.forEach { (name, max) ->
        lines += InfoLine("Group $name", if (max == 0L) "no max" else "max $max bytes")
    }
    partitions.forEach {
        lines += InfoLine("Partition ${it.name}", "${it.sizeBytes} bytes, group ${it.group}")
    }
    return SuperInfo(
        lines, partitions,
        SuperGeometry(
            metadataMaxSize = metadataMax,
            metadataSlots = slotCount,
            logicalBlockSize = logicalBlock,
            devices = deviceObjs,
            groups = groupObjs,
            partitions = partitions
        )
    )
}

fun extractSuperPartition(src: File, partition: SuperPartition, dest: File) {
    KitchenOutputs.writeAtomically(dest) { tmp ->
        extractSuperPartitionTo(src, partition, tmp)
    }
}

private fun extractSuperPartitionTo(src: File, partition: SuperPartition, dest: File) {
    dest.parentFile?.mkdirs()
    dest.outputStream().use { out ->
        RandomAccessFile(src, "r").use { raf ->
            val buf = ByteArray(1 shl 20)
            partition.extents.forEach { (sector, sectors) ->
                raf.seek(sector * 512)
                var left = sectors * 512
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
            }
        }
    }
}

// --------------------------------------------------------------- sparse

fun sparseInfo(file: File): List<InfoLine> {
    val le = Le(readAt(file, 0, 28))
    require(le.u32(0) == 0xED26FF3AL) { "not sparse" }
    return listOf(
        InfoLine("Version", "${le.u16(4)}.${le.u16(6)}"),
        InfoLine("Block size", le.u32(12).toString()),
        InfoLine("Total blocks", le.u32(16).toString()),
        InfoLine(
            "Expanded size",
            "${le.u32(16) * le.u32(12)} bytes"
        ),
        InfoLine("Chunks", le.u32(20).toString())
    )
}

data class SparseResult(
    val expandedSize: Long,
    val crcPresent: Boolean,
    val crcVerified: Boolean
)

/**
 * Sparse -> raw with size + CRC32 verification (V1.5.47):
 * chunk blocks must sum to the header total, RAW chunk
 * data must match its block count, expanded size must
 * equal total_blocks*block_size, and a CRC32 chunk (or
 * nonzero header checksum) must match the expanded data.
 * Mismatch fails and leaves no partial output.
 */
fun sparseToRaw(src: File, dest: File): SparseResult =
    KitchenOutputs.writeAtomically(dest) { tmp ->
        sparseToRawTo(src, tmp)
    }

private fun sparseToRawTo(src: File, dest: File): SparseResult {
    var crcPresent = false
    var crcVerified = false
    var expanded = 0L
    RandomAccessFile(src, "r").use { raf ->
        val head = ByteArray(28); raf.readFully(head)
        val le = Le(head)
        require(le.u32(0) == 0xED26FF3AL) { "not sparse" }
        val fileHdr = le.u16(8); val chunkHdr = le.u16(10)
        val blk = le.u32(12); val totalBlocks = le.u32(16)
        val totalChunks = le.u32(20)
        val headerChecksum = le.u32(24)
        require(blk in 512..(1L shl 20)) { "implausible sparse block size $blk" }
        require(chunkHdr >= 12) { "implausible sparse chunk header $chunkHdr" }
        raf.seek(fileHdr.toLong())
        dest.parentFile?.mkdirs()
        val crc = java.util.zip.CRC32()
        var blocksSeen = 0L
        dest.outputStream().use { out ->
            fun writeChecked(bytes: ByteArray, off: Int, len: Int) {
                out.write(bytes, off, len)
                crc.update(bytes, off, len)
                expanded += len
            }
            val buf = ByteArray(1 shl 20)
            repeat(totalChunks.toInt()) {
                val ch = ByteArray(chunkHdr); raf.readFully(ch)
                val cle = Le(ch)
                val type = cle.u16(0); val chunkBlks = cle.u32(4)
                val totalSz = cle.u32(8)
                val dataSize = totalSz - chunkHdr
                require(dataSize >= 0) { "sparse chunk size underflow" }
                when (type) {
                    0xCAC1 -> { // RAW
                        require(dataSize == chunkBlks * blk) {
                            "sparse RAW chunk data $dataSize != " +
                                "${chunkBlks} blocks x $blk"
                        }
                        var left = dataSize
                        while (left > 0) {
                            val n = raf.read(
                                buf, 0,
                                minOf(buf.size.toLong(), left).toInt()
                            )
                            require(n > 0) { "sparse RAW chunk truncated" }
                            writeChecked(buf, 0, n); left -= n
                        }
                        blocksSeen += chunkBlks
                    }
                    0xCAC2 -> { // FILL
                        require(dataSize == 4L) {
                            "sparse FILL chunk data $dataSize != 4"
                        }
                        val fill = ByteArray(4); raf.readFully(fill)
                        val block = ByteArray(blk.toInt()) { fill[it % 4] }
                        repeat(chunkBlks.toInt()) {
                            writeChecked(block, 0, block.size)
                        }
                        blocksSeen += chunkBlks
                    }
                    0xCAC3 -> { // DONT_CARE -> zeros
                        require(dataSize == 0L) {
                            "sparse DONT_CARE chunk carries data"
                        }
                        val zeros = ByteArray(blk.toInt())
                        repeat(chunkBlks.toInt()) {
                            writeChecked(zeros, 0, zeros.size)
                        }
                        blocksSeen += chunkBlks
                    }
                    0xCAC4 -> { // CRC32 of expanded data so far
                        require(dataSize == 4L) {
                            "sparse CRC chunk data $dataSize != 4"
                        }
                        val raw = ByteArray(4); raf.readFully(raw)
                        val stored = Le(raw).u32(0)
                        crcPresent = true
                        require(stored == crc.value) {
                            "sparse CRC32 mismatch: stored " +
                                "0x${stored.toString(16)}, expanded " +
                                "data 0x${crc.value.toString(16)}"
                        }
                        crcVerified = true
                    }
                    else -> throw IllegalStateException(
                        "unknown sparse chunk 0x${type.toString(16)}"
                    )
                }
            }
        }
        require(blocksSeen == totalBlocks) {
            "sparse chunk blocks $blocksSeen != header " +
                "total blocks $totalBlocks"
        }
        require(expanded == totalBlocks * blk) {
            "sparse expanded size $expanded != " +
                "${totalBlocks} blocks x $blk"
        }
        if (headerChecksum != 0L) {
            crcPresent = true
            require(headerChecksum == crc.value) {
                "sparse header checksum mismatch: stored " +
                    "0x${headerChecksum.toString(16)}, expanded " +
                    "0x${crc.value.toString(16)}"
            }
            crcVerified = true
        }
    }
    return SparseResult(expanded, crcPresent, crcVerified)
}

fun rawToSparse(src: File, dest: File, blockSize: Int = 4096) {
    KitchenOutputs.writeAtomically(dest) { tmp ->
        rawToSparseTo(src, tmp, blockSize)
    }
}

private fun rawToSparseTo(src: File, dest: File, blockSize: Int = 4096) {
    val totalBlocks = alignUp(src.length(), blockSize.toLong()) / blockSize
    // First pass: classify blocks (zero -> DONT_CARE runs).
    data class Chunk(val type: Int, val blocks: Long, val startBlock: Long)
    val chunks = mutableListOf<Chunk>()
    RandomAccessFile(src, "r").use { raf ->
        val block = ByteArray(blockSize)
        var b = 0L
        while (b < totalBlocks) {
            raf.seek(b * blockSize)
            val n = raf.read(block)
            val zero = n <= 0 || block.copyOf(maxOf(n, 0)).all { it.toInt() == 0 }
            val type = if (zero) 0xCAC3 else 0xCAC1
            val last = chunks.lastOrNull()
            if (last != null && last.type == type) {
                chunks[chunks.lastIndex] = last.copy(blocks = last.blocks + 1)
            } else {
                chunks += Chunk(type, 1, b)
            }
            b++
        }
    }
    dest.parentFile?.mkdirs()
    dest.outputStream().use { out ->
        val head = ByteArray(28)
        putU32(head, 0, 0xED26FF3AL)
        head[4] = 1; head[6] = 0
        head[8] = 28; head[10] = 12
        putU32(head, 12, blockSize.toLong())
        putU32(head, 16, totalBlocks)
        putU32(head, 20, chunks.size.toLong())
        out.write(head)
        RandomAccessFile(src, "r").use { raf ->
            val buf = ByteArray(blockSize)
            chunks.forEach { chunk ->
                val ch = ByteArray(12)
                ch[0] = (chunk.type and 0xFF).toByte()
                ch[1] = ((chunk.type shr 8) and 0xFF).toByte()
                putU32(ch, 4, chunk.blocks)
                val dataSize = if (chunk.type == 0xCAC1) chunk.blocks * blockSize else 0
                putU32(ch, 8, 12 + dataSize)
                out.write(ch)
                if (chunk.type == 0xCAC1) {
                    raf.seek(chunk.startBlock * blockSize)
                    var left = dataSize
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) {
                            out.write(ByteArray(left.toInt())); break
                        }
                        out.write(buf, 0, n); left -= n
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------- ext4

data class FsEntry(
    val name: String, val isDir: Boolean, val size: Long,
    val inode: Long,
    val mode: Int = 0, val uid: Long = 0, val gid: Long = 0,
    val symlinkTarget: String? = null
) {
    val isSymlink: Boolean
        get() = symlinkTarget != null || (mode and 0xF000) == 0xA000
}

class Ext4Image(private val file: File) {
    private val sb = Le(readAt(file, 1024, 1024))
    val blockSize: Long = 1024L shl sb.u32(24).toInt()
    private val inodesCount = sb.u32(0)
    private val blocksCount = sb.u32(4) or (sb.u32(0x150) shl 32)
    private val inodesPerGroup = sb.u32(40)
    private val inodeSize = if (sb.u32(76) >= 1) sb.u16(88) else 128
    private val descSize = if (sb.u32(0x60) and 0x80 != 0L) sb.u16(0xFE).coerceAtLeast(32) else 32
    private val incompat = sb.u32(0x60)

    fun info(): List<InfoLine> = listOf(
        InfoLine("Block size", blockSize.toString()),
        InfoLine("Blocks", blocksCount.toString()),
        InfoLine("Inodes", inodesCount.toString()),
        InfoLine("Volume label", sb.str(120, 16).ifBlank { "—" }),
        InfoLine(
            "Features",
            buildList {
                if (incompat and 0x40 != 0L) add("extents")
                if (incompat and 0x80 != 0L) add("64bit")
                if (incompat and 0x2 != 0L) add("filetype")
                if (incompat and 0x10000 != 0L) add("inline_data")
            }.joinToString(", ").ifBlank { "—" }
        )
    )

    private fun inodeBytes(inode: Long): ByteArray {
        val group = (inode - 1) / inodesPerGroup
        val index = (inode - 1) % inodesPerGroup
        val descTableBlock = if (blockSize == 1024L) 2 else 1
        val desc = Le(readAt(
            file, descTableBlock * blockSize + group * descSize, descSize
        ))
        val tableBlock = desc.u32(8) or (if (descSize >= 44) desc.u32(40) shl 32 else 0)
        return readAt(
            file, tableBlock * blockSize + index * inodeSize, inodeSize
        )
    }

    /** Capped in-memory read (directory listing); see [writeInodeData]. */
    private fun inodeData(inode: Long, limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        writeInodeData(inode, out, limit)
        return out.toByteArray()
    }

    /**
     * V1.5.4: stream inode data to [out] in block-sized chunks —
     * extracting a large file from an ext4 image no longer loads it
     * whole. Writes at most [limit] bytes.
     */
    private fun writeInodeData(inode: Long, out: OutputStream, limit: Long) {
        val raw = inodeBytes(inode)
        val le = Le(raw)
        val sizeLo = le.u32(4)
        val sizeHi = if (inodeSize > 108) le.u32(108) else 0
        val size = minOf(sizeLo or (sizeHi shl 32), limit)
        val flags = le.u32(32)
        if (flags and 0x80000 != 0L) { // inline data in i_block
            out.write(raw, 40, minOf(size, 60).toInt())
            return
        }
        var written = 0L
        fun writeBlock(blk: Long, count: Long) {
            if (count <= 0) return
            if (blk == 0L) writeZeros(out, count)
            else copyRangeTo(file, blk * blockSize, count, out)
            written += count
        }
        if (incompat and 0x40 != 0L) {
            // extent tree rooted in i_block (60 bytes)
            collectExtents(
                Le(raw.copyOfRange(40, 100)), size,
                writtenSoFar = { written },
                writeRun = { startBlk, count ->
                    copyRangeTo(file, startBlk * blockSize, count, out)
                    written += count
                }
            )
        } else {
            // direct + single indirect blocks
            var left = size
            for (i in 0 until 12) {
                if (left <= 0) break
                val n = minOf(blockSize, left)
                writeBlock(le.u32(40 + i * 4), n)
                left -= n
            }
            val indirect = le.u32(40 + 48)
            if (left > 0 && indirect != 0L) {
                val table = Le(readAt(
                    file, indirect * blockSize,
                    minOf(blockSize, 1L shl 20).toInt()
                ))
                var i = 0
                while (left > 0 && i * 4 + 4 <= table.b.size) {
                    val n = minOf(blockSize, left)
                    writeBlock(table.u32(i * 4), n)
                    left -= n; i++
                }
            }
        }
    }

    private fun collectExtents(
        node: Le, size: Long,
        writtenSoFar: () -> Long,
        writeRun: (startBlk: Long, count: Long) -> Unit
    ) {
        if (node.u16(0) != 0xF30A) return
        val entries = node.u16(2)
        val depth = node.u16(6)
        for (i in 0 until entries) {
            if (writtenSoFar() >= size) return
            val e = 12 + i * 12
            if (e + 12 > node.b.size) return
            if (depth == 0) {
                val lenRaw = node.u16(e + 4)
                val len = if (lenRaw > 32768) lenRaw - 32768 else lenRaw
                val start = node.u32(e + 8) or (node.u16(e + 6).toLong() shl 32)
                val count = minOf(len * blockSize, size - writtenSoFar())
                if (count > 0) writeRun(start, count)
            } else {
                val child = node.u32(e + 4) or (node.u16(e + 8).toLong() shl 32)
                collectExtents(
                    Le(readAt(
                        file, child * blockSize,
                        minOf(blockSize, 1L shl 20).toInt()
                    )),
                    size, writtenSoFar, writeRun
                )
            }
        }
    }

    fun listDir(inode: Long = 2): List<FsEntry> {
        val data = Le(inodeData(inode, 16L * 1024 * 1024))
        val result = mutableListOf<FsEntry>()
        var pos = 0
        while (pos + 8 <= data.b.size) {
            val ino = data.u32(pos)
            val recLen = data.u16(pos + 4)
            if (recLen < 8) break
            val nameLen = data.u8(pos + 6)
            val type = data.u8(pos + 7)
            if (ino != 0L && nameLen > 0 && pos + 8 + nameLen <= data.b.size) {
                val name = String(data.b, pos + 8, nameLen, Charsets.UTF_8)
                if (name != "." && name != "..") {
                    val childRaw = inodeBytes(ino)
                    val cle = Le(childRaw)
                    val mode = cle.u16(0)
                    val isDir = type == 2 || (mode and 0xF000) == 0x4000
                    val size = cle.u32(4) or
                        ((if (inodeSize > 108) cle.u32(108) else 0) shl 32)
                    val uid = cle.u16(2).toLong() or
                        (if (inodeSize > 122) cle.u16(120).toLong() shl 16 else 0)
                    val gid = cle.u16(24).toLong() or
                        (if (inodeSize > 122) cle.u16(122).toLong() shl 16 else 0)
                    val linkTarget = if ((mode and 0xF000) == 0xA000) {
                        // Fast symlink: target in i_block;
                        // slow symlink: data blocks.
                        val rawTarget = if (size < 60 &&
                            cle.u32(32) and 0x80000 == 0L &&
                            cle.u32(28) == 0L
                        ) {
                            childRaw.copyOfRange(
                                40, 40 + size.toInt().coerceAtMost(60)
                            )
                        } else {
                            inodeData(ino, size.coerceAtMost(4096))
                        }
                        String(rawTarget, Charsets.UTF_8)
                            .trimEnd('\u0000')
                    } else null
                    result += FsEntry(
                        name, isDir && linkTarget == null,
                        if (isDir) 0 else size, ino,
                        mode = mode, uid = uid, gid = gid,
                        symlinkTarget = linkTarget
                    )
                }
            }
            pos += recLen
        }
        return result.sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name })
    }

    fun extract(inode: Long, dest: File) {
        dest.parentFile?.mkdirs()
        dest.outputStream().buffered().use { out ->
            writeInodeData(inode, out, Long.MAX_VALUE)
        }
    }
}

// ---------------------------------------------------------------- erofs

class ErofsImage(private val file: File) {
    private val sb = Le(readAt(file, 1024, 128))
    private val blockSize = 1L shl sb.u8(12)
    private val rootNid = sb.u16(14).toLong()
    private val inos = sb.u64(16)
    private val volumeName = sb.str(64, 16)

    fun info(): List<InfoLine> = listOf(
        InfoLine("Block size", blockSize.toString()),
        InfoLine("Inodes", inos.toString()),
        InfoLine("Volume", volumeName.ifBlank { "—" }),
        InfoLine("Root nid", rootNid.toString()),
        InfoLine("Note", "plain/inline files browsable; compressed data deferred")
    )

    private data class Inode(
        val mode: Int, val size: Long, val layout: Int,
        val raw: ByteArray, val dataOffset: Long, val extended: Boolean,
        val uid: Long = 0, val gid: Long = 0
    )

    private fun inode(nid: Long): Inode {
        // Inode slots are 32 bytes starting after the superblock.
        val offset = 1024 + nid * 32
        val raw = readAt(file, offset, 64)
        val le = Le(raw)
        val format = le.u16(0)
        val extended = format and 1 != 0
        val layout = (format shr 1) and 0x7
        val mode: Int
        val size: Long
        if (extended) {
            mode = le.u16(4)
            size = le.u64(8)
        } else {
            mode = le.u16(4)
            size = le.u32(8)
        }
        val xattrCount = le.u16(2)
        val headerSize = if (extended) 64 else 32
        val xattrSize = if (xattrCount > 0) 12 + (xattrCount - 1) * 4 else 0
        // Compact inode: i_uid/i_gid u16 at 24/26.
        // Extended: u32 uid/gid after i_ino (28/32 in the
        // 64-byte form this parser already assumes).
        val uid = if (extended) le.u32(28) else le.u16(24).toLong()
        val gid = if (extended) le.u32(32) else le.u16(26).toLong()
        return Inode(
            mode, size, layout, raw,
            offset + headerSize + xattrSize, extended, uid, gid
        )
    }

    /** Capped in-memory read (directory listing); see [writeInodeData]. */
    private fun inodeData(nid: Long, limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        writeInodeData(nid, out, limit)
        return out.toByteArray()
    }

    /**
     * V1.5.4: stream inode data to [out]; extracting a large file
     * from an EROFS image no longer loads it whole (and a corrupt
     * size can no longer overflow an Int allocation). At most
     * [limit] bytes are written.
     */
    private fun writeInodeData(nid: Long, out: OutputStream, limit: Long) {
        val ino = inode(nid)
        val size = minOf(ino.size, limit).coerceAtLeast(0)
        when (ino.layout) {
            0 -> { // flat plain: data at block given by i_u raw_blkaddr
                val le = Le(ino.raw)
                val blk = if (ino.extended) le.u32(24) else le.u32(16)
                if (blk == 0L) writeZeros(out, size)
                else copyRangeTo(file, blk * blockSize, size, out)
            }
            2 -> copyRangeTo(file, ino.dataOffset, size, out) // flat inline
            else -> throw IllegalStateException(
                "EROFS compressed layout ${ino.layout} deferred"
            )
        }
    }

    fun listDir(nid: Long = rootNid): List<FsEntry> {
        val data = Le(inodeData(nid, 16L * 1024 * 1024))
        val result = mutableListOf<FsEntry>()
        var pos = 0
        // Dirents fill each block: nameoff of first entry = dirent count*12.
        while (pos + 12 <= data.b.size) {
            val blockStart = pos - (pos % blockSize.toInt())
            val firstNameOff = data.u16(blockStart + 8)
            val count = firstNameOff / 12
            if (count <= 0) break
            for (i in 0 until count) {
                val e = blockStart + i * 12
                if (e + 12 > data.b.size) break
                val childNid = data.u64(e)
                val nameOff = data.u16(e + 8)
                val type = data.u8(e + 10)
                val nameStart = blockStart + nameOff
                val nameEnd = if (i + 1 < count) {
                    blockStart + data.u16(e + 12 + 8)
                } else {
                    minOf(blockStart + blockSize.toInt(), data.b.size)
                }
                if (nameStart >= nameEnd || nameStart >= data.b.size) continue
                var end = nameStart
                while (end < nameEnd && data.b[end].toInt() != 0) end++
                val name = String(data.b, nameStart, end - nameStart, Charsets.UTF_8)
                if (name == "." || name == ".." || name.isEmpty()) continue
                val child = inode(childNid)
                val linkTarget =
                    if ((child.mode and 0xF000) == 0xA000) {
                        runCatching {
                            String(
                                inodeData(
                                    childNid,
                                    child.size.coerceAtMost(4096)
                                ), Charsets.UTF_8
                            ).trimEnd('\u0000')
                        }.getOrNull()
                    } else null
                result += FsEntry(
                    name,
                    (type == 2 || (child.mode and 0xF000) == 0x4000) &&
                        linkTarget == null,
                    if (type == 2) 0 else child.size, childNid,
                    mode = child.mode, uid = child.uid,
                    gid = child.gid, symlinkTarget = linkTarget
                )
            }
            pos = blockStart + blockSize.toInt()
        }
        return result.sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name })
    }

    fun extract(nid: Long, dest: File) {
        dest.parentFile?.mkdirs()
        dest.outputStream().buffered().use { out ->
            writeInodeData(nid, out, Long.MAX_VALUE)
        }
    }
}

fun f2fsInfo(file: File): List<InfoLine> {
    val sb = Le(readAt(file, 1024, 512))
    return listOf(
        InfoLine("Block size", (1L shl sb.u32(16).toInt()).toString()),
        InfoLine("Blocks", sb.u64(36).toString()),
        InfoLine("Volume", sb.str(108, 512).take(64).ifBlank { "—" }),
        InfoLine("Note", "F2FS browse deferred (info only)")
    )
}

// ------------------------------------------------------- module / recovery

data class ModuleInfo(
    val props: Map<String, String>,
    val scripts: List<String>,
    val danger: List<String>,
    val fileCount: Int,
    val hasWebroot: Boolean,
    val isRecovery: Boolean,
    val updaterScript: String?,
    val anykernel: Boolean
)

private val DANGER_PATTERNS = listOf(
    "rm -rf /" to "recursive delete of root path",
    "dd if=" to "raw block write (dd)",
    "mkfs" to "formats a filesystem",
    "setenforce 0" to "disables SELinux enforcement",
    "chmod 777" to "world-writable permissions",
    "curl " to "downloads from network at install/boot",
    "wget " to "downloads from network at install/boot",
    "/dev/block" to "writes a raw partition",
    "reboot" to "reboots the device",
    "mount -o rw,remount" to "remounts system read-write"
)

fun inspectModuleZip(file: File): ModuleInfo {
    ZipFile(file).use { zip ->
        val entries = zip.entries().toList()
        val names = entries.map { it.name }
        val props = mutableMapOf<String, String>()
        zip.getEntry("module.prop")?.let { entry ->
            val propText = try {
                zip.getInputStream(entry)
                    .readBytesCapped(256 * 1024, "module.prop")
                    .toString(Charsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
            propText.lineSequence().forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) props[line.substring(0, eq).trim()] =
                    line.substring(eq + 1).trim()
            }
        }
        val scriptNames = names.filter {
            it.endsWith(".sh") || it.endsWith("updater-script") ||
                it == "META-INF/com/google/android/update-binary"
        }
        val danger = mutableListOf<String>()
        var updater: String? = null
        scriptNames.forEach { name ->
            val entry = zip.getEntry(name) ?: return@forEach
            if (entry.size > 2 * 1024 * 1024) return@forEach
            val text = try {
                zip.getInputStream(entry)
                    .readBytesCapped(2 * 1024 * 1024, name)
                    .toString(Charsets.UTF_8)
            } catch (e: Exception) {
                return@forEach
            }
            if (name.endsWith("updater-script")) updater = text.take(4000)
            DANGER_PATTERNS.forEach { (pattern, why) ->
                if (text.contains(pattern)) danger += "$name: $why ($pattern)"
            }
        }
        return ModuleInfo(
            props = props,
            scripts = scriptNames,
            danger = danger.distinct(),
            fileCount = names.count { !it.endsWith("/") },
            hasWebroot = names.any { it.startsWith("webroot/") },
            isRecovery = names.any {
                it == "META-INF/com/google/android/update-binary"
            },
            updaterScript = updater,
            anykernel = names.any { it == "anykernel.sh" }
        )
    }
}

/** Create a module zip from template fields; LF endings enforced. */
fun createModuleZip(
    dest: File, id: String, name: String, version: String,
    versionCode: Int, author: String, description: String,
    serviceScript: String, postFsScript: String, customizeScript: String
) {
    require(id.matches(Regex("[A-Za-z][A-Za-z0-9._-]*"))) {
        "module id must start with a letter, letters/digits/._- only"
    }
    dest.parentFile?.mkdirs()
    java.util.zip.ZipOutputStream(dest.outputStream()).use { zip ->
        fun add(path: String, content: String) {
            zip.putNextEntry(java.util.zip.ZipEntry(path))
            zip.write(content.replace("\r\n", "\n").toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        add(
            "module.prop",
            "id=$id\nname=$name\nversion=$version\nversionCode=$versionCode\n" +
                "author=$author\ndescription=$description\n"
        )
        if (customizeScript.isNotBlank()) add("customize.sh", customizeScript)
        if (serviceScript.isNotBlank()) add("service.sh", serviceScript)
        if (postFsScript.isNotBlank()) add("post-fs-data.sh", postFsScript)
    }
}

// ---------------------------------------------------------------- scatter

fun scatterInfo(file: File): List<InfoLine> {
    val lines = mutableListOf<InfoLine>()
    var current: String? = null
    val fields = mutableMapOf<String, String>()
    fun flush() {
        val name = current ?: return
        val start = fields["linear_start_addr"] ?: fields["physical_start_addr"] ?: "?"
        val size = fields["partition_size"] ?: "?"
        val fileName = fields["file_name"] ?: ""
        lines += InfoLine(
            name,
            "start $start, size $size" +
                if (fileName.isNotBlank() && fileName != "NONE") ", file $fileName" else ""
        )
        fields.clear()
    }
    file.forEachLine { raw ->
        val line = raw.trim()
        when {
            line.startsWith("- partition_index:") -> flush()
            line.startsWith("partition_name:") ->
                current = line.substringAfter(':').trim()
            line.contains(':') -> {
                val key = line.substringBefore(':').trim()
                if (key in setOf(
                        "linear_start_addr", "physical_start_addr",
                        "partition_size", "file_name", "is_download"
                    )
                ) fields[key] = line.substringAfter(':').trim()
            }
        }
    }
    flush()
    return lines.ifEmpty { listOf(InfoLine("Scatter", "no partitions parsed")) }
}
