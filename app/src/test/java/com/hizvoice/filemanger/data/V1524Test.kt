package com.hizvoice.filemanger.data

import com.hizvoice.filemanger.ui.terminal.stripShellPromptLines
import org.junit.Assert.assertEquals
import org.junit.Test

class V1524Test {
    @Test
    fun stripsMkshPromptKeepsOutput() {
        val input = "Files Terminal — PTY shell.\n" +
            ":/storage/emulated/0/Download $ \n" +
            "hello\n/storage/emulated/0/Download > \n" +
            ":/data #\nworld $5\n"
        assertEquals(
            "Files Terminal — PTY shell.\nhello\nworld $5",
            stripShellPromptLines(input).trimEnd('\n')
        )
    }
}
