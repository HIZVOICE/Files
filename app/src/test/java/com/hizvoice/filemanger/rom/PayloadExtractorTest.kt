package com.hizvoice.filemanger.rom

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random

/**
 * Synthetic payload.bin fixture: builds a real CrAU payload in-memory
 * with REPLACE, ZERO, REPLACE_XZ and REPLACE_BZ operations (plus a
 * delta SOURCE_COPY partition) and verifies extraction byte-for-byte
 * including manifest SHA-256 checks. No phone needed.
 */
class PayloadExtractorTest {

    private val blockSize = 4096

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                break
            }
            out.write(b or 0x80)
        }
        return out.toByteArray()
    }

    private fun fieldVarint(number: Int, value: Long): ByteArray =
        varint((number shl 3).toLong()) + varint(value)

    private fun fieldBytes(number: Int, data: ByteArray): ByteArray =
        varint(((number shl 3) or 2).toLong()) + varint(data.size.toLong()) + data

    private fun extent(startBlock: Long, numBlocks: Long): ByteArray =
        fieldVarint(1, startBlock) + fieldVarint(2, numBlocks)

    private fun operation(
        type: Int,
        dataOffset: Long,
        dataLength: Long,
        dstExtents: List<Pair<Long, Long>>
    ): ByteArray {
        var out = fieldVarint(1, type.toLong())
        if (dataLength > 0) {
            out += fieldVarint(2, dataOffset)
            out += fieldVarint(3, dataLength)
        }
        for ((start, count) in dstExtents) {
            out += fieldBytes(6, extent(start, count))
        }
        return out
    }

    private fun partition(
        name: String,
        image: ByteArray,
        operations: List<ByteArray>
    ): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256").digest(image)
        val info = fieldVarint(1, image.size.toLong()) + fieldBytes(2, hash)
        var out = fieldBytes(1, name.toByteArray(Charsets.UTF_8))
        out += fieldBytes(7, info)
        for (op in operations) out += fieldBytes(8, op)
        return out
    }

    private fun xzCompress(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        XZOutputStream(out, org.tukaani.xz.LZMA2Options()).use { it.write(data) }
        return out.toByteArray()
    }

    private fun bz2Compress(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        BZip2CompressorOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private class Fixture(
        val payloadFile: File,
        val images: Map<String, ByteArray>
    )

    private fun buildFixture(dir: File): Fixture {
        val random = Random(42)
        // boot: REPLACE 1 block (short data, zero-padded) + ZERO 1 block
        val bootData = ByteArray(3000) { random.nextInt(256).toByte() }
        val bootImage = ByteArray(2 * blockSize)
        bootData.copyInto(bootImage)
        // vendor: REPLACE_XZ across 2 extents (blocks 0 and 2, gap block 1 zero)
        val vendorData = ByteArray(2 * blockSize) { (it % 251).toByte() }
        val vendorXz = xzCompress(vendorData)
        val vendorImage = ByteArray(3 * blockSize)
        vendorData.copyInto(vendorImage, 0, 0, blockSize)
        vendorData.copyInto(vendorImage, 2 * blockSize, blockSize, 2 * blockSize)
        // product: REPLACE_BZ 1 block
        val productData = ByteArray(blockSize) { (255 - it % 256).toByte() }
        val productBz = bz2Compress(productData)
        // system: delta op, must be reported unsupported
        val systemImage = ByteArray(blockSize)

        val blobs = ByteArrayOutputStream()
        fun addBlob(data: ByteArray): Pair<Long, Long> {
            val offset = blobs.size().toLong()
            blobs.write(data)
            return offset to data.size.toLong()
        }
        val bootBlob = addBlob(bootData)
        val vendorBlob = addBlob(vendorXz)
        val productBlob = addBlob(productBz)

        var manifest = fieldVarint(1, blockSize.toLong()) // block_size
        manifest += fieldVarint(4, 0) // minor_version 0 = full payload
        manifest += fieldBytes(
            5, partition(
                "boot", bootImage,
                listOf(
                    operation(0, bootBlob.first, bootBlob.second, listOf(0L to 1L)),
                    operation(6, 0, 0, listOf(1L to 1L))
                )
            )
        )
        manifest += fieldBytes(
            5, partition(
                "vendor", vendorImage,
                listOf(
                    operation(
                        8, vendorBlob.first, vendorBlob.second,
                        listOf(0L to 1L, 2L to 1L)
                    )
                )
            )
        )
        manifest += fieldBytes(
            5, partition(
                "product", productData,
                listOf(operation(1, productBlob.first, productBlob.second, listOf(0L to 1L)))
            )
        )
        manifest += fieldBytes(
            5, partition(
                "system", systemImage,
                listOf(operation(4, 0, 0, listOf(0L to 1L))) // SOURCE_COPY
            )
        )

        val signature = ByteArray(16) { 0x5A }
        val header = ByteArrayOutputStream()
        header.write("CrAU".toByteArray(Charsets.US_ASCII))
        fun u64be(v: Long) {
            for (i in 7 downTo 0) header.write(((v ushr (i * 8)) and 0xFF).toInt())
        }
        fun u32be(v: Long) {
            for (i in 3 downTo 0) header.write(((v ushr (i * 8)) and 0xFF).toInt())
        }
        u64be(2) // format version
        u64be(manifest.size.toLong())
        u32be(signature.size.toLong())

        val payloadFile = File(dir, "payload.bin")
        payloadFile.outputStream().use { out ->
            out.write(header.toByteArray())
            out.write(manifest)
            out.write(signature)
            out.write(blobs.toByteArray())
        }
        return Fixture(
            payloadFile,
            mapOf("boot" to bootImage, "vendor" to vendorImage, "product" to productData)
        )
    }

    @Test
    fun extractsFullPayloadOperationsByteExact() {
        val dir = createTempDir()
        val fixture = buildFixture(dir)
        val info = PayloadBin.parse(fixture.payloadFile)
            ?: throw AssertionError("payload did not parse")
        assertEquals(4096L, info.blockSize)
        assertFalse(info.isDelta)
        assertEquals(4, info.partitions.size)

        for ((name, expected) in fixture.images) {
            val partition = info.partitions.first { it.name == name }
            assertTrue("$name should be extractable", partition.isExtractable)
            val outFile = File(dir, "$name.img")
            val result = PayloadExtractor.extract(fixture.payloadFile, info, partition, outFile)
            assertEquals(expected.size.toLong(), result.sizeBytes)
            assertEquals(true, result.hashVerified)
            assertArrayEquals("$name image mismatch", expected, outFile.readBytes())
            assertFalse(File(dir, "$name.img.part").exists())
        }
    }

    @Test
    fun deltaPartitionIsReportedUnsupported() {
        val dir = createTempDir()
        val fixture = buildFixture(dir)
        val info = PayloadBin.parse(fixture.payloadFile)!!
        val system = info.partitions.first { it.name == "system" }
        assertFalse(system.isExtractable)
        assertEquals(listOf("SOURCE_COPY"), system.unsupportedOps)
        try {
            PayloadExtractor.extract(fixture.payloadFile, info, system, File(dir, "system.img"))
            fail("delta extraction should have thrown")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("SOURCE_COPY"))
        }
        assertFalse(File(dir, "system.img").exists())
    }

    @Test
    fun cancellationLeavesNoPartialImage() {
        val dir = createTempDir()
        val fixture = buildFixture(dir)
        val info = PayloadBin.parse(fixture.payloadFile)!!
        val boot = info.partitions.first { it.name == "boot" }
        try {
            PayloadExtractor.extract(
                fixture.payloadFile, info, boot, File(dir, "boot.img"),
                isCancelled = { true }
            )
            fail("cancelled extraction should have thrown")
        } catch (e: PayloadExtractor.CancelledException) {
            // expected
        }
        assertFalse(File(dir, "boot.img").exists())
        assertFalse(File(dir, "boot.img.part").exists())
    }
}
