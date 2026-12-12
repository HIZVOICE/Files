package com.hizvoice.filemanger.network

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLHandshakeException

/**
 * V1.2.0 WebDAV client, own implementation over HttpURLConnection
 * (no extra dependency): PROPFIND/GET/PUT/DELETE/MKCOL/MOVE with
 * HTTP Basic auth.
 *
 * Contract paths are relative to the connection's base URL
 * ("" = base). Hrefs returned by the server are decoded and the
 * base path prefix is stripped to get contract paths back.
 *
 * Redirects are followed manually (max 5) only to the same host,
 * so the Basic credentials are never sent to a different server;
 * https is never downgraded to http. Self-signed certificates are
 * NOT accepted — the error says so honestly. Digest authentication
 * is not supported yet and is reported as such on a 401.
 * Blocking IO only; credentials are never logged.
 */
class WebDavRemoteClient(private val conn: SavedConnection) : RemoteClient {

    /** Normalized base URL without trailing slash, e.g. https://host/dav */
    private var baseUrl: String? = null

    /** Decoded path part of [baseUrl], e.g. "/dav" ("" for server root). */
    private var basePath: String = ""

    private var authUser: String = ""
    private var authPass: String = ""
    private var closed = false

    private class DavException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    override fun connect() {
        val normalized = NetworkPaths.normalizeWebDavUrl(conn.host)
            ?: throw Exception(
                "Enter a valid WebDAV address, for example " +
                    "https://example.com/remote.php/dav/files/username"
            )
        val uri = try {
            URI(normalized)
        } catch (e: Exception) {
            throw Exception("Enter a valid WebDAV address: \"$normalized\"", e)
        }
        if (uri.host.isNullOrBlank()) {
            throw Exception("Enter a valid WebDAV address with a hostname")
        }
        authUser = conn.username.trim()
        authPass = conn.password
        // Credentials embedded in the URL (https://user:pass@host/dav)
        // are used when the username field is empty, and stripped
        // from the base URL so they are not sent in request lines.
        var effective = normalized
        uri.userInfo?.let { userInfo ->
            if (authUser.isBlank()) {
                authUser = urlDecode(userInfo.substringBefore(':'))
                if (userInfo.contains(':')) {
                    authPass = urlDecode(userInfo.substringAfter(':'))
                }
            }
            effective = rebuildUrl(uri, includePort = conn.port > 0)
        }
        if (conn.port > 0 && uri.port == -1 && uri.userInfo == null) {
            effective = rebuildUrl(uri, includePort = true)
        }
        baseUrl = effective
        basePath = NetworkPaths.decodePath(uri.rawPath ?: "").trimEnd('/')
        closed = false
        try {
            // Prove reachability + auth + start path in one request;
            // the UI lists the same folder right after connecting.
            propfind(conn.startPath(), depth = 1)
        } catch (e: Exception) {
            baseUrl = null
            throw e
        }
    }

    /** scheme://host[:port]/path — drops userinfo, query and fragment. */
    private fun rebuildUrl(uri: URI, includePort: Boolean): String {
        val host = uri.host.let { if (it.contains(':')) "[$it]" else it }
        val port = when {
            uri.port != -1 -> uri.port
            includePort -> conn.port
            else -> -1
        }
        val sb = StringBuilder()
            .append(uri.scheme.lowercase()).append("://").append(host)
        if (port != -1) sb.append(':').append(port)
        sb.append((uri.rawPath ?: "").trimEnd('/'))
        return sb.toString()
    }

    override fun list(path: String): List<RemoteEntry> {
        requireConnected()
        val requested = NetworkPaths.normalize(path)
        return propfind(path, depth = 1)
            .map { dav ->
                val relative = hrefToRelative(dav.href, requested)
                RemoteEntry(
                    name = dav.displayName.ifBlank {
                        NetworkPaths.fileName(relative)
                    },
                    path = relative,
                    isDirectory = dav.isDirectory,
                    size = if (dav.isDirectory) 0L else dav.size.coerceAtLeast(0L),
                    modified = dav.modified
                )
            }
            // Drop the collection itself (first response element).
            .filter { it.path != requested }
            .sortedWith(
                compareByDescending<RemoteEntry> { it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
    }

    override fun download(remotePath: String, dest: File, progress: (Long, Long) -> Boolean) {
        requireConnected()
        var startedWriting = false
        val response = request("GET", remotePath)
        try {
            if (response.code != 200 && response.code != 206) {
                throw httpError(response, "download \"${NetworkPaths.fileName(remotePath)}\"")
            }
            val total = response.connection.contentLengthLong.coerceAtLeast(0L)
            dest.parentFile?.mkdirs()
            response.connection.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    startedWriting = true
                    copyWithProgress(input, output, total, progress)
                }
            }
        } catch (e: RemoteCancelledException) {
            if (startedWriting) runCatching { dest.delete() }
            throw e
        } catch (e: DavException) {
            if (startedWriting) runCatching { dest.delete() }
            throw e
        } catch (e: Exception) {
            if (startedWriting) runCatching { dest.delete() }
            throw wrapIo(e, "download \"${NetworkPaths.fileName(remotePath)}\"")
        } finally {
            response.close()
        }
    }

    override fun upload(local: File, remotePath: String, progress: (Long, Long) -> Boolean) {
        requireConnected()
        if (!local.isFile) throw Exception("Local file not found: ${local.name}")
        val response = request(
            method = "PUT",
            path = remotePath,
            headers = mapOf("Content-Type" to "application/octet-stream"),
            contentLength = local.length()
        ) { output ->
            // Re-opened per attempt so a 307/308 redirect can resend;
            // progress simply restarts in that rare case.
            local.inputStream().use { input ->
                copyWithProgress(input, output, local.length(), progress)
            }
        }
        try {
            when (response.code) {
                200, 201, 204 -> Unit
                409 -> throw DavException(
                    "Upload failed — the destination folder does not exist on the server"
                )
                423 -> throw DavException("Upload failed — the file is locked on the server")
                507 -> throw DavException("Upload failed — no space left on the server")
                else -> throw httpError(response, "upload \"${local.name}\"")
            }
        } finally {
            response.close()
        }
        // Note: on cancel mid-PUT the server may keep a partial
        // file. It is deliberately not DELETEd here: some servers
        // only commit on completion, and deleting would then remove
        // the intact previous version instead of the partial.
    }

    override fun delete(entry: RemoteEntry) {
        requireConnected()
        val response = request("DELETE", entry.path, trailingSlash = entry.isDirectory)
        try {
            when (response.code) {
                200, 202, 204 -> Unit
                207 -> {
                    // Multi-Status: some items may have failed.
                    val results = parseMultiStatus(response.connection.inputStream)
                    val failed = results.filter { (it.status ?: 200) !in 200..299 }
                    if (failed.isNotEmpty()) {
                        throw DavException(
                            "Delete partly failed — ${failed.size} item(s) " +
                                "could not be deleted on the server"
                        )
                    }
                }
                423 -> throw DavException("Delete failed — the item is locked on the server")
                else -> throw httpError(response, "delete \"${entry.name}\"")
            }
        } finally {
            response.close()
        }
    }

    override fun rename(entry: RemoteEntry, newName: String) {
        requireConnected()
        if (newName.isBlank() || newName.contains('/')) {
            throw Exception("Invalid name: \"$newName\"")
        }
        val target = NetworkPaths.join(NetworkPaths.parent(entry.path), newName)
        val response = request(
            method = "MOVE",
            path = entry.path,
            trailingSlash = entry.isDirectory,
            headers = mapOf(
                "Destination" to buildUrl(target, entry.isDirectory),
                // F = fail instead of overwriting an existing name.
                "Overwrite" to "F"
            )
        )
        try {
            when (response.code) {
                201, 204 -> Unit
                412 -> throw DavException(
                    "A file or folder named \"$newName\" already exists"
                )
                409 -> throw DavException(
                    "Rename failed — the destination folder does not exist"
                )
                423 -> throw DavException("Rename failed — the item is locked on the server")
                else -> throw httpError(response, "rename \"${entry.name}\"")
            }
        } finally {
            response.close()
        }
    }

    override fun mkdir(path: String) {
        requireConnected()
        val response = request("MKCOL", path, trailingSlash = true)
        try {
            when (response.code) {
                201 -> Unit
                // RFC 4918: MKCOL on an existing collection is 405.
                405 -> throw DavException(
                    "A file or folder named \"${NetworkPaths.fileName(path)}\" already exists"
                )
                409 -> throw DavException(
                    "Create folder failed — the parent folder does not exist"
                )
                507 -> throw DavException("Create folder failed — no space left on the server")
                else -> throw httpError(
                    response, "create folder \"${NetworkPaths.fileName(path)}\""
                )
            }
        } finally {
            response.close()
        }
    }

    override fun close() {
        // HttpURLConnection is per-request; nothing persistent to close.
        closed = true
    }

    // --- PROPFIND ---

    private data class DavEntry(
        val href: String,
        val displayName: String,
        val isDirectory: Boolean,
        val size: Long,
        val modified: Long,
        val status: Int?
    )

    private fun propfind(path: String, depth: Int): List<DavEntry> {
        val body = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<propfind xmlns=\"DAV:\"><prop>" +
                "<displayname/><resourcetype/><getcontentlength/>" +
                "<getlastmodified/><getcontenttype/>" +
                "</prop></propfind>"
            ).toByteArray(Charsets.UTF_8)
        val response = request(
            method = "PROPFIND",
            path = path,
            headers = mapOf(
                "Depth" to depth.toString(),
                "Content-Type" to "application/xml; charset=utf-8"
            ),
            contentLength = body.size.toLong()
        ) { output -> output.write(body) }
        try {
            if (response.code != 207 && response.code != 200) {
                throw httpError(
                    response,
                    if (path.isBlank()) "connect to the WebDAV server"
                    else "list \"${NetworkPaths.fileName(path)}\""
                )
            }
            return parseMultiStatus(response.connection.inputStream)
        } finally {
            response.close()
        }
    }

    /**
     * Parse a DAV multistatus body. Tag names are matched by local
     * name (prefix stripped) so any prefix choice — or none — works.
     */
    private fun parseMultiStatus(input: InputStream): List<DavEntry> {
        val parser = Xml.newPullParser()
        parser.setInput(input, null) // encoding from the XML declaration
        val entries = mutableListOf<DavEntry>()
        var inResponse = false
        var inResourceType = false
        var href: String? = null
        var displayName = ""
        var isDirectory = false
        var size = 0L
        var modified = 0L
        var status: Int? = null
        var currentTag: String? = null
        val text = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = localName(parser.name)
                    when (tag) {
                        "response" -> {
                            inResponse = true
                            href = null; displayName = ""; isDirectory = false
                            size = 0L; modified = 0L; status = null
                        }
                        "resourcetype" -> inResourceType = true
                        "collection" -> if (inResourceType) isDirectory = true
                        else -> {
                            currentTag = tag
                            text.setLength(0)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (currentTag != null) text.append(parser.text)
                }
                XmlPullParser.END_TAG -> {
                    val tag = localName(parser.name)
                    when {
                        tag == "response" && inResponse -> {
                            href?.let {
                                entries.add(
                                    DavEntry(it, displayName, isDirectory, size, modified, status)
                                )
                            }
                            inResponse = false
                        }
                        tag == "resourcetype" -> inResourceType = false
                        tag == currentTag -> {
                            val value = text.toString().trim()
                            when (tag) {
                                "href" -> href = value
                                "displayname" -> displayName = value
                                "getcontentlength" -> size = value.toLongOrNull() ?: 0L
                                "getlastmodified" -> modified = parseDavDate(value)
                                "status" -> if (status == null) {
                                    status = value.split(' ')
                                        .firstOrNull { it.length == 3 && it.all(Char::isDigit) }
                                        ?.toIntOrNull()
                                }
                            }
                            currentTag = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        return entries
    }

    private fun localName(name: String?): String =
        name?.substringAfterLast(':')?.lowercase() ?: ""

    /** RFC 1123 dates per spec; ISO-8601 tolerated (some servers). */
    private fun parseDavDate(value: String): Long {
        if (value.isBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX"
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                if (pattern.contains("'Z'") || pattern.contains("'GMT'")) {
                    format.timeZone = TimeZone.getTimeZone("GMT")
                }
                return format.parse(value)?.time ?: continue
            } catch (e: Exception) {
                // try next pattern
            }
        }
        return 0L
    }

    // --- HTTP plumbing ---

    private class DavResponse(val connection: HttpURLConnection, val code: Int) {
        fun close() {
            runCatching { connection.disconnect() }
        }
    }

    /**
     * One logical request with manual same-host redirect following.
     * [writeBody] may be invoked again after a 307/308 redirect, so
     * it must be able to resend from the start.
     */
    private fun request(
        method: String,
        path: String,
        trailingSlash: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        contentLength: Long = -1L,
        writeBody: ((OutputStream) -> Unit)? = null
    ): DavResponse {
        var url = URL(buildUrl(path, trailingSlash))
        var redirects = 0
        while (true) {
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                connection.requestMethod = method
                connection.setRequestProperty("User-Agent", "Files/1.2.0 (Android)")
                connection.setRequestProperty("Accept", "*/*")
                if (authUser.isNotBlank()) {
                    val credentials = Base64.getEncoder().encodeToString(
                        "$authUser:$authPass".toByteArray(Charsets.UTF_8)
                    )
                    connection.setRequestProperty("Authorization", "Basic $credentials")
                }
                for ((name, value) in headers) {
                    connection.setRequestProperty(name, value)
                }
                if (writeBody != null) {
                    connection.doOutput = true
                    if (contentLength >= 0) {
                        connection.setFixedLengthStreamingMode(contentLength)
                    } else {
                        connection.setChunkedStreamingMode(8192)
                    }
                    connection.outputStream.use { writeBody(it) }
                }
                val code = connection.responseCode
                if (code in intArrayOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                    val followable = when (code) {
                        307, 308 -> true
                        303 -> method == "GET"
                        else -> method == "GET" || method == "PROPFIND"
                    }
                    if (location.isNullOrBlank() || !followable) {
                        return DavResponse(connection, code)
                    }
                    if (++redirects > 5) {
                        connection.disconnect()
                        throw DavException("Too many redirects from the WebDAV server")
                    }
                    val target = URL(url, location)
                    checkRedirectAllowed(url, target)
                    runCatching { connection.errorStream?.close() }
                    connection.disconnect()
                    url = target
                    continue
                }
                return DavResponse(connection, code)
            } catch (e: RemoteCancelledException) {
                runCatching { connection.disconnect() }
                throw e
            } catch (e: DavException) {
                runCatching { connection.disconnect() }
                throw e
            } catch (e: Exception) {
                runCatching { connection.disconnect() }
                throw wrapIo(e, "talk to the WebDAV server")
            }
        }
    }

    /** Credentials only ever follow a redirect to the same host. */
    private fun checkRedirectAllowed(from: URL, to: URL) {
        val sameHost = from.host.equals(to.host, ignoreCase = true)
        val downgrade = from.protocol.equals("https", true) &&
            to.protocol.equals("http", true)
        val fromPort = if (from.port != -1) from.port else from.defaultPort
        val toPort = if (to.port != -1) to.port else to.defaultPort
        val upgrade = from.protocol.equals("http", true) &&
            to.protocol.equals("https", true)
        if (!sameHost || downgrade || (fromPort != toPort && !upgrade)) {
            throw DavException(
                "The server redirected to a different address " +
                    "(${to.protocol}://${to.host}${if (to.port != -1) ":${to.port}" else ""}). " +
                    "For safety the login was not sent there — update the " +
                    "connection address to the final URL and retry"
            )
        }
    }

    private fun buildUrl(path: String, trailingSlash: Boolean): String {
        val base = baseUrl ?: throw IllegalStateException("Not connected to WebDAV")
        val relative = NetworkPaths.normalize(path)
        val sb = StringBuilder(base)
        if (relative.isNotEmpty()) {
            sb.append('/').append(NetworkPaths.encodePath(relative))
        }
        if (trailingSlash && !sb.endsWith("/")) sb.append('/')
        return sb.toString()
    }

    /** Server href (encoded, absolute) -> contract path (decoded, relative). */
    private fun hrefToRelative(href: String, requestedPath: String): String {
        var raw = href.trim()
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw = try {
                URI(raw).rawPath ?: ""
            } catch (e: Exception) {
                raw
            }
        } else {
            raw = raw.substringBefore('?').substringBefore('#')
        }
        val decoded = NetworkPaths.decodePath(raw)
        if (!decoded.startsWith("/")) {
            // Relative href (rare): it names a child of the listed folder.
            val child = NetworkPaths.normalize(decoded)
            return when {
                child == requestedPath || child.startsWith("$requestedPath/") -> child
                requestedPath.isEmpty() -> child
                else -> NetworkPaths.join(requestedPath, child)
            }
        }
        val trimmed = decoded.trimEnd('/')
        return when {
            basePath.isEmpty() -> trimmed.trimStart('/')
            trimmed == basePath -> ""
            trimmed.startsWith("$basePath/") -> trimmed.removePrefix("$basePath/")
            // Href outside the base path (proxy/rewrite quirks):
            // best effort — may not round-trip on the next request.
            else -> trimmed.trimStart('/')
        }
    }

    private fun httpError(response: DavResponse, action: String): DavException {
        val code = response.code
        val message = when (code) {
            401 -> {
                val challenge = response.connection
                    .getHeaderField("WWW-Authenticate") ?: ""
                if (challenge.contains("Digest", true) &&
                    !challenge.contains("Basic", true)
                ) {
                    "The server requires Digest authentication, which is " +
                        "not supported yet — enable Basic auth on the server " +
                        "or use an app password"
                } else {
                    "Login failed — check the username and password " +
                        "(some servers need an app password for WebDAV)"
                }
            }
            403 -> "Access denied by the server (HTTP 403)"
            404 -> "Not found on the server — check the address/path (HTTP 404)"
            405 -> "The server does not allow this WebDAV operation " +
                "here — check the address is a WebDAV endpoint (HTTP 405)"
            409 -> "Conflict on the server — a parent folder may be missing (HTTP 409)"
            423 -> "The item is locked on the server (HTTP 423)"
            507 -> "No space left on the server (HTTP 507)"
            in 500..599 -> "Server error while trying to $action (HTTP $code)"
            else -> "Could not $action (HTTP $code)"
        }
        val detail = errorSnippet(response.connection)
        return DavException(if (detail.isBlank()) message else "$message — $detail")
    }

    /** Short plain-text snippet of the server's error body, if any. */
    private fun errorSnippet(connection: HttpURLConnection): String {
        return try {
            val stream = connection.errorStream ?: return ""
            val bytes = stream.use { it.readBytes() }
            val text = String(bytes, Charsets.UTF_8)
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (text.length in 1..160) text else ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun wrapIo(e: Exception, action: String): Exception = when (e) {
        is DavException, is RemoteCancelledException -> e
        is SSLHandshakeException -> DavException(
            "Certificate error — the server's HTTPS certificate is " +
                "self-signed, expired, or for a different hostname. " +
                "It was not bypassed; use a valid certificate or " +
                "plain http on a trusted network",
            e
        )
        is UnknownHostException -> DavException(
            "Could not find the server — check the address and that " +
                "you are on the same network",
            e
        )
        is ConnectException -> DavException(
            "Connection refused — check the address/port and that " +
                "the WebDAV server is running",
            e
        )
        is SocketTimeoutException -> DavException(
            "The server did not respond in time — check the address " +
                "and network connection",
            e
        )
        is IOException -> DavException(
            "Network error while trying to $action: ${e.message ?: "I/O error"}",
            e
        )
        else -> DavException("Could not $action: ${e.message ?: "unknown error"}", e)
    }

    private fun requireConnected() {
        if (baseUrl == null || closed) {
            throw IllegalStateException("Not connected to the WebDAV server")
        }
    }

    private fun urlDecode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (e: Exception) {
        value
    }

    private fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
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
}
