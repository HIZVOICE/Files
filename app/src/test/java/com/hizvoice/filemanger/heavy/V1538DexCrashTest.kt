package com.hizvoice.filemanger.heavy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V1.5.38 gate: corrupt/truncated DEX must not crash (2026-12-25
 *  IndexOutOfBounds index=156252 limit=122660 in composition). */
class V1538DexCrashTest {
    private fun dex(size: Int, fields: Map<Int, Int>): ByteArray {
        val b = ByteArray(size)
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(b)
        for ((off, v) in fields) for (i in 0..3)
            b[off + i] = (v ushr (8 * i)).toByte()
        return b
    }

    @Test fun headerOffsetsPastEof() {
        // Declared tables far past a 122660-byte file, like the crash.
        val d = DexFile(dex(122660, mapOf(
            56 to 50000, 60 to 156252,   // string_ids past EOF
            64 to 50000, 68 to 156252,   // type_ids
            72 to 50000, 76 to 156252,   // proto_ids
            80 to 50000, 84 to 156252,   // field_ids
            88 to 50000, 92 to 156252,   // method_ids
            96 to 50000, 100 to 156252   // class_defs
        )))
        assertEquals(emptyList<String>(), d.allStrings())
        assertEquals(0, d.classes().size)
        assertEquals("?", d.string(0))
        assertTrue(d.disassemble(156252).isNotEmpty())
    }

    @Test fun stringDataOffsetPastEof() {
        // One string_id at 112 pointing past EOF.
        val d = DexFile(dex(200, mapOf(56 to 1, 60 to 112, 112 to 156252)))
        assertEquals(listOf("?"), d.allStrings())
    }

    @Test fun classDataCountsCorrupt() {
        // One class_def at 112, class_data at 144 with huge uleb counts.
        val b = dex(200, mapOf(96 to 1, 100 to 112, 112 + 24 to 144))
        for (i in 144 until 160) b[i] = 0xFF.toByte()
        val classes = DexFile(b).classes()
        assertEquals(1, classes.size)
        assertTrue(classes[0].fields.size < 100)
        assertTrue(classes[0].methods.size < 100)
    }

    @Test fun versionGate() {
        val base = File("src/main/java/com/hizvoice/filemanger")
        if (!base.isDirectory) return
        assertTrue(File(base, "ui/settings/SettingsScreen.kt").readText()
            .contains("Files 1.5.38"))
        assertTrue(File(base, "heavy/HeavyTools.kt").readText()
            .contains("o < 0 || o >= size"))
        // Download: no bottom tab, one Dev tile entry.
        val app = File(base, "ui/FilesApp.kt").readText()
        assertTrue(!app.contains("Tab.DOWNLOAD"))
        assertTrue(app.contains("showDownloads"))
        val dev = File(base, "ui/tools/ToolsScreen.kt").readText()
        assertEquals(1, dev.split("ToolTile(\"Download\"").size - 1)
    }
}
