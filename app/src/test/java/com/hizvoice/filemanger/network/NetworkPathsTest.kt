package com.hizvoice.filemanger.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** V1.2.0 network pure-logic fixtures: paths, URL parsing, names. */
class NetworkPathsTest {

    @Test
    fun joinAndParent() {
        assertEquals("a/b.txt", NetworkPaths.join("a", "b.txt"))
        assertEquals("b.txt", NetworkPaths.join("", "b.txt"))
        assertEquals("b.txt", NetworkPaths.join(".", "b.txt"))
        assertEquals("a/b", NetworkPaths.join("a/", "/b"))
        assertEquals("a/b", NetworkPaths.parent("a/b/c"))
        assertEquals("", NetworkPaths.parent("a"))
        assertEquals("", NetworkPaths.parent(""))
        assertEquals("c.txt", NetworkPaths.fileName("a/b/c.txt"))
    }

    @Test
    fun normalizeNeverEscapesRoot() {
        assertEquals("a/c", NetworkPaths.normalize("a/b/../c"))
        assertEquals("etc/passwd", NetworkPaths.normalize("../../etc/passwd"))
        assertEquals("a/b", NetworkPaths.normalize("//a/./b//"))
        assertEquals("", NetworkPaths.normalize(".."))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val path = "My Files/kernel #1.zip"
        val encoded = NetworkPaths.encodePath(path)
        assertEquals("My%20Files/kernel%20%231.zip", encoded)
        assertEquals(path, NetworkPaths.decodePath(encoded))
    }

    @Test
    fun parseSmbLocations() {
        assertEquals("192.168.1.5" to "", NetworkPaths.parseSmbLocation("192.168.1.5"))
        assertEquals("nas" to "media", NetworkPaths.parseSmbLocation("nas/media"))
        assertEquals("nas" to "media", NetworkPaths.parseSmbLocation("smb://nas/media/dir"))
        assertEquals("pc" to "share", NetworkPaths.parseSmbLocation("\\\\pc\\share"))
        assertEquals("" to "", NetworkPaths.parseSmbLocation("  "))
    }

    @Test
    fun normalizeWebDavUrls() {
        assertEquals(
            "https://dav.example.com/remote.php/dav",
            NetworkPaths.normalizeWebDavUrl("https://dav.example.com/remote.php/dav/")
        )
        assertEquals(
            "http://192.168.1.5:8080/dav",
            NetworkPaths.normalizeWebDavUrl("192.168.1.5:8080/dav")
        )
        assertNull(NetworkPaths.normalizeWebDavUrl(""))
        assertNull(NetworkPaths.normalizeWebDavUrl("http:///path"))
    }

    @Test
    fun downloadNames() {
        assertEquals(
            "kernel.zip",
            NetworkPaths.downloadFileName("https://x.dev/a/kernel.zip?token=1", null)
        )
        assertEquals(
            "my file.apk",
            NetworkPaths.downloadFileName(
                "https://x.dev/dl?id=9",
                "attachment; filename=\"my file.apk\""
            )
        )
        assertEquals(
            "download.bin",
            NetworkPaths.downloadFileName("https://x.dev/", null)
        )
        assertEquals(
            "a_b.zip",
            NetworkPaths.downloadFileName("https://x.dev/a%3Ab.zip", null)
        )
    }

    @Test
    fun savedConnectionDefaultsAndRedaction() {
        val smb = SavedConnection("1", "NAS", RemoteProtocol.SMB, "nas", password = "secret")
        assertEquals(445, smb.defaultPort())
        assertEquals("", smb.startPath())
        val sftp = SavedConnection("2", "PC", RemoteProtocol.SFTP, "pc", password = "secret")
        assertEquals(22, sftp.defaultPort())
        assertEquals(".", sftp.startPath())
        // Passwords must never appear in toString (logs/crash text).
        assertEquals(false, smb.toString().contains("secret"))
    }
}
