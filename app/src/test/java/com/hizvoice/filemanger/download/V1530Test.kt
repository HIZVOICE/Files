package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import com.hizvoice.filemanger.ui.terminal.AdbPairNotification

/** V1.5.30 gates: status-bar inset at root, one Terminal name,
 *  no plain AlertDialog anywhere, explicit extractor labels. */
class V1530Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")

    @Test fun statusBarInsetAtRoot() {
        if (!base.isDirectory) return
        val main = File(base, "MainActivity.kt").readText()
        assertTrue(main.contains(".statusBarsPadding()"))
        assertTrue(main.contains(".navigationBarsPadding()"))
        // Status padding must be on the root box, before FilesApp.
        assertTrue(main.indexOf(".statusBarsPadding()") < main.indexOf("FilesApp("))
    }

    @Test fun oneTerminalNameNoVisibleCmd() {
        if (!base.isDirectory) return
        val visibleCmd = Regex("\"[^\"\n]*\\bCMD\\b[^\"\n]*\"")
        base.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            assertFalse("${f.name} still shows CMD", visibleCmd.containsMatchIn(f.readText()))
        }
        assertTrue(File(base, "ui/FilesApp.kt").readText().contains("CMD(\"Terminal\""))
        assertTrue(File(base, "ui/settings/SettingsScreen.kt").readText()
            .contains("\"Terminal / ADB\""))
    }

    @Test fun noPlainAlertDialog() {
        if (!base.isDirectory) return
        base.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            val src = f.readText()
            assertFalse("${f.name} imports plain AlertDialog",
                src.contains("import androidx.compose.material3.AlertDialog"))
            assertFalse("${f.name} calls plain AlertDialog",
                Regex("(?<!Files)AlertDialog\\(").containsMatchIn(src))
        }
        val pill = File(base, "ui/components/PillDialog.kt").readText()
        assertTrue(pill.contains("ModalBottomSheet"))
    }

    @Test fun extractorLabelsExplicit() {
        if (!base.isDirectory) return
        val src = File(base, "download/LinkExtractor.kt").readText()
        assertTrue(src.contains("\"No watermark\""))
        assertTrue(src.contains("\"Normal (with watermark)\""))
        assertTrue(src.contains("\"Audio only\""))
        assertFalse(src.contains("no watermark if exposed"))
    }

    @Test fun shadePairingInputParsing() {
        assertEquals(null to "123456", AdbPairNotification.parseInput("123456"))
        assertEquals(37123 to "123456", AdbPairNotification.parseInput("37123 123456"))
        assertEquals(37123 to "123456", AdbPairNotification.parseInput("port 37123 code 123456"))
        assertNull(AdbPairNotification.parseInput("12345"))
        assertNull(AdbPairNotification.parseInput(""))
        assertNull(AdbPairNotification.parseInput(null))
        assertNull(AdbPairNotification.parseInput("99999 123456"))
    }

    @Test fun playerMenuGroupedPillSheet() {
        if (!base.isDirectory) return
        val src = File(base, "ui/player/PlayerScreen.kt").readText()
        assertFalse(src.contains("DropdownMenu("))
        for (item in listOf(
            // V1.5.31 Mi sheet supersedes grouped sheet labels.
            "Floating", "Fullscreen", "Background",
            "Auto floating video", "Stop after", "Resume position",
            "Speed", "Audio track", "Subtitles", "Equalizer",
            "Aspect ratio", "Audio / subtitle delay", "Sleep timer",
            "Load subtitle file", "Snapshot",
            "Playlist", "Share", "Cast", "Info",
            "Volume", "Brightness", "Playback mode"
        )) assertTrue("player menu lost $item", src.contains(item))
    }
}
