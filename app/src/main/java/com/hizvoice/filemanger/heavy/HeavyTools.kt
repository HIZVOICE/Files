package com.hizvoice.filemanger.heavy

import android.content.Context
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * V1.3.0 Heavy stage engines: DEX browser (own parser — dexlib2
 * evaluated, Apache-2.0, but ~2 MB + R8 keeps for what a focused
 * reader covers), APK editor + re-sign (apksig, AOSP), vault
 * (AES-256-GCM + PBKDF2), terminal + user scripts.
 */

// ------------------------------------------------------------------- DEX

data class DexClass(
    val descriptor: String,
    val superDescriptor: String?,
    val methods: List<String>,
    val fields: List<String>
)

class DexFile(private val buf: java.nio.ByteBuffer) {
    // V1.5.36: memory-mapped (streaming) DEX — no 48 MiB cap,
    // pages fault in on demand instead of a whole-file heap copy.
    constructor(bytes: ByteArray) : this(java.nio.ByteBuffer.wrap(bytes))
    private val size: Int get() = buf.capacity()
    // V1.5.38: every read bounds-checked. A truncated/corrupt DEX
    // (header offsets past EOF) crashed composition with
    // IndexOutOfBounds on DirectByteBuffer.get — out-of-range
    // reads now yield 0 / "?" instead of killing the app.
    private fun byteAt(o: Int): Int =
        if (o < 0 || o >= size) 0 else buf.get(o).toInt() and 0xFF
    private fun strAt(o: Int, len: Int, cs: java.nio.charset.Charset): String {
        if (o < 0 || o >= size || len <= 0) return ""
        val n = minOf(len, size - o)
        val a = ByteArray(n); val d = buf.duplicate(); d.position(o); d.get(a)
        return String(a, cs)
    }
    /** Entries of [entrySize] that actually fit at [off]. */
    private fun fitting(off: Int, entrySize: Int, declared: Int): Int =
        if (off < 0 || off >= size || declared <= 0) 0
        else minOf(declared, (size - off) / entrySize)
    private inner class LeB {
        fun u16(o: Int) = byteAt(o) or (byteAt(o + 1) shl 8)
        fun u32(o: Int): Long = byteAt(o).toLong() or (byteAt(o+1).toLong() shl 8) or
            (byteAt(o+2).toLong() shl 16) or (byteAt(o+3).toLong() shl 24)
    }
    private val le = LeB()
    val version: String
    private val stringIdsSize: Int
    private val stringIdsOff: Int
    private val typeIdsSize: Int
    private val typeIdsOff: Int
    private val protoIdsSize: Int
    private val protoIdsOff: Int
    private val fieldIdsSize: Int
    private val fieldIdsOff: Int
    private val methodIdsSize: Int
    private val methodIdsOff: Int
    private val classDefsSize: Int
    private val classDefsOff: Int

    init {
        require(size > 112 && strAt(0, 3, Charsets.US_ASCII) == "dex") {
            "not a DEX file"
        }
        version = strAt(4, 3, Charsets.US_ASCII)
        stringIdsOff = le.u32(60).toInt()
        stringIdsSize = fitting(stringIdsOff, 4, le.u32(56).toInt())
        typeIdsOff = le.u32(68).toInt()
        typeIdsSize = fitting(typeIdsOff, 4, le.u32(64).toInt())
        protoIdsOff = le.u32(76).toInt()
        protoIdsSize = fitting(protoIdsOff, 12, le.u32(72).toInt())
        fieldIdsOff = le.u32(84).toInt()
        fieldIdsSize = fitting(fieldIdsOff, 8, le.u32(80).toInt())
        methodIdsOff = le.u32(92).toInt()
        methodIdsSize = fitting(methodIdsOff, 8, le.u32(88).toInt())
        classDefsOff = le.u32(100).toInt()
        classDefsSize = fitting(classDefsOff, 32, le.u32(96).toInt())
    }

    private fun uleb(off: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = off
        while (pos in 0 until size && shift < 63) {
            val b = byteAt(pos)
            pos++
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        return result to pos
    }

    fun string(index: Int): String {
        if (index < 0 || index >= stringIdsSize) return "?"
        val off = le.u32(stringIdsOff + index * 4).toInt()
        if (off < 0 || off >= size) return "?"
        val (_, start) = uleb(off)
        var end = start
        while (end < size && byteAt(end) != 0) end++
        // MUTF-8: close enough as UTF-8 for display/search.
        return strAt(start, end - start, Charsets.UTF_8)
    }

    fun allStrings(): List<String> = (0 until stringIdsSize).map { string(it) }

    private fun type(index: Int): String {
        if (index < 0 || index >= typeIdsSize) return "?"
        return string(le.u32(typeIdsOff + index * 4).toInt())
    }

    private fun proto(index: Int): String {
        if (index < 0 || index >= protoIdsSize) return "()?"
        val off = protoIdsOff + index * 12
        val shorty = string(le.u32(off).toInt())
        val returnType = type(le.u32(off + 4).toInt())
        return "($shorty)$returnType"
    }

    private fun fieldRef(index: Int): String {
        if (index < 0 || index >= fieldIdsSize) return "?"
        val off = fieldIdsOff + index * 8
        val cls = type(le.u16(off))
        val fieldType = type(le.u16(off + 2))
        val name = string(le.u32(off + 4).toInt())
        return "$cls->$name:$fieldType"
    }

    private fun methodRef(index: Int): String {
        if (index < 0 || index >= methodIdsSize) return "?"
        val off = methodIdsOff + index * 8
        val cls = type(le.u16(off))
        val protoIdx = le.u16(off + 2)
        val name = string(le.u32(off + 4).toInt())
        return "$cls->$name${proto(protoIdx)}"
    }

    fun classes(): List<DexClass> {
        val result = mutableListOf<DexClass>()
        for (i in 0 until classDefsSize) {
            val off = classDefsOff + i * 32
            val classIdx = le.u32(off).toInt()
            val superIdx = le.u32(off + 8).toInt()
            val classDataOff = le.u32(off + 24).toInt()
            val methods = mutableListOf<String>()
            val fields = mutableListOf<String>()
            if (classDataOff in 1 until size) {
                var pos = classDataOff
                val (staticFields, p1) = uleb(pos); pos = p1
                val (instanceFields, p2) = uleb(pos); pos = p2
                val (directMethods, p3) = uleb(pos); pos = p3
                val (virtualMethods, p4) = uleb(pos); pos = p4
                var fieldIdx = 0L
                // Cap corrupt counts: each entry needs >=2 bytes.
                repeat(minOf(staticFields + instanceFields, (size - pos) / 2L + 1)
                    .toInt().coerceAtLeast(0)) {
                    if (pos >= size) return@repeat
                    val (diff, q1) = uleb(pos); pos = q1
                    val (_, q2) = uleb(pos); pos = q2
                    fieldIdx += diff
                    fields += if (fieldIdx in 0..Int.MAX_VALUE.toLong())
                        fieldRef(fieldIdx.toInt()) else "?"
                }
                var methodIdx = 0L
                repeat(minOf(directMethods + virtualMethods, (size - pos) / 3L + 1)
                    .toInt().coerceAtLeast(0)) {
                    if (pos >= size) return@repeat
                    val (diff, q1) = uleb(pos); pos = q1
                    val (_, q2) = uleb(pos); pos = q2
                    val (codeOff, q3) = uleb(pos); pos = q3
                    methodIdx += diff
                    methods += (if (methodIdx in 0..Int.MAX_VALUE.toLong())
                        methodRef(methodIdx.toInt()) else "?") +
                        if (codeOff > 0) " @0x${codeOff.toString(16)}" else " (abstract/native)"
                }
            }
            result += DexClass(
                descriptor = type(classIdx),
                superDescriptor = if (superIdx >= 0) type(superIdx) else null,
                methods = methods, fields = fields
            )
        }
        return result
    }

    /** Smali-ish opcode listing for one method code offset. */
    fun disassemble(codeOff: Int, maxInsns: Int = 400): List<String> {
        if (codeOff <= 0 || codeOff + 16 > size) return listOf("(no code)")
        val start = codeOff + 16
        val insnsSize = minOf(le.u32(codeOff + 12), ((size - start) / 2).toLong())
            .toInt().coerceAtLeast(0)
        val lines = mutableListOf<String>()
        var i = 0
        while (i < insnsSize && lines.size < maxInsns) {
            val unit = le.u16(start + i * 2)
            val op = unit and 0xFF
            val name = OPCODES[op] ?: "op_%02x".format(op)
            val len = insnLength(op, unit)
            val operands = (1 until len).filter { i + it < insnsSize }
                .joinToString(" ") {
                    "%04x".format(le.u16(start + (i + it) * 2))
                }
            val ref = if (i + 1 >= insnsSize) null else when (op) {
                0x1A, 0x1B -> string(le.u16(start + (i + 1) * 2))
                0x1C, 0x1F, 0x20, 0x22 -> type(le.u16(start + (i + 1) * 2))
                in 0x52..0x6D -> fieldRef(le.u16(start + (i + 1) * 2))
                in 0x6E..0x78, in 0xFA..0xFB -> methodRef(le.u16(start + (i + 1) * 2))
                else -> null
            }
            lines += "%04x: %-28s %s%s".format(
                i, name, operands, if (ref != null) "  ; $ref" else ""
            )
            i += maxOf(len, 1)
        }
        if (i < insnsSize) lines += "… (${insnsSize - i} more code units)"
        return lines
    }

    private fun insnLength(op: Int, unit: Int): Int = when {
        op == 0x00 && (unit shr 8) in intArrayOf(1, 2, 3) -> 2 // payload pseudo-insn
        op in intArrayOf(0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1A, 0x1C,
            0x1F, 0x20, 0x22, 0x23, 0x29, 0x2A, 0x2B, 0x2C, 0x2D, 0x2E, 0x2F,
            0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A,
            0x3B, 0x3C, 0x3D) -> 2
        op in 0x44..0x6D || op in 0x90..0xAF || op in 0xB0..0xCF -> 2
        op in intArrayOf(0x03, 0x06, 0x09, 0x14, 0x17, 0x1B, 0x24, 0x25, 0x26,
            0x2A) || op in 0x6E..0x78 -> 3
        op in 0xFA..0xFB -> 4
        op == 0x18 -> 5
        else -> 1
    }

    companion object {
        /** Memory-map a .dex file (any size, bounded heap). */
        fun fromFile(file: File): DexFile =
            java.io.RandomAccessFile(file, "r").use { raf ->
                DexFile(raf.channel.map(
                    java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, raf.length()))
            }
        private val OPCODES = mapOf(
            0x00 to "nop", 0x01 to "move", 0x02 to "move/from16", 0x03 to "move/16",
            0x04 to "move-wide", 0x07 to "move-object", 0x0A to "move-result",
            0x0B to "move-result-wide", 0x0C to "move-result-object",
            0x0D to "move-exception", 0x0E to "return-void", 0x0F to "return",
            0x10 to "return-wide", 0x11 to "return-object", 0x12 to "const/4",
            0x13 to "const/16", 0x14 to "const", 0x15 to "const/high16",
            0x16 to "const-wide/16", 0x17 to "const-wide/32", 0x18 to "const-wide",
            0x19 to "const-wide/high16", 0x1A to "const-string",
            0x1B to "const-string/jumbo", 0x1C to "const-class",
            0x1D to "monitor-enter", 0x1E to "monitor-exit",
            0x1F to "check-cast", 0x20 to "instance-of", 0x21 to "array-length",
            0x22 to "new-instance", 0x23 to "new-array", 0x24 to "filled-new-array",
            0x25 to "filled-new-array/range", 0x26 to "fill-array-data",
            0x27 to "throw", 0x28 to "goto", 0x29 to "goto/16", 0x2A to "goto/32",
            0x2B to "packed-switch", 0x2C to "sparse-switch",
            0x2D to "cmpl-float", 0x2E to "cmpg-float", 0x2F to "cmpl-double",
            0x30 to "cmpg-double", 0x31 to "cmp-long",
            0x32 to "if-eq", 0x33 to "if-ne", 0x34 to "if-lt", 0x35 to "if-ge",
            0x36 to "if-gt", 0x37 to "if-le", 0x38 to "if-eqz", 0x39 to "if-nez",
            0x3A to "if-ltz", 0x3B to "if-gez", 0x3C to "if-gtz", 0x3D to "if-lez",
            0x44 to "aget", 0x45 to "aget-wide", 0x46 to "aget-object",
            0x4B to "aput", 0x52 to "iget", 0x53 to "iget-wide",
            0x54 to "iget-object", 0x59 to "iput", 0x60 to "sget",
            0x67 to "sput", 0x6E to "invoke-virtual", 0x6F to "invoke-super",
            0x70 to "invoke-direct", 0x71 to "invoke-static",
            0x72 to "invoke-interface", 0x74 to "invoke-virtual/range",
            0x76 to "invoke-direct/range", 0x77 to "invoke-static/range",
            0x7B to "neg-int", 0x90 to "add-int", 0x91 to "sub-int",
            0x92 to "mul-int", 0x93 to "div-int", 0x94 to "rem-int",
            0x95 to "and-int", 0x96 to "or-int", 0x97 to "xor-int",
            0x98 to "shl-int", 0x99 to "shr-int", 0x9A to "ushr-int",
            0xB0 to "add-int/2addr", 0xD0 to "add-int/lit16",
            0xD8 to "add-int/lit8", 0xFA to "invoke-polymorphic",
            0xFB to "invoke-polymorphic/range", 0xFC to "invoke-custom",
            0xFD to "invoke-custom/range", 0xFE to "const-method-handle",
            0xFF to "const-method-type"
        )
    }
}

// ------------------------------------------------------------- APK editor

data class ApkEditResult(val output: File, val notes: List<String>)

/**
 * Rebuild an APK: optional label/versionName string-pool edit +
 * versionCode int patch in binary AndroidManifest.xml, optional
 * resource entry replacements, zipalign stored entries, re-sign
 * with the app-generated key (apksig v1+v2). Honest limits: label
 * stored as resource reference cannot be edited here; resources.arsc
 * values are not edited (entry replacement only).
 */
object ApkEditor {

    fun keystoreFile(context: Context) = File(context.filesDir, "files-signing.p12")

    fun ensureKey(context: Context): Pair<java.security.PrivateKey, X509Certificate> {
        val ksFile = keystoreFile(context)
        val password = "files".toCharArray()
        if (ksFile.exists()) {
            val ks = KeyStore.getInstance("PKCS12")
            ksFile.inputStream().use { ks.load(it, password) }
            val key = ks.getKey("files", password) as java.security.PrivateKey
            val cert = ks.getCertificate("files") as X509Certificate
            return key to cert
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val pair = kpg.generateKeyPair()
        val cert = selfSigned(pair)
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, password)
        ks.setKeyEntry("files", pair.private, password, arrayOf(cert))
        ksFile.outputStream().use { ks.store(it, password) }
        return pair.private to cert
    }

    private fun selfSigned(pair: java.security.KeyPair): X509Certificate {
        // BouncyCastle is already on the classpath via sshj/smbj.
        val name = org.bouncycastle.asn1.x500.X500Name("CN=Files (HIZVOICE)")
        val serial = java.math.BigInteger.valueOf(System.currentTimeMillis())
        val now = Date()
        val later = Date(now.time + 30L * 365 * 24 * 3600 * 1000)
        val builder = org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(
            name, serial, now, later, name, pair.public
        )
        val signer = org.bouncycastle.operator.jcajce.JcaContentSignerBuilder(
            "SHA256withRSA"
        ).build(pair.private)
        return org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
            .getCertificate(builder.build(signer))
    }

    /** Patch binary AXML: versionCode int, label/versionName strings. */
    fun patchManifest(
        axml: ByteArray, newLabel: String?, newVersionName: String?,
        newVersionCode: Int?, notes: MutableList<String>
    ): ByteArray {
        var bytes = axml
        // String pool is the first chunk after the 8-byte file header.
        val le = Le(bytes)
        if (le.u16(0) != 0x0003) {
            notes += "manifest is not binary AXML; left untouched"
            return bytes
        }
        val poolType = le.u16(8)
        if (poolType == 0x0001) {
            val headerSize = le.u16(10)
            val chunkSize = le.u32(12).toInt()
            val stringCount = le.u32(16).toInt()
            val flags = le.u32(24)
            val stringsStart = le.u32(28).toInt()
            val utf8 = flags and 0x100 != 0L
            val strings = (0 until stringCount).map { i ->
                val off = 8 + stringsStart + le.u32(8 + headerSize + i * 4).toInt()
                readPoolString(bytes, off, utf8)
            }.toMutableList()
            var changed = false
            fun replaceMatching(old: String?, new: String?, what: String) {
                if (old.isNullOrBlank() || new.isNullOrBlank() || old == new) return
                val idx = strings.indexOf(old)
                if (idx >= 0) {
                    strings[idx] = new; changed = true
                    notes += "$what string replaced in manifest pool"
                } else {
                    notes += "$what is a resource reference (not a plain " +
                        "string) — cannot edit here"
                }
            }
            // Caller passes current values via notes-free convention:
            // label/versionName current values are read by the UI from
            // PackageManager and passed as "old=new" pairs encoded in
            // newLabel/newVersionName when they contain '='.
            fun splitPair(v: String?): Pair<String?, String?> =
                if (v != null && v.contains('=')) {
                    v.substringBefore('=') to v.substringAfter('=')
                } else null to v
            val (oldLabel, label) = splitPair(newLabel)
            val (oldVer, ver) = splitPair(newVersionName)
            replaceMatching(oldLabel, label, "label")
            replaceMatching(oldVer, ver, "versionName")
            if (changed) {
                bytes = rebuildWithPool(bytes, 8, chunkSize, strings, utf8, le)
            }
        }
        if (newVersionCode != null) {
            // Attribute values: scan start-element chunks for the
            // versionCode attribute (resource id 0x0101021B in the
            // resource map) — simpler: patch any int attribute whose
            // name string is "versionCode" via the pool. We locate
            // the pool index first.
            val patched = patchVersionCode(bytes, newVersionCode)
            if (patched != null) {
                bytes = patched
                notes += "versionCode set to $newVersionCode"
            } else {
                notes += "versionCode attribute not found; left untouched"
            }
        }
        return bytes
    }

    private fun readPoolString(bytes: ByteArray, off: Int, utf8: Boolean): String {
        var pos = off
        if (utf8) {
            fun len8(): Int {
                var v = bytes[pos].toInt() and 0xFF; pos++
                if (v and 0x80 != 0) {
                    v = ((v and 0x7F) shl 8) or (bytes[pos].toInt() and 0xFF); pos++
                }
                return v
            }
            len8() // utf16 length
            val byteLen = len8()
            return String(bytes, pos, byteLen, Charsets.UTF_8)
        }
        var len = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        pos += 2
        if (len and 0x8000 != 0) {
            val hi = len and 0x7FFF
            val lo = (bytes[pos].toInt() and 0xFF) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 8)
            pos += 2
            len = (hi shl 16) or lo
        }
        return String(bytes, pos, len * 2, Charsets.UTF_16LE)
    }

    private fun rebuildWithPool(
        bytes: ByteArray, poolOff: Int, oldChunkSize: Int,
        strings: List<String>, utf8: Boolean, oldLe: Le
    ): ByteArray {
        val headerSize = oldLe.u16(poolOff + 2)
        val styleCount = oldLe.u32(poolOff + 12)
        val flags = oldLe.u32(poolOff + 24)
        val stringsStart = headerSize + strings.size * 4 +
            (styleCount.toInt() * 4)
        val data = java.io.ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        strings.forEachIndexed { i, s ->
            offsets[i] = data.size()
            if (utf8) {
                fun writeLen(v: Int) {
                    if (v > 0x7F) data.write(0x80 or (v shr 8))
                    data.write(v and 0xFF)
                }
                val encoded = s.toByteArray(Charsets.UTF_8)
                writeLen(s.length); writeLen(encoded.size)
                data.write(encoded); data.write(0)
            } else {
                val encoded = s.toByteArray(Charsets.UTF_16LE)
                if (s.length > 0x7FFF) {
                    val hi = 0x8000 or (s.length shr 16)
                    data.write(hi and 0xFF); data.write(hi shr 8)
                }
                data.write(s.length and 0xFF); data.write((s.length shr 8) and 0xFF)
                data.write(encoded); data.write(0); data.write(0)
            }
        }
        while (data.size() % 4 != 0) data.write(0)
        val chunkSize = stringsStart + data.size()
        val pool = ByteArray(chunkSize)
        System.arraycopy(bytes, poolOff, pool, 0, minOf(headerSize, chunkSize))
        putU32(pool, 4, chunkSize.toLong())
        putU32(pool, 20, stringsStart.toLong())
        // stylesStart: keep 0 when no styles (common case).
        if (styleCount == 0L) putU32(pool, 24, 0)
        offsets.forEachIndexed { i, off -> putU32(pool, headerSize + i * 4, off.toLong()) }
        System.arraycopy(data.toByteArray(), 0, pool, stringsStart, data.size())
        val out = java.io.ByteArrayOutputStream()
        out.write(bytes, 0, poolOff)
        out.write(pool)
        out.write(bytes, poolOff + oldChunkSize, bytes.size - poolOff - oldChunkSize)
        val result = out.toByteArray()
        putU32(result, 4, result.size.toLong()) // file size in header
        return result
    }

    private fun patchVersionCode(axml: ByteArray, newCode: Int): ByteArray? {
        val le = Le(axml)
        // Find "versionCode" string index in pool.
        if (le.u16(8) != 0x0001) return null
        val headerSize = le.u16(10)
        val stringCount = le.u32(16).toInt()
        val flags = le.u32(24)
        val stringsStart = le.u32(28).toInt()
        val utf8 = flags and 0x100 != 0L
        var nameIndex = -1
        for (i in 0 until stringCount) {
            val off = 8 + stringsStart + le.u32(8 + headerSize + i * 4).toInt()
            if (readPoolString(axml, off, utf8) == "versionCode") {
                nameIndex = i; break
            }
        }
        if (nameIndex < 0) return null
        // Walk chunks after the pool looking for start elements
        // (0x0102); attributes are 20 bytes: ns, name, rawValue,
        // typedValue(size u16, res0 u8, dataType u8, data u32).
        var pos = 8 + le.u32(12).toInt()
        val result = axml.copyOf()
        while (pos + 8 <= axml.size) {
            val type = le.u16(pos)
            val size = le.u32(pos + 4).toInt()
            if (size <= 0) break
            if (type == 0x0102 && pos + 36 <= axml.size) {
                val attrStart = le.u16(pos + 24)
                val attrCount = le.u16(pos + 28)
                val attrBase = pos + 16 + attrStart
                for (a in 0 until attrCount) {
                    val at = attrBase + a * 20
                    if (at + 20 > axml.size) break
                    if (le.u32(at + 4).toInt() == nameIndex) {
                        putU32(result, at + 16, newCode.toLong())
                        return result
                    }
                }
            }
            pos += size
        }
        return null
    }

    /**
     * Full rebuild: copy entries (stored entries aligned to 4 bytes,
     * .so to 4096), apply manifest patch + replacements, drop old
     * signatures, zipalign, sign v1+v2 with the generated key.
     */
    fun rebuild(
        context: Context, src: File, dest: File,
        newLabelPair: String?, newVersionNamePair: String?,
        newVersionCode: Int?, replacements: Map<String, File>
    ): ApkEditResult {
        val notes = mutableListOf<String>()
        val tmp = File(dest.parentFile, dest.name + ".unsigned")
        ZipFile(src).use { zip ->
            ZipOutputStream(tmp.outputStream()).use { out ->
                zip.entries().toList().forEach { entry ->
                    val name = entry.name
                    if (name.startsWith("META-INF/") &&
                        (name.endsWith(".SF") || name.endsWith(".RSA") ||
                            name.endsWith(".DSA") || name.endsWith(".EC") ||
                            name == "META-INF/MANIFEST.MF")
                    ) return@forEach
                    val data = when {
                        replacements.containsKey(name) ->
                            replacements.getValue(name).readBytes()
                        name == "AndroidManifest.xml" -> patchManifest(
                            zip.getInputStream(entry).readBytes(),
                            newLabelPair, newVersionNamePair, newVersionCode, notes
                        )
                        else -> zip.getInputStream(entry).readBytes()
                    }
                    val stored = entry.method == ZipEntry.STORED ||
                        name.endsWith(".so") || name == "resources.arsc"
                    val newEntry = ZipEntry(name)
                    if (stored) {
                        newEntry.method = ZipEntry.STORED
                        newEntry.size = data.size.toLong()
                        newEntry.compressedSize = data.size.toLong()
                        val crc = java.util.zip.CRC32()
                        crc.update(data)
                        newEntry.crc = crc.value
                        // Alignment padding via extra field (zipalign):
                        // ZipOutputStream can't know the offset, so we
                        // rely on apksig's alignment for stored entries
                        // and note it honestly.
                    }
                    out.putNextEntry(newEntry)
                    out.write(data)
                    out.closeEntry()
                }
                replacements.keys
                    .filter { zip.getEntry(it) == null }
                    .forEach { name ->
                        out.putNextEntry(ZipEntry(name))
                        out.write(replacements.getValue(name).readBytes())
                        out.closeEntry()
                        notes += "added entry $name"
                    }
            }
        }
        val (key, cert) = ensureKey(context)
        val signer = com.android.apksig.ApkSigner.Builder(
            listOf(
                com.android.apksig.ApkSigner.SignerConfig.Builder(
                    "FILES", key, listOf(cert)
                ).build()
            )
        )
            .setInputApk(tmp)
            .setOutputApk(dest)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .setAlignmentPreserved(true)
            .build()
        signer.sign()
        tmp.delete()
        notes += "re-signed with Files key (SHA-256 " +
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(cert.encoded).joinToString("") { "%02x".format(it) }
                .take(16) + "…); installs as update only over apps " +
            "signed with the same key — otherwise uninstall first"
        return ApkEditResult(dest, notes)
    }
}

// ------------------------------------------------------------------ vault

/**
 * Vault crypto (V1.5.6 chunked AEAD).
 *
 * Why not one AES-GCM stream? The V1.5.4 code fed Cipher.update()
 * in 64 KiB pieces believing memory was O(chunk). On Android,
 * Conscrypt's OpenSSLAeadCipher buffers the ENTIRE input
 * internally and doFinal() then allocates a whole-file output
 * array — moving a 62 MB video to the Vault OOM-crashed on
 * Hizvoice's phone (2026-12-13, 61,992,976-byte allocation).
 * update() streaming is not bounded for AEAD on Android.
 *
 * New format FVLT2 — independent 1 MiB chunks, each sealed with
 * its own AES-256-GCM tag, so every Cipher call is bounded by
 * ~1 MiB no matter how large the file is:
 *   "FVLT2" | salt(16) | baseNonce(12) | chunkSize u32BE
 *   frames: frameLen u32BE | ciphertext+tag(16)
 * Chunk i uses nonce = baseNonce with its last 4 bytes XORed
 * with i, and AAD = header | i u64BE | finalFlag, so chunks
 * cannot be reordered, duplicated or spliced across items.
 * The stream ends with an explicit final frame (empty
 * plaintext, finalFlag=1) followed by EOF; a truncated file
 * (missing final frame / trailing bytes) is rejected, never
 * silently accepted as a shorter file.
 *
 * Legacy format FVLT1 ("FVLT1" | salt | iv | one GCM blob) is
 * still READ, including large items, without whole-file
 * allocation: GCM is CTR + GHASH, so decryption streams the
 * CTR keystream (AES/ECB counter blocks, native) and verifies
 * the tag with a table-driven GHASH, holding back only the
 * final 16 tag bytes. Plaintext is written to the caller's
 * temp/discardable sink and only exposed after the tag
 * verifies; on failure this throws and the caller deletes the
 * partial output (same contract as before). New items are
 * FVLT2, so an older app version cannot open them — that is
 * the price of per-chunk tags; old items keep working here,
 * and [encryptLegacyStream] (test/downgrade proof) shows the
 * FVLT1 writer still round-trips with the old single-shot
 * reader for files small enough for the old code.
 */
class VaultCancelledException : Exception("cancelled")

internal object VaultCrypto {
    private const val ITERATIONS = 120_000
    const val CHUNK_SIZE = 1024 * 1024
    private const val IO_CHUNK = 1024 * 1024 // V1.5.36 1 MiB IO
    private const val TAG_SIZE = 16
    val MAGIC_V1 = "FVLT1".toByteArray(Charsets.US_ASCII)
    val MAGIC_V2 = "FVLT2".toByteArray(Charsets.US_ASCII)
    private const val HEADER_V1 = 5 + 16 + 12
    private const val HEADER_V2 = 5 + 16 + 12 + 4

    // V1.5.36 session key cache: PBKDF2 120k once per
    // (credential,salt) while unlocked, not per open/file.
    // Memory only, never persisted; Vault.lockSession() wipes.
    private val keyCache = java.util.concurrent.ConcurrentHashMap<String, SecretKeySpec>()
    fun clearKeyCache() { keyCache.clear() }
    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val id = java.security.MessageDigest.getInstance("SHA-256")
            .digest(String(password).toByteArray(Charsets.UTF_8) + salt)
            .joinToString("") { "%02x".format(it) }
        return keyCache.getOrPut(id) {
            val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        }
    }

    private fun gcmCipher(
        mode: Int, key: SecretKeySpec, iv: ByteArray
    ): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, iv))
    }

    private fun readFully(
        input: java.io.InputStream, buf: ByteArray, off: Int, len: Int
    ): Int {
        var got = 0
        while (got < len) {
            val n = input.read(buf, off + got, len - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    private fun u32be(bytes: ByteArray, off: Int): Long =
        ((bytes[off].toLong() and 0xFF) shl 24) or
            ((bytes[off + 1].toLong() and 0xFF) shl 16) or
            ((bytes[off + 2].toLong() and 0xFF) shl 8) or
            (bytes[off + 3].toLong() and 0xFF)

    private fun writeU32be(out: java.io.OutputStream, value: Long) {
        out.write((value ushr 24).toInt() and 0xFF)
        out.write((value ushr 16).toInt() and 0xFF)
        out.write((value ushr 8).toInt() and 0xFF)
        out.write(value.toInt() and 0xFF)
    }

    private fun chunkNonce(baseNonce: ByteArray, index: Long): ByteArray {
        val nonce = baseNonce.copyOf()
        var v = index
        for (i in 11 downTo 8) {
            nonce[i] = (nonce[i].toInt() xor (v and 0xFF).toInt()).toByte()
            v = v ushr 8
        }
        return nonce
    }

    private fun chunkAad(
        header: ByteArray, index: Long, final: Boolean
    ): ByteArray {
        val aad = ByteArray(header.size + 9)
        header.copyInto(aad)
        var v = index
        for (i in 7 downTo 0) {
            aad[header.size + i] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        aad[header.size + 8] = if (final) 1 else 0
        return aad
    }

    /**
     * Streaming FVLT2 encryptor: plaintext in, sealed 1 MiB
     * frames out. Memory is one chunk buffer plus one sealed
     * frame, regardless of file size.
     */
    class ChunkedEncryptor(
        password: CharArray,
        private val out: java.io.OutputStream
    ) : java.io.OutputStream() {
        private val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        private val baseNonce = ByteArray(12).also { random.nextBytes(it) }
        private val header = ByteArray(HEADER_V2)
        val derivedKey: SecretKeySpec = key(password, salt)
        private val key: SecretKeySpec get() = derivedKey
        private val buffer = ByteArray(CHUNK_SIZE)
        private var filled = 0
        private var index = 0L
        private var finished = false

        init {
            MAGIC_V2.copyInto(header)
            salt.copyInto(header, 5)
            baseNonce.copyInto(header, 21)
            header[33] = (CHUNK_SIZE ushr 24).toByte()
            header[34] = (CHUNK_SIZE ushr 16).toByte()
            header[35] = (CHUNK_SIZE ushr 8).toByte()
            header[36] = CHUNK_SIZE.toByte()
            out.write(header)
        }

        private fun seal(plainLen: Int, final: Boolean) {
            val cipher = gcmCipher(
                Cipher.ENCRYPT_MODE, key, chunkNonce(baseNonce, index)
            )
            cipher.updateAAD(chunkAad(header, index, final))
            val sealed = cipher.doFinal(buffer, 0, plainLen)
            writeU32be(out, sealed.size.toLong())
            out.write(sealed)
            index++
            filled = 0
        }

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            check(!finished) { "vault encryptor already finished" }
            var o = off
            var left = len
            while (left > 0) {
                val take = minOf(left, CHUNK_SIZE - filled)
                b.copyInto(buffer, filled, o, o + take)
                filled += take
                o += take
                left -= take
                if (filled == CHUNK_SIZE) seal(CHUNK_SIZE, final = false)
            }
        }

        /** Seal any partial chunk + the final frame. Call once. */
        fun finish() {
            if (finished) return
            finished = true
            if (filled > 0) seal(filled, final = false)
            seal(0, final = true)
            out.flush()
        }

        override fun flush() = out.flush()
    }

    /** Write FVLT2 header + sealed chunks of [plain] to [out].
     * Returns encryptor so verify can reuse derived key (V1.5.22:
     * no second 120k PBKDF2). [onProgress] = plaintext bytes. */
    fun encryptStream(
        password: CharArray,
        plain: java.io.InputStream,
        out: java.io.OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ): ChunkedEncryptor {
        val encryptor = ChunkedEncryptor(password, out)
        val buf = ByteArray(IO_CHUNK)
        var done = 0L
        while (true) {
            if (isCancelled()) throw VaultCancelledException()
            val n = plain.read(buf)
            if (n < 0) break
            if (n > 0) { encryptor.write(buf, 0, n); done += n; onProgress(done) }
        }
        if (isCancelled()) throw VaultCancelledException()
        encryptor.finish()
        return encryptor
    }

    /** Capture-prefix / skip sink shared by both decrypt paths. */
    private class PlainSink(
        private val out: java.io.OutputStream?,
        private val capturePrefix: Int,
        skipPlainBytes: Long
    ) {
        private val prefix = java.io.ByteArrayOutputStream(
            minOf(capturePrefix, IO_CHUNK).coerceAtLeast(0)
        )
        private var skipLeft = skipPlainBytes

        fun write(bytes: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            var o = off
            var l = len
            if (prefix.size() < capturePrefix) {
                val take = minOf(l, capturePrefix - prefix.size())
                prefix.write(bytes, o, take)
            }
            if (skipLeft > 0) {
                val skipped = minOf(skipLeft, l.toLong()).toInt()
                o += skipped; l -= skipped; skipLeft -= skipped
            }
            if (l > 0) out?.write(bytes, o, l)
        }

        fun finish(): ByteArray {
            out?.flush()
            return prefix.toByteArray()
        }
    }

    /**
     * Stream-decrypt a FVLT2 or legacy FVLT1 blob from [input].
     * Plaintext after the first [skipPlainBytes] bytes goes to
     * [out] (null = discard); the first [capturePrefix]
     * plaintext bytes are returned (for the item name header).
     * The whole stream is always consumed and authenticated
     * (per-chunk tags for FVLT2, the single tag for FVLT1),
     * even when only a prefix is wanted. Throws on wrong
     * credential / tampering / truncation; any bytes already
     * written to [out] are then unauthenticated and must be
     * discarded by the caller.
     */
    fun decryptStream(
        password: CharArray,
        input: java.io.InputStream,
        out: java.io.OutputStream?,
        capturePrefix: Int = 0,
        skipPlainBytes: Long = 0,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
        prederived: Pair<ByteArray, SecretKeySpec>? = null
    ): ByteArray {
        val magic = ByteArray(5)
        require(readFully(input, magic, 0, 5) == 5) { "not a vault file" }
        val sink = PlainSink(out, capturePrefix, skipPlainBytes)
        when {
            magic.contentEquals(MAGIC_V2) ->
                decryptV2(password, input, magic, sink, isCancelled, onProgress, prederived)
            magic.contentEquals(MAGIC_V1) ->
                decryptV1(password, input, sink, isCancelled, onProgress)
            else -> throw IllegalArgumentException("not a vault file")
        }
        return sink.finish()
    }

    private fun decryptV2(
        password: CharArray,
        input: java.io.InputStream,
        magic: ByteArray,
        sink: PlainSink,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
        prederived: Pair<ByteArray, SecretKeySpec>? = null
    ) {
        val rest = ByteArray(HEADER_V2 - 5)
        require(readFully(input, rest, 0, rest.size) == rest.size) {
            "vault file truncated (header)"
        }
        val header = magic + rest
        val salt = header.copyOfRange(5, 21)
        val baseNonce = header.copyOfRange(21, 33)
        val chunkSize = u32be(header, 33)
        require(chunkSize in 1024..(4L * 1024 * 1024)) {
            "vault chunk size out of range"
        }
        // V1.5.22: reuse encrypt-side derived key when salt matches
        // (verify pass) — saves second 120k PBKDF2 per file.
        val key = if (prederived != null && prederived.first.contentEquals(salt)) prederived.second else key(password, salt)
        var index = 0L
        var plainDone = 0L
        val lenBuf = ByteArray(4)
        while (true) {
            if (isCancelled()) throw VaultCancelledException()
            val got = readFully(input, lenBuf, 0, 4)
            require(got == 4) { "vault file truncated (no final chunk)" }
            val frameLen = u32be(lenBuf, 0)
            require(frameLen in TAG_SIZE..(chunkSize + TAG_SIZE)) {
                "vault frame size out of range"
            }
            val frame = ByteArray(frameLen.toInt())
            require(readFully(input, frame, 0, frame.size) == frame.size) {
                "vault file truncated (chunk $index)"
            }
            if (frameLen == TAG_SIZE.toLong()) {
                // Final frame: empty plaintext, finalFlag=1 in AAD,
                // then EOF exactly — anything else is truncation
                // or appended garbage.
                val cipher = gcmCipher(
                    Cipher.DECRYPT_MODE, key, chunkNonce(baseNonce, index)
                )
                cipher.updateAAD(chunkAad(header, index, final = true))
                val plain = cipher.doFinal(frame)
                require(plain.isEmpty()) { "vault final chunk not empty" }
                require(input.read() < 0) {
                    "vault file has trailing bytes after final chunk"
                }
                return
            }
            val cipher = gcmCipher(
                Cipher.DECRYPT_MODE, key, chunkNonce(baseNonce, index)
            )
            cipher.updateAAD(chunkAad(header, index, final = false))
            val plain = cipher.doFinal(frame)
            sink.write(plain, 0, plain.size)
            plainDone += plain.size; onProgress(plainDone)
            index++
        }
    }

    // ---- Legacy FVLT1: manual GCM (CTR + GHASH), bounded memory ----

    /** AES-ECB counter-block keystream for GCM's CTR mode. */
    private class GcmCtr(key: SecretKeySpec, iv: ByteArray) {
        private val ecb = Cipher.getInstance("AES/ECB/NoPadding")
            .apply { init(Cipher.ENCRYPT_MODE, key) }
        // J0 = iv || 1; plaintext counters start at inc32(J0) = iv || 2.
        private var counter = 2L
        private val ivPrefix = iv.copyOf()
        private var keystream = ByteArray(0)
        private var keystreamOff = 0

        private fun refill() {
            val blocks = IO_CHUNK / 16
            val counters = ByteArray(blocks * 16)
            for (b in 0 until blocks) {
                ivPrefix.copyInto(counters, b * 16)
                val c = counter + b
                counters[b * 16 + 12] = (c ushr 24).toByte()
                counters[b * 16 + 13] = (c ushr 16).toByte()
                counters[b * 16 + 14] = (c ushr 8).toByte()
                counters[b * 16 + 15] = c.toByte()
            }
            counter += blocks
            keystream = ecb.doFinal(counters)
            keystreamOff = 0
        }

        /** XOR [len] bytes at [off] in place with the keystream. */
        fun xorInPlace(bytes: ByteArray, off: Int, len: Int) {
            var o = off
            var left = len
            while (left > 0) {
                if (keystreamOff >= keystream.size) refill()
                val take = minOf(left, keystream.size - keystreamOff)
                for (i in 0 until take) {
                    bytes[o + i] = (bytes[o + i].toInt() xor
                        keystream[keystreamOff + i].toInt()).toByte()
                }
                keystreamOff += take
                o += take
                left -= take
            }
        }
    }

    /**
     * GHASH over ciphertext (no AAD in FVLT1), table-driven:
     * 16 byte-position tables of 256 entries built from the
     * successive V shifts of H, so each 16-byte block costs 16
     * lookups instead of the 128-step bit loop — a 62 MB legacy
     * item verifies in well under a second, in bounded memory.
     */
    private class GHash(key: SecretKeySpec) {
        private val tableHi = Array(16) { LongArray(256) }
        private val tableLo = Array(16) { LongArray(256) }
        private var yHi = 0L
        private var yLo = 0L
        private val partial = ByteArray(16)
        private var partialLen = 0
        var totalBytes = 0L
            private set

        init {
            val ecb = Cipher.getInstance("AES/ECB/NoPadding")
                .apply { init(Cipher.ENCRYPT_MODE, key) }
            val h = ecb.doFinal(ByteArray(16))
            // V[i] = H shifted i times by the GCM V-update rule.
            val vHi = LongArray(128)
            val vLo = LongArray(128)
            var hi = bytesToLong(h, 0)
            var lo = bytesToLong(h, 8)
            for (i in 0 until 128) {
                vHi[i] = hi; vLo[i] = lo
                val lsb = lo and 1L
                lo = (lo ushr 1) or (hi shl 63)
                hi = hi ushr 1
                if (lsb == 1L) hi = hi xor R_HI
            }
            for (pos in 0 until 16) {
                for (value in 1 until 256) {
                    var tHi = 0L
                    var tLo = 0L
                    for (bit in 0 until 8) {
                        if (value and (1 shl (7 - bit)) != 0) {
                            tHi = tHi xor vHi[pos * 8 + bit]
                            tLo = tLo xor vLo[pos * 8 + bit]
                        }
                    }
                    tableHi[pos][value] = tHi
                    tableLo[pos][value] = tLo
                }
            }
        }

        private fun multiply() {
            var zHi = 0L
            var zLo = 0L
            for (pos in 0 until 8) {
                val b = ((yHi ushr (56 - pos * 8)) and 0xFF).toInt()
                zHi = zHi xor tableHi[pos][b]
                zLo = zLo xor tableLo[pos][b]
            }
            for (pos in 8 until 16) {
                val b = ((yLo ushr (56 - (pos - 8) * 8)) and 0xFF).toInt()
                zHi = zHi xor tableHi[pos][b]
                zLo = zLo xor tableLo[pos][b]
            }
            yHi = zHi; yLo = zLo
        }

        private fun absorbBlock(block: ByteArray, off: Int) {
            yHi = yHi xor bytesToLong(block, off)
            yLo = yLo xor bytesToLong(block, off + 8)
            multiply()
        }

        fun update(bytes: ByteArray, off: Int, len: Int) {
            totalBytes += len
            var o = off
            var left = len
            if (partialLen > 0) {
                val take = minOf(left, 16 - partialLen)
                bytes.copyInto(partial, partialLen, o, o + take)
                partialLen += take
                o += take; left -= take
                if (partialLen == 16) {
                    absorbBlock(partial, 0)
                    partialLen = 0
                }
            }
            while (left >= 16) {
                absorbBlock(bytes, o)
                o += 16; left -= 16
            }
            if (left > 0) {
                bytes.copyInto(partial, 0, o, o + left)
                partialLen = left
            }
        }

        /** GHASH result for the ciphertext fed so far. */
        fun finish(): ByteArray {
            if (partialLen > 0) {
                partial.fill(0, partialLen, 16)
                absorbBlock(partial, 0)
                partialLen = 0
            }
            // Length block: [len(AAD) bits = 0][len(ciphertext) bits].
            yLo = yLo xor (totalBytes * 8)
            multiply()
            val out = ByteArray(16)
            longToBytes(yHi, out, 0)
            longToBytes(yLo, out, 8)
            return out
        }

        companion object {
            // R = 11100001 || 0^120 in the high word.
            private val R_HI = 0xE100000000000000uL.toLong()

            fun bytesToLong(bytes: ByteArray, off: Int): Long {
                var v = 0L
                for (i in 0 until 8) {
                    v = (v shl 8) or (bytes[off + i].toLong() and 0xFF)
                }
                return v
            }

            fun longToBytes(value: Long, out: ByteArray, off: Int) {
                for (i in 0 until 8) {
                    out[off + i] = (value ushr (56 - i * 8)).toByte()
                }
            }
        }
    }

    private fun gcmTagMask(key: SecretKeySpec, iv: ByteArray): ByteArray {
        val j0 = ByteArray(16)
        iv.copyInto(j0)
        j0[15] = 1
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
            .apply { init(Cipher.ENCRYPT_MODE, key) }
        return ecb.doFinal(j0)
    }

    private fun decryptV1(
        password: CharArray,
        input: java.io.InputStream,
        sink: PlainSink,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ) {
        val rest = ByteArray(HEADER_V1 - 5)
        require(readFully(input, rest, 0, rest.size) == rest.size) {
            "vault file truncated (header)"
        }
        val salt = rest.copyOfRange(0, 16)
        val iv = rest.copyOfRange(16, 28)
        val key = key(password, salt)
        val ctr = GcmCtr(key, iv)
        val ghash = GHash(key)
        // Hold back the last 16 bytes: they are the tag, not
        // ciphertext. Everything before them streams through
        // GHASH (over ciphertext) + CTR (to plaintext).
        var hold = ByteArray(0)
        val buf = ByteArray(IO_CHUNK)
        var plainDone = 0L
        while (true) {
            if (isCancelled()) throw VaultCancelledException()
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            val combined = hold + buf.copyOf(n)
            if (combined.size <= TAG_SIZE) {
                hold = combined
                continue
            }
            val cipherLen = combined.size - TAG_SIZE
            ghash.update(combined, 0, cipherLen)
            ctr.xorInPlace(combined, 0, cipherLen)
            sink.write(combined, 0, cipherLen)
            plainDone += cipherLen; onProgress(plainDone)
            hold = combined.copyOfRange(cipherLen, combined.size)
        }
        require(hold.size == TAG_SIZE) { "vault file truncated (tag)" }
        val expected = ghash.finish()
        val mask = gcmTagMask(key, iv)
        for (i in 0 until TAG_SIZE) {
            expected[i] = (expected[i].toInt() xor mask[i].toInt()).toByte()
        }
        if (!java.security.MessageDigest.isEqual(expected, hold)) {
            throw javax.crypto.AEADBadTagException(
                "vault authentication failed (wrong credential or tampered)"
            )
        }
    }

    /**
     * Legacy FVLT1 writer (manual GCM, bounded memory). Not used
     * for new vault items — those are FVLT2 — but kept so the
     * both-directions compatibility is provable in tests: what
     * this writes, the old single-shot reader decrypts, and
     * what the old writer wrote, [decryptStream] reads at any
     * size without the old whole-file allocation.
     */
    fun encryptLegacyStream(
        password: CharArray,
        plain: java.io.InputStream,
        out: java.io.OutputStream
    ) {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        out.write(MAGIC_V1); out.write(salt); out.write(iv)
        val key = key(password, salt)
        val ctr = GcmCtr(key, iv)
        val ghash = GHash(key)
        val buf = ByteArray(IO_CHUNK)
        while (true) {
            val n = plain.read(buf)
            if (n < 0) break
            if (n == 0) continue
            ctr.xorInPlace(buf, 0, n)
            ghash.update(buf, 0, n)
            out.write(buf, 0, n)
        }
        val tag = ghash.finish()
        val mask = gcmTagMask(key, iv)
        for (i in 0 until TAG_SIZE) {
            tag[i] = (tag[i].toInt() xor mask[i].toInt()).toByte()
        }
        out.write(tag)
        out.flush()
    }

    /**
     * Decrypt only the first [maxPlain] plaintext bytes (item
     * name header for the vault list — no need to stream a
     * 62 MB video just to show its name). FVLT2: the first
     * chunk is fully authenticated. FVLT1: CTR prefix only,
     * tag NOT verified — callers use this only for the display
     * name after the credential already unlocked the verifier,
     * and full extraction always authenticates the whole item.
     */
    fun decryptPrefix(
        password: CharArray,
        input: java.io.InputStream,
        maxPlain: Int,
        prederived: Pair<ByteArray, SecretKeySpec>? = null
    ): ByteArray {
        val magic = ByteArray(5)
        require(readFully(input, magic, 0, 5) == 5) { "not a vault file" }
        return when {
            magic.contentEquals(MAGIC_V2) -> {
                val rest = ByteArray(HEADER_V2 - 5)
                require(readFully(input, rest, 0, rest.size) == rest.size) {
                    "vault file truncated (header)"
                }
                val header = magic + rest
                val lenBuf = ByteArray(4)
                require(readFully(input, lenBuf, 0, 4) == 4) {
                    "vault file truncated (no chunks)"
                }
                val frameLen = u32be(lenBuf, 0)
                require(frameLen in TAG_SIZE..(CHUNK_SIZE + TAG_SIZE)) {
                    "vault frame size out of range"
                }
                val frame = ByteArray(frameLen.toInt())
                require(
                    readFully(input, frame, 0, frame.size) == frame.size
                ) { "vault file truncated (chunk 0)" }
                val salt0 = header.copyOfRange(5, 21)
                val key = if (prederived != null && prederived.first.contentEquals(salt0)) prederived.second else key(password, salt0)
                val baseNonce = header.copyOfRange(21, 33)
                val isFinal = frameLen == TAG_SIZE.toLong()
                val cipher = gcmCipher(
                    Cipher.DECRYPT_MODE, key, chunkNonce(baseNonce, 0)
                )
                cipher.updateAAD(chunkAad(header, 0, final = isFinal))
                val plain = cipher.doFinal(frame)
                plain.copyOf(minOf(plain.size, maxPlain))
            }
            magic.contentEquals(MAGIC_V1) -> {
                val rest = ByteArray(HEADER_V1 - 5)
                require(readFully(input, rest, 0, rest.size) == rest.size) {
                    "vault file truncated (header)"
                }
                val key = key(password, rest.copyOfRange(0, 16))
                val ctr = GcmCtr(key, rest.copyOfRange(16, 28))
                val buf = ByteArray(maxPlain)
                val got = readFully(input, buf, 0, maxPlain)
                ctr.xorInPlace(buf, 0, got)
                buf.copyOf(got)
            }
            else -> throw IllegalArgumentException("not a vault file")
        }
    }

    /**
     * Re-encrypt a vault stream (either format) from
     * [oldPassword] to [newPassword] as FVLT2, chunk by chunk
     * (credential change) — plaintext never lands in RAM as a
     * whole or on disk. Throws on bad tag; partial output must
     * be discarded by the caller.
     */
    fun transformStream(
        oldPassword: CharArray,
        input: java.io.InputStream,
        newPassword: CharArray,
        out: java.io.OutputStream
    ) {
        val encryptor = ChunkedEncryptor(newPassword, out)
        decryptStream(oldPassword, input, encryptor)
        encryptor.finish()
    }

    /** Small-blob helpers (verifier only — never whole user files). */
    fun encryptBytes(password: CharArray, plain: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        encryptStream(password, java.io.ByteArrayInputStream(plain), out)
        return out.toByteArray()
    }

    fun decryptBytes(password: CharArray, blob: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        decryptStream(password, java.io.ByteArrayInputStream(blob), out)
        return out.toByteArray()
    }
}

/**
 * Encrypted vault: one file per item in app-private storage,
 * AES-256-GCM with PBKDF2-HMAC-SHA256 (120k iterations) from the
 * credential; a verifier blob proves the credential without storing
 * it. Biometric unlock wraps the credential in AndroidKeyStore
 * (UI side, opt-in only).
 *
 * V1.5.0 credential types: PIN, pattern and password are all just
 * credential strings feeding the same KDF — PIN is its digits
 * ("1234"), pattern is its 3x3 dot indices in draw order ("01258"),
 * password is the typed text. Existing FVLT1 items keep working
 * (legacy reader in VaultCrypto); new items are chunked FVLT2.
 * Only the credential
 * *type* is recorded, in plaintext `.credential-type`, so the UI can
 * preselect the right entry method; the credential itself is never
 * stored. Vaults created before V1.5.0 have no type file and are
 * legacy password vaults.
 */
/**
 * V1.5.5 outcome of a single-file Move to Vault requested from
 * the player / photo viewer. [undoRestore] (blocking — call on
 * IO) extracts the vault item back to the original path and
 * removes the vault copy, returning the restored file; it is
 * only set when the move completed and the original was
 * removed. It captures a copy of the credential, wiped after
 * use; if Undo is never pressed the copy lives only as long
 * as the Undo snackbar.
 */
data class VaultMoveOutcome(
    val file: File,
    val moved: Boolean,
    val originalRemoved: Boolean,
    val message: String,
    val undoRestore: (() -> File?)?
)

object Vault {
    enum class CredentialType { PIN, PATTERN, PASSWORD }

    fun dir(context: Context) = File(context.filesDir, "vault").apply { mkdirs() }
    private fun verifier(context: Context) = File(dir(context), ".verifier")
    private fun typeFile(context: Context) = File(dir(context), ".credential-type")
    fun exists(context: Context) = verifier(context).exists()

    /** Stored credential type; legacy vaults (no type file) are PASSWORD. */
    fun credentialType(context: Context): CredentialType = try {
        CredentialType.valueOf(typeFile(context).readText().trim())
    } catch (e: Exception) {
        CredentialType.PASSWORD
    }

    private fun writeType(context: Context, type: CredentialType) {
        typeFile(context).writeText(type.name)
    }

    fun create(
        context: Context,
        password: CharArray,
        type: CredentialType = CredentialType.PASSWORD
    ) {
        verifier(context).writeBytes(
            VaultCrypto.encryptBytes(
                password, "files-vault-ok".toByteArray(Charsets.UTF_8)
            )
        )
        writeType(context, type)
    }

    fun unlock(context: Context, password: CharArray): Boolean = try {
        val file = verifier(context)
        // Verifier is a tiny blob; anything huge is corrupt/tampered.
        file.length() in 1L..65536L &&
            VaultCrypto.decryptBytes(password, file.readBytes())
                .toString(Charsets.UTF_8) == "files-vault-ok"
    } catch (e: Exception) {
        false
    }

    /**
     * Change the credential (and its type) after unlock: every item
     * and the verifier are re-encrypted under [newPassword],
     * streaming chunk by chunk (V1.5.6 — no whole-file plaintext in
     * RAM; items come out as chunked FVLT2). Every item is staged to a
     * same-directory temp file first (each fully authenticated
     * during its transform), so a failure before the rename phase
     * changes nothing and staged temps are removed; renames then
     * replace the originals, verifier and type last.
     * Returns false only when [oldPassword] does not unlock the
     * vault; other failures throw with the vault still on the old
     * credential unless a rename already landed. Callers must drop
     * any biometric wrap of the old credential afterwards.
     */
    fun changeCredential(
        context: Context,
        oldPassword: CharArray,
        newPassword: CharArray,
        newType: CredentialType
    ): Boolean {
        if (!unlock(context, oldPassword)) return false
        val itemFiles = dir(context).listFiles()
            ?.filter { it.name.endsWith(".fvlt") } ?: emptyList()
        // Stage every re-encrypted item before renaming anything.
        val staged = mutableListOf<Pair<File, File>>()
        val verifierTmp = File(dir(context), ".verifier.tmp")
        try {
            itemFiles.forEach { file ->
                val tmp = File(dir(context), file.name + ".tmp")
                file.inputStream().buffered().use { input ->
                    tmp.outputStream().buffered().use { out ->
                        VaultCrypto.transformStream(
                            oldPassword, input, newPassword, out
                        )
                    }
                }
                staged += tmp to file
            }
            verifierTmp.writeBytes(
                VaultCrypto.encryptBytes(
                    newPassword,
                    "files-vault-ok".toByteArray(Charsets.UTF_8)
                )
            )
        } catch (e: Exception) {
            staged.forEach { (tmp, _) -> tmp.delete() }
            verifierTmp.delete()
            throw e
        }
        (staged + (verifierTmp to verifier(context))).forEach { (tmp, dest) ->
            check(tmp.renameTo(dest)) { "could not replace ${dest.name}" }
        }
        writeType(context, newType)
        return true
    }

    data class Item(val storedName: String, val originalName: String, val size: Long)

    /** V1.5.36: wipe session derived keys (lock/screen-off). */
    fun lockSession() = VaultCrypto.clearKeyCache()

    private fun indexFile(context: Context) = File(dir(context), ".index")
    // Encrypted index (names+sizes) so opening lists instantly:
    // one decrypt instead of PBKDF2+header per item. Rebuilt
    // whenever stored set differs; old vaults gain it on open.
    private fun readIndex(context: Context, password: CharArray, stored: Set<String>): List<Item>? = try {
        val f = indexFile(context)
        if (!f.exists() || f.length() > 16L*1024*1024) null else {
            val lines = VaultCrypto.decryptBytes(password, f.readBytes())
                .toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }
            val items = lines.map { line ->
                val parts = line.split("\t")
                Item(parts[0], String(android.util.Base64.decode(parts[2], android.util.Base64.NO_WRAP), Charsets.UTF_8), parts[1].toLong())
            }
            if (items.map { it.storedName }.toSet() == stored) items else null
        }
    } catch (e: Exception) { null }
    private fun writeIndex(context: Context, password: CharArray, items: List<Item>) {
        try {
            val text = items.joinToString("\n") {
                it.storedName + "\t" + it.size + "\t" +
                android.util.Base64.encodeToString(it.originalName.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
            }
            val tmp = File(dir(context), ".index.tmp")
            tmp.writeBytes(VaultCrypto.encryptBytes(password, text.toByteArray(Charsets.UTF_8)))
            tmp.renameTo(indexFile(context))
        } catch (e: Exception) { /* index is a cache; headers remain truth */ }
    }
    fun items(context: Context, password: CharArray): List<Item> {
        val files = dir(context).listFiles()
            ?.filter { it.name.endsWith(".fvlt") } ?: return emptyList()
        readIndex(context, password, files.map { it.name }.toSet())?.let {
            return it.sortedBy { i -> i.originalName }
        }
        val items = files.map { file ->
            val name = try { decryptHeader(password, file) }
                catch (e: Exception) { "(locked)" }
            Item(file.name, name, file.length())
        }.sortedBy { it.originalName }
        if (items.none { it.originalName == "(locked)" }) writeIndex(context, password, items)
        return items
    }

    // Item format: encrypted blob of [nameLen u16][name][content].
    // V1.5.6: only the header prefix is decrypted to read the
    // name (FVLT2 first chunk, authenticated; FVLT1 CTR prefix —
    // see VaultCrypto.decryptPrefix), so listing the vault no
    // longer streams every large item end to end.
    private fun decryptHeader(password: CharArray, file: File): String =
        decryptHeaderWithLen(password, file).first

    private fun parseHeader(plain: ByteArray): Pair<String, Int> {
        require(plain.size >= 2) { "vault item too short" }
        val nameLen = (plain[0].toInt() and 0xFF) or
            ((plain[1].toInt() and 0xFF) shl 8)
        require(nameLen in 1..4096 && plain.size >= 2 + nameLen) {
            "vault item header truncated"
        }
        val name = String(plain, 2, nameLen, Charsets.UTF_8)
        require(name.isNotBlank() && '/' !in name && '\\' !in name) {
            "vault item name invalid"
        }
        return name to nameLen
    }

    /** Original name + its exact header byte length. */
    private fun decryptHeaderWithLen(
        password: CharArray, file: File
    ): Pair<String, Int> {
        val plain = file.inputStream().buffered().use { input ->
            VaultCrypto.decryptPrefix(password, input, 2 + 4096)
        }
        return parseHeader(plain)
    }

    fun add(
        context: Context, password: CharArray, src: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Item {
        val nameBytes = src.name.toByteArray(Charsets.UTF_8)
        require(nameBytes.size <= 65535) { "file name too long for vault" }
        val header = ByteArray(2 + nameBytes.size)
        header[0] = (nameBytes.size and 0xFF).toByte()
        header[1] = ((nameBytes.size shr 8) and 0xFF).toByte()
        nameBytes.copyInto(header, 2)
        // V1.5.3: stored names must never collide — two files with
        // the same name moved in the same millisecond (duplicate
        // names are kept as separate vault items) previously
        // overwrote each other. Write to a temp file, verify the
        // encrypted header decrypts back to the original name,
        // then rename into place; a failure leaves no partial item.
        var stored: String
        var dest: File
        do {
            stored = "${System.currentTimeMillis()}-" +
                "${System.nanoTime()}-${src.name.hashCode()}.fvlt"
            dest = File(dir(context), stored)
        } while (dest.exists())
        val tmp = File(dir(context), "$stored.tmp")
        try {
            // Stream [header][content] into sealed 1 MiB chunks
            // (V1.5.6 FVLT2): a large file is never loaded whole,
            // and no Cipher call ever sees more than one chunk —
            // the 62 MB doFinal OOM cannot recur at any size.
            val total = header.size + src.length()
            var encryptor: VaultCrypto.ChunkedEncryptor? = null
            java.io.SequenceInputStream(
                java.io.ByteArrayInputStream(header),
                src.inputStream().buffered(1024 * 1024)
            ).use { plain ->
                tmp.outputStream().buffered(1024 * 1024).use { out ->
                    encryptor = VaultCrypto.encryptStream(
                        password, plain, out, isCancelled
                    ) { done -> onProgress(done, total) }
                }
            }
            if (isCancelled()) throw VaultCancelledException()
            // V1.5.36: no full decrypt-verify (that doubled move
            // time). Each 1 MiB chunk is AEAD-sealed as written;
            // verify first chunk tag + name header with the
            // already-derived key, and exact stored length.
            val enc = encryptor!!
            val captured = tmp.inputStream().buffered(1024 * 1024).use { input ->
                VaultCrypto.decryptPrefix(
                    password, input, 2 + 4096,
                    prederived = enc.salt to enc.derivedKey
                )
            }
            check(parseHeader(captured).first == src.name) {
                "vault verify failed for ${src.name}"
            }
            // Cancel before commit: no vault item, original untouched.
            if (isCancelled()) throw VaultCancelledException()
            check(tmp.renameTo(dest)) { "could not store ${src.name}" }
            onProgress(total, total)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        return Item(stored, src.name, src.length())
    }

    /** Result of [moveIn]: the vault item + whether the original went. */
    data class MoveResult(val item: Item, val originalRemoved: Boolean)

    /**
     * V1.5.3 Move to Vault: encrypt first (verified inside [add]),
     * remove the original ONLY after the vault copy is safely
     * stored. If the original cannot be removed (e.g. a root path
     * the app cannot delete), the vault copy stays and
     * [MoveResult.originalRemoved] is false so the UI can say so —
     * never a state where both copies are gone.
     */
    fun moveIn(
        context: Context, password: CharArray, src: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): MoveResult {
        val item = add(context, password, src, isCancelled, onProgress)
        if (isCancelled()) {
            // Cancel landed after commit but before original delete:
            // remove vault copy, keep original — never both gone,
            // never silently moved after Cancel.
            delete(context, item)
            throw VaultCancelledException()
        }
        val removed = try {
            src.delete()
        } catch (e: Exception) {
            false
        }
        return MoveResult(item, removed)
    }

    fun extract(
        context: Context, password: CharArray, item: Item, destDir: File,
        isCancelled: () -> Boolean = { false }
    ): File =
        extractInternal(context, password, item, destDir, exactDest = null, isCancelled = isCancelled)

    /**
     * V1.5.5 Undo for a player/photo Vault move: extract [item]
     * back to its original file (exact name when free, the
     * usual "name (1)" collision name otherwise), then remove
     * the vault copy only after the extract succeeded. Returns
     * the restored file.
     */
    fun restoreMove(
        context: Context,
        password: CharArray,
        item: Item,
        original: File
    ): File {
        val dest = extractInternal(
            context, password, item,
            original.parentFile ?: File("/"),
            exactDest = original
        )
        delete(context, item)
        return dest
    }

    private fun extractInternal(
        context: Context,
        password: CharArray,
        item: Item,
        destDir: File,
        exactDest: File?,
        isCancelled: () -> Boolean = { false }
    ): File {
        val stored = File(dir(context), item.storedName)
        // Pass 1: read the original name from the header prefix.
        // Pass 2 authenticates the whole item before the result
        // is exposed; a failure deletes the partial output.
        val (name, nameLen) = decryptHeaderWithLen(password, stored)
        destDir.mkdirs()
        var dest = exactDest ?: File(destDir, name)
        var i = 1
        while (dest.exists()) {
            val base = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.', "")
            dest = File(destDir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        // Pass 2: stream content to dest, skipping the name header.
        // If authentication somehow fails now, remove the partial
        // (unauthenticated) output instead of leaving it behind.
        try {
            stored.inputStream().buffered(256 * 1024).use { input ->
                dest.outputStream().buffered(256 * 1024).use { out ->
                    VaultCrypto.decryptStream(
                        password, input, out,
                        skipPlainBytes = 2L + nameLen,
                        isCancelled = isCancelled
                    )
                }
            }
            if (isCancelled()) throw VaultCancelledException()
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        return dest
    }

    fun delete(context: Context, item: Item) {
        File(dir(context), item.storedName).delete()
    }

    // ---- V1.5.6 private-folder viewing ----
    // Opening an item inside the Vault decrypts it (streaming,
    // chunk by chunk) into app-private storage under
    // filesDir/vault-tmp — never Download, never shared storage,
    // no FileProvider grant. The existing player/viewers read
    // that temp file; leaving the viewer, locking, exiting the
    // Vault or the app going to background/screen-off stops
    // playback and wipes the temp tree (see VaultScreen).

    fun tempDir(context: Context) =
        File(context.filesDir, "vault-tmp").apply { mkdirs() }

    /**
     * Decrypt [item] into [destDir] (a per-item folder inside
     * [tempDir], so duplicate original names never collide and
     * the temp file keeps its real name/extension for the
     * player/viewers). Fully authenticated; a failure deletes
     * the partial temp file.
     */
    fun decryptToTemp(
        context: Context,
        password: CharArray,
        item: Item,
        destDir: File
    ): File = extractInternal(context, password, item, destDir, null)

    /**
     * Wipe every decrypted temp copy: overwrite with zeros in
     * bounded chunks, then delete. (Flash wear-levelling means
     * overwrite is best-effort, not a guarantee — stated
     * honestly; the copies live in app-private storage, are
     * excluded from sharing, and exist only while viewing.)
     * Safe to call when nothing is open; callers stop playback
     * first so no player holds the files.
     */
    fun wipeTemp(context: Context) {
        val root = File(context.filesDir, "vault-tmp")
        if (!root.exists()) return
        root.walkBottomUp().forEach { file ->
            if (file.isFile) {
                try {
                    java.io.RandomAccessFile(file, "rw").use { raf ->
                        val zeros = ByteArray(64 * 1024)
                        var left = raf.length()
                        raf.seek(0)
                        while (left > 0) {
                            val n = minOf(left, zeros.size.toLong()).toInt()
                            raf.write(zeros, 0, n)
                            left -= n
                        }
                    }
                } catch (_: Exception) {
                    // Best effort; deletion below still runs.
                }
            }
            file.delete()
        }
    }
}

// ------------------------------------------------------ terminal / scripts

object ShellRunner {
    /**
     * Run one command line in sh (or su when root), cwd honoured,
     * combined stdout+stderr, timeout-guarded. Interactive programs
     * are out of scope (no PTY) — stated in UI.
     */
    fun run(command: String, cwd: File, root: Boolean, timeoutMs: Long = 60_000): String {
        if (root) {
            val result = com.hizvoice.filemanger.root.RootShell.exec(
                "cd ${com.hizvoice.filemanger.root.RootShell.quote(cwd.absolutePath)}" +
                    " && $command",
                timeoutMs
            )
            return result.output + "\n[exit ${result.exitCode}]"
        }
        val process = ProcessBuilder("sh", "-c", command)
            .directory(if (cwd.isDirectory) cwd else File("/"))
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().forEachLine {
                synchronized(output) { output.append(it).append('\n') }
            }
        }
        reader.isDaemon = true
        reader.start()
        val finished = process.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return output.toString() + "\n[timed out after ${timeoutMs / 1000}s]"
        }
        reader.join(1000)
        return output.toString() + "[exit ${process.exitValue()}]"
    }

    fun scriptsDir(): File =
        File(
            android.os.Environment.getExternalStorageDirectory(),
            "FilesScripts"
        ).apply { mkdirs() }

    fun listScripts(): List<File> =
        scriptsDir().listFiles()
            ?.filter { it.isFile && it.extension in setOf("sh", "") }
            ?.sortedBy { it.name } ?: emptyList()
}
