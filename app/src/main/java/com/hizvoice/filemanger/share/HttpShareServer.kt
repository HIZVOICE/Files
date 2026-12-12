package com.hizvoice.filemanger.share

import android.util.Log
import android.webkit.MimeTypeMap
import com.hizvoice.filemanger.network.NetworkPaths
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * HTTP Wi-Fi share server (V1.2.0) — the browser-friendly sibling of
 * the read-only FTP share. Serves one folder tree over plain HTTP so
 * any device on the same Wi-Fi can browse and download with just a
 * browser: no FTP client, no account.
 *
 * Routes:
 *  - `GET /`            HTML listing of the served root
 *  - `GET /f/<relpath>` listing for a directory, download for a file
 *    (single-range `Range: bytes=start-[end]` supported, so browser
 *    downloads can resume and media players can seek)
 *
 * Optional PIN: when set, every request needs `?pin=XXXX` or the
 * cookie issued after a correct PIN. The cookie holds a random
 * per-session token derived from the PIN, never the PIN itself, and
 * a correct `?pin=` is answered with a redirect that strips the PIN
 * from the URL. The PIN is never logged.
 *
 * Read-only by design: no uploads, no deletes, GET/HEAD only, and
 * every path is canonicalised and checked to stay under the root.
 *
 * Lifetime: owned by HttpShareService (foreground service with a
 * persistent notification), so transfers survive backgrounding.
 */
object HttpShareServer {

    /** Preferred port; falls back to 8081..8085 when busy. */
    const val PORT = 8080
    private const val LAST_PORT = 8085
    private const val TAG = "FilesHttpShare"
    private const val COOKIE_NAME = "files_share"
    private const val MAX_HEADER_BYTES = 16 * 1024
    private const val MAX_CLIENTS = 16

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var servedRoot: File? = null
        private set

    /** Port actually bound (PORT unless it was busy), 0 when stopped. */
    @Volatile
    var activePort: Int = 0
        private set

    /** True when the running share requires a PIN. Never the PIN itself. */
    @Volatile
    var pinProtected: Boolean = false
        private set

    /** Display name of the served root ("" when stopped). */
    val rootName: String
        get() {
            val root = servedRoot ?: return ""
            return when {
                root.name == "0" && root.parentFile?.name == "emulated" ->
                    "Internal storage"
                root.name.isNotBlank() -> root.name
                else -> root.path
            }
        }

    private val lock = Any()
    private var serverSocket: ServerSocket? = null

    // In-memory only; never logged, never exposed.
    private var activePin: String? = null
    private var cookieToken: String? = null

    private val clientSockets: MutableSet<Socket> =
        Collections.synchronizedSet(mutableSetOf())
    private val clientSlots = Semaphore(MAX_CLIENTS)

    /**
     * Starts the server serving [root], optionally gated by [pin]
     * (null/blank = open share). Returns the address to open in a
     * browser, e.g. `http://192.168.1.5:8080`, or null on failure
     * (no Wi-Fi address, root missing, ports 8080..8085 all busy).
     *
     * Calling start again with the same root and PIN returns the
     * running address; a different root or PIN restarts the server.
     */
    fun start(root: File, pin: String?): String? {
        val cleanPin = pin?.trim()?.ifBlank { null }
        synchronized(lock) {
            if (isRunning) {
                val sameRoot = servedRoot?.canonicalFile == root.canonicalFile
                if (sameRoot && activePin == cleanPin) {
                    return address()
                }
                stopLocked()
            }
            if (!root.isDirectory) return null
            val ip = FtpServer.localIpAddress() ?: return null
            val canonicalRoot = root.canonicalFile

            var bound: ServerSocket? = null
            var boundPort = 0
            for (port in PORT..LAST_PORT) {
                try {
                    val socket = ServerSocket()
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(port))
                    bound = socket
                    boundPort = port
                    break
                } catch (_: Exception) {
                    // Busy (or not bindable) — try the next port.
                }
            }
            val socket = bound ?: run {
                Log.w(TAG, "HTTP share start failed: ports $PORT..$LAST_PORT busy")
                return null
            }

            servedRoot = canonicalRoot
            activePort = boundPort
            activePin = cleanPin
            pinProtected = cleanPin != null
            cookieToken = cleanPin?.let { deriveToken(it) }
            serverSocket = socket
            isRunning = true
            thread(name = "files-http-accept", isDaemon = true) {
                while (isRunning) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    if (!clientSlots.tryAcquire()) {
                        try { client.close() } catch (_: Exception) { }
                        continue
                    }
                    clientSockets.add(client)
                    thread(name = "files-http-client", isDaemon = true) {
                        try {
                            handleClient(client, canonicalRoot)
                        } finally {
                            clientSockets.remove(client)
                            clientSlots.release()
                            try { client.close() } catch (_: Exception) { }
                        }
                    }
                }
            }
            return "http://$ip:$boundPort"
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    /** Current browser address, or null when stopped / off Wi-Fi. */
    fun address(): String? {
        if (!isRunning || activePort == 0) return null
        val ip = FtpServer.localIpAddress() ?: return null
        return "http://$ip:$activePort"
    }

    private fun stopLocked() {
        isRunning = false
        servedRoot = null
        activePort = 0
        activePin = null
        cookieToken = null
        pinProtected = false
        try { serverSocket?.close() } catch (_: Exception) { }
        serverSocket = null
        // Drop in-flight transfers too — Stop means stop.
        synchronized(clientSockets) {
            clientSockets.forEach { try { it.close() } catch (_: Exception) { } }
            clientSockets.clear()
        }
    }

    /** Random per-session cookie value; rotating it on every start
     *  invalidates cookies from a previous share. */
    private fun deriveToken(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(pin.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8)
        )

    // --- request handling -------------------------------------------------

    private class Request(
        val method: String,
        val path: String,               // raw, still percent-encoded
        val query: Map<String, String>, // decoded
        val headers: Map<String, String> // lower-cased names
    )

    private fun handleClient(client: Socket, root: File) {
        try {
            client.soTimeout = 30_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            val request = readRequest(input) ?: return
            route(request, root, output)
            output.flush()
        } catch (_: Exception) {
            // Client went away mid-transfer, timed out, sent garbage.
            // Deliberately no detail logged: paths and query strings
            // (which may carry the PIN) stay out of the log.
        }
    }

    private fun readRequest(input: BufferedInputStream): Request? {
        // Read the header block byte-wise up to the blank line, capped.
        val raw = StringBuilder()
        while (raw.length < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) break
            raw.append(b.toChar())
            if (raw.endsWith("\r\n\r\n") || raw.endsWith("\n\n")) break
        }
        val lines = raw.toString().split("\r\n", "\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = parseQuery(target.substringAfter('?', ""))
        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase(Locale.ROOT)] =
                    line.substring(idx + 1).trim()
            }
        }
        return Request(method, path, query, headers)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val key = urlDecode(pair.substringBefore('='))
            val value = urlDecode(pair.substringAfter('=', ""))
            out[key] = value
        }
        return out
    }

    private fun urlDecode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    private fun route(request: Request, root: File, output: OutputStream) {
        if (request.method != "GET" && request.method != "HEAD") {
            sendHtml(output, 405, "Method not allowed",
                "<h1>405</h1><p>This share is read-only.</p>", request)
            return
        }

        // PIN gate. A correct ?pin= sets the cookie and redirects to
        // the same path without the PIN in the URL.
        val pin = activePin
        if (pin != null) {
            val suppliedPin = request.query["pin"]
            if (suppliedPin != null && constantTimeEquals(suppliedPin, pin)) {
                val cookie = "$COOKIE_NAME=$cookieToken; Path=/; HttpOnly; " +
                    "SameSite=Lax; Max-Age=86400"
                sendRedirect(output, request.path.ifBlank { "/" }, cookie)
                return
            }
            if (!hasValidCookie(request)) {
                // Slow PIN guessing down a little; there is no
                // lockout, so the PIN is a LAN courtesy lock, not
                // strong authentication (plain HTTP either way).
                if (suppliedPin != null) {
                    try { Thread.sleep(750) } catch (_: InterruptedException) { }
                }
                sendPinForm(output, request, wrongPin = suppliedPin != null)
                return
            }
        }

        val headOnly = request.method == "HEAD"
        when {
            request.path == "/" || request.path == "/f" ||
                request.path == "/f/" ->
                sendListing(output, root, root, headOnly)

            request.path.startsWith("/f/") -> {
                val rel = decodePath(request.path.removePrefix("/f/"))
                val target = resolveUnderRoot(root, rel)
                when {
                    target == null || !target.exists() ->
                        sendHtml(output, 404, "Not found",
                            "<h1>404</h1><p>That file is not in this share.</p>",
                            request)
                    target.isDirectory ->
                        sendListing(output, root, target, headOnly)
                    else ->
                        sendFile(output, target, request.headers["range"], headOnly)
                }
            }

            else ->
                sendHtml(output, 404, "Not found",
                    "<h1>404</h1><p>That page is not in this share.</p>", request)
        }
    }

    private fun hasValidCookie(request: Request): Boolean {
        val expected = cookieToken ?: return false
        val header = request.headers["cookie"] ?: return false
        for (part in header.split(';')) {
            val pair = part.trim()
            if (pair.startsWith("$COOKIE_NAME=")) {
                return constantTimeEquals(pair.substringAfter('='), expected)
            }
        }
        return false
    }

    /** Percent-decode each segment; '+' stays a literal plus in paths. */
    private fun decodePath(path: String): String =
        path.split('/').joinToString("/") { segment ->
            urlDecode(segment.replace("+", "%2B"))
        }

    /** Canonicalise [rel] under [root]; null if it escapes the root. */
    private fun resolveUnderRoot(root: File, rel: String): File? {
        if (rel.contains('\u0000')) return null
        val target = File(root, rel).canonicalFile
        val canonicalRoot = root.canonicalFile
        return if (target.path == canonicalRoot.path ||
            target.path.startsWith(canonicalRoot.path + File.separator)
        ) target else null
    }

    private fun relativePath(root: File, file: File): String =
        file.canonicalFile.path
            .removePrefix(root.canonicalFile.path)
            .trimStart(File.separatorChar)
            .replace(File.separatorChar, '/')

    // --- responses --------------------------------------------------------

    private fun sendListing(
        output: OutputStream, root: File, dir: File, headOnly: Boolean
    ) {
        val rel = relativePath(root, dir)
        val title = if (rel.isEmpty()) rootName else rel.substringAfterLast('/')
        val children = (dir.listFiles()?.toList() ?: emptyList())
            .sortedWith(
                compareByDescending<File> { it.isDirectory }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        val body = StringBuilder()
        body.append("<h1>").append(escapeHtml(title)).append("</h1>")
        if (rel.isNotEmpty()) {
            val parentRel = rel.substringBeforeLast('/', "")
            val parentHref = if (parentRel.isEmpty()) "/"
            else "/f/" + NetworkPaths.encodePath(parentRel) + "/"
            body.append("<p><a href=\"").append(parentHref)
                .append("\">&larr; Up</a></p>")
        }
        if (children.isEmpty()) {
            body.append("<p>This folder is empty.</p>")
        } else {
            body.append("<table><thead><tr><th>Name</th><th>Size</th>")
                .append("<th>Modified</th></tr></thead><tbody>")
            for (child in children) {
                val childRel = if (rel.isEmpty()) child.name
                else "$rel/${child.name}"
                val href = "/f/" + NetworkPaths.encodePath(childRel) +
                    if (child.isDirectory) "/" else ""
                val label = child.name + if (child.isDirectory) "/" else ""
                val size = if (child.isDirectory) "—"
                else NetworkPaths.humanBytes(child.length())
                body.append("<tr><td><a href=\"").append(href).append("\">")
                    .append(escapeHtml(label)).append("</a></td><td>")
                    .append(size).append("</td><td>")
                    .append(dateFormat.format(Date(child.lastModified())))
                    .append("</td></tr>")
            }
            body.append("</tbody></table>")
        }
        body.append("<p class=\"foot\">Shared from Files on ")
            .append(escapeHtml(rootName)).append(" — read-only.</p>")

        val bytes = page(title, body.toString()).toByteArray(Charsets.UTF_8)
        writeHeaders(output, 200, "OK", listOf(
            "Content-Type" to "text/html; charset=utf-8",
            "Content-Length" to bytes.size.toString(),
            "Cache-Control" to "no-store"
        ))
        if (!headOnly) output.write(bytes)
    }

    private fun sendFile(
        output: OutputStream, file: File, rangeHeader: String?, headOnly: Boolean
    ) {
        val length = file.length()
        val range = parseRange(rangeHeader, length)
        if (range == RangeResult.Unsatisfiable) {
            writeHeaders(output, 416, "Range Not Satisfiable", listOf(
                "Content-Range" to "bytes */$length",
                "Content-Length" to "0",
                "Accept-Ranges" to "bytes"
            ))
            return
        }
        val (start, end) = when (range) {
            is RangeResult.Partial -> range.start to range.end
            else -> 0L to (length - 1).coerceAtLeast(0L)
        }
        val count = if (length == 0L) 0L else end - start + 1
        val headers = mutableListOf(
            "Content-Type" to mimeType(file),
            "Content-Disposition" to contentDisposition(file.name),
            "Content-Length" to count.toString(),
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "private, no-cache"
        )
        if (range is RangeResult.Partial) {
            headers.add("Content-Range" to "bytes $start-$end/$length")
            writeHeaders(output, 206, "Partial Content", headers)
        } else {
            writeHeaders(output, 200, "OK", headers)
        }
        if (headOnly || count == 0L) return

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            val buffer = ByteArray(64 * 1024)
            var remaining = count
            while (remaining > 0) {
                val read = raf.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
    }

    private sealed class RangeResult {
        object Full : RangeResult()
        object Unsatisfiable : RangeResult()
        class Partial(val start: Long, val end: Long) : RangeResult()
    }

    /**
     * Single-range parser: `bytes=start-end`, `bytes=start-` and
     * suffix `bytes=-count`. Anything else (including multi-range)
     * is ignored and the whole file is served.
     */
    private fun parseRange(header: String?, length: Long): RangeResult {
        if (header == null || length == 0L) return RangeResult.Full
        val spec = header.trim()
        if (!spec.startsWith("bytes=", ignoreCase = true)) return RangeResult.Full
        val range = spec.substring(6).trim()
        if (range.contains(',')) return RangeResult.Full // multi-range: serve full
        val dash = range.indexOf('-')
        if (dash < 0) return RangeResult.Full
        val startPart = range.substring(0, dash).trim()
        val endPart = range.substring(dash + 1).trim()
        return try {
            when {
                startPart.isEmpty() -> {
                    // Suffix range: last N bytes.
                    val suffix = endPart.toLong()
                    if (suffix <= 0) RangeResult.Unsatisfiable
                    else RangeResult.Partial(
                        (length - suffix).coerceAtLeast(0L), length - 1
                    )
                }
                else -> {
                    val start = startPart.toLong()
                    if (start >= length) return RangeResult.Unsatisfiable
                    val end = if (endPart.isEmpty()) length - 1
                    else minOf(endPart.toLong(), length - 1)
                    if (end < start) RangeResult.Unsatisfiable
                    else RangeResult.Partial(start, end)
                }
            }
        } catch (_: NumberFormatException) {
            RangeResult.Full
        }
    }

    private fun mimeType(file: File): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return when (ext) {
            "mkv" -> "video/x-matroska"
            "md" -> "text/markdown"
            "log" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "7z" -> "application/x-7z-compressed"
            "rar" -> "application/vnd.rar"
            "iso" -> "application/x-iso9660-image"
            "img" -> "application/octet-stream"
            else -> "application/octet-stream"
        }
    }

    /** Attachment with an ASCII fallback plus RFC 5987 UTF-8 name. */
    private fun contentDisposition(name: String): String {
        val ascii = name.map { if (it.code in 32..126 && it != '"') it else '_' }
            .joinToString("")
        val encoded = URLEncoder.encode(name, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~")
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }

    private fun sendPinForm(output: OutputStream, request: Request, wrongPin: Boolean) {
        val action = escapeHtml(request.path.ifBlank { "/" })
        val message = if (wrongPin) "<p class=\"err\">Wrong PIN — try again.</p>" else ""
        val body = "<h1>Files Wi-Fi share</h1>" +
            "<p>This share is protected. Enter the PIN shown on the phone.</p>" +
            message +
            "<form method=\"get\" action=\"$action\">" +
            "<input name=\"pin\" type=\"password\" inputmode=\"numeric\" " +
            "autocomplete=\"one-time-code\" autofocus placeholder=\"PIN\">" +
            "<button type=\"submit\">Open</button></form>"
        val bytes = page("Enter PIN", body).toByteArray(Charsets.UTF_8)
        writeHeaders(output, 401, "Unauthorized", listOf(
            "Content-Type" to "text/html; charset=utf-8",
            "Content-Length" to bytes.size.toString(),
            "Cache-Control" to "no-store"
        ))
        if (request.method != "HEAD") output.write(bytes)
    }

    private fun sendRedirect(output: OutputStream, location: String, cookie: String) {
        writeHeaders(output, 303, "See Other", listOf(
            "Location" to location,
            "Set-Cookie" to cookie,
            "Content-Length" to "0",
            "Cache-Control" to "no-store"
        ))
    }

    private fun sendHtml(
        output: OutputStream, code: Int, reason: String,
        bodyHtml: String, request: Request
    ) {
        val bytes = page(reason, bodyHtml).toByteArray(Charsets.UTF_8)
        writeHeaders(output, code, reason, listOf(
            "Content-Type" to "text/html; charset=utf-8",
            "Content-Length" to bytes.size.toString(),
            "Cache-Control" to "no-store"
        ))
        if (request.method != "HEAD") output.write(bytes)
    }

    private fun writeHeaders(
        output: OutputStream, code: Int, reason: String,
        headers: List<Pair<String, String>>
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        for ((name, value) in headers) {
            sb.append(name).append(": ").append(value).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    private fun page(title: String, bodyHtml: String): String =
        "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>" + escapeHtml(title) + " — Files</title><style>" +
            "body{font-family:system-ui,sans-serif;margin:0 auto;max-width:760px;" +
            "padding:20px 16px;color:#1c1b1f;background:#fff}" +
            "h1{font-size:22px;word-break:break-all}" +
            "table{border-collapse:collapse;width:100%}" +
            "th,td{text-align:left;padding:10px 8px;border-bottom:1px solid #e3e0e8;" +
            "font-size:15px;vertical-align:top}" +
            "td:first-child{word-break:break-all}" +
            "a{color:#6750a4;text-decoration:none}a:hover{text-decoration:underline}" +
            ".foot{color:#79747e;font-size:13px;margin-top:24px}" +
            ".err{color:#b3261e}" +
            "input{font-size:18px;padding:12px;border:1px solid #79747e;" +
            "border-radius:999px;margin-right:8px;width:160px}" +
            "button{font-size:16px;padding:12px 22px;border:0;border-radius:999px;" +
            "background:#6750a4;color:#fff;cursor:pointer}" +
            "@media (prefers-color-scheme:dark){body{background:#141218;color:#e6e0e9}" +
            "th,td{border-color:#36313d}a{color:#cfbcff}}" +
            "</style></head><body>" + bodyHtml + "</body></html>"

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}
