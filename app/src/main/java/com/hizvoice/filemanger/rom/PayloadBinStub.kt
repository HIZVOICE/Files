package com.hizvoice.filemanger.rom

import java.io.File

/**
 * TODO V1 — payload.bin reader for AOSP ROMs (NOT implemented yet).
 * This is the headline feature in the locked spec, so it gets its own module.
 *
 * Plan:
 * - Parse payload.bin (AOSP OTA payload): header, manifest, partition list,
 *   sizes + hashes per partition. Show the partition list in Browse.
 * - Extract a single partition on demand. Delta payloads need the source
 *   partitions — note that limit in the UI, do not silently fail.
 * - For any other .bin file, show a hex view instead of pretending to parse it.
 * - Pure Kotlin first (no native code in V1); move to a Rust/C++ core in V2
 *   if parsing is too slow on large ROMs.
 *
 * This stub exists so the UI can call it without crashing. It does nothing yet.
 */
data class PayloadPartition(val name: String, val sizeBytes: Long, val hash: String)

object PayloadBinStub {
    fun isPayloadBin(file: File): Boolean =
        file.name.equals("payload.bin", ignoreCase = true)

    fun listPartitions(file: File): List<PayloadPartition> {
        // TODO V1: parse the payload.bin manifest and return real partitions.
        throw UnsupportedOperationException("payload.bin reader is a V1 TODO — see README roadmap")
    }
}
