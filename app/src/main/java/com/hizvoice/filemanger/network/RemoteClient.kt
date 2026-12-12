package com.hizvoice.filemanger.network

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * V1.2.0 Network stage — shared remote-filesystem contract.
 *
 * One interface for SMB (smbj), SFTP (sshj) and WebDAV (own client
 * over HttpURLConnection), so the browser UI is protocol-agnostic.
 * All calls are BLOCKING — callers run them on Dispatchers.IO.
 * Progress callbacks return false to request cancellation.
 * Credentials live only in SavedConnection + the encrypted
 * ConnectionStore; never log a SavedConnection.
 */

enum class RemoteProtocol { SMB, SFTP, WEBDAV }

data class SavedConnection(
    val id: String,
    val name: String,
    val protocol: RemoteProtocol,
    /** SMB/SFTP: hostname or IP. WebDAV: full base URL (http/https). */
    val host: String,
    val port: Int = 0, // 0 = protocol default
    val username: String = "",
    val password: String = "",
    /** SMB: share name. SFTP/WebDAV: initial remote path ("" = root/home). */
    val shareOrPath: String = "",
    val guest: Boolean = false,
    /** SFTP private-key file path on the phone ("" = password auth). */
    val keyPath: String = "",
    val lastUsed: Long = 0L
) {
    // Never leak the password into logs/crash text via toString.
    override fun toString(): String =
        "SavedConnection($name, $protocol, $host:$port, user=$username, guest=$guest)"

    fun defaultPort(): Int = when {
        port > 0 -> port
        protocol == RemoteProtocol.SMB -> 445
        protocol == RemoteProtocol.SFTP -> 22
        else -> if (host.startsWith("https://", true)) 443 else 80
    }

    fun startPath(): String = when (protocol) {
        RemoteProtocol.SMB -> ""
        else -> shareOrPath.ifBlank { if (protocol == RemoteProtocol.SFTP) "." else "" }
    }
}

data class RemoteEntry(
    val name: String,
    /** Protocol path of this entry (no trailing slash except root ""). */
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val modified: Long = 0L
)

class RemoteCancelledException : Exception("Transfer cancelled")

interface RemoteClient : AutoCloseable {
    /** Connect + authenticate. Throws with a human-readable message. */
    fun connect()
    fun list(path: String): List<RemoteEntry>
    /** Download remote file to local dest. Progress (done,total); false cancels. */
    fun download(remotePath: String, dest: File, progress: (Long, Long) -> Boolean)
    /** Upload local file to remotePath (full destination path incl. name). */
    fun upload(local: File, remotePath: String, progress: (Long, Long) -> Boolean)
    fun delete(entry: RemoteEntry)
    fun rename(entry: RemoteEntry, newName: String)
    fun mkdir(path: String)
    override fun close()
}

fun openRemoteClient(conn: SavedConnection, hostKeyStore: HostKeyStore? = null): RemoteClient =
    when (conn.protocol) {
        RemoteProtocol.SMB -> SmbRemoteClient(conn)
        RemoteProtocol.SFTP -> SftpRemoteClient(conn, hostKeyStore)
        RemoteProtocol.WEBDAV -> WebDavRemoteClient(conn)
    }

/** SFTP host-key trust-on-first-use store (fingerprints, not secrets). */
interface HostKeyStore {
    fun fingerprintFor(host: String, port: Int): String?
    fun saveFingerprint(host: String, port: Int, fingerprint: String)
}

/** Pure path/URL helpers — unit-tested (NetworkPathsTest). */
object NetworkPaths {

    /** Join a remote dir + child name with single slashes. */
    fun join(dir: String, name: String): String {
        val d = dir.trimEnd('/')
        val n = name.trimStart('/')
        return when {
            d.isEmpty() -> n
            d == "." -> n
            else -> "$d/$n"
        }
    }

    fun parent(path: String): String {
        val p = path.trimEnd('/')
        val idx = p.lastIndexOf('/')
        return if (idx <= 0) "" else p.substring(0, idx)
    }

    fun fileName(path: String): String = path.trimEnd('/').substringAfterLast('/')

    /** Collapse ".", ".." and duplicate slashes; never escapes above root. */
    fun normalize(path: String): String {
        val out = ArrayDeque<String>()
        for (seg in path.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeLast()
                else -> out.addLast(seg)
            }
        }
        return out.joinToString("/")
    }

    fun encodeSegment(seg: String): String =
        URLEncoder.encode(seg, "UTF-8").replace("+", "%20")

    fun encodePath(path: String): String =
        path.split('/').joinToString("/") { encodeSegment(it) }

    fun decodePath(path: String): String =
        path.split('/').joinToString("/") {
            try {
                URLDecoder.decode(it, "UTF-8")
            } catch (e: Exception) {
                it
            }
        }

    /**
     * Parse user-typed SMB locations: "192.168.1.5", "host/share",
     * "smb://host/share/dir", "\\host\share". Returns host to share
     * (share may be ""). Pure — unit-tested.
     */
    fun parseSmbLocation(input: String): Pair<String, String> {
        var s = input.trim().replace('\\', '/')
        if (s.startsWith("smb://", true)) s = s.substring(6)
        s = s.trim('/')
        if (s.isEmpty()) return "" to ""
        val parts = s.split('/').filter { it.isNotEmpty() }
        return parts[0] to (parts.getOrNull(1) ?: "")
    }

    /** Validate/normalize a WebDAV base URL; null when unusable. */
    fun normalizeWebDavUrl(input: String): String? {
        var s = input.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) {
            s = "http://$s"
        }
        val rest = s.substringAfter("://")
        if (rest.isBlank() || rest.startsWith("/")) return null
        return s.trimEnd('/')
    }

    /** Filename for a download URL: last path segment, decoded, sanitized. */
    fun downloadFileName(url: String, contentDisposition: String?): String {
        val fromHeader = contentDisposition
            ?.substringAfter("filename=", "")
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotBlank() }
        val urlPath = url.substringBefore('?').substringBefore('#')
            .substringAfter("://", url.substringBefore('?').substringBefore('#'))
            .substringAfter('/', "")
        val raw = fromHeader ?: urlPath.trimEnd('/').substringAfterLast('/')
        val decoded = try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (e: Exception) {
            raw
        }
        val clean = decoded.replace(Regex("[/\\\\:*?\"<>|]"), "_").trim()
        return clean.ifBlank { "download.bin" }
    }

    fun humanBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = -1
        while (v >= 1024 && i < units.lastIndex) {
            v /= 1024; i++
        }
        return String.format("%.1f %s", v, units[i])
    }
}
