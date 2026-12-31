package com.hizvoice.filemanger.heavy

import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPrivateKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * V1.5.45 own Kotlin avbtool subset (AOSP external/avb,
 * Apache-2.0 — format cross-checked against avbtool.py /
 * libavb headers; this is Files' own implementation, no
 * Python on the phone).
 *
 * Covers exactly what Kitchen needs:
 *  - add_hash_footer: SHA256_RSA2048 signed with the public
 *    AOSP test key (testkey_rsa2048.pem, embedded below —
 *    it is a published test key, not a secret)
 *  - make_vbmeta_image --flags 3 (verification disabled)
 *  - vbmeta flags patch (byte 0x7B -> 0x03)
 *  - footer / header parsing (all AVB fields big-endian)
 *
 * Honest limit, stated in Kitchen UI: a test-key-signed
 * boot only boots when vbmeta verification is disabled
 * (flags 3) or the bootloader is unlocked. It is NOT an
 * OEM signature.
 */
object AvbTool {

    const val BLOCK = 4096L
    const val MAX_VBMETA_SIZE = 64L * 1024
    const val MAX_FOOTER_SIZE = 4096L
    const val ALGO_NONE = 0L
    const val ALGO_SHA256_RSA2048 = 1L
    const val FLAG_HASHTREE_DISABLED = 1L
    const val FLAG_VERIFICATION_DISABLED = 2L

    // AOSP external/avb test/data/testkey_rsa2048.pem
    // (Apache-2.0, public test key).
    private const val TESTKEY_PEM = """-----BEGIN RSA PRIVATE KEY-----
MIIEowIBAAKCAQEAxlVR3TIkouAOvH79vaJTgFhpfvVKQIeVkFRZPVXK/zY0Gvrh
4JAqGjJoW/PfrQv5sdD36qtHH3a+G5hLZ6Ni+t/mtfjucxZfuLGC3kmJ1T3XqEKZ
gXXI2IR7vVSoImREvDQGEDyJwtHzLANlkbGg0cghVhWZSCAndO8BenalC2v94/rt
DfkPekH6dgU3Sf40T0sBSeSY94mOzTaqOR2pfV1rWlLRdWmo33zeHBv52Rlbt0dM
uXAureXWiHztkm5GCBC1dgM+CaxNtizNEgC91KcD0xuRCCM2WxH+r1lpszyIJDct
YbrFmVEYl/kjQpafhy7Nsk1fqSTyRdriZSYmTQIDAQABAoIBAQC+kJgaCuX8wYAn
SXWQ0fmdZlXnMNRpcF0a0pD0SAzGb1RdYBXMaXiqtyhiwc53PPxsCDdNecjayIMd
jJVXPTwLhTruOgMS/bp3gcgWwV34UHV4LJXGOGAE+jbS0hbDBMiudOYmj6RmVshp
z9G1zZCSQNMXHaWsEYkX59XpzzoB384nRul2QgEtwzUNR9XlpzgtJBLk3SACkvsN
mQ/DW8IWHXLg8vLn1LzVJ2e3B16H4MoE2TCHxqfMgr03IDRRJogkenQuQsFhevYT
o/mJyHSWavVgzMHG9I5m+eepF4Wyhj1Y4WyKAuMI+9dHAX/h7Lt8XFCQCh5DbkVG
zGr34sWBAoGBAOs7n7YZqNaaguovfIdRRsxxZr1yJAyDsr6w3yGImDZYju4c4WY9
5esO2kP3FA4p0c7FhQF5oOb1rBuHEPp36cpL4aGeK87caqTfq63WZAujoTZpr9Lp
BRbkL7w/xG7jpQ/clpA8sHzHGQs/nelxoOtC7E118FiRgvD/jdhlMyL9AoGBANfX
vyoN1pplfT2xR8QOjSZ+Q35S/+SAtMuBnHx3l0qH2bbBjcvM1MNDWjnRDyaYhiRu
i+KA7tqfib09+XpB3g5D6Ov7ls/Ldx0S/VcmVWtia2HK8y8iLGtokoBZKQ5AaFX2
iQU8+tC4h69GnJYQKqNwgCUzh8+gHX5Y46oDiTmRAoGAYpOx8lX+czB8/Da6MNrW
mIZNT8atZLEsDs2ANEVRxDSIcTCZJId7+m1W+nRoaycLTWNowZ1+2ErLvR10+AGY
b7Ys79Wg9idYaY9yGn9lnZsMzAiuLeyIvXcSqgjvAKlVWrhOQFOughvNWvFl85Yy
oWSCMlPiTLtt7CCsCKsgKuECgYBgdIp6GZsIfkgclKe0hqgvRoeU4TR3gcjJlM9A
lBTo+pKhaBectplx9RxR8AnsPobbqwcaHnIfAuKDzjk5mEvKZjClnFXF4HAHbyAF
nRzZEy9XkWFhc80T5rRpZO7C7qdxmu2aiKixM3V3L3/0U58qULEDbubHMw9bEhAT
PudI8QKBgHEEiMm/hr9T41hbQi/LYanWnlFw1ue+osKuF8bXQuxnnHNuFT/c+9/A
vWhgqG6bOEHu+p/IPrYm4tBMYlwsyh4nXCyGgDJLbLIfzKwKAWCtH9LwnyDVhOow
GH9shdR+sW3Ew97xef02KAH4VlNANEmBV4sQNqWWvsYrcFm2rOdL
-----END RSA PRIVATE KEY-----"""

    data class Footer(
        val originalImageSize: Long,
        val vbmetaOffset: Long,
        val vbmetaSize: Long
    )

    data class Header(
        val authBlockSize: Long,
        val auxBlockSize: Long,
        val algorithm: Long,
        val hashOffset: Long, val hashSize: Long,
        val signatureOffset: Long, val signatureSize: Long,
        val publicKeyOffset: Long, val publicKeySize: Long,
        val descriptorsOffset: Long, val descriptorsSize: Long,
        val rollbackIndex: Long,
        val flags: Long,
        val release: String
    )

    // ---- big-endian helpers (AVB is BE on disk) ----
    internal fun beU32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or
            ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or
            (b[o + 3].toLong() and 0xFF)

    internal fun beU64(b: ByteArray, o: Int): Long =
        (beU32(b, o) shl 32) or beU32(b, o + 4)

    internal fun putBeU32(b: ByteArray, o: Int, v: Long) {
        for (i in 0..3) b[o + i] = (v shr (8 * (3 - i))).toByte()
    }

    internal fun putBeU64(b: ByteArray, o: Int, v: Long) {
        for (i in 0..7) b[o + i] = (v shr (8 * (7 - i))).toByte()
    }

    private fun roundUp(v: Long, a: Long): Long = (v + a - 1) / a * a

    fun parseFooter(file: File): Footer? {
        if (file.length() < 64) return null
        val foot = readAt(file, file.length() - 64, 64)
        if (foot.size < 64) return null
        if (String(foot, 0, 4, Charsets.US_ASCII) != "AVBf") return null
        return Footer(
            originalImageSize = beU64(foot, 12),
            vbmetaOffset = beU64(foot, 20),
            vbmetaSize = beU64(foot, 28)
        )
    }

    fun parseHeader(bytes: ByteArray): Header {
        require(bytes.size >= 256) { "vbmeta header truncated" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "AVB0") {
            "not a vbmeta image (AVB0 magic missing)"
        }
        return Header(
            authBlockSize = beU64(bytes, 12),
            auxBlockSize = beU64(bytes, 20),
            algorithm = beU32(bytes, 28),
            hashOffset = beU64(bytes, 32), hashSize = beU64(bytes, 40),
            signatureOffset = beU64(bytes, 48), signatureSize = beU64(bytes, 56),
            publicKeyOffset = beU64(bytes, 64), publicKeySize = beU64(bytes, 72),
            descriptorsOffset = beU64(bytes, 96), descriptorsSize = beU64(bytes, 104),
            rollbackIndex = beU64(bytes, 112),
            flags = beU32(bytes, 120),
            release = Le(bytes).str(128, 47)
        )
    }

    fun vbmetaFlags(file: File): Long {
        val head = readAt(file, 0, 256)
        return parseHeader(head).flags
    }

    /**
     * Patch vbmeta flags to disable hashtree + verification
     * (flags |= 3; the flags field is BE u32 at offset 120,
     * so its low byte is 0x7B). Verifies AVB0 magic first.
     * Returns (flagsBefore, flagsAfter). The signature no
     * longer matches after patching — that is the point:
     * verification is disabled, not forged.
     */
    fun patchVbmetaFlags(src: File, dest: File): Pair<Long, Long> =
        KitchenOutputs.writeAtomically(dest) { tmp ->
            patchVbmetaFlagsTo(src, tmp)
        }

    private fun patchVbmetaFlagsTo(src: File, dest: File): Pair<Long, Long> {
        val head = readAt(src, 0, 256)
        val before = parseHeader(head).flags
        val after = before or FLAG_HASHTREE_DISABLED or
            FLAG_VERIFICATION_DISABLED
        dest.parentFile?.mkdirs()
        src.inputStream().buffered().use { input ->
            dest.outputStream().buffered().use { out ->
                val buf = ByteArray(1 shl 20)
                var pos = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    // flags low byte at absolute offset 0x7B (123)
                    if (pos <= 0x7B && 0x7B < pos + n) {
                        buf[(0x7B - pos).toInt()] =
                            (after and 0xFF).toByte()
                    }
                    out.write(buf, 0, n)
                    pos += n
                }
            }
        }
        check(vbmetaFlags(dest) == after) { "vbmeta patch verify failed" }
        return before to after
    }

    /** avbtool make_vbmeta_image --flags 3 --padding_size 4096 */
    fun makeDisabledVbmeta(dest: File, paddingSize: Long = 4096) =
        KitchenOutputs.writeAtomically(dest) { tmp ->
            makeDisabledVbmetaTo(tmp, paddingSize)
        }

    private fun makeDisabledVbmetaTo(dest: File, paddingSize: Long = 4096) {
        val blob = generateVbmetaBlob(
            algorithm = ALGO_NONE, descriptors = ByteArray(0),
            flags = FLAG_HASHTREE_DISABLED or FLAG_VERIFICATION_DISABLED,
            rollbackIndex = 0
        )
        dest.parentFile?.mkdirs()
        dest.outputStream().buffered().use { out ->
            out.write(blob)
            if (paddingSize > 0) {
                val pad = roundUp(blob.size.toLong(), paddingSize) - blob.size
                if (pad > 0) out.write(ByteArray(pad.toInt()))
            }
        }
    }

    /**
     * avbtool add_hash_footer equivalent: hash descriptor
     * for [partitionName], vbmeta blob signed
     * SHA256_RSA2048 with the AOSP test key, footer in the
     * last block of [partitionSize]. Existing footer is
     * truncated first (idempotent, like avbtool).
     * [salt] injectable for tests; null = random 32 bytes.
     */
    fun addHashFooter(
        src: File,
        dest: File,
        partitionName: String,
        partitionSize: Long,
        salt: ByteArray? = null,
        rollbackIndex: Long = 0
    ): Footer = KitchenOutputs.writeAtomically(dest) { tmp ->
        addHashFooterTo(src, tmp, partitionName, partitionSize, salt, rollbackIndex)
    }

    private fun addHashFooterTo(
        src: File,
        dest: File,
        partitionName: String,
        partitionSize: Long,
        salt: ByteArray? = null,
        rollbackIndex: Long = 0
    ): Footer {
        require(partitionSize % BLOCK == 0L) {
            "partition size $partitionSize is not a multiple of $BLOCK"
        }
        require(partitionSize >= MAX_VBMETA_SIZE + MAX_FOOTER_SIZE) {
            "partition size $partitionSize too small for AVB metadata"
        }
        val existing = parseFooter(src)
        val originalSize = existing?.originalImageSize ?: src.length()
        require(originalSize in 0..src.length()) {
            "existing AVB footer original size $originalSize implausible"
        }
        val maxImage = partitionSize - MAX_VBMETA_SIZE - MAX_FOOTER_SIZE
        require(originalSize <= maxImage) {
            "image size $originalSize exceeds maximum $maxImage " +
                "for partition size $partitionSize"
        }
        val useSalt = salt ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(useSalt)
        copyRangeDigest(src, 0, originalSize, md)
        val digest = md.digest()

        val descriptor = encodeHashDescriptor(
            imageSize = originalSize,
            partitionName = partitionName,
            salt = useSalt,
            digest = digest
        )
        val vbmetaBlob = generateVbmetaBlob(
            algorithm = ALGO_SHA256_RSA2048,
            descriptors = descriptor,
            flags = 0,
            rollbackIndex = rollbackIndex
        )
        dest.parentFile?.mkdirs()
        var vbmetaOffset = 0L
        dest.outputStream().buffered().use { out ->
            copyRangeTo(src, 0, originalSize, out)
            var written = originalSize
            val dataPad = roundUp(written, BLOCK) - written
            if (dataPad > 0) { out.write(ByteArray(dataPad.toInt())); written += dataPad }
            vbmetaOffset = written
            out.write(vbmetaBlob)
            written += vbmetaBlob.size
            val blobPad = roundUp(vbmetaBlob.size.toLong(), BLOCK) -
                vbmetaBlob.size
            if (blobPad > 0) { out.write(ByteArray(blobPad.toInt())); written += blobPad }
            val footerBlockStart = partitionSize - BLOCK
            require(written <= footerBlockStart) {
                "vbmeta blob does not fit partition size $partitionSize"
            }
            writeZeros(out, footerBlockStart - written)
            out.write(ByteArray((BLOCK - 64).toInt()))
            out.write(encodeFooter(originalSize, vbmetaOffset, vbmetaBlob.size.toLong()))
        }
        check(dest.length() == partitionSize) {
            "signed image size ${dest.length()} != partition size $partitionSize"
        }
        return Footer(originalSize, vbmetaOffset, vbmetaBlob.size.toLong())
    }

    /**
     * Verify a hash-footer image: footer parses, vbmeta
     * signature verifies against the embedded public key,
     * hash descriptor digest matches salt+data. Returns a
     * human summary; throws on mismatch.
     */
    fun verifyHashFooter(
        file: File, expectedPartitionSize: Long? = null
    ): String {
        // Footer placement: it must sit in the last 64 bytes
        // of the partition-sized file, where the bootloader
        // looks — not merely somewhere parseable.
        if (expectedPartitionSize != null) {
            require(file.length() == expectedPartitionSize) {
                "AVB footer placement wrong: file is " +
                    "${file.length()} bytes, partition size is " +
                    "$expectedPartitionSize — footer is not at " +
                    "the end of the partition"
            }
        }
        require(file.length() % BLOCK == 0L) {
            "signed image size ${file.length()} is not a " +
                "multiple of $BLOCK; footer placement unverified"
        }
        val footer = parseFooter(file)
            ?: throw IllegalStateException("no AVB footer in ${file.name}")
        val blob = readAt(
            file, footer.vbmetaOffset,
            footer.vbmetaSize.toInt().coerceAtMost(1 shl 20)
        )
        require(blob.size.toLong() == footer.vbmetaSize) {
            "vbmeta blob truncated"
        }
        val h = parseHeader(blob)
        val authOff = 256L
        val auxOff = authOff + h.authBlockSize
        require(auxOff + h.auxBlockSize <= blob.size) { "vbmeta blocks truncated" }
        if (h.algorithm == ALGO_SHA256_RSA2048) {
            val storedHash = blob.copyOfRange(
                (authOff + h.hashOffset).toInt(),
                (authOff + h.hashOffset + h.hashSize).toInt()
            )
            val md = MessageDigest.getInstance("SHA-256")
            md.update(blob, 0, 256)
            md.update(blob, auxOff.toInt(), h.auxBlockSize.toInt())
            require(md.digest().contentEquals(storedHash)) {
                "vbmeta hash mismatch"
            }
            val sig = blob.copyOfRange(
                (authOff + h.signatureOffset).toInt(),
                (authOff + h.signatureOffset + h.signatureSize).toInt()
            )
            val pub = blob.copyOfRange(
                (auxOff + h.publicKeyOffset).toInt(),
                (auxOff + h.publicKeyOffset + h.publicKeySize).toInt()
            )
            val numBits = beU32(pub, 0).toInt()
            val modulus = BigInteger(
                1, pub.copyOfRange(8, 8 + numBits / 8)
            )
            val pubKey = KeyFactory.getInstance("RSA").generatePublic(
                RSAPublicKeySpec(modulus, BigInteger.valueOf(65537))
            )
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(pubKey)
            verifier.update(blob, 0, 256)
            verifier.update(blob, auxOff.toInt(), h.auxBlockSize.toInt())
            require(verifier.verify(sig)) { "vbmeta signature invalid" }
        }
        // Hash descriptor: first descriptor in aux block.
        val descOff = (auxOff + h.descriptorsOffset).toInt()
        require(h.descriptorsSize >= 132) { "no hash descriptor" }
        val tag = beU64(blob, descOff)
        require(tag == 2L) { "first descriptor is not a hash descriptor (tag $tag)" }
        val imageSize = beU64(blob, descOff + 16)
        val nameLen = beU32(blob, descOff + 56).toInt()
        val saltLen = beU32(blob, descOff + 60).toInt()
        val digestLen = beU32(blob, descOff + 64).toInt()
        var p = descOff + 132
        val name = String(blob, p, nameLen, Charsets.UTF_8); p += nameLen
        val salt = blob.copyOfRange(p, p + saltLen); p += saltLen
        val digest = blob.copyOfRange(p, p + digestLen)
        require(imageSize == footer.originalImageSize) {
            "descriptor image size $imageSize != footer ${footer.originalImageSize}"
        }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        copyRangeDigest(file, 0, imageSize, md)
        require(md.digest().contentEquals(digest)) {
            "hash descriptor digest mismatch for $name"
        }
        return "AVB hash footer verified: partition $name, " +
            "image $imageSize bytes, footer at end of " +
            "${file.length()}-byte partition image, " +
            "SHA256_RSA2048 test-key signature valid"
    }


    /** Resolved AVB partition size + how it was known. */
    data class PartitionSize(
        val size: Long,
        val source: String,
        val warning: String?
    )

    /**
     * V1.5.47: never silently use file size as partition
     * size. Order: (1) explicit confirmed size (manifest
     * partition_size=, user/device confirmed); (2) original
     * signed image whose footer sits at the end of a
     * MiB-aligned file — treated as a partition dump and
     * stated as such; (3) unknown: explicit default =
     * needed size rounded up to the next power-of-two MiB,
     * with a plain warning that the footer will be at
     * that size and may not match the real partition.
     * (The AVB footer itself carries no partition_size
     * field; original_image_size is the data size.)
     */
    fun resolvePartitionSize(
        original: File?,
        confirmedSize: Long?,
        neededSize: Long
    ): PartitionSize {
        val minNeeded = roundUp(
            neededSize + MAX_VBMETA_SIZE + MAX_FOOTER_SIZE, BLOCK
        )
        if (confirmedSize != null && confirmedSize > 0) {
            val size = roundUp(maxOf(confirmedSize, minNeeded), BLOCK)
            return PartitionSize(
                size,
                "confirmed partition size $confirmedSize" +
                    if (size != confirmedSize)
                        " (grown to $size to fit image+AVB)"
                    else "",
                if (size != confirmedSize)
                    "WARNING: image+AVB does not fit the " +
                        "confirmed partition size; output " +
                        "grown to $size bytes."
                else null
            )
        }
        if (original != null && original.isFile) {
            val footer = parseFooter(original)
            val len = original.length()
            if (footer != null && len % (1024L * 1024) == 0L &&
                len >= minNeeded &&
                footer.vbmetaOffset + footer.vbmetaSize <=
                    len - BLOCK
            ) {
                return PartitionSize(
                    len,
                    "original signed image length $len " +
                        "(AVB footer at end, MiB-aligned; " +
                        "treated as partition dump)",
                    null
                )
            }
        }
        var mib = 16L
        while (mib * 1024 * 1024 < minNeeded) mib *= 2
        val size = mib * 1024 * 1024
        return PartitionSize(
            size,
            "explicit default $size bytes (next " +
                "power-of-two MiB above image+AVB)",
            "WARNING: real partition size is unknown " +
                "(no confirmed size, original was not a " +
                "MiB-aligned signed partition dump). Footer " +
                "placed at $size bytes; if the real " +
                "partition differs the bootloader will not " +
                "find it. Set partition_size=<bytes> in " +
                "kitchen.txt to confirm the real size."
        )
    }

    /**
     * Descriptor partition name from image type, not an
     * arbitrary filename: boot/init_boot/vendor_boot/dtbo
     * (recovery for a boot-type recovery image). Returns
     * name to warning (warning when filename disagreed or
     * type is unknown).
     */
    fun descriptorName(kind: String, file: File): Pair<String, String?> {
        val base = file.nameWithoutExtension.lowercase()
            .removeSuffix("_a").removeSuffix("_b")
        val known = setOf(
            "boot", "init_boot", "vendor_boot", "dtbo",
            "recovery", "vbmeta", "vbmeta_system",
            "vbmeta_vendor"
        )
        val byKind = when (kind) {
            "boot" -> when (base) {
                "init_boot" -> "init_boot"
                "recovery" -> "recovery"
                else -> "boot"
            }
            "vendor_boot" -> "vendor_boot"
            "dtbo" -> "dtbo"
            "vbmeta" -> "vbmeta"
            else -> null
        }
        if (byKind != null) {
            val warn = if (base != byKind && base !in known)
                "WARNING: descriptor name '$byKind' taken " +
                    "from image type, not filename " +
                    "'${file.name}'."
            else null
            return byKind to warn
        }
        if (base in known) return base to null
        return base.ifBlank { "boot" } to
            "WARNING: image type unknown; descriptor name " +
                "'$base' guessed from filename — verify it " +
                "matches the real partition name."
    }

    private fun copyRangeDigest(
        src: File, offset: Long, size: Long, md: MessageDigest
    ) {
        java.io.RandomAccessFile(src, "r").use { raf ->
            raf.seek(offset)
            val buf = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n)
                left -= n
            }
            require(left == 0L) { "short read hashing ${src.name}" }
        }
    }

    private fun encodeFooter(
        originalSize: Long, vbmetaOffset: Long, vbmetaSize: Long
    ): ByteArray {
        val b = ByteArray(64)
        "AVBf".toByteArray(Charsets.US_ASCII).copyInto(b, 0)
        putBeU32(b, 4, 1) // footer version major
        putBeU32(b, 8, 0) // footer version minor
        putBeU64(b, 12, originalSize)
        putBeU64(b, 20, vbmetaOffset)
        putBeU64(b, 28, vbmetaSize)
        return b
    }

    private fun encodeHashDescriptor(
        imageSize: Long, partitionName: String,
        salt: ByteArray, digest: ByteArray
    ): ByteArray {
        val name = partitionName.toByteArray(Charsets.UTF_8)
        val size = 132 // 16 header + 116 body incl. 60 reserved
        val following = size - 16 + name.size + salt.size + digest.size
        val padded = roundUp(following.toLong(), 8).toInt()
        val b = ByteArray(16 + padded)
        putBeU64(b, 0, 2) // tag
        putBeU64(b, 8, padded.toLong())
        putBeU64(b, 16, imageSize)
        "sha256".toByteArray(Charsets.US_ASCII).copyInto(b, 24)
        putBeU32(b, 56, name.size.toLong())
        putBeU32(b, 60, salt.size.toLong())
        putBeU32(b, 64, digest.size.toLong())
        putBeU32(b, 68, 0) // flags
        var p = size
        name.copyInto(b, p); p += name.size
        salt.copyInto(b, p); p += salt.size
        digest.copyInto(b, p)
        return b
    }

    private fun generateVbmetaBlob(
        algorithm: Long,
        descriptors: ByteArray,
        flags: Long,
        rollbackIndex: Long
    ): ByteArray {
        val signed = algorithm == ALGO_SHA256_RSA2048
        val encodedKey = if (signed) encodePublicKey() else ByteArray(0)
        val auxSize = roundUp(
            (descriptors.size + encodedKey.size).toLong(), 64
        )
        val authSize = if (signed) roundUp(32L + 256L, 64) else 0L
        val header = ByteArray(256)
        "AVB0".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        putBeU32(header, 4, 1) // required libavb major
        putBeU32(header, 8, 0) // required libavb minor
        putBeU64(header, 12, authSize)
        putBeU64(header, 20, auxSize)
        putBeU32(header, 28, algorithm)
        putBeU64(header, 32, 0) // hash offset
        putBeU64(header, 40, if (signed) 32 else 0)
        putBeU64(header, 48, if (signed) 32 else 0) // signature offset
        putBeU64(header, 56, if (signed) 256 else 0)
        putBeU64(header, 64, descriptors.size.toLong()) // public key offset
        putBeU64(header, 72, encodedKey.size.toLong())
        putBeU64(header, 80, descriptors.size + encodedKey.size.toLong())
        putBeU64(header, 88, 0) // public key metadata size
        putBeU64(header, 96, 0) // descriptors offset
        putBeU64(header, 104, descriptors.size.toLong())
        putBeU64(header, 112, rollbackIndex)
        putBeU32(header, 120, flags)
        putBeU32(header, 124, 0) // rollback index location
        "Files Kitchen avbtool 1.5.47"
            .toByteArray(Charsets.US_ASCII).copyInto(header, 128)

        val aux = ByteArray(auxSize.toInt())
        descriptors.copyInto(aux, 0)
        encodedKey.copyInto(aux, descriptors.size)

        val auth = ByteArray(authSize.toInt())
        if (signed) {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(header); md.update(aux)
            md.digest().copyInto(auth, 0)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(privateKey())
            signer.update(header); signer.update(aux)
            val sig = signer.sign()
            require(sig.size == 256) { "RSA signature size ${sig.size}" }
            sig.copyInto(auth, 32)
        }
        return header + auth + aux
    }

    // ---- AOSP test key handling ----
    private data class RsaKey(val modulus: BigInteger, val privateExp: BigInteger)

    private val key: RsaKey by lazy { parsePkcs1Pem(TESTKEY_PEM) }

    private fun privateKey() = KeyFactory.getInstance("RSA")
        .generatePrivate(RSAPrivateKeySpec(key.modulus, key.privateExp))

    /** AvbRSAPublicKeyHeader + modulus + rr (montgomery). */
    private fun encodePublicKey(): ByteArray {
        val n = key.modulus
        val numBits = 2048
        val two32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = two32.subtract(n.modInverse(two32))
        val r = BigInteger.ONE.shiftLeft(numBits)
        val rr = r.multiply(r).mod(n)
        val out = ByteArray(8 + 2 * (numBits / 8))
        putBeU32(out, 0, numBits.toLong())
        putBeU32(out, 4, n0inv.toLong())
        encodeLong(n, numBits / 8).copyInto(out, 8)
        encodeLong(rr, numBits / 8).copyInto(out, 8 + numBits / 8)
        return out
    }

    private fun encodeLong(v: BigInteger, size: Int): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(size)
        val srcPos = maxOf(0, raw.size - size)
        val len = minOf(size, raw.size)
        raw.copyInto(out, size - len, srcPos, srcPos + len)
        return out
    }

    /** Minimal DER walk of PKCS#1 RSAPrivateKey sequence. */
    private fun parsePkcs1Pem(pem: String): RsaKey {
        val b64 = pem.lineSequence()
            .filter { !it.startsWith("-----") }
            .joinToString("")
        val der = Base64.getDecoder().decode(b64)
        var pos = 0
        fun readLen(): Int {
            var len = der[pos++].toInt() and 0xFF
            if (len and 0x80 != 0) {
                val count = len and 0x7F
                len = 0
                repeat(count) { len = (len shl 8) or (der[pos++].toInt() and 0xFF) }
            }
            return len
        }
        fun readInt(): BigInteger {
            require(der[pos++].toInt() == 0x02) { "DER integer expected" }
            val len = readLen()
            val v = BigInteger(1, der.copyOfRange(pos, pos + len))
            pos += len
            return v
        }
        require(der[pos++].toInt() == 0x30) { "DER sequence expected" }
        readLen()
        readInt() // version
        val modulus = readInt()
        readInt() // public exponent (65537)
        val privateExp = readInt()
        return RsaKey(modulus, privateExp)
    }
}
