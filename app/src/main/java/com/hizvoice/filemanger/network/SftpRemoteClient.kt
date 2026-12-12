package com.hizvoice.filemanger.network

import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.PublicKey
import java.util.EnumSet

/**
 * V1.2.0 SFTP client over sshj 0.40.0.
 *
 * Host keys are trust-on-first-use: the first fingerprint seen for a
 * host:port is saved in [hostKeyStore]; a later mismatch refuses the
 * connection (possible man-in-the-middle, or the server was rebuilt —
 * the user must clear the saved fingerprint to re-trust). With no
 * store supplied there is nothing to pin against, so any key is
 * accepted; the UI always passes ConnectionStore.
 *
 * Paths are POSIX. The start path "." (home) is canonicalized at
 * connect so entry paths shown to the UI are absolute and stable.
 * Transfers use a manual RemoteFile stream copy so progress and
 * cancellation work per chunk. Blocking IO only.
 */
class SftpRemoteClient(
    private val conn: SavedConnection,
    private val hostKeyStore: HostKeyStore?
) : RemoteClient {

    private var ssh: SSHClient? = null
    private var sftp: SFTPClient? = null

    /** Canonicalized start directory (usually the home directory). */
    private var startDir: String = "."

    /** Set by the verifier when a pinned fingerprint does not match. */
    @Volatile
    private var hostKeyMismatch: String? = null

    override fun connect() {
        val host = conn.host.trim()
        if (host.isBlank()) throw Exception("Enter the server address (IP or hostname)")
        if (conn.username.isBlank()) throw Exception(
            "Enter a username — SFTP has no guest login"
        )
        val port = conn.defaultPort()
        try {
            val client = SSHClient()
            ssh = client
            client.connectTimeout = 15_000
            client.addHostKeyVerifier(tofuVerifier())
            try {
                client.connect(host, port)
            } catch (e: Exception) {
                hostKeyMismatch?.let { throw Exception(it, e) }
                throw e
            }
            authenticate(client)
            val sftpClient = client.newSFTPClient()
            sftp = sftpClient
            // Resolve "." / relative start path once. Some servers
            // refuse canonicalize; fall back to the raw start path.
            startDir = runCatching {
                sftpClient.canonicalize(conn.startPath())
            }.getOrDefault(conn.startPath())
        } catch (e: Exception) {
            close()
            throw wrap(e, "connect to $host")
        }
    }

    private fun tofuVerifier(): HostKeyVerifier = object : HostKeyVerifier {
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val fingerprint = SecurityUtils.getFingerprint(key)
            val store = hostKeyStore ?: return true
            val saved = store.fingerprintFor(hostname, port)
            return when {
                saved == null -> {
                    store.saveFingerprint(hostname, port, fingerprint)
                    true
                }
                saved == fingerprint -> true
                else -> {
                    hostKeyMismatch =
                        "The server's host key has changed for $hostname:$port.\n" +
                            "Saved fingerprint: $saved\n" +
                            "Server presented: $fingerprint\n" +
                            "This can mean the server was rebuilt, or someone is " +
                            "intercepting the connection. Connection refused — " +
                            "only clear the saved fingerprint if you trust the new key."
                    false
                }
            }
        }

        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
            emptyList()
    }

    private fun authenticate(client: SSHClient) {
        val user = conn.username.trim()
        if (conn.keyPath.isNotBlank()) {
            val keyFile = File(conn.keyPath)
            if (!keyFile.isFile) throw Exception(
                "Private key file not found on this phone: ${keyFile.name}"
            )
            val keyProvider = try {
                if (conn.password.isNotEmpty()) {
                    client.loadKeys(conn.keyPath, conn.password.toCharArray())
                } else {
                    client.loadKeys(conn.keyPath)
                }
            } catch (e: Exception) {
                throw Exception(
                    "Could not load the private key — unsupported format, " +
                        "or the passphrase (password field) is wrong",
                    e
                )
            }
            try {
                client.authPublickey(user, keyProvider)
            } catch (e: UserAuthException) {
                throw Exception(
                    "Key authentication failed — the server does not accept " +
                        "this key for \"$user\"",
                    e
                )
            }
        } else {
            try {
                client.authPassword(user, conn.password)
            } catch (e: UserAuthException) {
                throw Exception(
                    "Login failed — check the username and password",
                    e
                )
            }
        }
    }

    override fun list(path: String): List<RemoteEntry> {
        val s = requireSftp()
        val entries = try {
            s.ls(resolve(path))
        } catch (e: Exception) {
            throw wrap(e, "list \"${display(path)}\"")
        }
        return entries
            .filter { it.name != "." && it.name != ".." }
            .map { info ->
                // A symlink to a directory lists as a link; stat it
                // (follows the link) so the UI can browse into it.
                val isDir = info.isDirectory || (
                    info.attributes.type == FileMode.Type.SYMLINK &&
                        runCatching { s.stat(info.path).type == FileMode.Type.DIRECTORY }
                            .getOrDefault(false)
                    )
                RemoteEntry(
                    name = info.name,
                    path = cleanPath(info.path),
                    isDirectory = isDir,
                    size = if (isDir) 0L else info.attributes.size.coerceAtLeast(0L),
                    modified = info.attributes.mtime
                        .takeIf { it > 0 }?.times(1000L) ?: 0L
                )
            }
            .sortedWith(
                compareByDescending<RemoteEntry> { it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
    }

    override fun download(remotePath: String, dest: File, progress: (Long, Long) -> Boolean) {
        val s = requireSftp()
        var startedWriting = false
        try {
            val remote = s.open(resolve(remotePath), EnumSet.of(OpenMode.READ))
            try {
                val total = runCatching { remote.length() }
                    .getOrDefault(0L).coerceAtLeast(0L)
                dest.parentFile?.mkdirs()
                remote.RemoteFileInputStream().use { input ->
                    FileOutputStream(dest).use { output ->
                        startedWriting = true
                        copyWithProgress(input, output, total, progress)
                    }
                }
            } finally {
                runCatching { remote.close() }
            }
        } catch (e: RemoteCancelledException) {
            if (startedWriting) runCatching { dest.delete() }
            throw e
        } catch (e: Exception) {
            if (startedWriting) runCatching { dest.delete() }
            throw wrap(e, "download \"${NetworkPaths.fileName(remotePath)}\"")
        }
    }

    override fun upload(local: File, remotePath: String, progress: (Long, Long) -> Boolean) {
        val s = requireSftp()
        if (!local.isFile) throw Exception("Local file not found: ${local.name}")
        try {
            val remote = s.open(
                resolve(remotePath),
                EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)
            )
            try {
                local.inputStream().use { input ->
                    remote.RemoteFileOutputStream().use { output ->
                        copyWithProgress(input, output, local.length(), progress)
                    }
                }
            } finally {
                runCatching { remote.close() }
            }
        } catch (e: RemoteCancelledException) {
            // Remove the partial remote file (best effort).
            runCatching { s.rm(resolve(remotePath)) }
            throw e
        } catch (e: Exception) {
            throw wrap(e, "upload \"${local.name}\"")
        }
    }

    override fun delete(entry: RemoteEntry) {
        val s = requireSftp()
        try {
            deleteRecursive(s, resolve(entry.path))
        } catch (e: Exception) {
            throw wrap(e, "delete \"${entry.name}\"")
        }
    }

    /**
     * SFTP rmdir only removes empty folders, so directories are
     * emptied depth-first. Symlinks are unlinked, never followed —
     * deleting a link to a folder must not delete the target.
     */
    private fun deleteRecursive(s: SFTPClient, path: String) {
        val attrs = s.lstat(path)
        if (attrs.type != FileMode.Type.DIRECTORY) {
            s.rm(path)
            return
        }
        for (child in s.ls(path)) {
            if (child.name == "." || child.name == "..") continue
            deleteRecursive(s, child.path)
        }
        s.rmdir(path)
    }

    override fun rename(entry: RemoteEntry, newName: String) {
        val s = requireSftp()
        validateName(newName)
        // NetworkPaths.parent("/file") is "" (share-relative logic);
        // keep the leading slash for absolute SFTP paths.
        val parent = entry.path.trimEnd('/').substringBeforeLast('/', "")
        val target = when {
            parent.isNotEmpty() -> "$parent/$newName"
            entry.path.startsWith("/") -> "/$newName"
            else -> newName
        }
        try {
            s.rename(resolve(entry.path), resolve(target))
        } catch (e: Exception) {
            throw wrap(e, "rename \"${entry.name}\"")
        }
    }

    override fun mkdir(path: String) {
        val s = requireSftp()
        try {
            s.mkdir(resolve(path))
        } catch (e: Exception) {
            throw wrap(e, "create folder \"${NetworkPaths.fileName(path)}\"")
        }
    }

    override fun close() {
        runCatching { sftp?.close() }
        runCatching { ssh?.disconnect() }
        runCatching { ssh?.close() }
        sftp = null
        ssh = null
    }

    // --- helpers ---

    private fun requireSftp(): SFTPClient =
        sftp ?: throw IllegalStateException("Not connected to the SFTP server")

    /**
     * Map a contract path to a server path: "." and "./x" are
     * relative to the canonicalized start directory; absolute paths
     * pass through; other relative paths are left for the server to
     * resolve against the login directory.
     */
    private fun resolve(path: String): String = when {
        path.isBlank() || path == "." -> startDir
        path.startsWith("./") ->
            if (startDir == ".") path else NetworkPaths.join(startDir, path.substring(2))
        else -> path
    }

    /** Entry paths from ls(".") arrive as "./name"; present cleanly. */
    private fun cleanPath(path: String): String = path.removePrefix("./")

    private fun display(path: String): String =
        if (path.isBlank() || path == ".") "home folder" else path

    private fun validateName(name: String) {
        if (name.isBlank() || name.contains('/')) {
            throw Exception("Invalid name: \"$name\"")
        }
    }

    private fun copyWithProgress(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        total: Long,
        progress: (Long, Long) -> Boolean
    ) {
        if (!progress(0L, total)) throw RemoteCancelledException()
        // 32 KiB: sshj issues one SFTP read/write request per chunk,
        // and many servers cap packet size well below 64 KiB.
        val buffer = ByteArray(32 * 1024)
        var done = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            output.write(buffer, 0, read)
            done += read
            if (!progress(done, total)) throw RemoteCancelledException()
        }
        output.flush()
        progress(done, if (total > 0) total else done)
    }

    /** Human-readable message, original exception kept as cause. */
    private fun wrap(e: Exception, action: String): Exception {
        if (e is RemoteCancelledException) return e
        // Messages already written for the user (auth, host key)
        // pass through untouched.
        if (e.message?.startsWith("The server's host key") == true ||
            e.message?.startsWith("Login failed") == true ||
            e.message?.startsWith("Key authentication") == true ||
            e.message?.startsWith("Could not load the private key") == true ||
            e.message?.startsWith("Private key file") == true
        ) return e
        val message = when (e) {
            is UnknownHostException ->
                "Could not find the server — check the address and that " +
                    "you are on the same network"
            is ConnectException ->
                "Connection refused — check the address/port and that " +
                    "SSH/SFTP is enabled on the server"
            is SocketTimeoutException ->
                "The server did not respond in time — check the address " +
                    "and network connection"
            is SFTPException -> when (e.statusCode) {
                Response.StatusCode.NO_SUCH_FILE,
                Response.StatusCode.NO_SUCH_PATH ->
                    "Not found on the server — it may have been moved or deleted"
                Response.StatusCode.PERMISSION_DENIED ->
                    "Permission denied by the server"
                Response.StatusCode.FILE_ALREADY_EXISTS ->
                    "A file or folder with that name already exists"
                Response.StatusCode.DIR_NOT_EMPTY ->
                    "The folder is not empty"
                Response.StatusCode.NO_SPACE_ON_FILESYSTEM,
                Response.StatusCode.QUOTA_EXCEEDED ->
                    "No space left on the server (or quota exceeded)"
                Response.StatusCode.WRITE_PROTECT ->
                    "The server storage is write-protected"
                Response.StatusCode.OP_UNSUPPORTED ->
                    "The server does not support this operation"
                else -> e.message?.takeIf { it.isNotBlank() }
                    ?.let { "Could not $action: $it" } ?: "Could not $action"
            }
            is UserAuthException ->
                "Login failed — check the username and password/key"
            is TransportException ->
                "SSH connection problem: ${e.message ?: "transport error"}"
            else -> e.message?.takeIf { it.isNotBlank() }
                ?.let { "Could not $action: $it" }
                ?: "Could not $action"
        }
        return Exception(message, e)
    }
}
