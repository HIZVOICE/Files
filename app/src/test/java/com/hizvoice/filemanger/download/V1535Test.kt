package com.hizvoice.filemanger.download

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.35 gates: Hizvoice pending list 6 items. */
class V1535Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun playerSnapshotPlaylistEqualizer() {
        if (!base.isDirectory) return
        val s = read("ui/player/PlayerScreen.kt")
        // Snapshot bigger than neighbours' 26dp.
        val snap = s.substring(s.indexOf("contentDescription = \"Snapshot\""))
        assertTrue(snap.take(400).contains("Modifier.size(32.dp)"))
        // Playlist top-right icon hidden; queue still opens
        // by middle swipe (showQueue kept).
        assertFalse(s.contains("contentDescription = \"Playlist\""))
        assertTrue(s.contains("showQueue = true"))
        // Equalizer presets are pills on dark sheet.
        assertTrue(s.contains("presets as pills on the dark"))
        assertTrue(s.contains("containerColor = Color(0xFF1C1C1E)"))
        val eq = s.substring(s.indexOf("\"Equalizer\" -> {"))
        assertTrue(eq.take(1600).contains("FlowRow("))
        assertTrue(eq.take(1600).contains("PillButton("))
        assertTrue(eq.take(1600).contains("applyEqualizerPreset(index)"))
    }

    @Test fun predictiveBackEverywhere() {
        if (!base.isDirectory) return
        val comp = read("ui/components/PredictiveBack.kt")
        assertTrue(comp.contains("PredictiveBackHandler"))
        assertTrue(comp.contains("PredictiveBackState.progress"))
        assertTrue(comp.contains("CancellationException"))
        // No plain BackHandler import left anywhere: every
        // surface routes through FilesBackHandler.
        base.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            assertFalse(
                "${f.name} plain BackHandler",
                f.readText().contains(
                    "import androidx.activity.compose.BackHandler"
                )
            )
        }
        val main = read("MainActivity.kt")
        assertTrue(main.contains("PredictiveBackState.progress"))
        assertTrue(main.contains("translationX"))
        val browse = read("ui/browse/BrowseScreen.kt")
        // Custom folder strip pre-13 only; system owns edge after.
        assertTrue(browse.contains("Build.VERSION.SDK_INT < 33"))
        val manifest = File(
            "src/main/AndroidManifest.xml"
        ).readText()
        assertTrue(manifest.contains(
            "android:enableOnBackInvokedCallback=\"true\""))
    }

    @Test fun dualPaneIconsOpenFullMenu() {
        if (!base.isDirectory) return
        val s = read("ui/system/SystemScreens2.kt")
        // Bigger proper icons/thumbnails, no emoji rows.
        assertTrue(s.contains("FileLeadingVisual(entry, size = 36.dp)"))
        assertFalse(s.contains("\"📁 \""))
        assertFalse(s.contains("\"📄 \""))
        // Tap opens/plays like Browse.
        assertTrue(s.contains("openEntry(pane, entry, entries)"))
        assertTrue(s.contains("openFile(context, entry, handlers"))
        assertTrue(s.contains("isMediaFile(it.file)"))
        // Long-press/⋮ full Browse menu + dialogs.
        assertTrue(s.contains("ActionChipSheet("))
        assertTrue(s.contains("dualRowActions(pane, entry, paneEntries)"))
        for (label in listOf(
            "onOpenWith", "onShare", "onRename", "onDelete",
            "onProperties", "onExtract", "onChecksum", "onEdit",
            "onHex", "onCompare", "onCompress", "onSplitMerge",
            "onSymlink", "onBookmark", "onCopyPath", "onAddToHome",
            "onMoveToVault", "onTerminalHere", "onOpenLocation"
        )) assertTrue("dual menu lost $label", s.contains(label))
        val app = read("ui/FilesApp.kt")
        // Both dual surfaces (tab + system page) get handlers.
        assertTrue(app.split("DualPaneScreen(").size - 1 >= 2)
        assertTrue(app.contains("onMoveToVault = { vaultMoveFiles = it }"))
    }

    @Test fun themesDefaultDarkAmoled() {
        if (!base.isDirectory) return
        val settings = read("data/Settings.kt")
        assertTrue(settings.contains(
            "enum class ThemeMode { SYSTEM, DARK, AMOLED }"))
        // Saved Dual Pane choice migrates to Dark, persisted.
        assertTrue(settings.contains("if (name == \"DUAL_PANE\")"))
        assertTrue(settings.contains("setThemeMode(context, ThemeMode.DARK)"))
        val theme = read("ui/theme/Theme.kt")
        assertTrue(theme.contains("background = Color.Black"))
        assertTrue(theme.contains("surface = Color.Black"))
        assertFalse(theme.contains("DUAL_PANE"))
        val ui = read("ui/settings/SettingsScreen.kt")
        for (label in listOf("\"Default", "\"Dark", "\"AMOLED"))
            assertTrue(ui.contains(label))
        assertFalse(ui.contains("ThemeMode.DUAL_PANE"))
        assertTrue(ui.contains("Files 1.5.38"))
    }
}
