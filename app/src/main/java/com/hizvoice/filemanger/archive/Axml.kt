package com.hizvoice.filemanger.archive

import java.io.File
import java.io.FileInputStream

/**
 * Android binary XML (AXML) decoder (V1.4.3, Task C): own parser,
 * no dependency. Decodes the compiled XML inside APKs
 * (AndroidManifest.xml, res/layout XML files, ...) and standalone
 * binary .xml files into indented text XML.
 *
 * Format (frameworks/base ResXMLTree): a RES_XML_TYPE (0x0003)
 * chunk containing a string-pool chunk (0x0001), an optional
 * resource-map chunk (0x0180, attribute name -> android.R.attr id),
 * then namespace / start-element / end-element / CDATA chunks
 * (0x0100..0x0104). Attribute values are Res_value typed values.
 * String pools may be UTF-8 or UTF-16LE; both are handled.
 *
 * Unknown chunks are skipped by size; malformed input throws
 * IllegalArgumentException with the offset, never crashes with an
 * index error (all reads bounds-checked).
 */
object Axml {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_CDATA_TYPE = 0x0104
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val UTF8_FLAG = 1 shl 8
    private const val NO_INDEX = -1

    /** Magic check: first chunk type 0x0003, header size 8. */
    fun isBinaryXml(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            u16(bytes, 0) == RES_XML_TYPE &&
            u16(bytes, 2) == 8

    /** Magic check on a file without loading it (4-byte head). */
    fun isBinaryXml(file: File): Boolean = try {
        FileInputStream(file).use { input ->
            val head = ByteArray(4)
            var read = 0
            while (read < 4) {
                val n = input.read(head, read, 4 - read)
                if (n <= 0) break
                read += n
            }
            read == 4 && u16(head, 0) == RES_XML_TYPE && u16(head, 2) == 8
        }
    } catch (_: Exception) {
        false
    }

    fun decode(bytes: ByteArray): String {
        if (!isBinaryXml(bytes)) {
            throw IllegalArgumentException("Not Android binary XML (bad magic)")
        }
        val totalSize = u32(bytes, 4)
        val end = minOf(bytes.size.toLong(), totalSize).toInt()
        var strings: List<String> = emptyList()
        var resourceMap: IntArray = IntArray(0)
        val namespaces = linkedMapOf<String, String>() // prefix -> uri
        val out = StringBuilder()
        out.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        var depth = 0
        var pendingStart: String? = null // start tag not yet closed with >

        fun flushPending(selfClose: Boolean) {
            val tag = pendingStart ?: return
            out.append(tag).append(if (selfClose) " />\n" else ">\n")
            pendingStart = null
        }

        var offset = 8
        while (offset + 8 <= end) {
            val type = u16(bytes, offset)
            val headerSize = u16(bytes, offset + 2)
            val chunkSize = u32(bytes, offset + 4)
            if (chunkSize < 8 || offset + chunkSize > end + 8) {
                throw IllegalArgumentException(
                    "Corrupt AXML chunk at $offset (size $chunkSize)"
                )
            }
            val chunkEnd = minOf(end, offset + chunkSize.toInt())
            when (type) {
                RES_STRING_POOL_TYPE ->
                    strings = parseStringPool(bytes, offset, chunkEnd)
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize.toInt() - headerSize) / 4
                    resourceMap = IntArray(count.coerceAtLeast(0)) { i ->
                        u32(bytes, offset + headerSize + i * 4).toInt()
                    }
                }
                RES_XML_START_NAMESPACE_TYPE -> {
                    // ResXMLTree_node (16) + prefix idx + uri idx
                    val prefix = stringAt(strings, i32(bytes, offset + 16))
                    val uri = stringAt(strings, i32(bytes, offset + 20))
                    if (prefix.isNotEmpty()) namespaces[prefix] = uri
                }
                RES_XML_END_NAMESPACE_TYPE -> {
                    val prefix = stringAt(strings, i32(bytes, offset + 16))
                    namespaces.remove(prefix)
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    flushPending(selfClose = false)
                    // node(16) + ns idx + name idx, then attrExt:
                    // attributeStart u16, attributeSize u16,
                    // attributeCount u16, id/class/styleIndex u16 x3
                    val nsIdx = i32(bytes, offset + 16)
                    val nameIdx = i32(bytes, offset + 20)
                    val attrStart = u16(bytes, offset + 24)
                    val attrSize = u16(bytes, offset + 26)
                    val attrCount = u16(bytes, offset + 28)
                    val name = qualifiedName(
                        strings, namespaces, nsIdx, nameIdx, resourceMap
                    )
                    val tag = StringBuilder()
                    tag.append("    ".repeat(depth)).append('<').append(name)
                    if (depth == 0 && namespaces.isNotEmpty()) {
                        for ((prefix, uri) in namespaces) {
                            tag.append("\n").append("    ".repeat(depth + 1))
                                .append("xmlns:").append(prefix)
                                .append("=\"").append(escapeAttr(uri)).append('"')
                        }
                    }
                    val attrsBase = offset + 16 + attrStart
                    for (i in 0 until attrCount) {
                        val a = attrsBase + i * attrSize
                        if (a + 20 > chunkEnd) break
                        val aNs = i32(bytes, a)
                        val aName = i32(bytes, a + 4)
                        val aRaw = i32(bytes, a + 8)
                        // Res_value: size u16, res0 u8, dataType u8, data u32
                        val dataType = bytes[a + 15].toInt() and 0xFF
                        val data = u32(bytes, a + 16)
                        val attrName = qualifiedName(
                            strings, namespaces, aNs, aName, resourceMap
                        )
                        val value = if (aRaw != NO_INDEX) {
                            stringAt(strings, aRaw)
                        } else {
                            typedValue(dataType, data, strings)
                        }
                        tag.append("\n").append("    ".repeat(depth + 1))
                            .append(attrName).append("=\"")
                            .append(escapeAttr(value)).append('"')
                    }
                    pendingStart = tag.toString()
                    depth++
                }
                RES_XML_END_ELEMENT_TYPE -> {
                    depth = (depth - 1).coerceAtLeast(0)
                    if (pendingStart != null) {
                        flushPending(selfClose = true)
                    } else {
                        val nsIdx = i32(bytes, offset + 16)
                        val nameIdx = i32(bytes, offset + 20)
                        val name = qualifiedName(
                            strings, namespaces, nsIdx, nameIdx, resourceMap
                        )
                        out.append("    ".repeat(depth))
                            .append("</").append(name).append(">\n")
                    }
                }
                RES_XML_CDATA_TYPE -> {
                    flushPending(selfClose = false)
                    val dataIdx = i32(bytes, offset + 16)
                    val text = stringAt(strings, dataIdx).trim()
                    if (text.isNotEmpty()) {
                        out.append("    ".repeat(depth))
                            .append(escapeText(text)).append('\n')
                    }
                }
                else -> Unit // unknown chunk: skip by size
            }
            offset += chunkSize.toInt()
        }
        flushPending(selfClose = false)
        return out.toString().trimEnd() + "\n"
    }

    private fun qualifiedName(
        strings: List<String>,
        namespaces: Map<String, String>,
        nsIdx: Int,
        nameIdx: Int,
        resourceMap: IntArray
    ): String {
        var name = stringAt(strings, nameIdx)
        if (name.isEmpty() && nameIdx in resourceMap.indices) {
            name = androidAttrName(resourceMap[nameIdx])
        }
        if (nsIdx == NO_INDEX) return name.ifEmpty { "?" }
        val uri = stringAt(strings, nsIdx)
        val prefix = namespaces.entries.firstOrNull { it.value == uri }?.key
            ?: when (uri) {
                "http://schemas.android.com/apk/res/android" -> "android"
                "http://schemas.android.com/apk/res-auto" -> "app"
                else -> null
            }
        return if (prefix != null) "$prefix:$name" else name
    }

    private fun parseStringPool(
        bytes: ByteArray,
        offset: Int,
        chunkEnd: Int
    ): List<String> {
        // header(8) stringCount styleCount flags stringsStart stylesStart
        val stringCount = u32(bytes, offset + 8).toInt()
        val flags = u32(bytes, offset + 16).toInt()
        val stringsStart = u32(bytes, offset + 20).toInt()
        val utf8 = flags and UTF8_FLAG != 0
        val offsetsBase = offset + 28
        val dataBase = offset + stringsStart
        val result = ArrayList<String>(stringCount.coerceIn(0, 1_000_000))
        for (i in 0 until stringCount) {
            val rel = u32(bytes, offsetsBase + i * 4).toInt()
            val pos = dataBase + rel
            result.add(
                if (pos < 0 || pos >= chunkEnd) ""
                else if (utf8) readUtf8String(bytes, pos, chunkEnd)
                else readUtf16String(bytes, pos, chunkEnd)
            )
        }
        return result
    }

    /** UTF-8 pool entry: u8/u16 char len, u8/u16 byte len, bytes, NUL. */
    private fun readUtf8String(bytes: ByteArray, start: Int, end: Int): String {
        var pos = start
        fun len8(): Int {
            if (pos >= end) return 0
            val first = bytes[pos++].toInt() and 0xFF
            return if (first and 0x80 != 0 && pos < end) {
                ((first and 0x7F) shl 8) or (bytes[pos++].toInt() and 0xFF)
            } else {
                first
            }
        }
        len8() // character length (unused; byte length drives the read)
        val byteLen = len8()
        val from = pos
        val to = minOf(end, from + byteLen)
        return if (to > from) String(bytes, from, to - from, Charsets.UTF_8) else ""
    }

    /** UTF-16 pool entry: u16 (or u32 pair) char len, UTF-16LE, NUL. */
    private fun readUtf16String(bytes: ByteArray, start: Int, end: Int): String {
        var pos = start
        if (pos + 2 > end) return ""
        var len = u16(bytes, pos)
        pos += 2
        if (len and 0x8000 != 0) {
            if (pos + 2 > end) return ""
            len = ((len and 0x7FFF) shl 16) or u16(bytes, pos)
            pos += 2
        }
        val byteLen = len * 2
        val to = minOf(end, pos + byteLen)
        return if (to > pos) String(bytes, pos, to - pos, Charsets.UTF_16LE) else ""
    }

    private fun typedValue(type: Int, data: Long, strings: List<String>): String {
        val intData = data.toInt()
        return when (type) {
            0x00 -> "" // TYPE_NULL
            0x01 -> "@" + resourceRef(intData) // TYPE_REFERENCE
            0x02 -> "?" + resourceRef(intData) // TYPE_ATTRIBUTE
            0x03 -> stringAt(strings, intData) // TYPE_STRING
            0x04 -> Float.fromBits(intData).toString() // TYPE_FLOAT
            0x05 -> dimension(intData) // TYPE_DIMENSION
            0x06 -> fraction(intData) // TYPE_FRACTION
            0x10 -> intData.toString() // TYPE_INT_DEC
            0x11 -> "0x" + intData.toString(16) // TYPE_INT_HEX
            0x12 -> if (intData != 0) "true" else "false" // TYPE_INT_BOOLEAN
            0x1C, 0x1D, 0x1E, 0x1F -> // colors ARGB8/RGB8/ARGB4/RGB4
                "#" + (data and 0xFFFFFFFFL).toString(16).padStart(8, '0')
            else -> "0x" + (data and 0xFFFFFFFFL).toString(16)
        }
    }

    private fun resourceRef(id: Int): String {
        // android package (0x01) attr ids resolve to known names.
        if (id ushr 24 == 0x01) {
            val name = ANDROID_ATTRS[id]
            if (name != null) return "android:attr/$name"
        }
        return "0x" + id.toString(16).padStart(8, '0')
    }

    private fun dimension(data: Int): String {
        val units = arrayOf("px", "dp", "sp", "pt", "in", "mm")
        val unit = data and 0xF
        return complexToFloat(data).toString() +
            (units.getOrNull(unit) ?: "")
    }

    private fun fraction(data: Int): String {
        val unit = data and 0xF
        val pct = complexToFloat(data) * 100f
        return pct.toString() + if (unit == 1) "%p" else "%"
    }

    /** Res_value complex (dimension/fraction) fixed-point decode. */
    private fun complexToFloat(data: Int): Float {
        val mantissa = (data shr 8).toFloat()
        val radix = (data shr 4) and 0x3
        val scale = when (radix) {
            0 -> 1f / (1 shl 23)
            1 -> 1f / (1 shl 15)
            2 -> 1f / (1 shl 7)
            else -> 1f
        }
        return mantissa * scale
    }

    private fun androidAttrName(id: Int): String =
        ANDROID_ATTRS[id]?.let { it } ?: ("attr_0x" + id.toString(16))

    private fun stringAt(strings: List<String>, index: Int): String =
        if (index in strings.indices) strings[index] else ""

    private fun escapeAttr(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    private fun escapeText(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun u16(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > bytes.size) return 0L
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }

    private fun i32(bytes: ByteArray, offset: Int): Int = u32(bytes, offset).toInt()

    /**
     * Common android.R.attr ids (resource-map fallback when the
     * string pool carries an empty name). Not exhaustive: unknown
     * ids render as attr_0x... rather than guessing.
     */
    private val ANDROID_ATTRS: Map<Int, String> = mapOf(
        0x01010000 to "theme", 0x01010001 to "label", 0x01010002 to "icon",
        0x01010003 to "name", 0x010100d0 to "id",
        0x0101020c to "minSdkVersion", 0x0101021b to "versionCode",
        0x0101021c to "versionName", 0x01010270 to "targetSdkVersion"
    )
}
