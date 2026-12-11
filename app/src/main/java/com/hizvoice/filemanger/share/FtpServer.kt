package com.hizvoice.filemanger.share

import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Minimal read-only anonymous FTP server (V0.1.1; moved to its own
 * FTP screen in V0.1.4 — opened from the FTP chip in Categories).
 *
 * Serves one folder tree (internal storage root from the FTP screen)
 * to one client at a time over passive-mode FTP. Supported commands:
 * USER/PASS/SYST/FEAT/TYPE I/PWD/CWD/CDUP/PASV/LIST/NLST/RETR/SIZE/QUIT
 * (+ 200 replies for OPTS/MODE/STRU/NOOP). No uploads, no deletes —
 * read-only by design.
 *
 * Limitation: this runs in-process without a foreground service, so keep
 * Files open while transferring; Android may stop the server if the app
 * is backgrounded for long. TODO V1: foreground service + notification.
 */
object FtpServer {

    const val PORT = 2121
    private const val TAG = "FilesFtp"

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var servedRoot: File? = null
        private set

    /** True while a client session is connected (V0.1.4 FTP screen status). */
    @Volatile
    var clientConnected: Boolean = false
        private set

    private var serverSocket: ServerSocket? = null

    /** Starts the server serving [root]. Returns the LAN IPv4 address, or null on failure. */
    fun start(root: File): String? {
        if (isRunning) return localIpAddress()
        val ip = localIpAddress() ?: return null
        return try {
            val socket = ServerSocket(PORT)
            serverSocket = socket
            servedRoot = root
            isRunning = true
            thread(name = "files-ftp-accept", isDaemon = true) {
                while (isRunning) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    handleClient(client, root)
                }
            }
            ip
        } catch (e: Exception) {
            Log.w(TAG, "FTP start failed", e)
            isRunning = false
            serverSocket = null
            null
        }
    }

    fun stop() {
        isRunning = false
        servedRoot = null
        try { serverSocket?.close() } catch (_: Exception) { }
        serverSocket = null
    }

    /** First non-loopback IPv4 address (Wi-Fi / hotspot), or null if offline. */
    fun localIpAddress(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }

    private fun handleClient(client: Socket, root: File) {
        var dataListener: ServerSocket? = null
        var currentDir: File = root
        clientConnected = true
        try {
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))
            fun reply(line: String) {
                writer.write(line + "\r\n")
                writer.flush()
            }
            fun openData(): Socket? {
                val listener = dataListener ?: return null
                return try {
                    listener.soTimeout = 15000
                    val data = listener.accept()
                    listener.close()
                    dataListener = null
                    data
                } catch (_: Exception) {
                    null
                }
            }
            fun resolve(path: String): File? {
                val target = if (path.startsWith("/")) File(root, path.trimStart('/'))
                else File(currentDir, path)
                val canonicalRoot = root.canonicalFile
                val canonical = target.canonicalFile
                return if (canonical.path == canonicalRoot.path ||
                    canonical.path.startsWith(canonicalRoot.path + File.separator)
                ) canonical else null
            }

            reply("220 Files FTP ready (read-only)")
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val raw = line!!.trim()
                if (raw.isEmpty()) continue
                val verb = raw.substringBefore(' ').uppercase(Locale.ROOT)
                val arg = raw.substringAfter(' ', "").trim()
                when (verb) {
                    "USER" -> reply("331 User name okay, need password")
                    "PASS" -> reply("230 User logged in")
                    "SYST" -> reply("215 UNIX Type: L8")
                    "FEAT" -> {
                        reply("211-Features:")
                        reply(" UTF8")
                        reply("211 End")
                    }
                    "OPTS", "MODE", "STRU", "NOOP", "TYPE" -> reply("200 OK")
                    "PWD", "XPWD" -> {
                        val rel = currentDir.canonicalFile.path
                            .removePrefix(root.canonicalFile.path)
                            .ifEmpty { "/" }
                        reply("257 \"$rel\" is current directory")
                    }
                    "CWD" -> {
                        val target = resolve(arg)
                        if (target != null && target.isDirectory) {
                            currentDir = target
                            reply("250 Directory changed")
                        } else {
                            reply("550 Failed to change directory")
                        }
                    }
                    "CDUP" -> {
                        val parent = currentDir.parentFile
                        if (parent != null && resolve("..") != null) currentDir = resolve("..")!!
                        reply("250 Directory changed")
                    }
                    "PASV" -> {
                        try { dataListener?.close() } catch (_: Exception) { }
                        val listener = ServerSocket(0)
                        dataListener = listener
                        val host = client.localAddress.hostAddress ?: "127.0.0.1"
                        val parts = host.split('.')
                        val port = listener.localPort
                        if (parts.size == 4) {
                            reply("227 Entering Passive Mode (${parts[0]},${parts[1]},${parts[2]},${parts[3]},${port / 256},${port % 256})")
                        } else {
                            reply("425 Cannot open data connection")
                        }
                    }
                    "LIST", "NLST" -> {
                        val target = if (arg.isEmpty() || arg.startsWith("-")) currentDir
                        else resolve(arg.substringAfterLast(' ')) ?: currentDir
                        val data = openData()
                        if (data == null) {
                            reply("425 Use PASV first")
                        } else {
                            reply("150 Opening data connection")
                            val out = BufferedWriter(OutputStreamWriter(data.getOutputStream(), Charsets.UTF_8))
                            val children = if (target.isDirectory) {
                                (target.listFiles()?.sortedBy { it.name.lowercase() } ?: emptyList())
                            } else listOf(target)
                            val dateFormat = SimpleDateFormat("MMM dd HH:mm", Locale.US)
                            children.forEach { child ->
                                if (verb == "NLST") {
                                    out.write(child.name + "\r\n")
                                } else {
                                    val perms = if (child.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
                                    val size = if (child.isDirectory) 0L else child.length()
                                    val date = dateFormat.format(Date(child.lastModified()))
                                    out.write("$perms 1 owner group $size $date ${child.name}\r\n")
                                }
                            }
                            out.flush()
                            data.close()
                            reply("226 Transfer complete")
                        }
                    }
                    "RETR" -> {
                        val target = resolve(arg)
                        if (target == null || !target.isFile) {
                            reply("550 File not found")
                        } else {
                            val data = openData()
                            if (data == null) {
                                reply("425 Use PASV first")
                            } else {
                                reply("150 Opening data connection")
                                FileInputStream(target).use { input ->
                                    input.copyTo(data.getOutputStream(), 64 * 1024)
                                }
                                data.close()
                                reply("226 Transfer complete")
                            }
                        }
                    }
                    "SIZE" -> {
                        val target = resolve(arg)
                        if (target != null && target.isFile) reply("213 ${target.length()}")
                        else reply("550 File not found")
                    }
                    "QUIT" -> {
                        reply("221 Goodbye")
                        break
                    }
                    else -> reply("502 Command not implemented")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "FTP client session ended", e)
        } finally {
            clientConnected = false
            try { dataListener?.close() } catch (_: Exception) { }
            try { client.close() } catch (_: Exception) { }
        }
    }
}
