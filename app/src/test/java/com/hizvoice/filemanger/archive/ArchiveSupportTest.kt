package com.hizvoice.filemanger.archive

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * Synthetic archive fixtures (V1.0.5): nested folders, a large-ish
 * entry, and a zip-slip traversal entry that must be blocked.
 * Covers zip, tar.gz and 7z list + extract byte-exactness, selected
 * extraction, strip-prefix ("extract here") and collision renaming.
 */
class ArchiveSupportTest {

    private fun tempDir(): File = Files.createTempDirectory("archive-test").toFile()

    private val hello = "hello archive".toByteArray()
    private val nested = ByteArray(123_456) { (it % 251).toByte() }
    private val big = Random(42).nextBytes(5 * 1024 * 1024)

    private fun makeZip(dir: File): File {
        val zip = File(dir, "fixture.zip")
        ZipOutputStream(FileOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("docs/"))
            out.closeEntry()
            out.putNextEntry(ZipEntry("docs/hello.txt"))
            out.write(hello)
            out.closeEntry()
            out.putNextEntry(ZipEntry("docs/deep/nested.bin"))
            out.write(nested)
            out.closeEntry()
            out.putNextEntry(ZipEntry("big.bin"))
            out.write(big)
            out.closeEntry()
            // Zip-slip attack entry: must never be written outside.
            out.putNextEntry(ZipEntry("../evil.txt"))
            out.write("evil".toByteArray())
            out.closeEntry()
        }
        return zip
    }

    @Test
    fun zipListAndExtractByteExactWithTraversalBlocked() {
        val dir = tempDir()
        val zip = makeZip(dir)

        val entries = ArchiveSupport.listEntries(zip)
        assertTrue(entries.any { it.path == "docs/hello.txt" && it.size == hello.size.toLong() })
        assertTrue(entries.any { it.path == "big.bin" && it.size == big.size.toLong() })

        val dest = File(dir, "out")
        val result = ArchiveSupport.extract(zip, dest)
        assertEquals(3, result.extractedFiles)
        assertEquals(1, result.blockedEntries)
        assertFalse(result.cancelled)
        assertArrayEquals(hello, File(dest, "docs/hello.txt").readBytes())
        assertArrayEquals(nested, File(dest, "docs/deep/nested.bin").readBytes())
        assertArrayEquals(big, File(dest, "big.bin").readBytes())
        // Traversal entry blocked: nothing escaped the destination.
        assertFalse(File(dir, "evil.txt").exists())
        assertFalse(File(dest, "evil.txt").exists())
    }

    @Test
    fun zipExtractSelectedAndStripPrefixAndCollision() {
        val dir = tempDir()
        val zip = makeZip(dir)

        // Selected folder only, stripped into the destination root.
        val dest = File(dir, "here")
        val result = ArchiveSupport.extract(
            zip, dest,
            selected = setOf("docs/"),
            stripPrefix = "docs"
        )
        assertEquals(2, result.extractedFiles)
        assertArrayEquals(hello, File(dest, "hello.txt").readBytes())
        assertArrayEquals(nested, File(dest, "deep/nested.bin").readBytes())
        assertFalse(File(dest, "big.bin").exists())

        // Re-extracting over existing files renames, never overwrites.
        val again = ArchiveSupport.extract(
            zip, dest,
            selected = setOf("docs/hello.txt"),
            stripPrefix = "docs"
        )
        assertEquals(1, again.extractedFiles)
        assertArrayEquals(hello, File(dest, "hello.txt").readBytes())
        assertArrayEquals(hello, File(dest, "hello (1).txt").readBytes())
    }

    @Test
    fun tarGzListAndExtractWithTraversalBlocked() {
        val dir = tempDir()
        val tarGz = File(dir, "fixture.tar.gz")
        TarArchiveOutputStream(
            GzipCompressorOutputStream(FileOutputStream(tarGz))
        ).use { tar ->
            fun add(name: String, data: ByteArray) {
                val entry = TarArchiveEntry(name)
                entry.size = data.size.toLong()
                tar.putArchiveEntry(entry)
                tar.write(data)
                tar.closeArchiveEntry()
            }
            add("a/hello.txt", hello)
            add("a/deep/nested.bin", nested)
            add("../evil.txt", "evil".toByteArray())
        }

        val entries = ArchiveSupport.listEntries(tarGz)
        assertEquals(3, entries.size)

        val dest = File(dir, "out")
        val result = ArchiveSupport.extract(tarGz, dest)
        assertEquals(2, result.extractedFiles)
        assertEquals(1, result.blockedEntries)
        assertArrayEquals(hello, File(dest, "a/hello.txt").readBytes())
        assertArrayEquals(nested, File(dest, "a/deep/nested.bin").readBytes())
        assertFalse(File(dir, "evil.txt").exists())
    }

    @Test
    fun sevenZListAndExtract() {
        val dir = tempDir()
        val sevenZ = File(dir, "fixture.7z")
        SevenZOutputFile(sevenZ).use { out ->
            fun add(name: String, data: ByteArray) {
                val entry = SevenZArchiveEntry()
                entry.name = name
                entry.size = data.size.toLong()
                out.putArchiveEntry(entry)
                out.write(data)
                out.closeArchiveEntry()
            }
            add("x/hello.txt", hello)
            add("x/nested.bin", nested)
        }

        val entries = ArchiveSupport.listEntries(sevenZ)
        assertTrue(entries.any { it.path == "x/hello.txt" })

        val dest = File(dir, "out")
        val result = ArchiveSupport.extract(sevenZ, dest)
        assertEquals(2, result.extractedFiles)
        assertArrayEquals(hello, File(dest, "x/hello.txt").readBytes())
        assertArrayEquals(nested, File(dest, "x/nested.bin").readBytes())
    }

    @Test
    fun kindDetection() {
        assertEquals(ArchiveKind.ZIP, ArchiveSupport.kindFor(File("rom.zip")))
        assertEquals(ArchiveKind.TAR_GZ, ArchiveSupport.kindFor(File("a.tar.gz")))
        assertEquals(ArchiveKind.TAR_GZ, ArchiveSupport.kindFor(File("a.tgz")))
        assertEquals(ArchiveKind.TAR_XZ, ArchiveSupport.kindFor(File("a.tar.xz")))
        assertEquals(ArchiveKind.SEVEN_Z, ArchiveSupport.kindFor(File("a.7z")))
        assertEquals(null, ArchiveSupport.kindFor(File("a.rar")))
        assertEquals("Cherish-OS-v5.3", ArchiveSupport.baseName(File("Cherish-OS-v5.3.zip")))
        assertEquals("backup", ArchiveSupport.baseName(File("backup.tar.gz")))
    }
}
