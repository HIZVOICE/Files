package com.hizvoice.filemanger.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Synthetic AXML fixture (V1.4.3): UTF-8 string pool, resource
 * map, android namespace, <manifest> with string/int/bool/
 * reference attributes and a nested <uses-sdk>, plus a UTF-16
 * pool variant. Built byte-by-byte so the parser is tested
 * against the documented chunk layout, not a captured file.
 */
class AxmlTest {

    private class Le {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }
        fun u32(v: Long) {
            out.write((v and 0xFF).toInt()); out.write((v shr 8 and 0xFF).toInt())
            out.write((v shr 16 and 0xFF).toInt()); out.write((v shr 24 and 0xFF).toInt())
        }
        fun bytes(b: ByteArray) { out.write(b) }
        fun pad4() { while (out.size() % 4 != 0) out.write(0) }
        fun build(): ByteArray = out.toByteArray()
    }

    private val strings = listOf(
        "android", // 0
        "http://schemas.android.com/apk/res/android", // 1
        "manifest", // 2
        "package", // 3
        "com.example.app", // 4
        "versionCode", // 5
        "versionName", // 6
        "1.0", // 7
        "uses-sdk", // 8
        "minSdkVersion", // 9
        "targetSdkVersion", // 10
        "application", // 11
        "label", // 12
        "exported", // 13
        "activity", // 14
        "name", // 15
        ".MainActivity" // 16
    )

    private fun stringPool(utf8: Boolean): ByteArray {
        val data = Le()
        val offsets = mutableListOf<Int>()
        for (s in strings) {
            offsets.add(data.out.size())
            if (utf8) {
                val b = s.toByteArray(Charsets.UTF_8)
                data.out.write(s.length); data.out.write(b.size)
                data.bytes(b); data.out.write(0)
            } else {
                data.u16(s.length)
                data.bytes(s.toByteArray(Charsets.UTF_16LE))
                data.u16(0)
            }
        }
        data.pad4()
        val headerSize = 28
        val stringsStart = headerSize + 4 * strings.size
        val chunk = Le()
        chunk.u16(0x0001); chunk.u16(headerSize)
        chunk.u32((stringsStart + data.out.size()).toLong())
        chunk.u32(strings.size.toLong()); chunk.u32(0)
        chunk.u32(if (utf8) 0x100 else 0)
        chunk.u32(stringsStart.toLong()); chunk.u32(0)
        offsets.forEach { chunk.u32(it.toLong()) }
        chunk.bytes(data.build())
        return chunk.build()
    }

    private fun resourceMap(): ByteArray {
        val ids = IntArray(strings.size)
        ids[5] = 0x0101021b // versionCode
        ids[6] = 0x0101021c // versionName
        ids[9] = 0x0101020c // minSdkVersion
        ids[10] = 0x01010270 // targetSdkVersion
        val chunk = Le()
        chunk.u16(0x0180); chunk.u16(8)
        chunk.u32((8 + 4 * ids.size).toLong())
        ids.forEach { chunk.u32(it.toLong()) }
        return chunk.build()
    }

    private fun namespace(start: Boolean): ByteArray {
        val chunk = Le()
        chunk.u16(if (start) 0x0100 else 0x0101); chunk.u16(16); chunk.u32(24)
        chunk.u32(0); chunk.u32(0xFFFFFFFF) // line, comment
        chunk.u32(0); chunk.u32(1) // prefix "android", uri
        return chunk.build()
    }

    // attr: nsIdx, nameIdx, rawIdx, dataType, data
    private fun startElement(
        ns: Int, name: Int, attrs: List<IntArray>
    ): ByteArray {
        val chunk = Le()
        chunk.u16(0x0102); chunk.u16(16)
        chunk.u32((36 + 20 * attrs.size).toLong())
        chunk.u32(0); chunk.u32(0xFFFFFFFF)
        chunk.u32(ns.toLong() and 0xFFFFFFFF)
        chunk.u32(name.toLong())
        chunk.u16(20); chunk.u16(20); chunk.u16(attrs.size)
        chunk.u16(0); chunk.u16(0); chunk.u16(0)
        for (a in attrs) {
            chunk.u32(a[0].toLong() and 0xFFFFFFFF)
            chunk.u32(a[1].toLong())
            chunk.u32(a[2].toLong() and 0xFFFFFFFF)
            chunk.u16(8); chunk.out.write(0); chunk.out.write(a[3])
            chunk.u32(a[4].toLong() and 0xFFFFFFFF)
        }
        return chunk.build()
    }

    private fun endElement(ns: Int, name: Int): ByteArray {
        val chunk = Le()
        chunk.u16(0x0103); chunk.u16(16); chunk.u32(24)
        chunk.u32(0); chunk.u32(0xFFFFFFFF)
        chunk.u32(ns.toLong() and 0xFFFFFFFF); chunk.u32(name.toLong())
        return chunk.build()
    }

    private fun fixture(utf8: Boolean): ByteArray {
        val body = Le()
        body.bytes(stringPool(utf8))
        body.bytes(resourceMap())
        body.bytes(namespace(true))
        // <manifest package="com.example.app"
        //           android:versionCode="7" android:versionName="1.0">
        body.bytes(
            startElement(
                -1, 2, listOf(
                    intArrayOf(-1, 3, 4, 0x03, 4),
                    intArrayOf(1, 5, -1, 0x10, 7),
                    intArrayOf(1, 6, 7, 0x03, 7)
                )
            )
        )
        // <uses-sdk android:minSdkVersion="30" android:targetSdkVersion="35" />
        body.bytes(
            startElement(
                -1, 8, listOf(
                    intArrayOf(1, 9, -1, 0x10, 30),
                    intArrayOf(1, 10, -1, 0x10, 35)
                )
            )
        )
        body.bytes(endElement(-1, 8))
        // <application android:label="@0x7f0f0001">
        body.bytes(
            startElement(
                -1, 11, listOf(intArrayOf(1, 12, -1, 0x01, 0x7f0f0001))
            )
        )
        // <activity android:name=".MainActivity" android:exported="true" />
        body.bytes(
            startElement(
                -1, 14, listOf(
                    intArrayOf(1, 15, 16, 0x03, 16),
                    intArrayOf(1, 13, -1, 0x12, -1)
                )
            )
        )
        body.bytes(endElement(-1, 14))
        body.bytes(endElement(-1, 11))
        body.bytes(endElement(-1, 2))
        body.bytes(namespace(false))

        val file = Le()
        file.u16(0x0003); file.u16(8)
        file.u32((8 + body.out.size()).toLong())
        file.bytes(body.build())
        return file.build()
    }

    @Test
    fun decodesUtf8PoolManifest() {
        val bytes = fixture(utf8 = true)
        assertTrue(Axml.isBinaryXml(bytes))
        val xml = Axml.decode(bytes)
        assertTrue(xml.contains("<manifest"))
        assertTrue(xml.contains("xmlns:android="))
        assertTrue(xml.contains("package=\"com.example.app\""))
        assertTrue(xml.contains("android:versionCode=\"7\""))
        assertTrue(xml.contains("android:versionName=\"1.0\""))
        assertTrue(xml.contains("android:minSdkVersion=\"30\""))
        assertTrue(xml.contains("android:targetSdkVersion=\"35\""))
        assertTrue(xml.contains("android:label=\"@0x7f0f0001\""))
        assertTrue(xml.contains("android:name=\".MainActivity\""))
        assertTrue(xml.contains("android:exported=\"true\""))
        // Empty elements self-close; nesting indents.
        assertTrue(xml.contains("<uses-sdk"))
        assertTrue(xml.contains("/>"))
        assertTrue(xml.contains("</manifest>"))
    }

    @Test
    fun decodesUtf16PoolManifest() {
        val xml = Axml.decode(fixture(utf8 = false))
        assertTrue(xml.contains("package=\"com.example.app\""))
        assertTrue(xml.contains("android:versionCode=\"7\""))
    }

    @Test
    fun rejectsPlainXmlAndGarbage() {
        assertFalse(Axml.isBinaryXml("<manifest/>".toByteArray()))
        assertFalse(Axml.isBinaryXml(ByteArray(0)))
        try {
            Axml.decode("<manifest/>".toByteArray())
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals(true, e.message!!.contains("binary XML"))
        }
    }
}
