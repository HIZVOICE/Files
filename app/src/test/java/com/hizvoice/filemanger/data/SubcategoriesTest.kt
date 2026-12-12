package com.hizvoice.filemanger.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class SubcategoriesTest {

    @Test
    fun sourceLabels() {
        assertEquals(
            "Camera",
            Subcategories.sourceOf(File("/storage/emulated/0/DCIM/Camera/IMG1.jpg"))
        )
        assertEquals(
            "Screenshots",
            Subcategories.sourceOf(File("/storage/emulated/0/Pictures/Screenshots/a.png"))
        )
        assertEquals(
            "WhatsApp",
            Subcategories.sourceOf(
                File("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/a.jpg")
            )
        )
        assertEquals(
            "Telegram",
            Subcategories.sourceOf(File("/storage/emulated/0/Telegram/Telegram Images/a.jpg"))
        )
        assertEquals(
            "Download",
            Subcategories.sourceOf(File("/storage/emulated/0/Download/rom.zip"))
        )
    }

    @Test
    fun tabsOrderedWithCounts() {
        val entries = listOf(
            FileEntry(File("/storage/emulated/0/Download/a.zip")),
            FileEntry(File("/storage/emulated/0/DCIM/Camera/a.jpg")),
            FileEntry(File("/storage/emulated/0/DCIM/Camera/b.jpg")),
            FileEntry(File("/storage/emulated/0/Pictures/Screenshots/c.png"))
        )
        assertEquals(
            listOf("Camera" to 2, "Screenshots" to 1, "Download" to 1),
            Subcategories.tabs(entries)
        )
        assertEquals(2, Subcategories.filter(entries, "Camera").size)
        assertEquals(4, Subcategories.filter(entries, null).size)
    }
}
