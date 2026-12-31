package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class HeavyFormatsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun align(v: Long, a: Long) = (v + a - 1) / a * a

    @Test
    fun bootV2ParseAndRepack() {
        val page = 2048
        val kernel = "Linux version 4.14.357-test".toByteArray() + ByteArray(3000)
        val ramdisk = ByteArray(1500) { 7 }
        val dtb = ByteArray(900) { 3 }
        val img = File(tmp.root, "boot.img")
        val header = ByteArray(page)
        "ANDROID!".toByteArray().copyInto(header)
        putU32(header, 8, kernel.size.toLong())
        putU32(header, 16, ramdisk.size.toLong())
        putU32(header, 36, page.toLong())
        putU32(header, 40, 2) // header_version
        "console=tty0 androidboot.hardware=camellia".toByteArray()
            .copyInto(header, 64)
        putU32(header, 1648, dtb.size.toLong())
        img.outputStream().use { out ->
            out.write(header)
            out.write(kernel); out.write(ByteArray((align(kernel.size.toLong(), page.toLong()) - kernel.size).toInt()))
            out.write(ramdisk); out.write(ByteArray((align(ramdisk.size.toLong(), page.toLong()) - ramdisk.size).toInt()))
            out.write(dtb); out.write(ByteArray((align(dtb.size.toLong(), page.toLong()) - dtb.size).toInt()))
        }
        assertEquals(ImgKind.BOOT, detectKind(img))
        val info = parseBoot(img)
        assertEquals(2, info.headerVersion)
        assertTrue(info.kernelVersion!!.contains("4.14.357"))
        assertTrue(info.cmdline.contains("camellia"))
        assertTrue(info.parts.any { it.name == "dtb" })

        val newKernel = File(tmp.root, "Image").apply {
            writeBytes("Linux version 7.3.0-new".toByteArray() + ByteArray(5000))
        }
        val dest = File(tmp.root, "boot-repacked.img")
        val (before, after) = repackBoot(img, dest, newKernel, null)
        assertTrue(before != after)
        val reparsed = parseBoot(dest)
        assertTrue(reparsed.kernelVersion!!.contains("7.3.0"))
        assertEquals(ramdisk.size.toLong(), reparsed.ramdiskSize)
        assertTrue(reparsed.parts.any { it.name == "dtb" })
    }

    @Test
    fun bootV3Parse() {
        val kernel = ByteArray(5000) { 1 }
        val ramdisk = ByteArray(100) { 2 }
        val img = File(tmp.root, "boot3.img")
        val header = ByteArray(4096)
        "ANDROID!".toByteArray().copyInto(header)
        putU32(header, 8, kernel.size.toLong())
        putU32(header, 12, ramdisk.size.toLong())
        putU32(header, 40, 3)
        "skip_initramfs".toByteArray().copyInto(header, 44)
        img.outputStream().use { out ->
            out.write(header)
            out.write(kernel); out.write(ByteArray(8192 - kernel.size))
            out.write(ramdisk)
        }
        val info = parseBoot(img)
        assertEquals(3, info.headerVersion)
        assertEquals("skip_initramfs", info.cmdline)
        assertEquals(kernel.size.toLong(), info.kernelSize)
    }

    @Test
    fun sparseRoundTrip() {
        val raw = File(tmp.root, "raw.img")
        val data = ByteArray(4096 * 5)
        for (i in 0 until 4096) data[i] = 0x55
        for (i in 4096 * 3 until 4096 * 4) data[i] = 0x11
        raw.writeBytes(data)
        val sparse = File(tmp.root, "sparse.img")
        rawToSparse(raw, sparse)
        assertEquals(ImgKind.SPARSE, detectKind(sparse))
        assertTrue(sparse.length() < raw.length())
        val back = File(tmp.root, "back.img")
        sparseToRaw(sparse, back)
        assertArrayEquals(data, back.readBytes())
    }

    @Test
    fun superParseAndExtract() {
        val img = File(tmp.root, "super.img")
        val partitionData = ByteArray(8192) { 0x42 }
        val dataSector = 2048L // 1 MiB offset
        RandomAccessFile(img, "rw").use { raf ->
            raf.setLength(dataSector * 512 + partitionData.size)
            // geometry @4096
            val geo = ByteArray(52)
            putU32(geo, 0, 0x616C4467)
            putU32(geo, 4, 52)
            putU32(geo, 40, 65536) // metadata_max_size
            putU32(geo, 44, 2) // slots
            putU32(geo, 48, 4096) // logical block
            raf.seek(4096); raf.write(geo)
            // header @8192, tables after 256-byte header area we claim
            val headerSize = 128
            val tables = ByteArray(4096)
            // partition entry @0: name36, attrs, first_extent, num, group
            "system".toByteArray().copyInto(tables, 0)
            putU32(tables, 40, 0); putU32(tables, 44, 1); putU32(tables, 48, 0)
            // extent @64: sectors, type, target, source
            putU64(tables, 64, 16); putU32(tables, 72, 0)
            putU64(tables, 76, dataSector); putU32(tables, 84, 0)
            // group @128: name36, flags, max
            "group_a".toByteArray().copyInto(tables, 128)
            // device @192: first_sector, alignment, align_off, size, name36
            putU64(tables, 192, 2048); putU64(tables, 208, 16L * 1024 * 1024)
            "super".toByteArray().copyInto(tables, 216)
            val head = ByteArray(headerSize)
            putU32(head, 0, 0x414C5030)
            head[4] = 10; head[6] = 0 // major 10 minor 0
            putU32(head, 8, headerSize.toLong())
            putU32(head, 44, tables.size.toLong())
            // table descs at 48: partitions, extents, groups, devices
            putU32(head, 48, 0); putU32(head, 52, 1); putU32(head, 56, 52)
            putU32(head, 60, 64); putU32(head, 64, 1); putU32(head, 68, 24)
            putU32(head, 72, 128); putU32(head, 76, 1); putU32(head, 80, 48)
            putU32(head, 84, 192); putU32(head, 88, 1); putU32(head, 92, 64)
            raf.seek(8192); raf.write(head); raf.write(tables)
            raf.seek(dataSector * 512); raf.write(partitionData)
        }
        assertEquals(ImgKind.SUPER, detectKind(img))
        val info = parseSuper(img)
        assertEquals(1, info.partitions.size)
        assertEquals("system", info.partitions[0].name)
        assertEquals(8192L, info.partitions[0].sizeBytes)
        val dest = File(tmp.root, "system.img")
        extractSuperPartition(img, info.partitions[0], dest)
        assertArrayEquals(partitionData, dest.readBytes())
    }

    @Test
    fun dtboAndVbmeta() {
        val dtbo = File(tmp.root, "dtbo.img")
        val entry = ByteArray(512) { 9 }
        val img = ByteArray(4096)
        fun be(o: Int, v: Long) {
            img[o] = (v shr 24).toByte(); img[o + 1] = (v shr 16).toByte()
            img[o + 2] = (v shr 8).toByte(); img[o + 3] = v.toByte()
        }
        be(0, 0xD7B7AB1E); be(4, 4096); be(8, 32); be(12, 32)
        be(16, 1); be(20, 32); be(24, 4096); be(28, 0)
        // entry @32: size, offset, id, rev
        fun ebe(o: Int, v: Long) = be(o, v)
        ebe(32, entry.size.toLong()); ebe(36, 2048); ebe(40, 0x1234); ebe(44, 1)
        entry.copyInto(img, 2048)
        dtbo.writeBytes(img)
        assertEquals(ImgKind.DTBO, detectKind(dtbo))
        val (lines, parts) = dtboInfo(dtbo)
        assertTrue(lines.any { it.key == "Entries" && it.value == "1" })
        assertEquals(512L, parts[0].size)

        val vbmeta = File(tmp.root, "vbmeta.img")
        val vb = ByteArray(4096)
        // Real AVB vbmeta layout is big-endian (libavb
        // avb_vbmeta_image.h); V1.5.45 fixed the parser, so
        // this fixture now writes the true on-disk format.
        fun be64(o: Int, v: Long) {
            for (i in 0..7) vb[o + i] = (v shr (56 - 8 * i)).toByte()
        }
        fun be32(o: Int, v: Long) {
            for (i in 0..3) vb[o + i] = (v shr (24 - 8 * i)).toByte()
        }
        "AVB0".toByteArray().copyInto(vb)
        be64(12, 0) // authentication block size
        be64(20, 512) // auxiliary block size
        be32(28, 2) // SHA256_RSA4096
        // one property descriptor in aux block (offset 256):
        // tag0, following=16+key+1+value+1
        val descBase = 256
        val key = "com.android.build.boot.fingerprint"
        val value = "test/fingerprint"
        val following = 16 + key.length + 1 + value.length + 1
        be64(descBase, 0)
        be64(descBase + 8, following.toLong())
        be64(descBase + 16, key.length.toLong())
        be64(descBase + 24, value.length.toLong())
        key.toByteArray().copyInto(vb, descBase + 32)
        value.toByteArray().copyInto(vb, descBase + 33 + key.length)
        be64(96, 0) // descriptors offset in aux
        be64(104, (16 + following).toLong()) // descriptors size
        be32(120, 3) // flags: hashtree+verification disabled
        vbmeta.writeBytes(vb)
        assertEquals(ImgKind.VBMETA, detectKind(vbmeta))
        val vbLines = vbmetaInfo(vbmeta)
        assertTrue(vbLines.any { it.value.contains("verification disabled") })
        assertTrue(vbLines.any { it.value == "test/fingerprint" })
    }

    @Test
    fun rawDtbDetectAndInfo() {
        // Synthetic FDT header (all fields big-endian u32), named like
        // an extracted DTBO entry: it must open as DTB, not unknown.
        val dtb = File(tmp.root, "dtbo_0.img")
        val img = ByteArray(256)
        fun be(o: Int, v: Long) {
            img[o] = (v shr 24).toByte(); img[o + 1] = (v shr 16).toByte()
            img[o + 2] = (v shr 8).toByte(); img[o + 3] = v.toByte()
        }
        be(0, 0xD00DFEED) // FDT magic
        be(4, 256) // totalsize
        be(8, 56) // off_dt_struct
        be(12, 128) // off_dt_strings
        be(16, 40) // off_mem_rsvmap
        be(20, 17) // version
        be(24, 16) // last_comp_version
        be(28, 0) // boot_cpuid_phys
        be(32, 64) // size_dt_strings
        be(36, 72) // size_dt_struct
        "MT6833, camellia".toByteArray().copyInto(img, 64)
        "mediatek,mt6833".toByteArray().copyInto(img, 96)
        dtb.writeBytes(img)
        assertEquals(ImgKind.DTB, detectKind(dtb))
        val lines = dtbInfo(dtb)
        assertTrue(lines.any { it.key == "Total size" && it.value == "256 bytes" })
        assertTrue(lines.any { it.key == "Version" && it.value == "17" })
        assertTrue(lines.any { it.key == "Boot CPU ID" && it.value.startsWith("0") })
        assertTrue(lines.any {
            it.key == "Structure block" && it.value == "offset 56, 72 bytes"
        })
        assertTrue(lines.any {
            it.key == "Strings block" && it.value == "offset 128, 64 bytes"
        })
        assertTrue(lines.any {
            it.key == "Model / compatible" && it.value.contains("mt6833")
        })
    }

    @Test
    fun ext4BrowseAndExtract() {
        // 1K blocks: block0 boot, block1 sb, block2 gdt, block3 inode
        // table, block10 root dir, block11 file data.
        val img = File(tmp.root, "system.img")
        val data = ByteArray(1024 * 16)
        val sbOff = 1024
        putU32(data, sbOff + 0, 64) // inodes count
        putU32(data, sbOff + 4, 16) // blocks count
        putU32(data, sbOff + 24, 0) // log block size -> 1024
        putU32(data, sbOff + 40, 64) // inodes per group
        data[sbOff + 56] = 0x53; data[sbOff + 57] = 0xEF.toByte() // magic
        putU32(data, sbOff + 76, 1) // rev level
        data[sbOff + 88] = 128.toByte() // inode size
        putU32(data, sbOff + 0x60, 0x40 or 0x2) // incompat extents+filetype
        // group desc @2048: inode table block = 3
        putU32(data, 2048 + 8, 3)
        fun inode(num: Int, mode: Int, size: Long, extentBlock: Long) {
            val off = 3 * 1024 + (num - 1) * 128
            data[off] = (mode and 0xFF).toByte()
            data[off + 1] = ((mode shr 8) and 0xFF).toByte()
            putU32(data, off + 4, size)
            // extent header in i_block @+40
            data[off + 40] = 0x0A; data[off + 41] = 0xF3.toByte()
            data[off + 42] = 1 // entries
            data[off + 44] = 1 // max
            // extent entry @+52: logical, len, start_hi, start_lo
            data[off + 56] = 1 // len
            putU32(data, off + 60, extentBlock)
        }
        inode(2, 0x41ED, 1024, 10) // root dir
        val fileContent = "hello ext4".toByteArray()
        inode(12, 0x81A4, fileContent.size.toLong(), 11)
        // root dir block 10: ".", "..", "hello.txt" inode 12
        var pos = 10 * 1024
        fun dirent(ino: Long, name: String, type: Int, recLen: Int) {
            putU32(data, pos, ino)
            data[pos + 4] = (recLen and 0xFF).toByte()
            data[pos + 5] = ((recLen shr 8) and 0xFF).toByte()
            data[pos + 6] = name.length.toByte()
            data[pos + 7] = type.toByte()
            name.toByteArray().copyInto(data, pos + 8)
            pos += recLen
        }
        dirent(2, ".", 2, 12)
        dirent(2, "..", 2, 12)
        dirent(12, "hello.txt", 1, 1024 - 24)
        fileContent.copyInto(data, 11 * 1024)
        img.writeBytes(data)
        assertEquals(ImgKind.EXT4, detectKind(img))
        val ext4 = Ext4Image(img)
        val entries = ext4.listDir()
        assertEquals(1, entries.size)
        assertEquals("hello.txt", entries[0].name)
        val dest = File(tmp.root, "hello.txt")
        ext4.extract(entries[0].inode, dest)
        assertArrayEquals(fileContent, dest.readBytes())
    }

    @Test
    fun erofsBrowse() {
        val img = File(tmp.root, "vendor.img")
        val data = ByteArray(8192)
        val sbOff = 1024
        putU32(data, sbOff, 0xE0F5E1E2)
        data[sbOff + 12] = 12 // blkszbits -> 4096
        data[sbOff + 14] = 16 // root nid = 16 (offset 1024+512=1536)
        putU64(data, sbOff + 16, 2) // inos
        // root inode @1536: format layout=2 inline (2<<1=4), mode dir
        val rootOff = 1024 + 16 * 32
        data[rootOff] = 4 // i_format
        data[rootOff + 4] = 0xED.toByte(); data[rootOff + 5] = 0x41 // 0x41ED
        // dir data inline after 32-byte header: one dirent "file.txt"
        val dirOff = rootOff + 32
        val name = "file.txt"
        putU64(data, dirOff, 20) // child nid
        data[dirOff + 8] = 12 // nameoff
        data[dirOff + 10] = 1 // regular file
        name.toByteArray().copyInto(data, dirOff + 12)
        putU32(data, rootOff + 8, (12 + name.length).toLong()) // i_size
        // child inode nid 20 @1024+640=1664, inline "data!"
        val childOff = 1024 + 20 * 32
        data[childOff] = 4
        data[childOff + 4] = 0xA4.toByte(); data[childOff + 5] = 0x81.toByte()
        putU32(data, childOff + 8, 5)
        "data!".toByteArray().copyInto(data, childOff + 32)
        img.writeBytes(data)
        assertEquals(ImgKind.EROFS, detectKind(img))
        val erofs = ErofsImage(img)
        val entries = erofs.listDir()
        assertEquals(1, entries.size)
        assertEquals("file.txt", entries[0].name)
        val dest = File(tmp.root, "file.txt")
        erofs.extract(entries[0].inode, dest)
        assertEquals("data!", dest.readText())
    }

    @Test
    fun dexParse() {
        // Minimal DEX: strings, types, one class with one method.
        val strings = listOf("Lcom/test/A;", "Ljava/lang/Object;", "hello", "run", "V")
        val buf = ByteArray(4096)
        "dex\n035".toByteArray().copyInto(buf)
        putU32(buf, 32, 4096) // file size
        putU32(buf, 36, 112) // header size
        putU32(buf, 40, 0x12345678) // endian
        // layout: header 112, string_ids, type_ids, proto, field, method,
        // class_defs, then data
        val stringIdsOff = 112
        val typeIdsOff = stringIdsOff + strings.size * 4
        val protoOff = typeIdsOff + 3 * 4
        val methodOff = protoOff + 12
        val classDefsOff = methodOff + 8
        var dataOff = classDefsOff + 32
        val stringDataOffs = strings.map { s ->
            val off = dataOff
            buf[dataOff] = s.length.toByte(); dataOff++
            s.toByteArray().copyInto(buf, dataOff); dataOff += s.length
            buf[dataOff] = 0; dataOff++
            off
        }
        putU32(buf, 56, strings.size.toLong()); putU32(buf, 60, stringIdsOff.toLong())
        stringDataOffs.forEachIndexed { i, off ->
            putU32(buf, stringIdsOff + i * 4, off.toLong())
        }
        putU32(buf, 64, 3); putU32(buf, 68, typeIdsOff.toLong())
        putU32(buf, typeIdsOff, 0) // Lcom/test/A;
        putU32(buf, typeIdsOff + 4, 1) // Object
        putU32(buf, typeIdsOff + 8, 4) // V
        putU32(buf, 72, 1); putU32(buf, 76, protoOff.toLong())
        putU32(buf, protoOff, 4) // shorty V
        putU32(buf, protoOff + 4, 2) // return type V
        putU32(buf, 88, 1); putU32(buf, 92, methodOff.toLong())
        buf[methodOff] = 0 // class idx
        buf[methodOff + 2] = 0 // proto idx
        putU32(buf, methodOff + 4, 3) // name "run"
        putU32(buf, 96, 1); putU32(buf, 100, classDefsOff.toLong())
        putU32(buf, classDefsOff, 0) // class idx
        putU32(buf, classDefsOff + 8, 1) // super idx
        // class_data at dataOff: 0 static, 0 instance, 1 direct, 0 virtual,
        // method diff 0, access 1, code_off
        val classDataOff = dataOff
        val codeOff = classDataOff + 16
        buf[dataOff++] = 0; buf[dataOff++] = 0; buf[dataOff++] = 1; buf[dataOff++] = 0
        buf[dataOff++] = 0; buf[dataOff++] = 1
        // uleb128 codeOff
        var v = codeOff
        while (true) {
            var b = v and 0x7F
            v = v ushr 7
            if (v != 0) b = b or 0x80
            buf[dataOff++] = b.toByte()
            if (v == 0) break
        }
        putU32(buf, classDefsOff + 24, classDataOff.toLong())
        // code_item at codeOff: regs, ins, outs, tries, debug, insns_size
        putU32(buf, codeOff + 12, 2)
        buf[codeOff + 16] = 0x1A; buf[codeOff + 17] = 0 // const-string v0, str2
        buf[codeOff + 18] = 2; buf[codeOff + 19] = 0
        buf[codeOff + 20] = 0x0E // return-void

        val dex = DexFile(buf)
        assertEquals("035", dex.version)
        assertTrue(dex.allStrings().contains("hello"))
        val classes = dex.classes()
        assertEquals(1, classes.size)
        assertEquals("Lcom/test/A;", classes[0].descriptor)
        assertTrue(classes[0].methods[0].contains("run"))
        val disasm = dex.disassemble(codeOff)
        assertTrue(disasm.any { it.contains("const-string") && it.contains("hello") })
    }

    @Test
    fun moduleZipCreateInspectAndScatter() {
        val dest = File(tmp.root, "mod.zip")
        createModuleZip(
            dest, "test.mod", "Test", "1.0", 1, "HIZVOICE", "desc",
            "#!/bin/sh\nsetenforce 0\n", "", "#!/bin/sh\nui_print hi\n"
        )
        assertEquals(ImgKind.MODULE_ZIP, detectKind(dest))
        val info = inspectModuleZip(dest)
        assertEquals("test.mod", info.props["id"])
        assertTrue(info.danger.any { it.contains("SELinux") })

        val scatter = File(tmp.root, "MT6833_Android_scatter.txt")
        scatter.writeText(
            """
            - partition_index: SYS0
              partition_name: preloader
              file_name: preloader.bin
              is_download: true
              linear_start_addr: 0x0
              partition_size: 0x40000
            - partition_index: SYS1
              partition_name: boot
              file_name: boot.img
              linear_start_addr: 0x100000
              partition_size: 0x2000000
            """.trimIndent()
        )
        assertEquals(ImgKind.SCATTER, detectKind(scatter))
        val lines = scatterInfo(scatter)
        assertTrue(lines.any { it.key == "boot" && it.value.contains("boot.img") })
    }
}

class OfficeReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun makeZip(name: String, entries: Map<String, String>): File {
        val file = File(tmp.root, name)
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, content) ->
                zip.putNextEntry(java.util.zip.ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun docxHeadingsParasTables() {
        val docx = makeZip(
            "test.docx",
            mapOf(
                "word/document.xml" to """
                <w:document><w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                <w:r><w:t>Kernel Notes</w:t></w:r></w:p>
                <w:p><w:r><w:t>Stage 5 is phone-proven.</w:t></w:r></w:p>
                <w:tbl><w:tr>
                  <w:tc><w:p><w:r><w:t>Stage</w:t></w:r></w:p></w:tc>
                  <w:tc><w:p><w:r><w:t>Verdict</w:t></w:r></w:p></w:tc>
                </w:tr><w:tr>
                  <w:tc><w:p><w:r><w:t>6</w:t></w:r></w:p></w:tc>
                  <w:tc><w:p><w:r><w:t>pending</w:t></w:r></w:p></w:tc>
                </w:tr></w:tbl>
                </w:body></w:document>
                """.trimIndent()
            )
        )
        val doc = readOffice(docx)
        assertEquals("DOCX", doc.format)
        assertTrue(doc.allText.contains("Kernel Notes"))
        assertTrue(doc.allText.contains("Stage | Verdict"))
        val blocks = doc.sections[0].second
        assertTrue(blocks[0] is OfficeBlock.Heading)
        assertTrue(blocks.any { it is OfficeBlock.Table })
    }

    @Test
    fun xlsxSharedStringsAndSheets() {
        val xlsx = makeZip(
            "test.xlsx",
            mapOf(
                "xl/workbook.xml" to
                    "<workbook><sheets><sheet name=\"Builds\"/></sheets></workbook>",
                "xl/sharedStrings.xml" to
                    "<sst><si><t>Stage</t></si><si><t>Pass</t></si></sst>",
                "xl/worksheets/sheet1.xml" to """
                <worksheet><sheetData>
                <row><c t="s"><v>0</v></c><c><v>5</v></c></row>
                <row><c t="s"><v>1</v></c><c t="inlineStr"><is><t>yes</t></is></c></row>
                </sheetData></worksheet>
                """.trimIndent()
            )
        )
        val doc = readOffice(xlsx)
        assertEquals("Builds", doc.sections[0].first)
        assertTrue(doc.allText.contains("Stage | 5"))
        assertTrue(doc.allText.contains("Pass | yes"))
    }

    @Test
    fun pptxAndOdt() {
        val pptx = makeZip(
            "test.pptx",
            mapOf(
                "ppt/slides/slide1.xml" to
                    "<p:sld><a:p><a:r><a:t>Title</a:t></a:r></a:p>" +
                        "<a:p><a:r><a:t>Bullet one</a:t></a:r></a:p></p:sld>",
                "ppt/slides/slide2.xml" to
                    "<p:sld><a:p><a:r><a:t>Second</a:t></a:r></a:p></p:sld>"
            )
        )
        val slides = readOffice(pptx)
        assertEquals(2, slides.sections.size)
        assertTrue(slides.allText.contains("Bullet one"))

        val odt = makeZip(
            "test.odt",
            mapOf(
                "content.xml" to """
                <office:document-content><office:body><office:text>
                <text:h>Heading</text:h>
                <text:p>Body &amp; more</text:p>
                </office:text></office:body></office:document-content>
                """.trimIndent()
            )
        )
        val doc = readOffice(odt)
        assertTrue(doc.allText.contains("Heading"))
        assertTrue(doc.allText.contains("Body & more"))
    }
}
