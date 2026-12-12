package com.hizvoice.filemanger.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EditorSupportTest {

    @Test
    fun highlightRoundTripsAndClassifies() {
        val text = "# comment\nro.build.id=ABC123\necho \"hi\" 42\n"
        val tokens = highlightTokens(text)
        assertEquals(text, tokens.joinToString("") { it.text })
        assertTrue(tokens.any { it.kind == TokenKind.COMMENT })
        assertTrue(tokens.any { it.kind == TokenKind.PROPERTY && it.text == "ro.build.id" })
        assertTrue(tokens.any { it.kind == TokenKind.STRING && it.text == "\"hi\"" })
        assertTrue(tokens.any { it.kind == TokenKind.NUMBER && it.text == "42" })
        assertTrue(tokens.any { it.kind == TokenKind.KEYWORD && it.text == "echo" })
    }

    @Test
    fun diffMarksAddedRemovedSame() {
        val diff = diffLines("a\nb\nc", "a\nx\nc\nd")
        assertEquals(
            listOf(
                DiffKind.SAME, DiffKind.REMOVED, DiffKind.ADDED,
                DiffKind.SAME, DiffKind.ADDED
            ),
            diff.map { it.kind }
        )
        assertEquals("b", diff[1].text)
        assertEquals(2, diff[1].oldNo)
        assertEquals("d", diff[4].text)
        assertEquals(4, diff[4].newNo)
    }

    @Test
    fun diffIdenticalIsAllSame() {
        val diff = diffLines("one\ntwo", "one\ntwo")
        assertTrue(diff.all { it.kind == DiffKind.SAME })
        assertEquals(2, diff.size)
    }

    @Test
    fun jsonPrettyAndTree() {
        val node = JsonParser("""{"a":[1,true,null,"x\n"],"b":{}}""").parse()
        val pretty = jsonPretty(node)
        assertTrue(pretty.contains("\"a\": ["))
        assertTrue(pretty.contains("\"x\\n\""))
        // Round-trip: pretty output parses to the same pretty output.
        assertEquals(pretty, jsonPretty(JsonParser(pretty).parse()))
    }

    @Test
    fun jsonErrorHasPosition() {
        try {
            JsonParser("{\n  \"a\": }").parse()
            fail("expected ParseError")
        } catch (e: ParseError) {
            val (line, _) = e.lineCol("{\n  \"a\": }")
            assertEquals(2, line)
        }
    }

    @Test
    fun xmlPrettyAndMismatch() {
        val node = parseXml(
            """<?xml version="1.0"?><root a="1"><child>text</child><empty/></root>"""
        )
        val pretty = xmlPretty(node)
        assertTrue(pretty.contains("<root a=\"1\">"))
        assertTrue(pretty.contains("<child>text</child>"))
        assertTrue(pretty.contains("<empty/>"))
        try {
            parseXml("<root><child></root>")
            fail("expected ParseError")
        } catch (e: ParseError) {
            assertTrue(e.message!!.contains("Mismatched"))
        }
    }

    @Test
    fun hexSearchAndParse() {
        val data = byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x7F, 0x45)
        val needle = parseHexSearch("7F 45")
        assertNotNull(needle)
        assertEquals(listOf(0, 5), searchBytes(data, needle!!))
        assertNull(parseHexSearch("XYZ"))
        assertNull(parseHexSearch("ABC"))
        assertEquals("00001F00", hexOffset(0x1F00))
        assertEquals(0x1F00L, parseOffset("0x1F00"))
        assertEquals(1234L, parseOffset("1234"))
        assertNull(parseOffset("nope"))
        assertEquals(".ELF", asciiRow(data, 4))
    }

    @Test
    fun writeWithBackupKeepsOriginal() {
        val dir = Files.createTempDirectory("files-editor-test").toFile()
        try {
            val file = File(dir, "build.prop")
            file.writeText("ro.a=1\n")
            val backup = writeWithBackup(file, "ro.a=2\n".toByteArray())
            assertEquals("ro.a=2\n", file.readText())
            assertEquals("ro.a=1\n", backup.readText())
            assertTrue(backup.name.startsWith("build.prop.bak-"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
