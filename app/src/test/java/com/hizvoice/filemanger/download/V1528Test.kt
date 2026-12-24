package com.hizvoice.filemanger.download
import org.junit.Assert.*
import org.junit.Test
import com.hizvoice.filemanger.archive.SevenZipNative
class V1528Test {
    @Test fun tiktokUrlUnescape() {
        val raw = "https:\\u002F\\u002Fv16-webapp-prime.tiktok.com\\u002Fvideo\\u002Fabc.mp4?a=1\\u0026b=2"
        val decoded = LinkExtractor.unescape(raw)
        assertEquals("https://v16-webapp-prime.tiktok.com/video/abc.mp4?a=1&b=2", decoded)
        assertEquals("v16-webapp-prime.tiktok.com", java.net.URL(decoded).host)
        assertEquals("https://x.com/a?b=1&c=2",
            LinkExtractor.unescape("https:\\\\u002f\\\\u002Fx.com\\u002Fa?b=1\\u0026c=2"))
    }
    @Test fun sevenZipListParse() {
        val out = "Path = x.iso\n----------\nPath = folder\nFolder = +\nSize = 0\n\nPath = folder/a.txt\nFolder = -\nSize = 123\nModified = 2026-12-24 01:00:00\n"
        val e = SevenZipNative.parseList(out)
        assertEquals(2, e.size)
        assertTrue(e[0].isDirectory)
        assertEquals("folder/a.txt", e[1].path)
        assertEquals(123L, e[1].size)
    }
}
