package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.39 gates: YouTube multi-client + adaptive mux, tab stays in Dev. */
class V1539Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun youtubeMultiClientNoRetired() {
        if (!base.isDirectory) return
        val s = read("download/LinkExtractor.kt")
        assertFalse(s.contains("19.09.37"))
        // V1.5.40 chain: producer first, ANDROID_VR dropped.
        assertTrue(s.contains("\"IOS_PRODUCER\", \"0.147.945\""))
        assertTrue(s.contains("\"ANDROID\", \"21.26.364\""))
        assertTrue(s.contains("\"IOS\", \"21.26.4\""))
        assertFalse(s.contains("\"ANDROID_VR\", \""))
        // Plain errors, never a bare URL.
        assertTrue(s.contains("sign-in / bot check"))
        assertTrue(s.contains("conn.responseCode"))
        assertTrue(s.contains("errorStream"))
    }

    @Test fun adaptivePairing() {
        if (!base.isDirectory) return
        val s = read("download/LinkExtractor.kt")
        assertTrue(s.contains("parseYouTubeOptions"))
        assertTrue(s.contains("companionUrl = audio.url"))
        assertTrue(s.contains("Video only (no sound)"))
        assertTrue(s.contains("Audio only"))
    }

    @Test fun companionDownloadAndMux() {
        if (!base.isDirectory) return
        val s = read("download/DownloadManager.kt")
        assertTrue(s.contains("companionUrl"))
        assertTrue(s.contains(".part.audio"))
        assertTrue(s.contains("MediaMuxer"))
        assertTrue(s.contains("muxed"))
        // Failure keeps parts for resume; cancel cleans both.
        assertTrue(s.contains("parts kept, resume to retry"))
        val ui = read("ui/network/NetworkScreen.kt")
        assertTrue(ui.contains("opt.companionUrl"))
        assertTrue(ui.contains("!it.startsWith(\"https://\")"))
    }

    @Test fun downloadTabStaysInDev() {
        if (!base.isDirectory) return
        val app = read("ui/FilesApp.kt")
        assertFalse(app.contains("DOWNLOAD(\"Download\""))
        assertTrue(app.contains("onOpenDownload = { showDownloads = true }"))
        assertTrue(app.contains("BackHandler { showDownloads = false }"))
    }

    @Test fun version() {
        if (!base.isDirectory) return
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("Files 1.5.40"))
    }
}
