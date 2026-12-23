package com.hizvoice.filemanger.download
import org.junit.Assert.*
import org.junit.Test
import com.hizvoice.filemanger.data.DualStart
import com.hizvoice.filemanger.data.LeftTab
import com.hizvoice.filemanger.tools.DevTools
import java.io.File
class V1527Test {
    @Test fun pageLinks() {
        assertTrue(LinkExtractor.isPageLink("https://www.youtube.com/watch?v=abc"))
        assertTrue(LinkExtractor.isPageLink("https://vt.tiktok.com/xyz/"))
        assertTrue(LinkExtractor.isPageLink("https://www.instagram.com/reel/abc/"))
        assertFalse(LinkExtractor.isPageLink("https://cdn.example.com/video.mp4?x=1"))
        assertFalse(LinkExtractor.isPageLink("https://github.com/a/b/releases/download/v1/app.apk"))
    }
    @Test fun magic() {
        assertEquals("mp4", DownloadNaming.extFromMagic(byteArrayOf(0,0,0,24)+ "ftypisom".toByteArray()))
        assertEquals("m4a", DownloadNaming.extFromMagic(byteArrayOf(0,0,0,24)+ "ftypM4A ".toByteArray()))
        assertEquals("mp3", DownloadNaming.extFromMagic("ID3xxxx".toByteArray()))
        assertEquals("pdf", DownloadNaming.extFromMagic("%PDF-1.7".toByteArray()))
        assertNull(DownloadNaming.extFromMagic("hello world".toByteArray()))
    }
    @Test fun naming() {
        assertEquals("My Video.mp4", DownloadNaming.ensureExtension("My Video", "mp4"))
        assertEquals("download.mp4", DownloadNaming.ensureExtension("download.bin", "mp4"))
        assertEquals("clip.mkv", DownloadNaming.ensureExtension("clip.mkv", "mp4"))
        assertEquals("a b c.mp4", DownloadNaming.fileName("a/b:c", "mp4"))
        assertEquals("mp4", DownloadNaming.extFromMime("video/mp4; codecs=x"))
        assertEquals("m4a", DownloadNaming.extFromMime("audio/mp4"))
    }
    @Test fun tabs() {
        assertEquals(LeftTab.DUAL, LeftTab.fromStored("DUAL"))
        assertNull(LeftTab.fromStored("junk"))
        assertEquals(DualStart.INTERNAL, DualStart.fromStored(null))
        assertEquals(DualStart.ROOT, DualStart.fromStored("ROOT"))
    }
    @Test fun sevenZCreateTestSplitUpdate() {
        val dir = java.nio.file.Files.createTempDirectory("sz").toFile()
        val a = File(dir, "a.txt").apply { writeText("hello ".repeat(500)) }
        val dest = File(dir, "out.7z")
        val r = DevTools.createArchive(listOf(a), dest, DevTools.CreateFormat.SEVEN_Z,
            password = "pw123".toCharArray(),
            sevenZ = DevTools.SevenZOptions(level = 9, dictMb = 8))
        assertEquals(1, r.files)
        val t = DevTools.testArchive(dest, "pw123".toCharArray())
        assertEquals(1, t.entries); assertEquals(3000L, t.bytes)
        val b = File(dir, "b.txt").apply { writeText("world") }
        DevTools.createArchive(listOf(b), dest, DevTools.CreateFormat.SEVEN_Z,
            password = "pw123".toCharArray(),
            sevenZ = DevTools.SevenZOptions(update = true))
        assertEquals(2, DevTools.testArchive(dest, "pw123".toCharArray()).entries)
        val parts = DevTools.splitVolumes(dest, 100)
        assertTrue(parts > 1); assertTrue(File(dir, "out.7z.001").exists())
        val bench = DevTools.benchmark7z(1, 1)
        assertTrue(bench.mbPerSec > 0)
    }
}
