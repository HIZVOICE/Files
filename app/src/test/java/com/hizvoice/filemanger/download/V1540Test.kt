package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.40 gates: YouTube 403 past 1 MiB — producer-first chain,
 *  chunked googlevideo downloads, no UA-swap on googlevideo. */
class V1540Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun producerFirstNoAndroidVr() {
        if (!base.isDirectory) return
        val s = read("download/LinkExtractor.kt")
        val producer = s.indexOf("\"IOS_PRODUCER\", \"0.147.945\"")
        val visionos = s.indexOf("\"VISIONOS\", \"1.02\"")
        val tv = s.indexOf("\"TVHTML5\", \"5.20260707\"")
        val android = s.indexOf("\"ANDROID\", \"21.26.364\"")
        val ios = s.indexOf("\"IOS\", \"21.26.4\"")
        assertTrue(producer >= 0 && producer < visionos)
        assertTrue(visionos < tv && tv < android && android < ios)
        assertFalse(s.contains("\"ANDROID_VR\", \""))
        // Client-name ids ride with each client.
        assertTrue(s.contains("\"92\""))
        assertTrue(s.contains("\"101\""))
        assertTrue(s.contains("client.clientNameId"))
        assertTrue(s.contains("com.google.ios.youtubeproducer/0.147.945"))
    }

    @Test fun chunkHelperAndHostCheck() {
        assertEquals(4L * 1024 * 1024, GoogleVideoChunks.CHUNK_BYTES)
        assertEquals("bytes=0-4194303", GoogleVideoChunks.rangeHeader(0))
        assertEquals(
            "bytes=1048576-5242879",
            GoogleVideoChunks.rangeHeader(1048576)
        )
        assertTrue(GoogleVideoChunks.isGoogleVideo(
            "https://rr1---sn-x.googlevideo.com/videoplayback?expire=1"))
        assertTrue(GoogleVideoChunks.isGoogleVideo(
            "https://googlevideo.com/videoplayback"))
        assertFalse(GoogleVideoChunks.isGoogleVideo(
            "https://evilgooglevideo.com/videoplayback"))
        assertFalse(GoogleVideoChunks.isGoogleVideo(
            "https://googlevideo.com.evil.example/videoplayback"))
        assertFalse(GoogleVideoChunks.isGoogleVideo("not a url"))
    }

    @Test fun chunkedDownloadWiring() {
        if (!base.isDirectory) return
        val s = read("download/DownloadManager.kt")
        assertTrue(s.contains("GoogleVideoChunks.isGoogleVideo(requestUrl)"))
        assertTrue(s.contains("GoogleVideoChunks.rangeEnd(existing)"))
        // Bounded range even from byte 0; unbounded resume kept
        // for non-googlevideo hosts.
        assertTrue(s.contains("\"bytes=\$existing-\$rangeEnd\""))
        assertTrue(s.contains("\"bytes=\$existing-\""))
        // Chunk loop continues only on a progressing 206.
        assertTrue(s.contains("chunked && code == 206 && done > startDone"))
        // Rename only on the first chunk.
        assertTrue(s.contains("allowRename && firstChunk"))
        // No UA-swap retry for googlevideo; plain re-add error.
        assertTrue(s.contains("!chunked && !retriedRefused"))
        assertTrue(s.contains("remove this download and re-add the YouTube link"))
    }

    @Test fun version() {
        if (!base.isDirectory) return
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("Files 1.5.40"))
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("versionCode = 65"))
        assertTrue(gradle.contains("versionName = \"1.5.40\""))
    }
}
