package com.hizvoice.filemanger.rom

import java.io.File
import java.io.FileInputStream

/** One partition entry from a payload.bin manifest. */
data class PayloadPartition(
    val name: String,
    val sizeBytes: Long,
    val hashHex: String
)

/** Parsed payload.bin header + manifest summary. */
data class PayloadInfo(
    val formatVersion: Long,
    val manifestSize: Long,
    val minorVersion: Long,
    val blockSize: Long,
    val partitions: List<PayloadPartition>
) {
    val isDelta: Boolean get() = minorVersion > 0
    val totalPartitionBytes: Long get() = partitions.sumOf { it.sizeBytes }
}

/**
 * payload.bin reader (V1.0, listing scope).
 *
 * Parses the AOSP OTA payload header ("CrAU" magic, format version,
 * manifest size) and walks the DeltaArchiveManifest protobuf with a
 * minimal field reader (no codegen): partition names (field 5 → 1),
 * new-partition sizes + SHA-256 hashes (field 5 → 7 → 1/2), block
 * size (field 1) and minor version (field 4; > 0 means delta payload).
 *
 * Partition *extraction* is not in V1.0: applying operations needs
 * brotli/xz decompression and delta source partitions. The reader
 * lists and verifies metadata honestly instead of pretending.
 */
object PayloadBin {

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

    private fun parsePartition(bytes: ByteArray): PayloadPartition? {
        val reader = ProtoReader(bytes, 0, bytes.size)
        var name = ""
        var size = 0L
        var hash = ""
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
                else -> reader.skip(wire)
            }
        }
        return if (name.isEmpty()) null else PayloadPartition(name, size, hash)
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
            // signatureSize is part of the header layout; referenced so
            // future extraction work knows where operations begin.
            PayloadInfo(version, manifestSize, minorVersion, blockSize, partitions)
                .also { require(signatureSize >= 0) }
        }
    } catch (_: Exception) {
        null
    }
}
