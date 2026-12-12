package com.hizvoice.filemanger.network

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * V1.2.0 SMB client over smbj 0.14.0 (SMB2/SMB3, NTLM auth).
 *
 * Paths in the RemoteClient contract are share-relative with '/'
 * separators ("" = share root); they are converted to '\' for smbj.
 * Blocking IO only — callers run this on Dispatchers.IO.
 * Credentials are never logged; library exceptions are wrapped with
 * human-readable messages and kept as cause.
 *
 * Known limits: signing stays at smbj defaults (enabled, not
 * required); SMB3 encryption is not requested by the client, so a
 * share that *requires* encryption may refuse. Kerberos/DFS are not
 * configured. SMB1-only servers cannot connect (smbj is SMB2+).
 */
class SmbRemoteClient(private val conn: SavedConnection) : RemoteClient {

    private var client: SMBClient? = null
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null

    override fun connect() {
        // Be forgiving about where the share was typed: shareOrPath
        // is canonical, but "host/share" / "smb://host/share" in the
        // host field is split here if the share field is blank.
        var host = conn.host.trim()
        var shareName = conn.shareOrPath.trim().trim('/', '\\')
        if ((shareName.isBlank() && host.contains('/')) || host.startsWith("smb://", true)) {
            val (h, s) = NetworkPaths.parseSmbLocation(host)
            if (h.isNotBlank()) host = h
            if (shareName.isBlank()) shareName = s
        }
        if (host.isBlank()) throw Exception("Enter the server address (IP or hostname)")
        if (shareName.isBlank()) throw Exception(
            "Enter a share name (for example \"media\") — SMB needs a share, " +
                "browsing the server's share list is not supported yet"
        )
        val port = conn.defaultPort()
        try {
            val config = SmbConfig.builder()
                .withTimeout(30, TimeUnit.SECONDS)
                .withSoTimeout(30, TimeUnit.SECONDS)
                .build()
            client = SMBClient(config)
            session = authenticate(host, port)
            val opened = session!!.connectShare(shareName)
            share = opened as? DiskShare ?: run {
                runCatching { opened.close() }
                throw Exception("\"$shareName\" is not a file share (it may be a printer or IPC share)")
            }
            // Prove the share is readable now, so a bad share name or
            // denied permission fails at connect, not first browse.
            // The UI's first screen lists the share root anyway.
            share!!.list("")
        } catch (e: Exception) {
            close()
            throw wrap(e, "connect to $host")
        }
    }

    /**
     * Authenticate, reconnecting for the anonymous fallback: a failed
     * session setup can leave the connection unusable for a retry.
     */
    private fun authenticate(host: String, port: Int): Session {
        val guest = conn.guest || conn.username.isBlank()
        if (!guest) {
            connection = client!!.connect(host, port)
            // "DOMAIN\user" splits into domain + user; "user@domain"
            // (UPN) is passed through as the username.
            val rawUser = conn.username.trim()
            val domain: String?
            val user: String
            if (rawUser.contains('\\')) {
                domain = rawUser.substringBefore('\\').ifBlank { null }
                user = rawUser.substringAfter('\\')
            } else {
                domain = null
                user = rawUser
            }
            return connection!!.authenticate(
                AuthenticationContext(user, conn.password.toCharArray(), domain)
            )
        }
        // Connect errors (unreachable host etc.) propagate as-is;
        // only an authentication refusal triggers the fallback.
        connection = client!!.connect(host, port)
        try {
            return connection!!.authenticate(AuthenticationContext.guest())
        } catch (guestError: Exception) {
            // Some servers refuse the guest account but accept a truly
            // anonymous (null) session, and vice versa.
            runCatching { connection?.close() }
            connection = null
            connection = client!!.connect(host, port)
            try {
                return connection!!.authenticate(AuthenticationContext.anonymous())
            } catch (anonError: Exception) {
                throw Exception(
                    "Guest access was refused by the server — " +
                        "try a username and password",
                    anonError
                )
            }
        }
    }

    override fun list(path: String): List<RemoteEntry> {
        val s = requireShare()
        val entries = try {
            s.list(smbPath(path))
        } catch (e: Exception) {
            throw wrap(e, "list \"${display(path)}\"")
        }
        val dirFlag = FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value
        return entries
            .filter { it.fileName != "." && it.fileName != ".." }
            .map { info ->
                val isDir = info.fileAttributes and dirFlag != 0L
                RemoteEntry(
                    name = info.fileName,
                    path = NetworkPaths.join(path, info.fileName),
                    isDirectory = isDir,
                    size = if (isDir) 0L else info.endOfFile.coerceAtLeast(0L),
                    modified = info.lastWriteTime?.toEpochMillis()?.coerceAtLeast(0L) ?: 0L
                )
            }
            .sortedWith(
                compareByDescending<RemoteEntry> { it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
    }

    override fun download(remotePath: String, dest: File, progress: (Long, Long) -> Boolean) {
        val s = requireShare()
        var startedWriting = false
        try {
            val file = s.openFile(
                smbPath(remotePath),
                EnumSet.of(AccessMask.GENERIC_READ),
                EnumSet.noneOf(FileAttributes::class.java),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.noneOf(SMB2CreateOptions::class.java)
            )
            try {
                val total = runCatching {
                    file.fileInformation.standardInformation.endOfFile
                }.getOrDefault(0L).coerceAtLeast(0L)
                dest.parentFile?.mkdirs()
                file.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        startedWriting = true
                        copyWithProgress(input, output, total, progress)
                    }
                }
            } finally {
                runCatching { file.close() }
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
        val s = requireShare()
        if (!local.isFile) throw Exception("Local file not found: ${local.name}")
        var cancelled = false
        try {
            val file = s.openFile(
                smbPath(remotePath),
                EnumSet.of(AccessMask.GENERIC_WRITE),
                EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.noneOf(SMB2CreateOptions::class.java)
            )
            try {
                local.inputStream().use { input ->
                    file.outputStream.use { output ->
                        copyWithProgress(input, output, local.length(), progress)
                    }
                }
            } catch (e: RemoteCancelledException) {
                cancelled = true
                throw e
            } finally {
                runCatching { file.close() }
            }
        } catch (e: RemoteCancelledException) {
            // Remove the partial remote file (best effort, after the
            // handle is closed so sharing does not block the delete).
            runCatching { s.rm(smbPath(remotePath)) }
            throw e
        } catch (e: Exception) {
            if (!cancelled) throw wrap(e, "upload \"${local.name}\"")
            throw e
        }
    }

    override fun delete(entry: RemoteEntry) {
        val s = requireShare()
        try {
            if (entry.isDirectory) {
                // Recursive: matches local file-manager delete. The
                // UI is responsible for confirming with the user.
                s.rmdir(smbPath(entry.path), true)
            } else {
                s.rm(smbPath(entry.path))
            }
        } catch (e: Exception) {
            throw wrap(e, "delete \"${entry.name}\"")
        }
    }

    override fun rename(entry: RemoteEntry, newName: String) {
        val s = requireShare()
        validateName(newName)
        val target = NetworkPaths.join(NetworkPaths.parent(entry.path), newName)
        try {
            val opened = s.open(
                smbPath(entry.path),
                EnumSet.of(AccessMask.DELETE),
                EnumSet.noneOf(FileAttributes::class.java),
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.of(
                    if (entry.isDirectory) SMB2CreateOptions.FILE_DIRECTORY_FILE
                    else SMB2CreateOptions.FILE_NON_DIRECTORY_FILE
                )
            )
            try {
                // replaceIfExists=false: renaming onto an existing
                // name fails instead of silently overwriting it.
                opened.rename(smbPath(target), false)
            } finally {
                runCatching { opened.close() }
            }
        } catch (e: Exception) {
            throw wrap(e, "rename \"${entry.name}\"")
        }
    }

    override fun mkdir(path: String) {
        val s = requireShare()
        try {
            s.mkdir(smbPath(path))
        } catch (e: Exception) {
            throw wrap(e, "create folder \"${NetworkPaths.fileName(path)}\"")
        }
    }

    override fun close() {
        runCatching { share?.close() }
        runCatching { session?.close() }
        runCatching { connection?.close() }
        runCatching { client?.close() }
        share = null
        session = null
        connection = null
        client = null
    }

    // --- helpers ---

    private fun requireShare(): DiskShare =
        share ?: throw IllegalStateException("Not connected to the SMB share")

    /** Contract path ('/' separators) -> smbj path ('\' separators). */
    private fun smbPath(path: String): String =
        NetworkPaths.normalize(path.replace('\\', '/')).replace('/', '\\')

    private fun display(path: String): String = path.ifBlank { "share root" }

    private fun validateName(name: String) {
        if (name.isBlank() || name.contains('/') || name.contains('\\')) {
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
        val buffer = ByteArray(64 * 1024)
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
        val message = when (e) {
            is UnknownHostException ->
                "Could not find the server — check the address and that " +
                    "you are on the same network"
            is ConnectException ->
                "Connection refused — check the address/port and that " +
                    "SMB file sharing is enabled on the server"
            is SocketTimeoutException ->
                "The server did not respond in time — check the address " +
                    "and network connection"
            is SMBApiException -> when (e.status) {
                NtStatus.STATUS_LOGON_FAILURE ->
                    "Login failed — check the username and password"
                NtStatus.STATUS_PASSWORD_EXPIRED ->
                    "The account password has expired on the server"
                NtStatus.STATUS_ACCOUNT_DISABLED ->
                    "The account is disabled on the server"
                NtStatus.STATUS_ACCESS_DENIED ->
                    "Access denied — the account does not have permission " +
                        "for this share or file"
                NtStatus.STATUS_BAD_NETWORK_NAME ->
                    "Share not found — check the share name"
                NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
                NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
                NtStatus.STATUS_NO_SUCH_FILE ->
                    "Not found on the server — it may have been moved or deleted"
                NtStatus.STATUS_OBJECT_NAME_COLLISION ->
                    "A file or folder with that name already exists"
                NtStatus.STATUS_DIRECTORY_NOT_EMPTY ->
                    "The folder is not empty"
                NtStatus.STATUS_SHARING_VIOLATION ->
                    "The file is in use on the server — close it there and retry"
                NtStatus.STATUS_DISK_FULL ->
                    "The server disk is full"
                NtStatus.STATUS_NOT_SUPPORTED ->
                    "The server does not support this operation " +
                        "(SMB1-only servers are not supported)"
                else -> "Could not $action (${e.status?.name ?: "SMB error"})"
            }
            else -> e.message?.takeIf { it.isNotBlank() }
                ?.let { "Could not $action: $it" }
                ?: "Could not $action"
        }
        return Exception(message, e)
    }
}
