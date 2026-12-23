package com.hizvoice.filemanger.data

import com.hizvoice.filemanger.ui.terminal.parseLastShellPrompt
import com.hizvoice.filemanger.ui.terminal.promptLabel
import com.hizvoice.filemanger.ui.terminal.renderTerminalOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V1525Test {
    @Test
    fun echoRenderedOnceWithOurPrompt() {
        val input = "Files Terminal — PTY shell.\n" +
            ":/storage/emulated/0/Download $ su\n" +
            ":/storage/emulated/0/ # id\n" +
            "uid=0(root)\n" +
            "/storage/emulated/0/ > ls\n" +
            "world $5\n"
        assertEquals(
            "Files Terminal — PTY shell.\nDownload > su\n0 # id\n" +
                "uid=0(root)\n0 > ls\nworld $5",
            renderTerminalOutput(input).trimEnd('\n')
        )
    }

    @Test
    fun lastPromptTracksCwdAndRoot() {
        val p = parseLastShellPrompt(
            ":/storage/emulated/0/Download $ su\n:/data/adb # "
        )!!
        assertEquals("/data/adb", p.cwd)
        assertTrue(p.root == true)
        val q = parseLastShellPrompt(":/data/adb # exit\n:/sdcard $ ")!!
        assertEquals("/sdcard", q.cwd)
        assertFalse(q.root == true)
    }

    @Test
    fun labelHandlesTrailingSlashAndRoot() {
        assertEquals("0 >", promptLabel("/storage/emulated/0/", false))
        assertEquals("Download #", promptLabel("/sdcard/Download", true))
        assertEquals("/ >", promptLabel("/", false))
    }
}
