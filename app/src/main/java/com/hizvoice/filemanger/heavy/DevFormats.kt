package com.hizvoice.filemanger.heavy

import java.io.File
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

internal fun copyRange(src: File, offset: Long, size: Long, dest: File) {
    dest.parentFile?.mkdirs()
    RandomAccessFile(src, "r").use { raf ->
        dest.outputStream().use { out ->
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
    // AVB footer: last 64 bytes, magic "AVBf".
    var avbFooter = false
    var avbOriginal = 0L
    if (file.length() >= 64) {
        val foot = readAt(file, file.length() - 64, 64)
        if (String(foot, 0, 4, Charsets.US_ASCII) == "AVBf") {
            avbFooter = true
            avbOriginal = Le(foot).u64(12)
        }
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
    // Kernel may be gzip/lz4 compressed; plain scan still finds the
    // string in uncompressed or appended-DTB images. Try gzip too.
    val needle = "Linux version ".toByteArray(Charsets.US_ASCII)
    fun scan(bytes: ByteArray): String? {
        outer@ for (i in 0..bytes.size - needle.size) {
            for (j in needle.indices) if (bytes[i + j] != needle[j]) continue@outer
            var end = i
            while (end < bytes.size && bytes[end].toInt() !in intArrayOf(0, 10)) end++
            return String(bytes, i, minOf(end - i, 160), Charsets.US_ASCII)
        }
        return null
    }
    val raw = readAt(file, offset, minOf(size, 64L * 1024 * 1024).toInt())
    scan(raw)?.let { return it }
    if (raw.size > 2 && raw[0] == 0x1F.toByte() && raw[1] == 0x8B.toByte()) {
        return try {
            GZIPInputStream(raw.inputStream()).use { gz ->
                scan(gz.readNBytesCompat(64 * 1024 * 1024))
            }
        } catch (e: Exception) {
            null
        }
    }
    return null
}

internal fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(65536)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Ramdisk format + cpio (newc) file listing, gzip or raw. */
fun ramdiskListing(file: File, offset: Long, size: Long): Pair<String, List<String>> {
    if (size <= 0) return "empty" to emptyList()
    val raw = readAt(file, offset, minOf(size, 128L * 1024 * 1024).toInt())
    val (format, cpio) = when {
        raw.size > 2 && raw[0] == 0x1F.toByte() && raw[1] == 0x8B.toByte() -> try {
            "gzip cpio" to GZIPInputStream(raw.inputStream())
                .use { it.readNBytesCompat(256 * 1024 * 1024) }
        } catch (e: Exception) {
            "gzip (unreadable)" to ByteArray(0)
        }
        raw.size > 6 && String(raw, 0, 6, Charsets.US_ASCII) == "070701" ->
            "raw cpio" to raw
        raw.size > 4 && Le(raw).u32(0) == 0x184D2204L -> "lz4 cpio (listing deferred)" to ByteArray(0)
        raw.size > 6 && raw[0] == 0xFD.toByte() && raw[1] == '7'.code.toByte() ->
            "xz cpio (listing deferred)" to ByteArray(0)
        else -> "unknown" to ByteArray(0)
    }
    if (cpio.isEmpty()) return format to emptyList()
    val names = mutableListOf<String>()
    var pos = 0
    while (pos + 110 <= cpio.size && names.size < 2000) {
        if (String(cpio, pos, 6, Charsets.US_ASCII) != "070701") break
        fun hex(o: Int, l: Int) =
            String(cpio, pos + o, l, Charsets.US_ASCII).toLongOrNull(16) ?: 0
        val fileSize = hex(54, 8)
        val nameSize = hex(94, 8).toInt()
        if (nameSize <= 0 || pos + 110 + nameSize > cpio.size) break
        val name = String(cpio, pos + 110, nameSize - 1, Charsets.UTF_8)
        if (name == "TRAILER!!!") break
        names += name
        pos += 110 + nameSize
        pos = (pos + 3) and 3.inv()
        pos += fileSize.toInt()
        pos = (pos + 3) and 3.inv()
    }
    return format to names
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

/**
 * Repack boot image replacing kernel and/or ramdisk bytes.
 * Header fields preserved; sizes + v0-v2 SHA-1 id recomputed;
 * AVB footer + vbmeta blob carried over with fixed offsets.
 * Returns SHA-256 of input and output for before/after display.
 */
fun repackBoot(
    src: File, dest: File,
    newKernel: File?, newRamdisk: File?
): Pair<String, String> {
    val info = parseBoot(src)
    val before = sha256Hex(src)
    val header = readAt(src, 0, info.pageSize.toInt().coerceAtLeast(4096))
    val le = Le(header)
    val kernelBytes = newKernel?.readBytes()
        ?: readAt(src, info.parts.first { it.name == "kernel" }.offset,
            info.kernelSize.toInt())
    val ramdiskBytes = newRamdisk?.readBytes()
        ?: readAt(src, info.parts.first { it.name == "ramdisk" }.offset,
            info.ramdiskSize.toInt())
    dest.parentFile?.mkdirs()
    dest.outputStream().use { out ->
        fun writePadded(bytes: ByteArray, align: Long) {
            out.write(bytes)
            val pad = (alignUp(bytes.size.toLong(), align) - bytes.size).toInt()
            if (pad > 0) out.write(ByteArray(pad))
        }
        if (info.headerVersion >= 3) {
            putU32(header, 8, kernelBytes.size.toLong())
            putU32(header, 12, ramdiskBytes.size.toLong())
            out.write(header, 0, 4096)
            writePadded(kernelBytes, 4096)
            writePadded(ramdiskBytes, 4096)
            info.parts.firstOrNull { it.name == "signature" }?.let { sig ->
                out.write(readAt(src, sig.offset, sig.size.toInt()))
            }
        } else {
            putU32(header, 8, kernelBytes.size.toLong())
            putU32(header, 16, ramdiskBytes.size.toLong())
            // SHA-1 id: kernel+size, ramdisk+size, second+size
            // (+recovery_dtbo+size v1, +dtb+size v2), magiskboot style.
            val second = info.parts.firstOrNull { it.name == "second" }
                ?.let { readAt(src, it.offset, it.size.toInt()) } ?: ByteArray(0)
            val sha = MessageDigest.getInstance("SHA-1")
            fun feed(b: ByteArray) {
                sha.update(b)
                val sz = ByteArray(4); putU32(sz, 0, b.size.toLong()); sha.update(sz)
            }
            feed(kernelBytes); feed(ramdiskBytes); feed(second)
            var dtboOff = 0L
            val extraParts = mutableListOf<Pair<String, ByteArray>>()
            if (info.headerVersion >= 1) {
                val dtbo = info.parts.firstOrNull { it.name == "recovery_dtbo" }
                    ?.let { readAt(src, it.offset, it.size.toInt()) } ?: ByteArray(0)
                feed(dtbo)
                if (dtbo.isNotEmpty()) extraParts += "recovery_dtbo" to dtbo
            }
            if (info.headerVersion >= 2) {
                val dtb = info.parts.firstOrNull { it.name == "dtb" }
                    ?.let { readAt(src, it.offset, it.size.toInt()) } ?: ByteArray(0)
                feed(dtb)
                if (dtb.isNotEmpty()) extraParts += "dtb" to dtb
            }
            val id = sha.digest()
            System.arraycopy(id, 0, header, 576, minOf(20, id.size))
            // recovery_dtbo_offset must point at its new location.
            var off = info.pageSize + alignUp(kernelBytes.size.toLong(), info.pageSize) +
                alignUp(ramdiskBytes.size.toLong(), info.pageSize) +
                alignUp(second.size.toLong(), info.pageSize)
            if (info.headerVersion >= 1) {
                dtboOff = if (extraParts.any { it.first == "recovery_dtbo" }) off else 0
                putU64(header, 1636, dtboOff)
            }
            out.write(header, 0, info.pageSize.toInt())
            writePadded(kernelBytes, info.pageSize)
            writePadded(ramdiskBytes, info.pageSize)
            if (second.isNotEmpty()) writePadded(second, info.pageSize)
            extraParts.forEach { writePadded(it.second, info.pageSize) }
        }
    }
    // Carry AVB footer + vbmeta blob if present.
    if (info.avbFooter) {
        val foot = readAt(src, src.length() - 64, 64)
        val fle = Le(foot)
        val vbmetaOff = fle.u64(20)
        val vbmetaSize = fle.u64(28)
        val dataEnd = dest.length()
        if (vbmetaSize > 0 && vbmetaOff + vbmetaSize <= src.length() - 64) {
            val blob = readAt(src, vbmetaOff, vbmetaSize.toInt())
            RandomAccessFile(dest, "rw").use { raf ->
                raf.seek(dataEnd)
                raf.write(blob)
                putU64(foot, 12, dataEnd)
                putU64(foot, 20, dataEnd)
                raf.write(foot)
            }
        } else {
            RandomAccessFile(dest, "rw").use { raf ->
                raf.seek(raf.length())
                putU64(foot, 12, dataEnd)
                raf.write(foot)
            }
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
        if (tableSize > 0 && entrySize >= 108) {
            val table = Le(readAt(file, off, tableSize.toInt()))
            val rdBase = parts.firstOrNull { it.name == "vendor_ramdisk" }?.offset ?: 0
            for (i in 0 until entryNum) {
                val e = i * entrySize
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
    val head = readAt(file, 0, 256)
    val le = Le(head)
    require(String(head, 0, 4, Charsets.US_ASCII) == "AVB0") { "not vbmeta" }
    val algoNames = mapOf(
        0L to "NONE", 1L to "SHA256_RSA2048", 2L to "SHA256_RSA4096",
        3L to "SHA256_RSA8192", 4L to "SHA512_RSA2048",
        5L to "SHA512_RSA4096", 6L to "SHA512_RSA8192"
    )
    val authSize = le.u64(12)
    val auxSize = le.u64(20)
    val algo = le.u32(28)
    val descOff = le.u64(64); val descSize = le.u64(72)
    val rollback = le.u64(80)
    val flags = le.u32(88)
    val release = le.str(96, 48)
    val lines = mutableListOf(
        InfoLine("Algorithm", algoNames[algo] ?: algo.toString()),
        InfoLine("Flags", "$flags" + when {
            flags == 3L -> " (hashtree + verification disabled)"
            flags == 2L -> " (verification disabled)"
            flags == 1L -> " (hashtree disabled)"
            else -> ""
        }),
        InfoLine("Rollback index", rollback.toString()),
        InfoLine("Release", release.ifBlank { "—" }),
        InfoLine("Auth block", "$authSize bytes"),
        InfoLine("Aux block", "$auxSize bytes")
    )
    // Descriptors live in the auxiliary block: header 256 + auth + descOff.
    val descBase = 256 + authSize + descOff
    if (descSize > 0 && descBase + descSize <= file.length()) {
        val desc = Le(readAt(file, descBase, descSize.toInt().coerceAtMost(1 shl 20)))
        var pos = 0
        var guard = 0
        while (pos + 16 <= desc.b.size && guard++ < 256) {
            val tag = desc.u64(pos)
            val following = desc.u64(pos + 8)
            val body = pos + 16
            when (tag) {
                0L -> { // property
                    if (body + 16 <= desc.b.size) {
                        val kSize = desc.u64(body).toInt()
                        val vSize = desc.u64(body + 8).toInt()
                        val key = desc.str(body + 16, kSize)
                        val value = desc.str(body + 17 + kSize, vSize)
                        lines += InfoLine("Property $key", value)
                    }
                }
                1L -> lines += InfoLine("Hashtree descriptor", "$following bytes")
                2L -> { // hash
                    if (body + 72 <= desc.b.size) {
                        val nameSize = desc.u64(body + 64).toInt()
                        lines += InfoLine(
                            "Hash partition",
                            desc.str(body + 72, nameSize)
                        )
                    }
                }
                3L -> lines += InfoLine("Kernel cmdline descriptor", "$following bytes")
                4L -> { // chain partition
                    if (body + 80 <= desc.b.size) {
                        val nameSize = desc.u64(body + 72).toInt()
                        lines += InfoLine(
                            "Chain partition",
                            desc.str(body + 80, nameSize)
                        )
                    }
                }
                else -> lines += InfoLine("Descriptor tag $tag", "$following bytes")
            }
            if (following < 0) break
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
    val group: String
)

data class SuperInfo(
    val lines: List<InfoLine>,
    val partitions: List<SuperPartition>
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
    val tables = Le(readAt(file, headerBase + headerSize, tablesSize.toInt()))
    data class Extent(val sectors: Long, val type: Long, val target: Long)
    val extents = (0 until extNum).map { i ->
        val e = extOff + i * extEntry
        Extent(tables.u64(e), tables.u32(e + 8), tables.u64(e + 12))
    }
    val groups = (0 until grpNum).map { i ->
        val e = grpOff + i * grpEntry
        tables.str(e, 36) to tables.u64(e + 40)
    }
    val devices = (0 until devNum).map { i ->
        val e = devOff + i * devEntry
        Triple(tables.str(e + 24, 36), tables.u64(e + 16), tables.u64(e))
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
            group = groups.getOrNull(groupIdx)?.first ?: "?"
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
    return SuperInfo(lines, partitions)
}

fun extractSuperPartition(src: File, partition: SuperPartition, dest: File) {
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

fun sparseToRaw(src: File, dest: File) {
    RandomAccessFile(src, "r").use { raf ->
        val head = ByteArray(28); raf.readFully(head)
        val le = Le(head)
        require(le.u32(0) == 0xED26FF3AL) { "not sparse" }
        val fileHdr = le.u16(8); val chunkHdr = le.u16(10)
        val blk = le.u32(12); val totalChunks = le.u32(20)
        raf.seek(fileHdr.toLong())
        dest.parentFile?.mkdirs()
        dest.outputStream().use { out ->
            val buf = ByteArray(1 shl 20)
            repeat(totalChunks.toInt()) {
                val ch = ByteArray(chunkHdr); raf.readFully(ch)
                val cle = Le(ch)
                val type = cle.u16(0); val chunkBlks = cle.u32(4)
                val totalSz = cle.u32(8)
                val dataSize = totalSz - chunkHdr
                when (type) {
                    0xCAC1 -> { // RAW
                        var left = dataSize
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n); left -= n
                        }
                    }
                    0xCAC2 -> { // FILL
                        val fill = ByteArray(4); raf.readFully(fill)
                        val block = ByteArray(blk.toInt()) { fill[it % 4] }
                        repeat(chunkBlks.toInt()) { out.write(block) }
                    }
                    0xCAC3 -> { // DONT_CARE -> zeros
                        val zeros = ByteArray(blk.toInt())
                        repeat(chunkBlks.toInt()) { out.write(zeros) }
                    }
                    0xCAC4 -> raf.seek(raf.filePointer + dataSize) // CRC32
                    else -> throw IllegalStateException("unknown sparse chunk 0x${type.toString(16)}")
                }
            }
        }
    }
}

fun rawToSparse(src: File, dest: File, blockSize: Int = 4096) {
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

data class FsEntry(val name: String, val isDir: Boolean, val size: Long, val inode: Long)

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

    private fun inodeData(inode: Long, limit: Long = Long.MAX_VALUE): ByteArray {
        val raw = inodeBytes(inode)
        val le = Le(raw)
        val sizeLo = le.u32(4)
        val sizeHi = if (inodeSize > 108) le.u32(108) else 0
        val size = minOf(sizeLo or (sizeHi shl 32), limit)
        val flags = le.u32(32)
        val out = java.io.ByteArrayOutputStream()
        if (flags and 0x80000 != 0L) { // inline data in i_block
            out.write(raw, 40, minOf(size, 60).toInt())
            return out.toByteArray()
        }
        if (flags and 0x80000 == 0L && incompat and 0x40 != 0L) {
            // extent tree rooted in i_block (60 bytes)
            collectExtents(Le(raw.copyOfRange(40, 100)), out, size)
        } else {
            // direct + single indirect blocks
            var left = size
            for (i in 0 until 12) {
                if (left <= 0) break
                val blk = le.u32(40 + i * 4)
                val n = minOf(blockSize, left).toInt()
                if (blk == 0L) out.write(ByteArray(n))
                else out.write(readAt(file, blk * blockSize, n))
                left -= n
            }
            val indirect = le.u32(40 + 48)
            if (left > 0 && indirect != 0L) {
                val table = Le(readAt(file, indirect * blockSize, blockSize.toInt()))
                var i = 0
                while (left > 0 && i * 4 < blockSize) {
                    val blk = table.u32(i * 4)
                    val n = minOf(blockSize, left).toInt()
                    if (blk == 0L) out.write(ByteArray(n))
                    else out.write(readAt(file, blk * blockSize, n))
                    left -= n; i++
                }
            }
        }
        return out.toByteArray().copyOf(minOf(size, out.size().toLong()).toInt())
    }

    private fun collectExtents(node: Le, out: java.io.ByteArrayOutputStream, size: Long) {
        if (node.u16(0) != 0xF30A) return
        val entries = node.u16(2)
        val depth = node.u16(6)
        for (i in 0 until entries) {
            if (out.size() >= size) return
            val e = 12 + i * 12
            if (e + 12 > node.b.size) return
            if (depth == 0) {
                val lenRaw = node.u16(e + 4)
                val len = if (lenRaw > 32768) lenRaw - 32768 else lenRaw
                val start = node.u32(e + 8) or (node.u16(e + 6).toLong() shl 32)
                var left = minOf(len * blockSize, size - out.size())
                var blk = start
                while (left > 0) {
                    val n = minOf(blockSize, left).toInt()
                    out.write(readAt(file, blk * blockSize, n))
                    left -= n; blk++
                }
            } else {
                val child = node.u32(e + 4) or (node.u16(e + 8).toLong() shl 32)
                collectExtents(
                    Le(readAt(file, child * blockSize, blockSize.toInt())), out, size
                )
            }
        }
    }

    fun listDir(inode: Long = 2): List<FsEntry> {
        val data = Le(inodeData(inode, 64L * 1024 * 1024))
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
                    result += FsEntry(name, isDir, if (isDir) 0 else size, ino)
                }
            }
            pos += recLen
        }
        return result.sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name })
    }

    fun extract(inode: Long, dest: File) {
        dest.parentFile?.mkdirs()
        dest.writeBytes(inodeData(inode))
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
        val raw: ByteArray, val dataOffset: Long, val extended: Boolean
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
        return Inode(mode, size, layout, raw, offset + headerSize + xattrSize, extended)
    }

    private fun inodeData(nid: Long, limit: Long = Long.MAX_VALUE): ByteArray {
        val ino = inode(nid)
        val size = minOf(ino.size, limit)
        return when (ino.layout) {
            0 -> { // flat plain: data at block given by i_u raw_blkaddr
                val le = Le(ino.raw)
                val blk = if (ino.extended) le.u32(24) else le.u32(16)
                if (blk == 0L) ByteArray(size.toInt())
                else readAt(file, blk * blockSize, size.toInt())
            }
            2 -> readAt(file, ino.dataOffset, size.toInt()) // flat inline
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
                result += FsEntry(
                    name, type == 2 || (child.mode and 0xF000) == 0x4000,
                    if (type == 2) 0 else child.size, childNid
                )
            }
            pos = blockStart + blockSize.toInt()
        }
        return result.sortedWith(compareByDescending<FsEntry> { it.isDir }.thenBy { it.name })
    }

    fun extract(nid: Long, dest: File) {
        dest.parentFile?.mkdirs()
        dest.writeBytes(inodeData(nid))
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
            zip.getInputStream(entry).bufferedReader().forEachLine { line ->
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
            val text = zip.getInputStream(entry).readBytes()
                .toString(Charsets.UTF_8)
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
