package com.hizvoice.filemanger.download

import com.hizvoice.filemanger.media.PlayerGestures
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** V1.5.34 gates: pending list 8 items. */
class V1534Test {
    private val base = File("src/main/java/com/hizvoice/filemanger")
    private fun read(p: String) = File(base, p).readText()

    @Test fun gestureZonesAndLevels() {
        assertEquals(PlayerGestures.Zone.BRIGHTNESS,
            PlayerGestures.zone(10f, 900f))
        assertEquals(PlayerGestures.Zone.LIST,
            PlayerGestures.zone(450f, 900f))
        assertEquals(PlayerGestures.Zone.VOLUME,
            PlayerGestures.zone(890f, 900f))
        // Swipe up raises, down lowers, clamped 0..1.
        assertEquals(0.75f,
            PlayerGestures.levelAfterDrag(0.5f, -250f, 1000f), 0.001f)
        assertEquals(0.25f,
            PlayerGestures.levelAfterDrag(0.5f, 250f, 1000f), 0.001f)
        assertEquals(1f,
            PlayerGestures.levelAfterDrag(0.9f, -500f, 1000f), 0.001f)
        assertEquals(0f,
            PlayerGestures.levelAfterDrag(0.1f, 500f, 1000f), 0.001f)
    }

    @Test fun playerPendingItems() {
        if (!base.isDirectory) return
        val s = read("ui/player/PlayerScreen.kt")
        // 1 Info duplicate gone, Share/Cast stay
        // (Playlist top icon hidden in V1.5.35).
        assertFalse(s.contains("contentDescription = \"Info\""))
        assertFalse(s.contains("contentDescription = \"Playlist\""))
        for (label in listOf("Share", "Cast"))
            assertTrue(s.contains("contentDescription = \"$label\""))
        // 2 Up next pills on dark sheet, no divider board.
        assertTrue(s.contains("each track its own pill"))
        assertFalse(s.contains("HorizontalDivider("))
        // 3 side/middle gestures.
        assertTrue(s.contains("PlayerGestures.Zone.BRIGHTNESS"))
        assertTrue(s.contains("PlayerGestures.Zone.VOLUME"))
        assertTrue(s.contains("zone == PlayerGestures.Zone.LIST"))
        assertTrue(s.contains("BRIGHTNESS_OVERRIDE_NONE"))
        // 4 Fullscreen before Shuffle, Snapshot after Repeat,
        // both on player, neither a sheet GridItem.
        assertTrue(s.indexOf("\"Fullscreen\"") <
            s.indexOf("shuffle = !shuffle"))
        assertTrue(s.indexOf("snapshotCurrent()") <
            s.indexOf("Icons.Filled.CameraAlt"))
        assertFalse(s.contains("\"Fullscreen\",\n                        enabled"))
        // 5 Sleep gone, Stop slider visible in sheet.
        assertFalse(s.contains("setSleepTimer"))
        assertFalse(s.contains("\"Sleep timer\" ->"))
        assertTrue(s.contains("\"Stop timer: Off\""))
        assertTrue(s.contains("Stop at end of this track"))
        val vlc = read("media/VlcPlayer.kt")
        assertFalse(vlc.contains("fun setSleepTimer"))
        assertTrue(vlc.contains("fun setStopAfterTimer"))
        // 6 even grid: chunked 4, equal-weight cells.
        assertTrue(s.contains("gridItems.chunked(4)"))
        assertTrue(s.contains("Box(modifier = Modifier.weight(1f))"))
    }

    @Test fun sdCardOpens() {
        if (!base.isDirectory) return
        val browse = read("ui/browse/BrowseScreen.kt")
        assertTrue(browse.contains(
            "currentDir.absolutePath == internalRoot.absolutePath"))
        assertFalse(browse.contains(
            "roots.any { it.absolutePath == currentDir.absolutePath }"))
        val repo = read("data/FileRepository.kt")
        assertTrue(repo.contains("File(\"/storage\").listFiles()"))
        assertTrue(repo.contains("dir.name == \"emulated\""))
    }

    @Test fun settingsMakeoverKeepsSettings() {
        if (!base.isDirectory) return
        val ui = read("ui/settings/SettingsScreen.kt")
        assertTrue(ui.contains("SettingsSectionHeader"))
        assertTrue(ui.contains("SettingsIconChip"))
        assertTrue(ui.contains("surfaceContainerLow"))
        assertTrue(ui.contains("Files 1.5.35"))
        // No setting lost in the makeover.
        for (label in listOf(
            "Dynamic colour", "Show hidden files", "Category order",
            "Menu style", "Pin Dev tab", "Left tab", "Dual Pane start",
            "Pair from notification", "Auto-reconnect", "Root access",
            "Keep deleted items for", "Check for updates automatically",
            "Check now", "Default", "Dark", "AMOLED"
        )) assertTrue("settings lost $label", ui.contains(label))
    }
}
