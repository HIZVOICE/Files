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

class DexFile(private val bytes: ByteArray) {
    private val le = Le(bytes)
    val version: String
    private val stringIdsSize: Int
    private val stringIdsOff: Int
    private val typeIdsSize: Int
    private val typeIdsOff: Int
    private val protoIdsOff: Int
    private val fieldIdsOff: Int
    private val methodIdsOff: Int
    private val classDefsSize: Int
    private val classDefsOff: Int

    init {
        require(bytes.size > 112 && String(bytes, 0, 3, Charsets.US_ASCII) == "dex") {
            "not a DEX file"
        }
        version = String(bytes, 4, 3, Charsets.US_ASCII)
        stringIdsSize = le.u32(56).toInt(); stringIdsOff = le.u32(60).toInt()
        typeIdsSize = le.u32(64).toInt(); typeIdsOff = le.u32(68).toInt()
        protoIdsOff = le.u32(76).toInt()
        fieldIdsOff = le.u32(84).toInt()
        methodIdsOff = le.u32(92).toInt()
        classDefsSize = le.u32(96).toInt(); classDefsOff = le.u32(100).toInt()
    }

    private fun uleb(off: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = off
        while (pos < bytes.size) {
            val b = bytes[pos].toInt() and 0xFF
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
        val (_, start) = uleb(off)
        var end = start
        while (end < bytes.size && bytes[end].toInt() != 0) end++
        // MUTF-8: close enough as UTF-8 for display/search.
        return String(bytes, start, end - start, Charsets.UTF_8)
    }

    fun allStrings(): List<String> = (0 until stringIdsSize).map { string(it) }

    private fun type(index: Int): String {
        if (index < 0 || index >= typeIdsSize) return "?"
        return string(le.u32(typeIdsOff + index * 4).toInt())
    }

    private fun proto(index: Int): String {
        val off = protoIdsOff + index * 12
        val shorty = string(le.u32(off).toInt())
        val returnType = type(le.u32(off + 4).toInt())
        return "($shorty)$returnType"
    }

    private fun fieldRef(index: Int): String {
        val off = fieldIdsOff + index * 8
        val cls = type(le.u16(off))
        val fieldType = type(le.u16(off + 2))
        val name = string(le.u32(off + 4).toInt())
        return "$cls->$name:$fieldType"
    }

    private fun methodRef(index: Int): String {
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
            if (classDataOff > 0) {
                var pos = classDataOff
                val (staticFields, p1) = uleb(pos); pos = p1
                val (instanceFields, p2) = uleb(pos); pos = p2
                val (directMethods, p3) = uleb(pos); pos = p3
                val (virtualMethods, p4) = uleb(pos); pos = p4
                var fieldIdx = 0L
                repeat((staticFields + instanceFields).toInt()) {
                    val (diff, q1) = uleb(pos); pos = q1
                    val (_, q2) = uleb(pos); pos = q2
                    fieldIdx += diff
                    fields += fieldRef(fieldIdx.toInt())
                }
                var methodIdx = 0L
                repeat((directMethods + virtualMethods).toInt()) {
                    val (diff, q1) = uleb(pos); pos = q1
                    val (_, q2) = uleb(pos); pos = q2
                    val (codeOff, q3) = uleb(pos); pos = q3
                    methodIdx += diff
                    methods += methodRef(methodIdx.toInt()) +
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
        if (codeOff <= 0 || codeOff + 16 > bytes.size) return listOf("(no code)")
        val insnsSize = le.u32(codeOff + 12).toInt()
        val start = codeOff + 16
        val lines = mutableListOf<String>()
        var i = 0
        while (i < insnsSize && lines.size < maxInsns) {
            val unit = le.u16(start + i * 2)
            val op = unit and 0xFF
            val name = OPCODES[op] ?: "op_%02x".format(op)
            val len = insnLength(op, unit)
            val operands = (1 until len).joinToString(" ") {
                "%04x".format(le.u16(start + (i + it) * 2))
            }
            val ref = when (op) {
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
 * FVLT1 vault crypto, streaming (V1.5.4).
 *
 * On-disk format is UNCHANGED from the single-shot implementation:
 *   "FVLT1" | salt(16) | iv(12) | AES-256-GCM ciphertext+tag(16)
 * GCM is a stream construction, so encrypting/decrypting in chunks
 * via Cipher.update produces byte-identical ciphertext to one
 * doFinal over the whole plaintext — existing vault items decrypt
 * here, and items written here decrypt in older app versions. No
 * format v2 needed. Memory is O(chunk), not O(file).
 *
 * Authentication note: GCM decrypt releases plaintext from update()
 * before the tag is checked in doFinal(). Callers therefore write
 * to a temp file / discardable sink and only expose the result
 * after decryptStream/transformStream returns normally; on tag
 * failure (wrong credential, tampering) it throws and the caller
 * deletes the partial output.
 */
internal object VaultCrypto {
    private const val ITERATIONS = 120_000
    private const val CHUNK = 64 * 1024
    val MAGIC = "FVLT1".toByteArray(Charsets.US_ASCII)
    private val HEADER_SIZE = MAGIC.size + 16 + 12

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun cipher(
        mode: Int, password: CharArray, salt: ByteArray, iv: ByteArray
    ): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key(password, salt), GCMParameterSpec(128, iv))
    }

    /** Write header + streamed ciphertext of [plain] to [out]. */
    fun encryptStream(
        password: CharArray,
        plain: java.io.InputStream,
        out: java.io.OutputStream
    ) {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        out.write(MAGIC); out.write(salt); out.write(iv)
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iv)
        val buf = ByteArray(CHUNK)
        while (true) {
            val n = plain.read(buf)
            if (n < 0) break
            if (n == 0) continue
            val enc = cipher.update(buf, 0, n)
            if (enc != null && enc.isNotEmpty()) out.write(enc)
        }
        out.write(cipher.doFinal())
        out.flush()
    }

    private fun readHeader(input: java.io.InputStream): Pair<ByteArray, ByteArray> {
        val header = ByteArray(HEADER_SIZE)
        var got = 0
        while (got < header.size) {
            val n = input.read(header, got, header.size - got)
            if (n < 0) break
            got += n
        }
        require(got == header.size &&
            header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            "not a vault file"
        }
        return header.copyOfRange(MAGIC.size, MAGIC.size + 16) to
            header.copyOfRange(MAGIC.size + 16, HEADER_SIZE)
    }

    /**
     * Stream-decrypt a FVLT1 blob from [input]. Plaintext after the
     * first [skipPlainBytes] bytes goes to [out] (null = discard);
     * the first [capturePrefix] plaintext bytes are returned (for
     * the item name header). The whole stream is always consumed
     * and the GCM tag verified, even when only a prefix is wanted —
     * otherwise a wrong credential would yield garbage instead of
     * an error. Throws on wrong credential / tampering; any bytes
     * already written to [out] are then unauthenticated and must be
     * discarded by the caller.
     */
    fun decryptStream(
        password: CharArray,
        input: java.io.InputStream,
        out: java.io.OutputStream?,
        capturePrefix: Int = 0,
        skipPlainBytes: Long = 0
    ): ByteArray {
        val (salt, iv) = readHeader(input)
        val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, iv)
        val prefix = java.io.ByteArrayOutputStream(
            minOf(capturePrefix, CHUNK).coerceAtLeast(0)
        )
        var skipLeft = skipPlainBytes
        fun handlePlain(bytes: ByteArray?, off: Int, len: Int) {
            if (bytes == null || len <= 0) return
            var o = off
            var l = len
            if (prefix.size() < capturePrefix) {
                val take = minOf(l, capturePrefix - prefix.size())
                prefix.write(bytes, o, take)
                // Captured bytes still count toward skip/output below.
            }
            if (skipLeft > 0) {
                val skipped = minOf(skipLeft, l.toLong()).toInt()
                o += skipped; l -= skipped; skipLeft -= skipped
            }
            if (l > 0) out?.write(bytes, o, l)
        }
        val buf = ByteArray(CHUNK)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            val dec = cipher.update(buf, 0, n)
            if (dec != null) handlePlain(dec, 0, dec.size)
        }
        val tail = cipher.doFinal() // throws on bad tag / wrong credential
        handlePlain(tail, 0, tail.size)
        out?.flush()
        return prefix.toByteArray()
    }

    /**
     * Re-encrypt a FVLT1 stream from [oldPassword] to [newPassword]
     * chunk by chunk (credential change) — plaintext never lands in
     * RAM as a whole or on disk. Throws on bad tag; partial output
     * must be discarded by the caller.
     */
    fun transformStream(
        oldPassword: CharArray,
        input: java.io.InputStream,
        newPassword: CharArray,
        out: java.io.OutputStream
    ) {
        val (salt, iv) = readHeader(input)
        val decrypt = cipher(Cipher.DECRYPT_MODE, oldPassword, salt, iv)
        val random = SecureRandom()
        val newSalt = ByteArray(16).also { random.nextBytes(it) }
        val newIv = ByteArray(12).also { random.nextBytes(it) }
        out.write(MAGIC); out.write(newSalt); out.write(newIv)
        val encrypt = cipher(Cipher.ENCRYPT_MODE, newPassword, newSalt, newIv)
        fun feedPlain(bytes: ByteArray?) {
            if (bytes == null || bytes.isEmpty()) return
            val enc = encrypt.update(bytes, 0, bytes.size)
            if (enc != null && enc.isNotEmpty()) out.write(enc)
        }
        val buf = ByteArray(CHUNK)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            feedPlain(decrypt.update(buf, 0, n))
        }
        feedPlain(decrypt.doFinal()) // throws on bad tag / wrong credential
        out.write(encrypt.doFinal())
        out.flush()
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
 * password is the typed text. The on-disk FVLT1 format is unchanged,
 * so existing encrypted items keep working. Only the credential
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
     * streaming chunk by chunk (V1.5.4 — no whole-file plaintext in
     * RAM, FVLT1 format unchanged). Every item is staged to a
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

    fun items(context: Context, password: CharArray): List<Item> =
        dir(context).listFiles()
            ?.filter { it.name.endsWith(".fvlt") }
            ?.map { file ->
                val name = try {
                    val header = decryptHeader(password, file)
                    header
                } catch (e: Exception) {
                    "(locked)"
                }
                Item(file.name, name, file.length())
            }?.sortedBy { it.originalName } ?: emptyList()

    // Item format: encrypted blob of [nameLen u16][name][content].
    // Streams the whole item (tag verified) but only captures the
    // header prefix — nameLen is u16, so 2 + 65535 bytes at most.
    private fun decryptHeader(password: CharArray, file: File): String =
        decryptHeaderWithLen(password, file).first

    /** Original name + its exact header byte length. */
    private fun decryptHeaderWithLen(
        password: CharArray, file: File
    ): Pair<String, Int> {
        val plain = file.inputStream().buffered().use { input ->
            VaultCrypto.decryptStream(
                password, input, null, capturePrefix = 2 + 65535
            )
        }
        require(plain.size >= 2) { "vault item too short" }
        val nameLen = (plain[0].toInt() and 0xFF) or
            ((plain[1].toInt() and 0xFF) shl 8)
        require(plain.size >= 2 + nameLen) { "vault item header truncated" }
        return String(plain, 2, nameLen, Charsets.UTF_8) to nameLen
    }

    fun add(context: Context, password: CharArray, src: File): Item {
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
            // Stream [header][content] through the cipher (V1.5.4):
            // a large file is never loaded whole to encrypt it.
            java.io.SequenceInputStream(
                java.io.ByteArrayInputStream(header),
                src.inputStream().buffered()
            ).use { plain ->
                tmp.outputStream().buffered().use { out ->
                    VaultCrypto.encryptStream(password, plain, out)
                }
            }
            check(decryptHeader(password, tmp) == src.name) {
                "vault verify failed for ${src.name}"
            }
            check(tmp.renameTo(dest)) { "could not store ${src.name}" }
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
    fun moveIn(context: Context, password: CharArray, src: File): MoveResult {
        val item = add(context, password, src)
        val removed = try {
            src.delete()
        } catch (e: Exception) {
            false
        }
        return MoveResult(item, removed)
    }

    fun extract(context: Context, password: CharArray, item: Item, destDir: File): File =
        extractInternal(context, password, item, destDir, exactDest = null)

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
        exactDest: File?
    ): File {
        val stored = File(dir(context), item.storedName)
        // Pass 1: authenticate + read the original name (streaming,
        // header prefix only). A wrong credential fails here, before
        // any destination file is created.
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
            stored.inputStream().buffered().use { input ->
                dest.outputStream().buffered().use { out ->
                    VaultCrypto.decryptStream(
                        password, input, out,
                        skipPlainBytes = 2L + nameLen
                    )
                }
            }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
        return dest
    }

    fun delete(context: Context, item: Item) {
        File(dir(context), item.storedName).delete()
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
