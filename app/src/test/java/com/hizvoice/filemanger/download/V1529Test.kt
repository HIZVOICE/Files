package com.hizvoice.filemanger.download

import com.hizvoice.filemanger.data.TrashRetention
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class V1529Test {
    @Test fun cookieJarCarriesAcrossRedirects() {
        var h = DownloadHeaders.of(
            "User-Agent" to DownloadHeaders.MOBILE_UA,
            "Referer" to "https://www.tiktok.com/@x/video/1"
        )
        h = h.withSetCookies(listOf(
            "ttwid=abc123; Path=/; Domain=.tiktok.com; HttpOnly",
            "session=xyz=1; Max-Age=3600; Path=/"
        ))
        assertEquals("ttwid=abc123; session=xyz=1", h.get("Cookie"))
        // Later hop overwrites + deletes.
        h = h.withSetCookies(listOf("ttwid=def; Path=/", "session=; Max-Age=0"))
        assertEquals("ttwid=def", h.get("Cookie"))
        assertEquals(DownloadHeaders.MOBILE_UA, h.get("user-agent"))
        assertEquals("https://www.tiktok.com/@x/video/1", h.get("Referer"))
    }

    @Test fun blockedAndUnsafeHeadersDropped() {
        val h = DownloadHeaders.of(
            "Host" to "evil", "Range" to "bytes=5-",
            "Authorization" to "Basic secret",
            "Accept" to "*/*\r\nInjected: 1"
        )
        assertNull(h.get("Host")); assertNull(h.get("Range"))
        assertNull(h.get("Authorization"))
        assertFalse(h.get("Accept")!!.contains('\n'))
        // Queue persistence round-trip keeps the carry set.
        val back = DownloadHeaders.fromMap(
            DownloadHeaders.of("Cookie" to "a=1", "Referer" to "https://x/")
                .toMap()
        )
        assertEquals("a=1", back.get("Cookie"))
        assertEquals("https://x/", back.get("Referer"))
    }

    @Test fun firstUrlStripsShareProse() {
        assertEquals(
            "https://vm.tiktok.com/ZMabc/",
            LinkExtractor.firstUrl("Check this out https://vm.tiktok.com/ZMabc/ 🔥")
        )
        assertEquals(
            "https://www.tiktok.com/@x/video/123",
            LinkExtractor.firstUrl("(https://www.tiktok.com/@x/video/123).")
        )
        assertNull(LinkExtractor.firstUrl("no link here"))
    }

    @Test fun retentionChoicesAndCountdown() {
        assertEquals(15, TrashRetention.DEFAULT_DAYS)
        assertEquals(7, TrashRetention.normalize(7))
        assertEquals(30, TrashRetention.normalize(30))
        assertEquals(15, TrashRetention.normalize(99))
        val day = 86_400_000L; val now = 100 * day
        // Deleted 10 days ago: 15-day choice -> 5 left, not expired;
        // 7-day choice -> 0 left, expired; 30 -> 20 left.
        assertEquals(5L, TrashRetention.daysLeft(now - 10 * day, now, 15))
        assertEquals(0L, TrashRetention.daysLeft(now - 10 * day, now, 7))
        assertEquals(20L, TrashRetention.daysLeft(now - 10 * day, now, 30))
        assertFalse(TrashRetention.isExpired(now - 10 * day, now, 15))
        assertTrue(TrashRetention.isExpired(now - 10 * day, now, 7))
        assertFalse(TrashRetention.isExpired(now, now, 15))
    }

    /** FGS gate: every dataSync service foregrounds in onCreate
     *  before any work, actions use getForegroundService, and
     *  no caller starts an FGS outside ForegroundAnchor. */
    @Test fun foregroundServiceGate() {
        val base = File("src/main/java/com/hizvoice/filemanger")
        if (!base.isDirectory) return // not a source checkout
        val services = mapOf(
            "tasks/TaskService.kt" to listOf("BackgroundTasks.stateListener"),
            "download/DownloadService.kt" to listOf("FilesDownloads.init"),
            "share/FtpService.kt" to listOf("FtpServer.start"),
            "share/HttpShareService.kt" to listOf("HttpShareServer.start")
        )
        for ((path, workMarkers) in services) {
            val src = File(base, path).readText()
            val onCreate = src.substringAfter("override fun onCreate()")
            val anchorAt = onCreate.indexOf("ForegroundAnchor.startNow")
            assertTrue("$path must foreground in onCreate", anchorAt >= 0)
            for (marker in workMarkers) {
                val workAt = src.indexOf(marker)
                // Work may appear in onStartCommand after the
                // onCreate anchor; it must never precede it in
                // the file's onCreate region.
                val inCreate = onCreate.indexOf(marker)
                assertTrue(
                    "$path: $marker before startForeground",
                    inCreate < 0 || anchorAt < inCreate
                )
                assertTrue(workAt >= 0)
            }
            assertFalse("$path uses getService", src.contains("PendingIntent.getService("))
            assertTrue("$path onTimeout", src.contains("override fun onTimeout"))
        }
        // Only ForegroundAnchor may call startForegroundService.
        base.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            if (f.name != "ForegroundAnchor.kt") {
                assertFalse(
                    "${f.name} starts FGS directly",
                    f.readText().contains("startForegroundService(")
                )
            }
        }
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertEquals(4, Regex("foregroundServiceType=\"dataSync\"")
            .findAll(manifest).count())
        assertTrue(manifest.contains("FOREGROUND_SERVICE_DATA_SYNC"))
        assertTrue(manifest.contains("foregroundServiceType=\"mediaPlayback\""))
    }
}
