package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.31 gates: raised transparent transport, Mi sheet
 *  grid/sliders/segmented, real DLNA Cast, vault no cast. */
class V1531Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun player() =
        File(base, "ui/player/PlayerScreen.kt").readText()

    @Test fun raisedTransparentTransportGapDelete() {
        if (!base.isDirectory) return
        val s = player()
        assertTrue(s.contains("offset(y = (-14).dp)"))
        assertTrue(s.contains("Color.White.copy(alpha = 0.14f)"))
        assertTrue(s.contains("Spacer(modifier = Modifier.height(18.dp))"))
    }

    @Test fun miSheetGridSlidersSegmented() {
        if (!base.isDirectory) return
        val s = player()
        for (label in listOf(
            "\"Playlist\"", "\"Share\"", "\"Subtitles\"",
            "\"Audio track\"", "\"Cast\"", "\"Info\"",
            "\"Volume\"", "\"Brightness\"", "\"Playback mode\"",
            "\"More options\"", "\"Speed\"", "\"Equalizer\"",
            "\"Sleep timer\"", "\"Snapshot\""
        )) assertTrue("missing $label", s.contains(label))
    }

    @Test fun dualPanePolish() {
        if (!base.isDirectory) return
        val s = File(base, "ui/system/SystemScreens2.kt").readText()
        assertTrue(s.contains("surfaceVariant.copy(alpha = 0.55f)"))
        assertTrue(s.contains("vertical = 4.dp"))
        assertTrue(s.contains("Color.Transparent"))
    }

    @Test fun onlyDefaultAndDualPaneThemes() {
        if (!base.isDirectory) return
        val settings = File(base, "data/Settings.kt").readText()
        assertTrue(settings.contains("enum class ThemeMode { SYSTEM, DUAL_PANE }"))
        assertFalse(settings.contains("LIQUID_GLASS,"))
        val ui = File(base, "ui/settings/SettingsScreen.kt").readText()
        assertFalse(ui.contains("Liquid Glass Light"))
        assertTrue(ui.contains("\"Dual Pane\""))
        assertTrue(ui.contains("\"Default\""))
    }

    @Test fun settingsPillChoicesCompact() {
        if (!base.isDirectory) return
        val ui = File(base, "ui/settings/SettingsScreen.kt").readText()
        assertFalse(ui.contains("RadioButton"))
        assertFalse(ui.contains("ThemePreviewCard"))
        assertTrue(ui.contains("PillButton("))
        assertTrue(ui.contains("RoundedCornerShape(20.dp)"))
    }

    @Test fun compressEveryEntry7zzOptions() {
        if (!base.isDirectory) return
        for (f in listOf("ui/browse/BrowseScreen.kt",
            "ui/browse/RecentScreen.kt", "ui/browse/BookmarksScreen.kt")) {
            val src = File(base, f).readText()
            assertTrue("$f compress dead", src.contains("onCompress = { compressSources"))
            assertTrue("$f no dialog", src.contains("CreateArchiveDialog("))
        }
        val dlg = File(base, "ui/tools/ToolsDialogs.kt").readText()
        for (label in listOf("7zz level", "Dictionary (MB)", "Split volumes",
            "Encrypt filenames (header)", "Solid", "Self-extracting",
            "Update existing", "Test after create", "7zz benchmark",
            "ISO, WIM, CAB, DMG"))
            assertTrue("compress missing $label", dlg.contains(label))
    }

    @Test fun realDlnaCastNotFake() {
        if (!base.isDirectory) return
        val cast = File(base, "media/DlnaCast.kt").readText()
        assertTrue(cast.contains("M-SEARCH"))
        assertTrue(cast.contains("SetAVTransportURI"))
        assertTrue(cast.contains("Content-Range"))
        val s = player()
        assertTrue(s.contains("DlnaCast.discover"))
        assertTrue(s.contains("DlnaCast.castTo"))
        // Vault never casts or shares.
        assertTrue(s.contains("enabled = !vaultMode"))
    }
}
