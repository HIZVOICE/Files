package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.36 gates: Vault fast, Download tab, DEX streaming. */
class V1536Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun vaultFast() {
        if (!base.isDirectory) return
        val s = read("heavy/HeavyTools.kt")
        assertTrue(s.contains("keyCache"))
        assertTrue(s.contains("fun lockSession()"))
        assertTrue(s.contains("readIndex"))
        assertTrue(s.contains("no full decrypt-verify"))
        assertFalse(s.contains("Verify before the original may be removed: decrypt"))
    }

    @Test fun downloadOwnTabNetworkDeduped() {
        if (!base.isDirectory) return
        val app = read("ui/FilesApp.kt")
        assertFalse(app.contains("DOWNLOAD(\"Download\""))
        assertTrue(app.contains("downloadsOnly = true"))
        val net = read("ui/network/NetworkScreen.kt")
        assertTrue(net.contains("if (!downloadsOnly)"))
        assertTrue(net.contains("if (downloadsOnly)"))
        assertFalse(net.contains("Servers, WiFi share, FTP and downloads"))
    }

    @Test fun dexStreamingNoCap() {
        if (!base.isDirectory) return
        val s = read("ui/heavy/HeavyScreens.kt")
        assertFalse(s.contains("48 * 1024 * 1024"))
        assertTrue(s.contains("DexFile.fromFile"))
        val h = read("heavy/HeavyTools.kt")
        assertTrue(h.contains("MapMode.READ_ONLY"))
    }

    @Test fun vaultNotificationDiscreetAutoDismiss() {
        if (!base.isDirectory) return
        val bt = read("tasks/BackgroundTasks.kt")
        assertTrue(bt.contains("discreet: Boolean"))
        assertTrue(bt.contains("TaskNotifications.cancel(appContext, id)"))
        assertTrue(read("ui/heavy/HeavyScreens.kt").contains("discreet = true"))
        assertTrue(read("tasks/TaskService.kt").contains("Working in the background"))
    }

    @Test fun version() {
        if (!base.isDirectory) return
        assertTrue(read("ui/settings/SettingsScreen.kt").contains("Files 1.5.40"))
    }
}
