package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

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
        val visibleCmd = Regex("\"[^\"]*\\bCMD\\b[^\"]*\"")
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
        assertFalse(src.contains("Video option"))
        assertFalse(src.contains("no watermark if exposed"))
    }
}
