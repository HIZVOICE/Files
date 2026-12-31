package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** V1.5.47 Kitchen safety gates (audit 2026-12-31). */
class V1547KitchenSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun read(path: String): String {
        val roots = listOf(
            File("app/src/main/java/com/hizvoice/filemanger"),
            File("src/main/java/com/hizvoice/filemanger")
        )
        val base = roots.firstOrNull { it.isDirectory }
            ?: fail("source root not found").let { roots[0] }
        return File(base, path).readText()
    }

    @Test fun versionGates() {
        val gradle = listOf(
            File("app/build.gradle.kts"),
            File("build.gradle.kts")
        ).first { it.isFile }.readText()
        assertTrue(gradle.contains("versionCode = 72"))
        assertTrue(gradle.contains("versionName = \"1.5.47\""))
        assertTrue(
            read("ui/settings/SettingsScreen.kt")
                .contains("Files 1.5.47")
        )
    }

    // 1. Stale project reuse.
    @Test fun projectKeyedByFullSourceIdentity() {
        val storage = tmp.newFolder("storage")
        val a = File(tmp.newFolder("romA"), "system.img")
            .apply { writeText("AAAA") }
        val b = File(tmp.newFolder("romB"), "system.img")
            .apply { writeText("BBBBBB") }
        val project = KitchenOutputs.newProjectDir(storage, a)
        File(project, "kitchen.txt").writeText(
            "kind=ext4\n" + KitchenOutputs
                .identityManifestLines(a).joinToString("\n")
        )
        assertEquals(
            project, KitchenOutputs.latestProjectFor(storage, a)
        )
        // Same basename, different source: never reused.
        assertNull(KitchenOutputs.latestProjectFor(storage, b))
        val warn = KitchenOutputs
            .projectMismatchWarning(storage, b)
        assertNotNull(warn)
        assertTrue(warn!!.contains("NOT reused"))
        // Legacy basename-only project never matches.
        val legacy = KitchenOutputs.newProjectDir(storage, b)
        File(legacy, "kitchen.txt")
            .writeText("kind=ext4\nsource=system.img\n")
        assertNull(KitchenOutputs.latestProjectFor(storage, b))
    }

    @Test fun reUnpackCleansNoGhostsHandEditsAside() {
        val a = File(tmp.root, "a.dtb")
            .apply { writeBytes(ByteArray(500) { 1 }) }
        val b = File(tmp.root, "b.dtb")
            .apply { writeBytes(ByteArray(300) { 2 }) }
        val dtbo2 = File(tmp.root, "dtbo.img")
        Kitchen.buildDtbo(listOf(a, b), dtbo2)
        val project = File(tmp.root, "dtbo-kitchen")
        Kitchen.unpack(dtbo2, project)
        assertTrue(File(project, "parts/dtbo_1.dtb").isFile)
        File(project, "fs_config.txt").writeText("hand\n")
        File(project, "parts/ghost.img").writeText("ghost")
        // Re-unpack a 1-entry dtbo into the same folder.
        val dtbo1 = File(tmp.root, "dtbo1.img")
        Kitchen.buildDtbo(listOf(a), dtbo1)
        val summary = Kitchen.unpack(dtbo1, project)
        assertFalse(File(project, "parts/dtbo_1.dtb").exists())
        assertFalse(File(project, "parts/ghost.img").exists())
        assertTrue(
            File(project, "fs_config.hand-edited.txt")
                .readText().contains("hand")
        )
        assertTrue(summary.contains("cleaned"))
        assertTrue(summary.contains("hand-edited"))
    }

    // 2. Boot AVB footer size + descriptor name.
    @Test fun partitionSizeNeverSilentlyFileSize() {
        // Trimmed/unknown: explicit default + warning.
        val small = File(tmp.root, "camellia-boot.img")
            .apply { writeBytes(ByteArray(100_000) { 3 }) }
        val unknown = AvbTool.resolvePartitionSize(
            small, null, small.length()
        )
        assertEquals(16L * 1024 * 1024, unknown.size)
        assertNotNull(unknown.warning)
        assertTrue(unknown.warning!!.contains("unknown"))
        assertTrue(unknown.source.contains("explicit default"))
        // Confirmed size wins.
        val confirmed = AvbTool.resolvePartitionSize(
            small, 64L * 1024 * 1024, small.length()
        )
        assertEquals(64L * 1024 * 1024, confirmed.size)
        assertNull(confirmed.warning)
        // MiB-aligned signed dump: footer at end = size.
        val signed = File(tmp.root, "boot.img")
        AvbTool.addHashFooter(
            small, signed, "boot", 32L * 1024 * 1024,
            salt = ByteArray(32) { 1 }
        )
        val captured = AvbTool.resolvePartitionSize(
            signed, null, 100_000
        )
        assertEquals(32L * 1024 * 1024, captured.size)
        assertNull(captured.warning)
        // Footer placement verified at partition size.
        assertTrue(
            AvbTool.verifyHashFooter(signed, 32L * 1024 * 1024)
                .contains("footer at end")
        )
        try {
            AvbTool.verifyHashFooter(signed, 64L * 1024 * 1024)
            fail("wrong partition size must fail placement")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("placement"))
        }
        // Descriptor name from type, not filename.
        val (name, warn) =
            AvbTool.descriptorName("boot", small)
        assertEquals("boot", name)
        assertNotNull(warn)
        assertEquals(
            "init_boot",
            AvbTool.descriptorName(
                "boot", File("init_boot.img")
            ).first
        )
        assertEquals(
            "vendor_boot",
            AvbTool.descriptorName(
                "vendor_boot", File("whatever.img")
            ).first
        )
        assertEquals(
            "dtbo",
            AvbTool.descriptorName("dtbo", File("x.img")).first
        )
        val (unknownName, unknownWarn) =
            AvbTool.descriptorName("unknown", File("mystery.img"))
        assertEquals("mystery", unknownName)
        assertTrue(unknownWarn!!.contains("guessed"))
    }

    // 3. Super geometry preserved / invented warned.
    @Test fun superGeometryPreservedOrWarned() {
        val geo = SuperGeometry(
            metadataMaxSize = 65536, metadataSlots = 3,
            logicalBlockSize = 4096,
            devices = listOf(
                SuperDevice("super", 8L shl 30, 2048)
            ),
            groups = listOf(
                SuperGroup("group_a", 4L shl 30),
                SuperGroup("group_b", 4L shl 30)
            ),
            partitions = listOf(
                SuperPartition(
                    "system_a", 2L shl 30, emptyList(),
                    "group_a", attributes = 1
                ),
                SuperPartition(
                    "vendor_a", 1L shl 30, emptyList(),
                    "group_a", attributes = 0
                )
            )
        )
        // Encode/decode round-trip.
        val decoded = Kitchen.decodeSuperGeometry(
            Kitchen.encodeSuperGeometry(geo)
        )!!
        assertEquals(3L, decoded.metadataSlots)
        assertEquals(8L shl 30, decoded.devices[0].size)
        assertEquals(
            listOf("group_a", "group_b"),
            decoded.groups.map { it.name }
        )
        assertTrue(decoded.partitions[0].readonly)
        val img = File(tmp.root, "system_a.img")
            .apply { writeBytes(ByteArray(4096)) }
        val dest = File(tmp.root, "super-out.img")
        val preserved = Kitchen.superLpmakeArgs(
            listOf(img), decoded, dest
        )
        assertTrue(preserved.preserved)
        val joined = preserved.args.joinToString(" ")
        assertTrue(joined.contains("--metadata-slots 3"))
        assertTrue(joined.contains("--device super:${8L shl 30}"))
        assertTrue(joined.contains("--group group_b:"))
        assertTrue(
            joined.contains(
                "--partition system_a:readonly:" +
                    "${2L shl 30}:group_a"
            )
        )
        assertTrue(
            preserved.warnings.any { it.contains("vendor_a") }
        )
        // No geometry: invented + plain warning.
        val invented = Kitchen.superLpmakeArgs(
            listOf(img), null, dest
        )
        assertFalse(invented.preserved)
        assertTrue(
            invented.warnings.any {
                it.contains("INVENTED") &&
                    it.contains("UNVERIFIED")
            }
        )
    }

    // 4. ext4/EROFS metadata, symlinks, added files.
    @Test fun fsConfigMetadataSymlinkAndAddedFiles() {
        val project = File(tmp.root, "system-kitchen")
            .apply { mkdirs() }
        val tree = File(project, "tree").apply { mkdirs() }
        File(tree, "bin").mkdirs()
        File(tree, "bin/tool").writeText("x")
        Files.createSymbolicLink(
            File(tree, "bin/sh").toPath(),
            java.nio.file.Paths.get("tool")
        )
        File(project, "tree-metadata.txt").writeText(
            "/bin 0 2000 0755\n/bin/tool 0 2000 0755\n" +
                "/bin/sh 0 2000 0777 symlink=tool\n"
        )
        val report =
            Kitchen.refreshFsConfigAndContexts(project, tree)
        val fs = File(project, "fs_config.txt").readText()
        assertTrue(fs.contains("/bin/tool 0 2000 0755"))
        assertTrue(fs.contains("/bin/sh 0 2000 0777"))
        assertEquals(1, report.symlinks)
        assertTrue(report.fromImageMetadata >= 3)
        // File added after unpack gets an entry at repack.
        File(tree, "bin/newtool").writeText("y")
        val report2 =
            Kitchen.refreshFsConfigAndContexts(project, tree)
        assertTrue(report2.addedFsEntries >= 1)
        assertTrue(
            File(project, "fs_config.txt").readText()
                .contains("/bin/newtool 0 0 0755")
        )
        // Honest describe: generated labelled generated.
        assertTrue(
            report2.describe("GENERATED/guessed contexts")
                .contains("GENERATED")
        )
        // describe() surface no longer claims real always.
        val describe = KitchenActions.describe(
            File(tmp.root, "nope.img")
        )
        assertFalse(describe.contains("real SELinux"))
    }

    // 5. Atomic outputs.
    @Test fun failedOutputLeavesNoPartialFinalFile() {
        val dest = File(tmp.root, "out.img")
        try {
            KitchenOutputs.writeAtomically(dest) { tmpFile ->
                tmpFile.writeText("partial")
                throw IllegalStateException("cancelled")
            }
            fail("must throw")
        } catch (e: IllegalStateException) {
            assertEquals("cancelled", e.message)
        }
        assertFalse(dest.exists())
        assertTrue(
            tmp.root.listFiles()!!.none {
                it.name.contains(".tmp-")
            }
        )
        // Success renames into place; unique names kept.
        val storage = tmp.newFolder("storage2")
        val first = KitchenOutputs.outputFile(
            storage, "boot", "boot-signed.img"
        )
        KitchenOutputs.writeAtomically(first) {
            it.writeText("one")
        }
        val second = KitchenOutputs.outputFile(
            storage, "boot", "boot-signed.img"
        )
        assertEquals("boot-signed-2.img", second.name)
        assertEquals("one", first.readText())
        // Repack failure leaves no final file either.
        val project = File(tmp.root, "payload-kitchen")
            .apply { mkdirs() }
        File(project, "kitchen.txt")
            .writeText("kind=payload\nsource=payload.bin\n")
        val repackDest = File(tmp.root, "repacked.img")
        try {
            Kitchen.repack(project, repackDest)
            fail("payload repack not wired")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not wired"))
        }
        assertFalse(repackDest.exists())
    }

    // 6. Boot Repack+AVB sign uses edited project parts.
    @Test fun repackSignUsesEditedProjectParts() {
        val storage = tmp.newFolder("storage3")
        val boot = makeBoot(File(tmp.root, "boot.img"), "K1")
        val unpackSummary = KitchenActions.run(
            KitchenActions.Action.UNPACK, boot, storage
        )
        assertTrue(unpackSummary.contains("Project:"))
        val project = KitchenOutputs
            .latestProjectFor(storage, boot)!!
        // Edit kernel part in the project.
        File(project, "parts/kernel.img")
            .writeBytes("EDITED-KERNEL".toByteArray())
        val summary = KitchenActions.run(
            KitchenActions.Action.REPACK_SIGN, boot, storage
        )
        assertTrue(summary.contains("edited Kitchen project"))
        assertTrue(summary.contains("Output:"))
        val outPath = summary.lineSequence()
            .first { it.startsWith("Output: ") }
            .removePrefix("Output: ").trim()
        val out = File(outPath)
        assertTrue(out.isFile)
        assertTrue(
            String(out.readBytes(), Charsets.ISO_8859_1)
                .contains("EDITED-KERNEL")
        )
        // Unknown partition size warned, not silent.
        assertTrue(
            summary.contains("WARNING") &&
                (summary.contains("partition size") ||
                    summary.contains("explicit default"))
        )
    }

    private fun makeBoot(file: File, kernel: String): File {
        val page = 4096
        val kernelBytes = kernel.toByteArray()
            .copyOf(8192)
        val ramdisk = ByteArray(4096) { 7 }
        val header = ByteArray(page)
        "ANDROID!".toByteArray().copyInto(header, 0)
        fun put32(o: Int, v: Long) {
            for (i in 0..3) {
                header[o + i] = (v shr (8 * i)).toByte()
            }
        }
        put32(8, kernelBytes.size.toLong()) // kernel_size v0
        put32(16, ramdisk.size.toLong()) // ramdisk_size
        put32(36, page.toLong()) // page_size
        put32(40, 0) // header_version
        file.outputStream().use { out ->
            out.write(header)
            out.write(kernelBytes)
            out.write(ramdisk)
        }
        return file
    }

    // 7. dtbo meta, vendor_boot/dtbo AVB, sparse CRC.
    @Test fun dtboMetaPreservedAndAvbWarned() {
        val a = File(tmp.root, "a.dtb")
            .apply { writeBytes(ByteArray(1000) { 1 }) }
        val dtbo = File(tmp.root, "dtbo.img")
        Kitchen.buildDtbo(
            listOf(a), dtbo, 4096,
            listOf(
                DtboEntryMeta(
                    0x1234, 5, listOf(10, 20, 30, 40)
                )
            ),
            version = 1
        )
        val metas = dtboEntryMetas(dtbo)
        assertEquals(0x1234L, metas[0].id)
        assertEquals(5L, metas[0].rev)
        assertEquals(listOf(10L, 20L, 30L, 40L), metas[0].custom)
        val project = File(tmp.root, "dtbo2-kitchen")
        Kitchen.unpack(dtbo, project)
        val out = File(tmp.root, "dtbo-repacked.img")
        val summary = Kitchen.repack(project, out)
        assertTrue(summary.contains("id/rev/custom preserved"))
        assertTrue(summary.contains("no AVB footer"))
        val outMetas = dtboEntryMetas(out)
        assertEquals(0x1234L, outMetas[0].id)
        assertEquals(5L, outMetas[0].rev)
        assertEquals(
            listOf(10L, 20L, 30L, 40L), outMetas[0].custom
        )
    }

    @Test fun sparseCrcAndSizeVerified() {
        val raw = File(tmp.root, "raw.img")
        raw.writeBytes(
            ByteArray(8192) { (it % 13).toByte() } +
                ByteArray(4096)
        )
        val sparse = File(tmp.root, "sparse.img")
        rawToSparse(raw, sparse)
        val back = File(tmp.root, "back.img")
        val result = sparseToRaw(sparse, back)
        assertEquals(12288L, result.expandedSize)
        assertEquals(raw.length(), back.length())
        // Corrupt a RAW chunk byte: size still ok, but a
        // CRC chunk appended by hand must catch tampering.
        val withCrc = File(tmp.root, "sparse-crc.img")
        writeSparseWithCrc(raw, withCrc, corrupt = false)
        val ok = sparseToRaw(
            withCrc, File(tmp.root, "back2.img")
        )
        assertTrue(ok.crcPresent && ok.crcVerified)
        val bad = File(tmp.root, "sparse-bad.img")
        writeSparseWithCrc(raw, bad, corrupt = true)
        val badDest = File(tmp.root, "back3.img")
        try {
            sparseToRaw(bad, badDest)
            fail("CRC mismatch must fail")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("CRC32 mismatch"))
        }
        assertFalse(badDest.exists())
    }

    private fun writeSparseWithCrc(
        raw: File, dest: File, corrupt: Boolean
    ) {
        val data = raw.readBytes()
        val blk = 4096
        val blocks = data.size / blk
        val crc = java.util.zip.CRC32()
        crc.update(data)
        val stored = if (corrupt) crc.value + 1 else crc.value
        dest.outputStream().use { out ->
            val head = ByteArray(28)
            fun put32(b: ByteArray, o: Int, v: Long) {
                for (i in 0..3) b[o + i] = (v shr (8 * i)).toByte()
            }
            put32(head, 0, 0xED26FF3AL)
            head[4] = 1; head[8] = 28; head[10] = 12
            put32(head, 12, blk.toLong())
            put32(head, 16, blocks.toLong())
            put32(head, 20, 2) // RAW + CRC chunks
            out.write(head)
            val ch = ByteArray(12)
            ch[0] = 0xC1.toByte(); ch[1] = 0xCA.toByte()
            put32(ch, 4, blocks.toLong())
            put32(ch, 8, 12L + data.size)
            out.write(ch); out.write(data)
            val crcChunk = ByteArray(12)
            crcChunk[0] = 0xC4.toByte(); crcChunk[1] = 0xCA.toByte()
            put32(crcChunk, 4, 0)
            put32(crcChunk, 8, 16)
            out.write(crcChunk)
            val crcBytes = ByteArray(4)
            put32(crcBytes, 0, stored)
            out.write(crcBytes)
        }
    }

    // 8. Recent Dev pill wired.
    @Test fun recentSelectionDevWired() {
        val recent = read("ui/browse/RecentScreen.kt")
        assertTrue(recent.contains("onTools = { showSelectionTools = true }"))
        assertTrue(recent.contains("selectionKitchenFile"))
        assertTrue(recent.contains("KitchenActionSheet"))
        assertTrue(recent.contains("Run script"))
        // Surfaces claim only what behaviour does.
        val screen = read("ui/heavy/KitchenScreen.kt")
        assertTrue(screen.contains("never"))
        assertTrue(screen.contains("generated/guessed"))
        assertTrue(screen.contains("invented/unverified"))
        val actions = read("heavy/KitchenActions.kt")
        assertFalse(actions.contains("real SELinux"))
    }
}
