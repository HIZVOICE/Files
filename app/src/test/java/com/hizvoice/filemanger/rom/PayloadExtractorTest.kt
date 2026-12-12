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
 * Synthetic payload.bin fixture encoding a REALISTIC
 * DeltaArchiveManifest (update_metadata.proto field numbers), the
 * shape a real OTA generator emits:
 *
 *  - NO block_size field (3): proto default 4096 must apply
 *  - signatures_offset (4) + signatures_size (5) present with large
 *    values — these must not be misread as minor_version/partitions
 *    (the bug that showed Block size 0 / Partitions 0 on a real
 *    EvolutionX payload)
 *  - minor_version (12), partitions (13), then max_timestamp (14),
 *    dynamic_partition_metadata (15, with VABC fields),
 *    partial_update (16), apex_info (17), security_patch_level (18)
 *  - unknown future fields of every wire type (varint, fixed32,
 *    fixed64, length-delimited, packed varints, group) placed
 *    BEFORE the partitions, proving skipping never truncates them
 *  - PartitionUpdate extras: postinstall (2-4), old_partition_info
 *    (6, different size/hash — must not overwrite new), hash-tree /
 *    FEC (10-16), version (17), merge_operations (18),
 *    estimate_cow_size (19), estimate_op_count_max (20)
 *  - InstallOperation extras: src_extents (4), src_length (5),
 *    dst_length (7), data_sha256_hash (8), src_sha256_hash (9)
 *
 * Partitions: boot REPLACE+ZERO, system REPLACE_XZ (gap extent),
 * vendor REPLACE_BZ, product REPLACE, vbmeta REPLACE_XZ with a
 * sparse-hole dst extent, odm SOURCE_COPY (delta, unsupported).
 * Extraction is verified byte-for-byte incl. manifest SHA-256.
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

    private fun fieldFixed32(number: Int, value: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(varint(((number shl 3) or 5).toLong()))
        for (i in 0 until 4) out.write((value ushr (i * 8)) and 0xFF)
        return out.toByteArray()
    }

    private fun fieldFixed64(number: Int, value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(varint(((number shl 3) or 1).toLong()))
        for (i in 0 until 8) out.write(((value ushr (i * 8)) and 0xFF).toInt())
        return out.toByteArray()
    }

    /** Unknown proto2 group field: start tag, inner fields, end tag. */
    private fun fieldGroup(number: Int, inner: ByteArray): ByteArray =
        varint(((number shl 3) or 3).toLong()) + inner +
            varint(((number shl 3) or 4).toLong())

    private fun extent(startBlock: Long, numBlocks: Long): ByteArray =
        fieldVarint(1, startBlock) + fieldVarint(2, numBlocks) +
            fieldVarint(3, 7) // unknown future Extent field, must skip

    private fun operation(
        type: Int,
        dataOffset: Long,
        dataLength: Long,
        dstExtents: List<Pair<Long, Long>>
    ): ByteArray {
        var out = fieldVarint(1, type.toLong()) // type
        if (dataLength > 0) {
            out += fieldVarint(2, dataOffset) // data_offset
            out += fieldVarint(3, dataLength) // data_length
        }
        if (type == 4) { // SOURCE_COPY carries src_extents + src_length
            for ((start, count) in dstExtents) out += fieldBytes(4, extent(start, count))
            out += fieldVarint(5, dstExtents.sumOf { it.second } * blockSize)
        }
        for ((start, count) in dstExtents) {
            out += fieldBytes(6, extent(start, count)) // dst_extents
        }
        out += fieldVarint(7, dstExtents.sumOf { it.second } * blockSize) // dst_length
        out += fieldBytes(8, ByteArray(32) { 0xAB.toByte() }) // data_sha256_hash
        out += fieldBytes(9, ByteArray(32) { 0xCD.toByte() }) // src_sha256_hash
        out += fieldVarint(99, 4242) // unknown future field
        return out
    }

    private fun partition(
        name: String,
        image: ByteArray,
        operations: List<ByteArray>
    ): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256").digest(image)
        val newInfo = fieldVarint(1, image.size.toLong()) + fieldBytes(2, hash)
        // Old info with different size/hash: skipping field 6 must
        // leave the new_partition_info (7) values in place.
        val oldInfo = fieldVarint(1, 12345) + fieldBytes(2, ByteArray(32))
        var out = fieldBytes(1, name.toByteArray(Charsets.UTF_8)) // partition_name
        out += fieldVarint(2, 0) // run_postinstall
        out += fieldBytes(3, "bin/postinstall".toByteArray(Charsets.UTF_8))
        out += fieldBytes(4, "ext4".toByteArray(Charsets.UTF_8)) // filesystem_type
        out += fieldBytes(6, oldInfo) // old_partition_info
        out += fieldBytes(7, newInfo) // new_partition_info
        for (op in operations) out += fieldBytes(8, op) // operations
        out += fieldVarint(9, 1) // postinstall_optional
        out += fieldBytes(10, extent(0, 1)) // hash_tree_data_extent
        out += fieldBytes(11, extent(1, 1)) // hash_tree_extent
        out += fieldBytes(12, "sha256".toByteArray(Charsets.UTF_8))
        out += fieldBytes(13, ByteArray(16) { it.toByte() }) // hash_tree_salt
        out += fieldBytes(14, extent(0, 1)) // fec_data_extent
        out += fieldBytes(15, extent(2, 1)) // fec_extent
        out += fieldVarint(16, 2) // fec_roots
        out += fieldBytes(17, "1767225600".toByteArray(Charsets.UTF_8)) // version
        // merge_operations (18): CowMergeOperation type/src/dst
        out += fieldBytes(
            18,
            fieldVarint(1, 0) + fieldBytes(2, extent(0, 1)) + fieldBytes(3, extent(0, 1))
        )
        out += fieldVarint(19, 8L * 1024 * 1024) // estimate_cow_size
        out += fieldVarint(20, 1024) // estimate_op_count_max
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

    /**
     * Builds the fixture payload. By default this is the realistic
     * full-OTA shape: block_size absent, minor_version explicitly 0.
     * Pass minorVersion = null to omit it (proto default 0), a value
     * > 0 for a delta manifest, includeBlockSize to encode field 3.
     */
    private fun buildFixture(
        dir: File,
        minorVersion: Long? = 0L,
        includeBlockSize: Boolean = false
    ): Fixture {
        val random = Random(42)
        // boot: REPLACE 1 block (short data, zero-padded) + ZERO 1 block
        val bootData = ByteArray(3000) { random.nextInt(256).toByte() }
        val bootImage = ByteArray(2 * blockSize)
        bootData.copyInto(bootImage)
        // system: REPLACE_XZ across 2 extents (blocks 0 and 2, gap block 1 zero)
        val systemData = ByteArray(2 * blockSize) { (it % 251).toByte() }
        val systemXz = xzCompress(systemData)
        val systemImage = ByteArray(3 * blockSize)
        systemData.copyInto(systemImage, 0, 0, blockSize)
        systemData.copyInto(systemImage, 2 * blockSize, blockSize, 2 * blockSize)
        // vendor: REPLACE_BZ 1 block
        val vendorData = ByteArray(blockSize) { (255 - it % 256).toByte() }
        val vendorBz = bz2Compress(vendorData)
        // product: REPLACE, size NOT a block multiple — extraction
        // must truncate the final block's zero padding back to the
        // manifest size or the SHA-256 check fails.
        val productData = ByteArray(3000) { (it * 7 % 256).toByte() }
        // vbmeta: REPLACE_XZ, sparse-hole extent then block 1. The
        // hole's stream bytes (0xFF block) must be consumed, not
        // written; block 0 of the image stays zero.
        val vbmetaBlock = ByteArray(blockSize) { (it % 13).toByte() }
        val vbmetaStream = ByteArray(blockSize) { 0xFF.toByte() } + vbmetaBlock
        val vbmetaXz = xzCompress(vbmetaStream)
        val vbmetaImage = ByteArray(2 * blockSize)
        vbmetaBlock.copyInto(vbmetaImage, blockSize)
        // odm: delta op, must be reported unsupported
        val odmImage = ByteArray(blockSize)

        val blobs = ByteArrayOutputStream()
        fun addBlob(data: ByteArray): Pair<Long, Long> {
            val offset = blobs.size().toLong()
            blobs.write(data)
            return offset to data.size.toLong()
        }
        val bootBlob = addBlob(bootData)
        val systemBlob = addBlob(systemXz)
        val vendorBlob = addBlob(vendorBz)
        val productBlob = addBlob(productData)
        val vbmetaBlob = addBlob(vbmetaXz)

        var manifest = ByteArray(0)
        if (includeBlockSize) {
            manifest += fieldVarint(3, blockSize.toLong()) // block_size
        }
        // signatures_offset/size: large values that a parser reading
        // fields 4/5 as minor_version/partitions would choke on.
        manifest += fieldVarint(4, blobs.size().toLong())
        manifest += fieldVarint(5, 256)
        if (minorVersion != null) {
            manifest += fieldVarint(12, minorVersion) // minor_version
        }
        // Unknown future fields BEFORE partitions, every wire type.
        manifest += fieldVarint(99, 123456789)
        manifest += fieldBytes(100, ByteArray(17) { it.toByte() })
        manifest += fieldFixed32(101, 0x11223344)
        manifest += fieldFixed64(102, 0x0102030405060708L)
        // Packed repeated varints are length-delimited on the wire.
        manifest += fieldBytes(103, varint(1) + varint(2) + varint(300))
        manifest += fieldGroup(104, fieldVarint(1, 5) + fieldBytes(2, ByteArray(3)))
        // partitions (13)
        manifest += fieldBytes(
            13, partition(
                "boot", bootImage,
                listOf(
                    operation(0, bootBlob.first, bootBlob.second, listOf(0L to 1L)),
                    operation(6, 0, 0, listOf(1L to 1L)) // ZERO
                )
            )
        )
        manifest += fieldBytes(
            13, partition(
                "system", systemImage,
                listOf(
                    operation(
                        8, systemBlob.first, systemBlob.second, // REPLACE_XZ
                        listOf(0L to 1L, 2L to 1L)
                    )
                )
            )
        )
        manifest += fieldBytes(
            13, partition(
                "vendor", vendorData,
                listOf(operation(1, vendorBlob.first, vendorBlob.second, listOf(0L to 1L)))
            )
        )
        manifest += fieldBytes(
            13, partition(
                "product", productData,
                listOf(operation(0, productBlob.first, productBlob.second, listOf(0L to 1L)))
            )
        )
        manifest += fieldBytes(
            13, partition(
                "vbmeta", vbmetaImage,
                listOf(
                    operation(
                        8, vbmetaBlob.first, vbmetaBlob.second,
                        listOf(-1L to 1L, 1L to 1L) // sparse hole, then block 1
                    )
                )
            )
        )
        manifest += fieldBytes(
            13, partition(
                "odm", odmImage,
                listOf(operation(4, 0, 0, listOf(0L to 1L))) // SOURCE_COPY
            )
        )
        // Trailing real fields after partitions.
        manifest += fieldVarint(14, 1767225600) // max_timestamp
        val dynamicGroup = fieldBytes(1, "group_a".toByteArray(Charsets.UTF_8)) +
            fieldVarint(2, 4L * 1024 * 1024 * 1024) +
            fieldBytes(3, "system".toByteArray(Charsets.UTF_8)) +
            fieldBytes(3, "vendor".toByteArray(Charsets.UTF_8)) +
            fieldBytes(3, "product".toByteArray(Charsets.UTF_8))
        val dynamicMetadata = fieldBytes(1, dynamicGroup) + // groups
            fieldVarint(2, 1) + // snapshot_enabled
            fieldVarint(3, 1) + // vabc_enabled
            fieldBytes(4, "lz4".toByteArray(Charsets.UTF_8)) + // vabc_compression_param
            fieldVarint(5, 2) + // cow_version
            fieldBytes(6, fieldVarint(1, 1) + fieldVarint(2, 1)) + // vabc_feature_set
            fieldVarint(7, 65536) // compression_factor
        manifest += fieldBytes(15, dynamicMetadata) // dynamic_partition_metadata
        manifest += fieldVarint(16, 0) // partial_update
        val apexInfo = fieldBytes(1, "com.example.apex".toByteArray(Charsets.UTF_8)) +
            fieldVarint(2, 123) + fieldVarint(3, 1) + fieldVarint(4, 1048576)
        manifest += fieldBytes(17, apexInfo) // apex_info
        manifest += fieldBytes(18, "2026-12-05".toByteArray(Charsets.UTF_8))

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
            mapOf(
                "boot" to bootImage,
                "system" to systemImage,
                "vendor" to vendorData,
                "product" to productData,
                "vbmeta" to vbmetaImage
            )
        )
    }

    @Test
    fun realisticFullPayloadParsesAndExtractsByteExact() {
        val dir = createTempDir()
        val fixture = buildFixture(dir) // no block_size field, minor_version 0
        val info = PayloadBin.parse(fixture.payloadFile)
            ?: throw AssertionError("payload did not parse")
        // Absent block_size must default to 4096, never 0.
        assertEquals(4096L, info.blockSize)
        assertEquals(0L, info.minorVersion)
        assertFalse(info.isDelta)
        assertEquals(
            listOf("boot", "system", "vendor", "product", "vbmeta", "odm"),
            info.partitions.map { it.name }
        )
        // Sizes/hashes come from new_partition_info, not old (field 6).
        for ((name, expected) in fixture.images) {
            val partition = info.partitions.first { it.name == name }
            assertEquals("$name size", expected.size.toLong(), partition.sizeBytes)
            assertEquals(
                "$name hash",
                MessageDigest.getInstance("SHA-256").digest(expected)
                    .joinToString("") { "%02x".format(it) },
                partition.hashHex
            )
        }
        assertEquals(
            listOf(0, 6),
            info.partitions.first { it.name == "boot" }.operations.map { it.type }
        )
        assertEquals(
            listOf(8),
            info.partitions.first { it.name == "system" }.operations.map { it.type }
        )
        assertEquals(
            listOf(1),
            info.partitions.first { it.name == "vendor" }.operations.map { it.type }
        )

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
    fun explicitBlockSizeAndAbsentMinorVersion() {
        val dir = createTempDir()
        val fixture = buildFixture(dir, minorVersion = null, includeBlockSize = true)
        val info = PayloadBin.parse(fixture.payloadFile)
            ?: throw AssertionError("payload did not parse")
        assertEquals(4096L, info.blockSize)
        // Absent minor_version defaults to 0 = full payload.
        assertEquals(0L, info.minorVersion)
        assertFalse(info.isDelta)
        assertEquals(6, info.partitions.size)
    }

    @Test
    fun deltaManifestIsDetectedAndPartitionsStillParse() {
        val dir = createTempDir()
        val fixture = buildFixture(dir, minorVersion = 9)
        val info = PayloadBin.parse(fixture.payloadFile)
            ?: throw AssertionError("payload did not parse")
        assertEquals(4096L, info.blockSize)
        assertEquals(9L, info.minorVersion)
        assertTrue(info.isDelta)
        assertEquals(6, info.partitions.size)
        // Per-partition honesty: SOURCE_COPY needs the source image,
        // a full REPLACE/ZERO partition in a delta payload does not.
        val odm = info.partitions.first { it.name == "odm" }
        assertFalse(odm.isExtractable)
        assertEquals(listOf("SOURCE_COPY"), odm.unsupportedOps)
        val boot = info.partitions.first { it.name == "boot" }
        assertTrue(boot.isExtractable)
        val outFile = File(dir, "boot.img")
        val result = PayloadExtractor.extract(fixture.payloadFile, info, boot, outFile)
        assertEquals(true, result.hashVerified)
        assertArrayEquals(fixture.images.getValue("boot"), outFile.readBytes())
    }

    @Test
    fun deltaPartitionIsReportedUnsupported() {
        val dir = createTempDir()
        val fixture = buildFixture(dir)
        val info = PayloadBin.parse(fixture.payloadFile)!!
        val odm = info.partitions.first { it.name == "odm" }
        assertFalse(odm.isExtractable)
        assertEquals(listOf("SOURCE_COPY"), odm.unsupportedOps)
        try {
            PayloadExtractor.extract(fixture.payloadFile, info, odm, File(dir, "odm.img"))
            fail("delta extraction should have thrown")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("SOURCE_COPY"))
        }
        assertFalse(File(dir, "odm.img").exists())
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
