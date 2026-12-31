package com.hizvoice.filemanger.heavy

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V1.5.46 .sh flashing runner pure-logic gates. */
class V1546ScriptRunnerTest {

    @Test fun previewClassifiesFlashingAndDestructive() {
        val preview = ScriptRunner.preview(
            """
            #!/bin/sh
            # flash-all for camellia
            fastboot flash boot boot.img
            fastboot erase userdata
            fastboot reboot
            dd if=super.img of=/dev/block/by-name/super
            rm -rf /tmp/rom
            echo done
            """.trimIndent()
        )
        assertEquals(8, preview.lineCount)
        assertEquals(2, preview.flashingCount)
        assertEquals(2, preview.destructiveCount)
        assertTrue(preview.hasDanger)
        assertEquals(
            ScriptRunner.LineKind.COMMENT,
            preview.lines[1].kind
        )
        assertEquals(
            ScriptRunner.LineKind.NORMAL,
            preview.lines[4].kind // fastboot reboot is safe
        )
        assertTrue(preview.lines[2].dangerous)
    }

    @Test fun safeScriptHasNoDanger() {
        val preview = ScriptRunner.preview(
            "echo hi\nfastboot devices\nadb devices\nls -la\n"
        )
        assertFalse(preview.hasDanger)
        assertEquals(0, preview.flashingCount)
    }

    @Test fun commentedFlashLineIsNotDangerous() {
        val preview = ScriptRunner.preview(
            "# fastboot flash boot boot.img\n"
        )
        assertFalse(preview.hasDanger)
    }

    @Test fun pathPutsBinFirstAndKeepsSystemDirs() {
        val path = ScriptRunner.buildPath(
            File("/data/files/bin"), "/system/bin:/custom"
        )
        assertEquals(
            "/data/files/bin:/system/bin:/custom:" +
                "/system/xbin:/vendor/bin",
            path
        )
    }

    @Test fun pathToolsCoverFastbootAdbKitchen() {
        assertEquals(
            "libfastboot.so", ScriptRunner.PATH_TOOLS["fastboot"]
        )
        assertEquals("libadb.so", ScriptRunner.PATH_TOOLS["adb"])
        assertEquals(
            "liblpmake.so", ScriptRunner.PATH_TOOLS["lpmake"]
        )
        assertEquals(
            "libextracterofs.so",
            ScriptRunner.PATH_TOOLS["extract.erofs"]
        )
    }

    @Test fun wrapperStopsOnErrorAndQuotesPath() {
        val cmd = ScriptRunner.wrapperCommand(
            File("/sdcard/ROM's/flash-all.sh")
        )
        assertTrue(cmd.startsWith("set -e; exec /system/bin/sh "))
        assertTrue(cmd.contains("'\\''"))
        assertEquals(
            "/sdcard/ROM's",
            ScriptRunner.workDirFor(
                File("/sdcard/ROM's/flash-all.sh")
            ).path
        )
    }

    @Test fun deviceOutputParsing() {
        assertEquals(
            listOf("ABC123"),
            ScriptRunner.parseFastbootDevices(
                "ABC123\tfastboot\n"
            )
        )
        assertEquals(
            emptyList<String>(),
            ScriptRunner.parseFastbootDevices("")
        )
        assertEquals(
            listOf("XYZ789"),
            ScriptRunner.parseAdbDevices(
                "List of devices attached\nXYZ789\tdevice\n" +
                    "OFF1\toffline\n"
            )
        )
    }

    @Test fun kitchenToolsIncludeFastboot() {
        assertEquals(
            "libfastboot.so", KitchenNative.TOOLS["fastboot"]
        )
    }
}
