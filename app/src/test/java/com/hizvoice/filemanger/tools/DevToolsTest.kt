package com.hizvoice.filemanger.tools

import com.hizvoice.filemanger.archive.ArchiveSupport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/** V1.0.8 dev-tools fixtures: checksum, archive create round-trip,
 *  batch rename, split/merge, mount parsing. */
class DevToolsTest {

    private fun tempDir(): File =
        Files.createTempDirectory("devtools-test").toFile()

    @Test
    fun checksumKnownVectorsAndParse() {
        val dir = tempDir()
        val file = File(dir, "abc.txt").apply { writeText("abc") }
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DevTools.checksum(file, "SHA-256")
        )
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            DevTools.checksum(file, "MD5")
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DevTools.parseExpectedHash(
                "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD  abc.txt",
                64
            )
        )
        assertEquals(null, DevTools.parseExpectedHash("no hash here", 64))
    }

    @Test
    fun createZipAndTarGzRoundTrip() {
        val dir = tempDir()
        val folder = File(dir, "pack").apply { mkdirs() }
        val hello = "hello create".toByteArray()
        val blob = Random(7).nextBytes(300_000)
        File(folder, "hello.txt").writeBytes(hello)
        File(folder, "sub").mkdirs()
        File(folder, "sub/blob.bin").writeBytes(blob)

        for ((format, name) in listOf(
            DevTools.CreateFormat.ZIP_DEFLATE to "out.zip",
            DevTools.CreateFormat.ZIP_STORE to "stored.zip",
            DevTools.CreateFormat.TAR_GZ to "out.tar.gz"
        )) {
            val dest = File(dir, name)
            val result = DevTools.createArchive(
                listOf(folder), dest, format
            )
            assertEquals(2, result.files)
            val outDir = File(dir, "extract-$name").apply { mkdirs() }
            val extracted = ArchiveSupport.extract(dest, outDir)
            assertEquals(2, extracted.extractedFiles)
            assertArrayEquals(
                hello, File(outDir, "pack/hello.txt").readBytes()
            )
            assertArrayEquals(
                blob, File(outDir, "pack/sub/blob.bin").readBytes()
            )
        }
    }

    /** V1.4.3: 7z create (plain + AES-256 password) roundtrip. */
    @Test
    fun createSevenZAndPasswordRoundTrip() {
        val dir = tempDir()
        val folder = File(dir, "pack").apply { mkdirs() }
        val hello = "hello 7z".toByteArray()
        File(folder, "hello.txt").writeBytes(hello)
        File(folder, "sub").mkdirs()
        val blob = Random(11).nextBytes(200_000)
        File(folder, "sub/blob.bin").writeBytes(blob)

        val plain = File(dir, "out.7z")
        val plainResult = DevTools.createArchive(
            listOf(folder), plain, DevTools.CreateFormat.SEVEN_Z
        )
        assertEquals(2, plainResult.files)
        val plainOut = File(dir, "plain-out").apply { mkdirs() }
        assertEquals(2, ArchiveSupport.extract(plain, plainOut).extractedFiles)
        assertArrayEquals(hello, File(plainOut, "pack/hello.txt").readBytes())
        assertArrayEquals(blob, File(plainOut, "pack/sub/blob.bin").readBytes())

        val locked = File(dir, "locked.7z")
        DevTools.createArchive(
            listOf(folder), locked, DevTools.CreateFormat.SEVEN_Z,
            password = "s3cret".toCharArray()
        )
        // Without the password listing/extraction must fail, not
        // silently produce garbage.
        var failedWithoutPassword = false
        try {
            val noPwOut = File(dir, "nopw-out").apply { mkdirs() }
            ArchiveSupport.extract(locked, noPwOut)
            failedWithoutPassword =
                !File(noPwOut, "pack/hello.txt").exists() ||
                    !File(noPwOut, "pack/hello.txt").readBytes()
                        .contentEquals(hello)
        } catch (_: Exception) {
            failedWithoutPassword = true
        }
        org.junit.Assert.assertTrue(failedWithoutPassword)

        val lockedOut = File(dir, "locked-out").apply { mkdirs() }
        val extracted = ArchiveSupport.extract(
            locked, lockedOut, password = "s3cret".toCharArray()
        )
        assertEquals(2, extracted.extractedFiles)
        assertArrayEquals(hello, File(lockedOut, "pack/hello.txt").readBytes())
        assertArrayEquals(blob, File(lockedOut, "pack/sub/blob.bin").readBytes())
        // Entry preview read (AXML-in-APK path) honours password too.
        assertArrayEquals(
            hello,
            ArchiveSupport.readEntryBytes(
                locked, "pack/hello.txt", "s3cret".toCharArray()
            )
        )
    }

    @Test
    fun batchRenamePatternFindReplaceAndProblems() {
        val dir = tempDir()
        val files = listOf("IMG_1.jpg", "IMG_2.jpg", "notes.txt").map {
            File(dir, it).apply { writeText(it) }
        }
        val plans = DevTools.planBatchRename(
            files.take(2), pattern = "photo-{n}", startNumber = 5
        )
        assertEquals("photo-005.jpg", plans[0].newName)
        assertEquals("photo-006.jpg", plans[1].newName)
        assertTrue(DevTools.renameProblems(plans).isEmpty())
        assertEquals(2, DevTools.applyBatchRename(plans))
        assertTrue(File(dir, "photo-005.jpg").isFile)

        val replaced = DevTools.planBatchRename(
            listOf(files[2]), find = "notes", replace = "memo"
        )
        assertEquals("memo.txt", replaced[0].newName)

        val clash = DevTools.planBatchRename(
            files.take(2), pattern = "same"
        )
        assertTrue(DevTools.renameProblems(clash).isNotEmpty())
    }

    @Test
    fun splitMergeRoundTrip() {
        val dir = tempDir()
        val data = Random(9).nextBytes(1_000_003)
        val file = File(dir, "rom.zip").apply { writeBytes(data) }
        val parts = DevTools.splitFile(file, 300_000)
        assertEquals(4, parts.size)
        assertEquals("rom.zip.001", parts.first().name)
        assertEquals(parts, DevTools.splitParts(parts.first()))
        val merged = File(dir, "merged.zip")
        DevTools.mergeParts(parts, merged)
        assertArrayEquals(data, merged.readBytes())
    }

    @Test
    fun parseMountsRoRw() {
        val content = """
            /dev/block/dm-0 /system ext4 ro,seclabel,relatime 0 0
            /dev/block/dm-1 /vendor ext4 rw,seclabel,relatime 0 0
            overlay /product overlay ro,lowerdir=/x 0 0
        """.trimIndent()
        val mounts = DevTools.parseMounts(content)
        assertTrue(mounts["/system"]!!.readOnly)
        assertTrue(!mounts["/vendor"]!!.readOnly)
        assertEquals("overlay", mounts["/product"]!!.fsType)
    }

    @Test
    fun groupScanMoveUndo() {
        val root = tempDir()
        File(root, "song.mp3").writeText("music")
        File(root, "movie.mkv").writeText("video")
        File(root, "photo.jpg").writeText("pic")
        File(root, "notes.pdf").writeText("doc")
        File(root, "rom.zip").writeText("zip")
        File(root, ".hidden.mp3").writeText("hidden")
        File(root, "Music").mkdirs()
        File(root, "Music/already.mp3").writeText("placed")
        File(root, "Download").mkdirs()
        File(root, "Download/track.flac").writeText("dl")

        val candidates = DevTools.scanGroupCandidates(root)
        assertEquals(6, candidates.size)
        val result = DevTools.groupMove(root, candidates)
        assertEquals(6, result.moved.size)
        assertTrue(File(root, "Music/song.mp3").isFile)
        assertTrue(File(root, "Music/track.flac").isFile)
        assertTrue(File(root, "Videos/movie.mkv").isFile)
        assertTrue(File(root, "Pictures/photo.jpg").isFile)
        assertTrue(File(root, "Documents/notes.pdf").isFile)
        assertTrue(File(root, "Downloads/rom.zip").isFile)
        assertEquals(6, DevTools.groupUndo(result.moved))
        assertTrue(File(root, "song.mp3").isFile)
        assertTrue(File(root, "Download/track.flac").isFile)
    }
}
