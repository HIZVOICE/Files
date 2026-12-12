package com.hizvoice.filemanger.rom

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/** One extent (run of blocks) inside a partition image. */
data class PayloadExtent(
    val startBlock: Long,
    val numBlocks: Long
)

/** One InstallOperation from a partition's operation list. */
data class PayloadOperation(
    val type: Int,
    val dataOffset: Long,
    val dataLength: Long,
    val dstExtents: List<PayloadExtent>
) {
    val typeName: String get() = PayloadBin.operationName(type)
    val isSupported: Boolean get() = type in PayloadBin.SUPPORTED_OPS
}

/** One partition entry from a payload.bin manifest. */
data class PayloadPartition(
    val name: String,
    val sizeBytes: Long,
    val hashHex: String,
    val operations: List<PayloadOperation> = emptyList()
) {
    /** Operation types this build cannot apply (delta/source ops). */
    val unsupportedOps: List<String>
        get() = operations.filter { !it.isSupported }.map { it.typeName }.distinct()

    val isExtractable: Boolean get() = operations.isNotEmpty() && unsupportedOps.isEmpty()
}

/** Parsed payload.bin header + manifest summary. */
data class PayloadInfo(
    val formatVersion: Long,
    val manifestSize: Long,
    val minorVersion: Long,
    val blockSize: Long,
    val partitions: List<PayloadPartition>,
    /** Absolute file offset where operation data blobs begin. */
    val dataStartOffset: Long = 0L
) {
    val isDelta: Boolean get() = minorVersion > 0
    val totalPartitionBytes: Long get() = partitions.sumOf { it.sizeBytes }
}

/**
 * payload.bin reader + extractor (V1.0 listing, V1.0.4 extraction).
 *
 * Parses the AOSP OTA payload header ("CrAU" magic, format version,
 * manifest size, metadata signature size) and walks the
 * DeltaArchiveManifest protobuf with a minimal field reader (no
 * codegen): block size (field 1), minor version (field 4; > 0 means
 * delta payload), partitions (field 5: name 1, new-partition info 7,
 * operations 8). InstallOperation fields: type 1, data_offset 2,
 * data_length 3, dst_extents 6 (Extent: start_block 1, num_blocks 2).
 * Field numbers and operation semantics cross-checked against AOSP
 * system/update_engine update_metadata.proto and the payload-dumper-go
 * (ssut) / payload_dumper (vm03) implementations on GitHub.
 *
 * Extraction applies the full-payload operation family — REPLACE,
 * REPLACE_BZ (bzip2), REPLACE_XZ (xz), ZERO, DISCARD — streaming from
 * the payload file into the output image extent by extent, so memory
 * use stays flat regardless of partition size. Delta operations
 * (SOURCE_COPY, SOURCE_BSDIFF, BROTLI_BSDIFF, PUFFDIFF, ZUCCHINI,
 * LZ4DIFF_*) need the source partitions and are reported honestly as
 * unsupported instead of producing a corrupt image.
 */
object PayloadBin {

    // InstallOperation.Type values (update_metadata.proto).
    const val OP_REPLACE = 0
    const val OP_REPLACE_BZ = 1
    const val OP_ZERO = 6
    const val OP_DISCARD = 7
    const val OP_REPLACE_XZ = 8

    val SUPPORTED_OPS = setOf(OP_REPLACE, OP_REPLACE_BZ, OP_ZERO, OP_DISCARD, OP_REPLACE_XZ)

    fun operationName(type: Int): String = when (type) {
        0 -> "REPLACE"
        1 -> "REPLACE_BZ"
        2 -> "MOVE"
        3 -> "BSDIFF"
        4 -> "SOURCE_COPY"
        5 -> "SOURCE_BSDIFF"
        6 -> "ZERO"
        7 -> "DISCARD"
        8 -> "REPLACE_XZ"
        9 -> "PUFFDIFF"
        10 -> "BROTLI_BSDIFF"
        11 -> "ZUCCHINI"
        12 -> "LZ4DIFF_BSDIFF"
        13 -> "LZ4DIFF_PUFFDIFF"
        else -> "UNKNOWN($type)"
    }

    private val MAGIC = byteArrayOf('C'.code.toByte(), 'r'.code.toByte(), 'A'.code.toByte(), 'U'.code.toByte())

    fun isPayloadBin(file: File): Boolean {
        if (file.name.equals("payload.bin", ignoreCase = true)) return true
        return try {
            FileInputStream(file).use { input ->
                val head = ByteArray(4)
                input.read(head) == 4 && head.contentEquals(MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun readU64BE(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return value
    }

    private fun readU32BE(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return value
    }

    /** Minimal protobuf field walker over a byte range. */
    private class ProtoReader(private val bytes: ByteArray, start: Int, private val end: Int) {
        var pos: Int = start

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < end) {
                val b = bytes[pos++].toInt()
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) break
            }
            return result
        }

        /** Next field number + wire type, or null at end. */
        fun nextField(): Pair<Int, Int>? {
            if (pos >= end) return null
            val tag = readVarint()
            return (tag ushr 3).toInt() to (tag and 0x7).toInt()
        }

        fun readLengthDelimited(): ByteArray {
            val length = readVarint().toInt()
            val from = pos
            pos += length
            return bytes.copyOfRange(from, minOf(pos, end))
        }

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> {
                    val length = readVarint().toInt()
                    pos += length
                }
                5 -> pos += 4
                else -> pos = end
            }
        }
    }

    private fun parseExtent(bytes: ByteArray): PayloadExtent {
        val reader = ProtoReader(bytes, 0, bytes.size)
        var startBlock = 0L
        var numBlocks = 0L
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            when {
                field == 1 && wire == 0 -> startBlock = reader.readVarint()
                field == 2 && wire == 0 -> numBlocks = reader.readVarint()
                else -> reader.skip(wire)
            }
        }
        return PayloadExtent(startBlock, numBlocks)
    }

    private fun parseOperation(bytes: ByteArray): PayloadOperation {
        val reader = ProtoReader(bytes, 0, bytes.size)
        var type = -1
        var dataOffset = 0L
        var dataLength = 0L
        val dstExtents = mutableListOf<PayloadExtent>()
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            when {
                field == 1 && wire == 0 -> type = reader.readVarint().toInt()
                field == 2 && wire == 0 -> dataOffset = reader.readVarint()
                field == 3 && wire == 0 -> dataLength = reader.readVarint()
                field == 6 && wire == 2 -> dstExtents += parseExtent(reader.readLengthDelimited())
                else -> reader.skip(wire)
            }
        }
        return PayloadOperation(type, dataOffset, dataLength, dstExtents)
    }

    private fun parsePartition(bytes: ByteArray): PayloadPartition? {
        val reader = ProtoReader(bytes, 0, bytes.size)
        var name = ""
        var size = 0L
        var hash = ""
        val operations = mutableListOf<PayloadOperation>()
        while (true) {
            val (field, wire) = reader.nextField() ?: break
            when {
                field == 1 && wire == 2 -> name = String(reader.readLengthDelimited(), Charsets.UTF_8)
                field == 7 && wire == 2 -> {
                    // PartitionInfo: 1 = size (varint), 2 = hash (bytes)
                    val info = reader.readLengthDelimited()
                    val infoReader = ProtoReader(info, 0, info.size)
                    while (true) {
                        val (infoField, infoWire) = infoReader.nextField() ?: break
                        when {
                            infoField == 1 && infoWire == 0 -> size = infoReader.readVarint()
                            infoField == 2 && infoWire == 2 ->
                                hash = infoReader.readLengthDelimited()
                                    .joinToString("") { "%02x".format(it) }
                            else -> infoReader.skip(infoWire)
                        }
                    }
                }
                field == 8 && wire == 2 -> operations += parseOperation(reader.readLengthDelimited())
                else -> reader.skip(wire)
            }
        }
        return if (name.isEmpty()) null else PayloadPartition(name, size, hash, operations)
    }

    /** Parses [file]; returns null when it is not a readable payload.bin. */
    fun parse(file: File): PayloadInfo? = try {
        FileInputStream(file).use { input ->
            val header = ByteArray(24)
            if (input.read(header) < 24) return null
            if (!header.copyOfRange(0, 4).contentEquals(MAGIC)) return null
            val version = readU64BE(header, 4)
            val manifestSize = readU64BE(header, 12)
            val signatureSize = if (version >= 2) readU32BE(header, 20) else 0L
            if (manifestSize <= 0 || manifestSize > 64L * 1024 * 1024) return null
            val manifest = ByteArray(manifestSize.toInt())
            var read = 0
            while (read < manifest.size) {
                val n = input.read(manifest, read, manifest.size - read)
                if (n < 0) break
                read += n
            }
            if (read < manifest.size) return null
            val reader = ProtoReader(manifest, 0, manifest.size)
            var blockSize = 0L
            var minorVersion = 0L
            val partitions = mutableListOf<PayloadPartition>()
            while (true) {
                val (field, wire) = reader.nextField() ?: break
                when {
                    field == 1 && wire == 0 -> blockSize = reader.readVarint()
                    field == 4 && wire == 0 -> minorVersion = reader.readVarint()
                    field == 5 && wire == 2 -> {
                        parsePartition(reader.readLengthDelimited())?.let { partitions += it }
                    }
                    else -> reader.skip(wire)
                }
            }
            // Operation data blobs start after header + manifest +
            // metadata signature (update_metadata.proto file layout).
            val dataStart = 24L + manifestSize + signatureSize
            PayloadInfo(version, manifestSize, minorVersion, blockSize, partitions, dataStart)
        }
    } catch (_: Exception) {
        null
    }
}

/** Result of one successful partition extraction. */
data class PayloadExtractResult(
    val file: File,
    val sizeBytes: Long,
    val sha256Hex: String,
    /** true/false when the manifest carried a hash; null when it did not. */
    val hashVerified: Boolean?
)

/**
 * Streaming partition extractor. Writes to a ".part" sibling first and
 * renames on success, so a cancelled/failed run never leaves a
 * half-written image that looks complete. All offsets are Long; the
 * output is pre-sized to the partition size so blocks no operation
 * touches read back as zeros, matching update_engine semantics.
 */
object PayloadExtractor {

    class CancelledException : IOException("Extraction cancelled")

    private const val BUFFER = 256 * 1024

    fun extract(
        payload: File,
        info: PayloadInfo,
        partition: PayloadPartition,
        outFile: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): PayloadExtractResult {
        if (!partition.isExtractable) {
            throw IOException(
                "Partition ${partition.name} needs delta operations " +
                    "(${partition.unsupportedOps.joinToString()}) which require " +
                    "the source partitions — not supported."
            )
        }
        val blockSize = if (info.blockSize > 0) info.blockSize else 4096L
        val extentBytes = partition.operations.sumOf { op ->
            op.dstExtents.sumOf { it.numBlocks * blockSize }
        }
        val imageSize = if (partition.sizeBytes > 0) partition.sizeBytes else extentBytes
        outFile.parentFile?.mkdirs()
        val partFile = File(outFile.parentFile, outFile.name + ".part")
        var written = 0L
        try {
            RandomAccessFile(payload, "r").use { payloadRaf ->
                RandomAccessFile(partFile, "rw").use { out ->
                    out.setLength(imageSize)
                    val buffer = ByteArray(BUFFER)
                    val zeroBuffer = ByteArray(BUFFER)
                    for (op in partition.operations) {
                        if (isCancelled()) throw CancelledException()
                        val capacity = op.dstExtents.sumOf { it.numBlocks * blockSize }
                        val dataStream: InputStream? = when (op.type) {
                            PayloadBin.OP_ZERO, PayloadBin.OP_DISCARD -> null
                            else -> {
                                val raw = object : InputStream() {
                                    private var pos = info.dataStartOffset + op.dataOffset
                                    private val end = pos + op.dataLength
                                    override fun read(): Int {
                                        if (pos >= end) return -1
                                        payloadRaf.seek(pos)
                                        val b = payloadRaf.read()
                                        if (b >= 0) pos++
                                        return b
                                    }
                                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                                        if (pos >= end) return -1
                                        val wanted = minOf(len.toLong(), end - pos).toInt()
                                        payloadRaf.seek(pos)
                                        val n = payloadRaf.read(b, off, wanted)
                                        if (n > 0) pos += n
                                        return n
                                    }
                                }
                                when (op.type) {
                                    PayloadBin.OP_REPLACE -> raw
                                    PayloadBin.OP_REPLACE_XZ -> XZInputStream(raw)
                                    PayloadBin.OP_REPLACE_BZ -> BZip2CompressorInputStream(raw)
                                    else -> throw IOException("Unsupported operation ${op.typeName}")
                                }
                            }
                        }
                        var opWritten = 0L
                        for (extent in op.dstExtents) {
                            var extentRemaining = extent.numBlocks * blockSize
                            out.seek(extent.startBlock * blockSize)
                            while (extentRemaining > 0) {
                                if (isCancelled()) throw CancelledException()
                                val chunk = minOf(BUFFER.toLong(), extentRemaining).toInt()
                                if (dataStream == null) {
                                    out.write(zeroBuffer, 0, chunk)
                                    extentRemaining -= chunk
                                    opWritten += chunk
                                } else {
                                    val n = dataStream.read(buffer, 0, chunk)
                                    if (n < 0) {
                                        // Data shorter than extents: zero-pad
                                        // to block size (update_engine rule).
                                        out.write(zeroBuffer, 0, chunk)
                                        extentRemaining -= chunk
                                        opWritten += chunk
                                    } else if (n > 0) {
                                        out.write(buffer, 0, n)
                                        extentRemaining -= n
                                        opWritten += n
                                    }
                                }
                                onProgress(written + opWritten, extentBytes)
                            }
                        }
                        // A decompressor producing more than the extents
                        // hold means a corrupt/mismatched payload.
                        if (dataStream != null && dataStream.read() >= 0) {
                            throw IOException(
                                "${partition.name}: ${op.typeName} data is larger " +
                                    "than its destination extents (capacity $capacity bytes)"
                            )
                        }
                        written += opWritten
                        onProgress(written, extentBytes)
                    }
                }
            }
            if (isCancelled()) throw CancelledException()
            val sha = sha256Hex(partFile)
            val verified = if (partition.hashHex.isEmpty()) null
                else sha.equals(partition.hashHex, ignoreCase = true)
            if (verified == false) {
                throw IOException(
                    "${partition.name}: SHA-256 mismatch after extraction " +
                        "(manifest ${partition.hashHex.take(16)}…, got ${sha.take(16)}…)"
                )
            }
            if (outFile.exists()) outFile.delete()
            if (!partFile.renameTo(outFile)) {
                partFile.copyTo(outFile, overwrite = true)
                partFile.delete()
            }
            return PayloadExtractResult(outFile, imageSize, sha, verified)
        } catch (e: Exception) {
            partFile.delete()
            throw e
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
