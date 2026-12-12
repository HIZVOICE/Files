package com.hizvoice.filemanger.system

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemToolsTest {

    @Test
    fun certFingerprintFormat() {
        val fp = certFingerprint(byteArrayOf(1, 2, 3))
        assertTrue(fp.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
        assertEquals(fp, certFingerprint(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun bundleSplitsListed() {
        val tmp = File.createTempFile("bundle", ".xapk")
        try {
            ZipOutputStream(tmp.outputStream()).use { zip ->
                listOf("base.apk", "split_config.arm64_v8a.apk", "manifest.json")
                    .forEach { name ->
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(byteArrayOf(1))
                        zip.closeEntry()
                    }
            }
            assertEquals(
                listOf("base.apk", "split_config.arm64_v8a.apk"),
                bundleSplitNames(tmp)
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun packageNameValidation() {
        assertTrue(isSafePackageName("com.hizvoice.filemanger"))
        assertFalse(isSafePackageName("com.x; rm -rf /"))
        assertFalse(isSafePackageName("single"))
        assertFalse(isSafePackageName("com.x\$(id)"))
    }

    @Test
    fun writeQueryDetection() {
        assertTrue(isWriteQuery("INSERT INTO t VALUES (1)"))
        assertTrue(isWriteQuery("  delete from t"))
        assertTrue(isWriteQuery("DROP TABLE t"))
        assertFalse(isWriteQuery("SELECT * FROM t"))
        assertFalse(isWriteQuery("PRAGMA table_info(t)"))
    }

    @Test
    fun storageRankingAndCategories() {
        val items = listOf(
            SizedItem(File("/a"), 10, false),
            SizedItem(File("/b"), 99, false),
            SizedItem(File("/c"), 50, true)
        )
        assertEquals(listOf(99L, 50L), topSized(items, 2).map { it.bytes })
        assertEquals("Videos", categoryOf("movie.MKV"))
        assertEquals("APKs", categoryOf("app.apk"))
        assertEquals("Archives", categoryOf("rom.zip"))
        assertEquals("Other", categoryOf("boot.img"))
    }

    @Test
    fun linkTargetResolution() {
        assertEquals(
            "/data/x",
            resolveLinkTarget(File("/a/link"), "/data/x").absolutePath
        )
        assertEquals(
            "/a/rel",
            resolveLinkTarget(File("/a/link"), "rel").absolutePath
        )
        val plain = File.createTempFile("plain", ".txt")
        try {
            val info = symlinkInfo(plain)
            assertFalse(info.isSymlink)
            assertFalse(info.broken)
        } finally {
            plain.delete()
        }
    }
}
