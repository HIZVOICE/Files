package com.hizvoice.filemanger.download
import org.junit.Assert.*
import org.junit.Test
class V1528Test {
    @Test fun tiktokUrlUnescape() {
        val raw = "https:\\u002F\\u002Fv16-webapp-prime.tiktok.com\\u002Fvideo\\u002Fabc.mp4?a=1\\u0026b=2"
        val decoded = LinkExtractor.unescape(raw)
        assertEquals("https://v16-webapp-prime.tiktok.com/video/abc.mp4?a=1&b=2", decoded)
        assertEquals("v16-webapp-prime.tiktok.com", java.net.URL(decoded).host)
        assertEquals("https://x.com/a?b=1&c=2",
            LinkExtractor.unescape("https:\\\\u002f\\\\u002Fx.com\\u002Fa?b=1\\u0026c=2"))
    }
}
