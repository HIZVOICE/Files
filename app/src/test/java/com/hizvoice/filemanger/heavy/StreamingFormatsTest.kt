package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * V1.5.4 streaming fixes: the TWRP .img OOM (89 MB allocation on a
 * 256 MB heap) must not come back — ramdisk listing, kernel scan and
 * repack stream; vault crypto streams in the unchanged FVLT1 format.
 */
class StreamingFormatsTest {
    @get:Rule val tmp = TemporaryFolder()

    // ------------------------------------------------------ capped read

    @Test
    fun readBytesCappedUnderAndAtLimit() {
        val data = ByteArray(100_000) { (it % 251).toByte() }
        assertArrayEquals(
            data,
            ByteArrayInputStream(data).readBytesCapped(data.size, "File")
        )
        assertArrayEquals(
            ByteArray(0),
            ByteArrayInputStream(ByteArray(0)).readBytesCapped(10, "File")
        )
    }

    @Test
    fun readBytesCappedOverLimitThrowsClearError() {
        try {
            ByteArrayInputStream(ByteArray(2 * 1024 * 1024))
                .readBytesCapped(1024 * 1024, "Entry", "extract it instead")
            fail("expected cap error")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Entry is larger than 1 MB"))
            assertTrue(e.message!!.contains("extract it instead"))
        }
    }

    // ------------------------------------------------------------ cpio

    /** Minimal newc cpio entry: header + name + data, 4-byte padded. */
    private fun cpioEntry(name: String, data: ByteArray): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        fun hex(v: Long) = "%08x".format(v)
        val header = buildString {
            append("070701")          // magic
            append(hex(1))            // ino
            append(hex(0x81A4))       // mode
            append(hex(0)); append(hex(0)) // uid, gid
            append(hex(1))            // nlink
            append(hex(0))            // mtime
            append(hex(data.size.toLong()))
            append(hex(0)); append(hex(0)) // dev major/minor
            append(hex(0)); append(hex(0)) // rdev major/minor
            append(hex(nameBytes.size.toLong()))
            append(hex(0))            // check
        }.toByteArray(Charsets.US_ASCII)
        check(header.size == 110)
        val out = ByteArrayOutputStream()
        out.write(header); out.write(nameBytes)
        while (out.size() % 4 != 0) out.write(0)
        out.write(data)
        // Header+name already padded to 4, so aligning the total
        // aligns the data section to 4 from its start.
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    private fun cpioArchive(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        entries.forEach { (name, data) -> out.write(cpioEntry(name, data)) }
        out.write(cpioEntry("TRAILER!!!", ByteArray(0)))
        return out.toByteArray()
    }

    @Test
    fun walkCpioListsNamesSkippingLargeData() {
        // 20 MiB entry between small ones: listing must skip its data
        // and still find the entries after it.
        val archive = cpioArchive(
            listOf(
                "init" to ByteArray(100) { 1 },
                "system/bin/big" to ByteArray(20 * 1024 * 1024),
                "prop.default" to "ro.x=1".toByteArray()
            )
        )
        val names = mutableListOf<String>()
        val truncated = walkCpio(ByteArrayInputStream(archive), names)
        assertEquals(
            listOf("init", "system/bin/big", "prop.default"), names
        )
        assertEquals(false, truncated)
    }

    // -------------------------------------------------- boot img (OOM)

    /**
     * >90 MB synthetic recovery image (sparse file): 90 MiB kernel
     * part + gzip ramdisk whose decompressed cpio holds a 96 MiB
     * entry. parseBoot must stream both — the old code allocated
     * the whole ramdisk (128 MiB raw cap / 256 MiB decompressed).
     */
    @Test
    fun parseBootStreamsLargeImage() {
        val page = 4096L
        val kernelSize = 90L * 1024 * 1024
        val ramdiskGz = ByteArrayOutputStream().also { raw ->
            GZIPOutputStream(raw).use { gz ->
                gz.write(cpioEntry("init", ByteArray(64) { 2 }))
                // 96 MiB of zeros as one cpio entry, written in chunks
                // (96 MiB is 4-aligned, so no data padding needed).
                gz.write(cpioHeader("system/big.bin", 96L * 1024 * 1024))
                val zeros = ByteArray(1 shl 20)
                repeat(96) { gz.write(zeros) }
                gz.write(cpioEntry("TRAILER!!!", ByteArray(0)))
            }
        }.toByteArray()

        val img = File(tmp.root, "twrp-like.img")
        RandomAccessFile(img, "rw").use { raf ->
            val header = ByteArray(page.toInt())
            "ANDROID!".toByteArray().copyInto(header)
            putU32(header, 8, kernelSize)
            putU32(header, 16, ramdiskGz.size.toLong())
            putU32(header, 36, page)
            putU32(header, 40, 2) // header_version
            raf.write(header)
            // Kernel: version string, then sparse zeros to kernelSize.
            raf.write("Linux version 4.14.357-twrp-test (builder)".toByteArray())
            raf.seek(page + kernelSize)
            raf.write(ramdiskGz)
            raf.setLength(page + kernelSize + ramdiskGz.size)
        }
        assertTrue(img.length() > 90L * 1024 * 1024)

        val info = parseBoot(img)
        assertTrue(info.kernelVersion!!.contains("4.14.357-twrp-test"))
        assertEquals("gzip cpio", info.ramdiskFormat)
        assertEquals(listOf("init", "system/big.bin"), info.ramdiskFiles)
        assertEquals(kernelSize, info.kernelSize)
    }

    /** newc header+name only, for entries whose data is streamed. */
    private fun cpioHeader(name: String, dataSize: Long): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        fun hex(v: Long) = "%08x".format(v)
        val header = buildString {
            append("070701"); append(hex(1)); append(hex(0x81A4))
            append(hex(0)); append(hex(0)); append(hex(1)); append(hex(0))
            append(hex(dataSize))
            append(hex(0)); append(hex(0)); append(hex(0)); append(hex(0))
            append(hex(nameBytes.size.toLong())); append(hex(0))
        }.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream()
        out.write(header); out.write(nameBytes)
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    @Test
    fun repackBootStreamsLargeParts() {
        val page = 2048
        val kernel = ByteArray(3 * 1024 * 1024) { 5 }
        "Linux version 6.6.1-old".toByteArray().copyInto(kernel)
        val ramdisk = cpioArchive(listOf("init" to ByteArray(500) { 9 }))
        val img = File(tmp.root, "boot.img")
        val header = ByteArray(page)
        "ANDROID!".toByteArray().copyInto(header)
        putU32(header, 8, kernel.size.toLong())
        putU32(header, 16, ramdisk.size.toLong())
        putU32(header, 36, page.toLong())
        putU32(header, 40, 0)
        img.outputStream().use { out ->
            out.write(header)
            out.write(kernel)
            out.write(ByteArray(((kernel.size + page - 1) / page * page) - kernel.size))
            out.write(ramdisk)
        }
        val newRamdisk = File(tmp.root, "ramdisk.cpio").apply {
            writeBytes(cpioArchive(listOf("init" to ByteArray(700) { 3 })))
        }
        val dest = File(tmp.root, "boot-repacked.img")
        repackBoot(img, dest, null, newRamdisk)
        val reparsed = parseBoot(dest)
        assertEquals(kernel.size.toLong(), reparsed.kernelSize)
        assertEquals(newRamdisk.length(), reparsed.ramdiskSize)
        assertEquals(listOf("init"), reparsed.ramdiskFiles)
        assertTrue(reparsed.kernelVersion!!.contains("6.6.1-old"))
    }

    // ------------------------------------------------------------ vault

    private fun legacyKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, 120_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** Pre-V1.5.4 single-shot FVLT1 encryption, as old app versions did. */
    private fun legacyEncrypt(password: CharArray, plain: ByteArray): ByteArray {
        val salt = ByteArray(16) { it.toByte() }
        val iv = ByteArray(12) { (it + 40).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE, legacyKey(password, salt),
            GCMParameterSpec(128, iv)
        )
        return "FVLT1".toByteArray(Charsets.US_ASCII) + salt + iv +
            cipher.doFinal(plain)
    }

    /** Pre-V1.5.4 single-shot FVLT1 decryption. */
    private fun legacyDecrypt(password: CharArray, blob: ByteArray): ByteArray {
        val salt = blob.copyOfRange(5, 21)
        val iv = blob.copyOfRange(21, 33)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, legacyKey(password, salt),
            GCMParameterSpec(128, iv)
        )
        return cipher.doFinal(blob, 33, blob.size - 33)
    }

    @Test
    fun vaultStreamingReadsLegacyFormat() {
        val password = "1234".toCharArray()
        val plain = ByteArray(3 * 1024 * 1024) { (it % 253).toByte() }
        val blob = legacyEncrypt(password, plain)
        val out = ByteArrayOutputStream()
        VaultCrypto.decryptStream(password, ByteArrayInputStream(blob), out)
        assertArrayEquals(plain, out.toByteArray())
    }

    @Test
    fun vaultStreamingWritesLegacyReadableFormat() {
        val password = "hunter2".toCharArray()
        val plain = ByteArray(3 * 1024 * 1024) { (it % 241).toByte() }
        val blob = ByteArrayOutputStream().also { out ->
            VaultCrypto.encryptStream(
                password, ByteArrayInputStream(plain), out
            )
        }.toByteArray()
        assertTrue(
            blob.copyOfRange(0, 5)
                .contentEquals("FVLT1".toByteArray(Charsets.US_ASCII))
        )
        assertArrayEquals(plain, legacyDecrypt(password, blob))
    }

    @Test
    fun vaultPrefixCaptureAndSkip() {
        val password = "01258".toCharArray()
        val name = "photo.jpg".toByteArray(Charsets.UTF_8)
        val content = ByteArray(200_000) { 7 }
        val plain = byteArrayOf(
            (name.size and 0xFF).toByte(),
            ((name.size shr 8) and 0xFF).toByte()
        ) + name + content
        val blob = legacyEncrypt(password, plain)

        val prefix = VaultCrypto.decryptStream(
            password, ByteArrayInputStream(blob), null,
            capturePrefix = 2 + 65535
        )
        val nameLen = (prefix[0].toInt() and 0xFF) or
            ((prefix[1].toInt() and 0xFF) shl 8)
        assertEquals("photo.jpg", String(prefix, 2, nameLen, Charsets.UTF_8))

        val out = ByteArrayOutputStream()
        VaultCrypto.decryptStream(
            password, ByteArrayInputStream(blob), out,
            skipPlainBytes = 2L + nameLen
        )
        assertArrayEquals(content, out.toByteArray())
    }

    @Test
    fun vaultWrongPasswordAndTamperThrow() {
        val blob = legacyEncrypt(
            "right".toCharArray(), ByteArray(100_000) { 1 }
        )
        try {
            VaultCrypto.decryptStream(
                "wrong".toCharArray(), ByteArrayInputStream(blob),
                ByteArrayOutputStream()
            )
            fail("wrong password must throw")
        } catch (e: Exception) {
            // AEADBadTagException expected
        }
        val tampered = blob.copyOf()
        tampered[tampered.size - 20] =
            (tampered[tampered.size - 20].toInt() xor 1).toByte()
        try {
            VaultCrypto.decryptStream(
                "right".toCharArray(), ByteArrayInputStream(tampered),
                ByteArrayOutputStream()
            )
            fail("tampered blob must throw")
        } catch (e: Exception) {
            // AEADBadTagException expected
        }
    }

    @Test
    fun vaultTransformReencrypts() {
        val plain = ByteArray(1024 * 1024) { (it % 239).toByte() }
        val blob = legacyEncrypt("old-pin".toCharArray(), plain)
        val out = ByteArrayOutputStream()
        VaultCrypto.transformStream(
            "old-pin".toCharArray(), ByteArrayInputStream(blob),
            "new-pin".toCharArray(), out
        )
        assertArrayEquals(
            plain, legacyDecrypt("new-pin".toCharArray(), out.toByteArray())
        )
    }
}
