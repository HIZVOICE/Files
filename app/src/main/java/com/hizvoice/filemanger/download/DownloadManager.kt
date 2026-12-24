package com.hizvoice.filemanger.download

import android.content.Context
import android.os.Environment
import android.util.Base64
import android.util.Log
import com.hizvoice.filemanger.network.NetworkPaths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.net.ssl.SSLException

enum class DownloadState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED }

/**
 * One download. [url] is the display URL — any `user:password@`
 * userinfo is stripped before it reaches this class, the queue
 * file, or a log line. [totalBytes] is -1 while the server has not
 * told us a size. [sha256] is filled in when the download completes.
 */
data class DownloadItem(
    val id: String,
    val url: String,
    val fileName: String,
    val destPath: String,
    val totalBytes: Long = -1L,
    val doneBytes: Long = 0L,
    val state: DownloadState = DownloadState.QUEUED,
    val error: String? = null,
    val sha256: String? = null
)

/**
 * Download manager (V1.2.0).
 *
 * Plain HttpURLConnection downloads into the public Download folder,
 * two at a time. Each download writes to `<dest>.part` first:
 * pause stops the loop and keeps the .part, resume continues it
 * with a `Range: bytes=<done>-` request (a server that ignores the
 * range restarts the file cleanly), cancel deletes the .part.
 * On completion the SHA-256 is computed, the .part is renamed to
 * the destination (collision-renamed `name (1).ext`, never
 * overwriting), and the hash is stored on the item.
 *
 * Queue metadata (never credentials) persists as JSON in
 * SharedPreferences, so paused/failed items survive a restart;
 * anything that was QUEUED or RUNNING when the process died comes
 * back PAUSED, with doneBytes reconciled from the .part length.
 * Call [init] when the downloads UI opens so the persisted queue
 * is loaded before [items] is read. [enqueue] and [resume] init
 * implicitly and start DownloadService to keep downloads alive
 * in the background.
 *
 * URLs with userinfo (`https://user:pass@host/file`) are supported
 * for the live download: the credentials become a Basic
 * Authorization header held only in memory. The stored/displayed
 * URL has the userinfo stripped, so after a process restart such a
 * download resumes without credentials and will likely fail auth —
 * re-adding it restores them. Nothing here logs a URL.
 */
object FilesDownloads {

    private const val TAG = "FilesDownloads"
    private const val PREFS = "files_downloads"
    private const val KEY_QUEUE = "queue_v1"
    private const val MAX_CONCURRENT = 2
    private const val BUFFER_SIZE = 64 * 1024

    private class Record(
        var item: DownloadItem,
        /** Stripped request URL (userinfo already removed). */
        val requestUrl: String,
        /** Basic-auth header value, memory only, never persisted. */
        val authorization: String?,
        /** V1.5.29 per-stream headers (extractor cookies/Referer/
         *  UA). Persisted with the queue in app-private prefs so
         *  resume/retry after a restart sends them too; cleared
         *  when the item finishes or is cancelled. Never logged,
         *  never shown in the UI. */
        var headers: DownloadHeaders = DownloadHeaders()
    ) {
        @Volatile var pauseRequested = false
        @Volatile var cancelRequested = false
        @Volatile var connection: HttpURLConnection? = null
        var generation = 0 // guarded by lock
        var future: Future<*>? = null // guarded by lock
    }

    private val lock = Any()
    private val records = LinkedHashMap<String, Record>()
    private var loaded = false // guarded by lock

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastProgressNotifyMs = 0L

    /**
     * Set by DownloadService to refresh/stop its notification.
     * Invoked (outside the lock) on every state change and,
     * throttled, on progress.
     */
    internal var stateListener: (() -> Unit)? = null

    private val executor = Executors.newFixedThreadPool(MAX_CONCURRENT) { runnable ->
        Thread(runnable, "files-download").apply { isDaemon = true }
    }

    // --- public API -------------------------------------------------------

    /** Load the persisted queue (once). Safe to call repeatedly. */
    fun init(context: Context) {
        appContext = context.applicationContext
        synchronized(lock) {
            if (loaded) return
            loaded = true
            loadLocked(context.applicationContext)
        }
    }

    /**
     * Queue [url] for download into the Download folder and start
     * the foreground service. Returns the new item id. An unusable
     * URL still gets an item, already FAILED with the reason, so
     * the UI can show what happened.
     */
    fun enqueue(context: Context, url: String, suggestedName: String? = null,
                headers: DownloadHeaders = DownloadHeaders()): String {
        init(context)
        val id = UUID.randomUUID().toString()
        val stripped = stripUserInfo(url.trim())
        val fileName = suggestedName?.takeIf { it.isNotBlank() } ?: NetworkPaths.downloadFileName(stripped.url, null)
        val validationError = validateUrl(stripped.url)
        val record: Record
        synchronized(lock) {
            val dest = uniqueDest(downloadsDir(context), fileName, excludeId = null)
            record = Record(
                item = DownloadItem(
                    id = id,
                    url = stripped.url,
                    fileName = dest.name,
                    destPath = dest.path,
                    state = if (validationError != null) {
                        DownloadState.FAILED
                    } else {
                        DownloadState.QUEUED
                    },
                    error = validationError
                ),
                requestUrl = stripped.url,
                authorization = stripped.authorization,
                // Bare direct links still go out browser-like
                // (the old "Files (Android)" UA drew CDN 403s);
                // extracted streams keep their captured headers.
                headers = if (headers.isEmpty()) {
                    DownloadHeaders.directDefaults(originReferer(stripped.url))
                } else headers
            )
            records[id] = record
        }
        changed()
        if (validationError == null) {
            submit(record)
            DownloadService.ensureRunning(context)
        }
        return id
    }

    /** Pause a queued/running download, keeping its .part for resume. */
    fun pause(id: String) {
        var future: Future<*>? = null
        var connection: HttpURLConnection? = null
        synchronized(lock) {
            val record = records[id] ?: return
            when (record.item.state) {
                DownloadState.QUEUED -> {
                    record.item = record.item.copy(state = DownloadState.PAUSED)
                    future = record.future
                }
                DownloadState.RUNNING -> {
                    // The loop finalises PAUSED; disconnect unblocks a
                    // read stuck on a slow server.
                    record.pauseRequested = true
                    connection = record.connection
                }
                else -> return
            }
        }
        future?.cancel(false)
        connection?.disconnect()
        changed()
    }

    /** Resume (or retry) a paused/failed download from its .part. */
    fun resume(context: Context, id: String) {
        init(context)
        val record: Record
        synchronized(lock) {
            record = records[id] ?: return
            if (record.item.state != DownloadState.PAUSED &&
                record.item.state != DownloadState.FAILED
            ) return
            record.pauseRequested = false
            record.cancelRequested = false
            record.item = record.item.copy(
                state = DownloadState.QUEUED, error = null
            )
        }
        changed()
        submit(record)
        DownloadService.ensureRunning(context)
    }

    /** Cancel a download and delete its .part. History item remains. */
    fun cancel(id: String) {
        var future: Future<*>? = null
        var connection: HttpURLConnection? = null
        var partToDelete: File? = null
        synchronized(lock) {
            val record = records[id] ?: return
            when (record.item.state) {
                DownloadState.QUEUED, DownloadState.PAUSED,
                DownloadState.FAILED -> {
                    record.item = record.item.copy(
                        state = DownloadState.CANCELLED,
                        doneBytes = 0L, error = null
                    )
                    future = record.future
                    record.headers = DownloadHeaders()
                    partToDelete = partFile(record.item)
                }
                DownloadState.RUNNING -> {
                    // The loop deletes the .part and finalises CANCELLED.
                    record.cancelRequested = true
                    record.pauseRequested = false
                    connection = record.connection
                }
                else -> return
            }
        }
        future?.cancel(false)
        connection?.disconnect()
        partToDelete?.let { try { it.delete() } catch (_: Exception) { } }
        changed()
    }

    /** Pause everything queued or running (notification action). */
    fun pauseAll() {
        val ids = synchronized(lock) {
            records.values
                .filter {
                    it.item.state == DownloadState.QUEUED ||
                        it.item.state == DownloadState.RUNNING
                }
                .map { it.item.id }
        }
        ids.forEach { pause(it) }
    }

    /** Cancel everything queued or running; paused items are kept. */
    fun cancelAll() {
        val ids = synchronized(lock) {
            records.values
                .filter {
                    it.item.state == DownloadState.QUEUED ||
                        it.item.state == DownloadState.RUNNING
                }
                .map { it.item.id }
        }
        ids.forEach { cancel(it) }
    }

    /** Snapshot of the queue, oldest first. Call [init] first. */
    fun items(): List<DownloadItem> = synchronized(lock) {
        records.values.map { it.item }
    }

    fun item(id: String): DownloadItem? = synchronized(lock) {
        records[id]?.item
    }

    /** True while anything is queued or running (service lifetime). */
    fun hasActive(): Boolean = synchronized(lock) {
        records.values.any {
            it.item.state == DownloadState.QUEUED ||
                it.item.state == DownloadState.RUNNING
        }
    }

    /** Drop DONE/FAILED/CANCELLED history items (files are kept). */
    fun clearFinished() {
        synchronized(lock) {
            val iterator = records.entries.iterator()
            while (iterator.hasNext()) {
                val state = iterator.next().value.item.state
                if (state == DownloadState.DONE ||
                    state == DownloadState.FAILED ||
                    state == DownloadState.CANCELLED
                ) iterator.remove()
            }
        }
        changed()
    }

    // --- queue persistence --------------------------------------------------

    private fun changed() {
        persist()
        runCatching { stateListener?.invoke() }
    }

    private fun progressChanged() {
        val now = System.currentTimeMillis()
        if (now - lastProgressNotifyMs < 500) return
        lastProgressNotifyMs = now
        runCatching { stateListener?.invoke() }
    }

    private fun persist() {
        val context = appContext ?: return
        val snapshot = synchronized(lock) {
            records.values.map { it.item to it.headers }
        }
        try {
            val array = JSONArray()
            for ((item, headers) in snapshot) {
                array.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("url", item.url) // userinfo already stripped
                        .put("fileName", item.fileName)
                        .put("destPath", item.destPath)
                        .put("totalBytes", item.totalBytes)
                        .put("doneBytes", item.doneBytes)
                        .put("state", item.state.name)
                        .put("error", item.error ?: JSONObject.NULL)
                        .put("sha256", item.sha256 ?: JSONObject.NULL)
                        .put("headers", JSONObject(headers.toMap()))
                )
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_QUEUE, array.toString()).apply()
        } catch (_: Exception) {
            // A failed queue save must not kill a live download; the
            // .part on disk still reconciles doneBytes on next load.
        }
    }

    private fun loadLocked(context: Context) {
        val raw = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_QUEUE, null)
        } catch (_: Exception) {
            null
        } ?: return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val url = obj.optString("url")
                if (id.isBlank() || url.isBlank() || records.containsKey(id)) continue
                val fileName = obj.optString("fileName")
                    .ifBlank { NetworkPaths.downloadFileName(url, null) }
                val destPath = obj.optString("destPath")
                    .ifBlank { File(downloadsDir(context), fileName).path }
                val storedState = runCatching {
                    DownloadState.valueOf(obj.optString("state"))
                }.getOrDefault(DownloadState.PAUSED)
                // Nothing is actually running after a process restart.
                val state = if (storedState == DownloadState.QUEUED ||
                    storedState == DownloadState.RUNNING
                ) DownloadState.PAUSED else storedState
                val dest = File(destPath)
                val part = File("$destPath.part")
                val doneBytes = when (state) {
                    DownloadState.DONE ->
                        if (dest.isFile) dest.length() else obj.optLong("doneBytes", 0L)
                    DownloadState.CANCELLED -> 0L
                    else -> if (part.isFile) part.length() else 0L
                }
                val totalBytes = if (state == DownloadState.DONE) doneBytes
                else obj.optLong("totalBytes", -1L)
                records[id] = Record(
                    item = DownloadItem(
                        id = id,
                        url = url,
                        fileName = fileName,
                        destPath = destPath,
                        totalBytes = totalBytes,
                        doneBytes = doneBytes,
                        state = state,
                        error = obj.optString("error").ifBlank { null },
                        sha256 = obj.optString("sha256").ifBlank { null }
                    ),
                    requestUrl = url,
                    authorization = null, // credentials never persisted
                    headers = run {
                        val h = obj.optJSONObject("headers")
                        if (h == null) DownloadHeaders.directDefaults(originReferer(url))
                        else DownloadHeaders.fromMap(
                            h.keys().asSequence().associateWith { h.optString(it) }
                        )
                    }
                )
            }
        } catch (_: Exception) {
            // Corrupt queue JSON: start empty rather than crash.
        }
    }

    // --- download loop --------------------------------------------------------

    private fun submit(record: Record) {
        val generation: Int
        synchronized(lock) {
            record.generation += 1
            generation = record.generation
        }
        val future = executor.submit(Runnable { runDownload(record, generation) })
        synchronized(lock) {
            if (record.generation == generation) record.future = future
        }
    }

    private fun runDownload(record: Record, generation: Int) {
        synchronized(lock) {
            if (record.generation != generation ||
                record.item.state != DownloadState.QUEUED
            ) return
            record.pauseRequested = false
            record.cancelRequested = false
            record.item = record.item.copy(
                state = DownloadState.RUNNING, error = null
            )
        }
        changed()
        try {
            doDownload(record, generation)
        } catch (e: Exception) {
            when {
                record.cancelRequested -> abort(record, generation, cancelled = true)
                record.pauseRequested -> abort(record, generation, cancelled = false)
                else -> {
                    // No URL / no throwable: messages can embed the URL.
                    Log.w(TAG, "Download failed (${e.javaClass.simpleName})")
                    transition(record, generation) {
                        it.copy(
                            state = DownloadState.FAILED,
                            error = humanError(e),
                            doneBytes = partLength(it)
                        )
                    }
                }
            }
        } finally {
            synchronized(lock) {
                if (record.generation == generation) {
                    record.connection?.disconnect()
                    record.connection = null
                    record.future = null
                }
            }
            changed()
        }
    }

    private fun doDownload(record: Record, generation: Int) {
        var retriedFreshAfter416 = false
        var retriedRefused = false
        while (true) {
            val part = partFile(record.item)
            var existing = if (part.isFile) part.length() else 0L
            transition(record, generation) { it.copy(doneBytes = existing) }

            val opened = openConnection(record, generation, existing)
                ?: return // terminal state already set (redirect failure)
            val (connection, code) = opened

            if (code == 416) {
                // Range start beyond the end. If the .part already
                // holds the whole file, finish it; otherwise the
                // .part is stale — drop it and retry once from zero.
                val total = parseContentRangeTotal(
                    connection.getHeaderField("Content-Range")
                )
                connection.disconnect()
                when {
                    existing > 0 && total != null && total == existing -> {
                        finalizeDownload(record, generation)
                        return
                    }
                    existing > 0 && !retriedFreshAfter416 -> {
                        retriedFreshAfter416 = true
                        try { part.delete() } catch (_: Exception) { }
                        continue
                    }
                    else -> {
                        fail(record, generation, "Server rejected the resume point (HTTP 416)")
                        return
                    }
                }
            }
            if (code != 200 && code != 206) {
                connection.disconnect()
                // V1.5.29: one variant retry on 400/403 — swap
                // mobile<->desktop UA, ensure an origin Referer,
                // keep cookies/Range exactly. Covers resume and
                // retry too (same loop); a second refusal is
                // reported honestly, never looped.
                if ((code == 400 || code == 403) && !retriedRefused &&
                    !record.cancelRequested && !record.pauseRequested
                ) {
                    retriedRefused = true
                    val ua = record.headers.get("User-Agent")
                    record.headers = record.headers
                        .with("User-Agent",
                            if (ua == DownloadHeaders.DESKTOP_UA)
                                DownloadHeaders.MOBILE_UA
                            else DownloadHeaders.DESKTOP_UA)
                        .with("Referer",
                            record.headers.get("Referer")
                                ?: originReferer(record.requestUrl))
                        .with("Accept", "*/*")
                    changed()
                    continue
                }
                fail(record, generation, httpError(code, record))
                return
            }

            // Fresh download: the final URL / Content-Disposition may
            // carry a better filename than the one typed in.
            if (existing == 0L) {
                maybeRenameFromHeaders(record, generation, connection)
            }

            var append = false
            var total: Long
            if (code == 206) {
                val range = parseContentRange(
                    connection.getHeaderField("Content-Range")
                )
                when {
                    range != null && range.first == existing -> append = existing > 0
                    range != null && range.first == 0L -> existing = 0L
                    range != null -> {
                        connection.disconnect()
                        fail(record, generation, "Server sent the wrong part of the file")
                        return
                    }
                    else -> append = existing > 0
                }
                val contentLength = connection.contentLengthLong
                total = range?.third
                    ?: if (contentLength >= 0) existing + contentLength else -1L
            } else {
                // 200 to a Range request = range ignored, start over.
                existing = 0L
                val contentLength = connection.contentLengthLong
                total = if (contentLength >= 0) contentLength else -1L
            }
            val knownTotal = total
            val startDone = existing
            transition(record, generation) {
                it.copy(totalBytes = knownTotal, doneBytes = startDone)
            }

            var done = existing
            val currentPart = partFile(record.item)
            currentPart.parentFile?.mkdirs()
            connection.inputStream.use { input ->
                FileOutputStream(currentPart, append).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        if (record.cancelRequested || record.pauseRequested) break
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        val snapshot = done
                        synchronized(lock) {
                            if (record.generation == generation) {
                                record.item = record.item.copy(doneBytes = snapshot)
                            }
                        }
                        progressChanged()
                    }
                    output.flush()
                }
            }
            connection.disconnect()

            if (record.cancelRequested) {
                abort(record, generation, cancelled = true)
                return
            }
            if (record.pauseRequested) {
                abort(record, generation, cancelled = false)
                return
            }
            if (total >= 0 && done < total) {
                fail(
                    record, generation,
                    "Connection closed early " +
                        "(${NetworkPaths.humanBytes(done)} of " +
                        "${NetworkPaths.humanBytes(total)}) — resume to continue"
                )
                return
            }
            finalizeDownload(record, generation)
            return
        }
    }

    /**
     * Opens the connection, following redirects manually (HttpURLConnection
     * will not follow http<->https). Returns connection + status code, or
     * null after setting a terminal FAILED state.
     */
    private fun openConnection(
        record: Record, generation: Int, existing: Long
    ): Pair<HttpURLConnection, Int>? {
        var requestUrl = record.requestUrl
        var authorization = record.authorization
        var redirects = 0
        while (true) {
            val url = URL(requestUrl)
            if (url.protocol != "http" && url.protocol != "https") {
                fail(record, generation, "Only http:// and https:// downloads are supported")
                return null
            }
            val connection = url.openConnection() as HttpURLConnection
            synchronized(lock) {
                if (record.generation == generation) record.connection = connection
            }
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            // V1.5.29: captured per-stream headers on EVERY hop
            // (initial, redirect, resume Range, retry variant).
            if (record.headers.isEmpty()) {
                DownloadHeaders.directDefaults(originReferer(requestUrl))
                    .applyTo(connection)
            } else record.headers.applyTo(connection)
            // Identity encoding keeps Content-Length and Range honest.
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (authorization != null) {
                connection.setRequestProperty("Authorization", authorization)
            }
            if (existing > 0) {
                connection.setRequestProperty("Range", "bytes=$existing-")
            }
            val code = connection.responseCode
            // Fresh cookies from any hop join the jar for the
            // next hop and for later resume/retry.
            val setCookies = connection.headerFields["Set-Cookie"]
            if (!setCookies.isNullOrEmpty()) {
                record.headers = record.headers.withSetCookies(setCookies)
            }
            if (code == 301 || code == 302 || code == 303 ||
                code == 307 || code == 308
            ) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    fail(record, generation, httpError(code))
                    return null
                }
                if (++redirects > 5) {
                    fail(record, generation, "Too many redirects")
                    return null
                }
                val next = URL(url, location)
                val stripped = stripUserInfo(next.toString())
                // Keep credentials only for the same host, unless the
                // redirect target carries its own userinfo.
                authorization = stripped.authorization
                    ?: if (next.host.equals(url.host, ignoreCase = true)) {
                        authorization
                    } else {
                        null
                    }
                requestUrl = stripped.url
                continue
            }
            return connection to code
        }
    }

    /** Hash the .part, collision-rename, move it into place, mark DONE. */
    private fun finalizeDownload(record: Record, generation: Int) {
        val part = partFile(record.item)
        if (!part.isFile) {
            fail(record, generation, "Downloaded data is missing")
            return
        }
        val sha = sha256(part, record) ?: run {
            // Paused/cancelled while hashing.
            abort(record, generation, cancelled = record.cancelRequested)
            return
        }
        // V1.5.27: magic-byte extension fix (TikTok CDN gave no ext).
        run {
            val head = ByteArray(16)
            val n = try { FileInputStream(part).use { it.read(head) } } catch (_: Exception) { 0 }
            val ext = if (n > 4) DownloadNaming.extFromMagic(head.copyOf(n)) else null
            val fixed = DownloadNaming.ensureExtension(record.item.fileName, ext)
            if (fixed != record.item.fileName) synchronized(lock) {
                if (record.generation == generation) {
                    val dir = File(record.item.destPath).parentFile ?: downloadsDirFallback()
                    val d = uniqueDest(dir, fixed, excludeId = record.item.id)
                    record.item = record.item.copy(fileName = d.name, destPath = d.path)
                }
            }
        }
        val dest: File
        synchronized(lock) {
            if (record.generation != generation) return
            val wanted = File(record.item.destPath)
            dest = if (wanted.exists()) {
                uniqueDest(
                    wanted.parentFile ?: downloadsDirFallback(),
                    record.item.fileName,
                    excludeId = record.item.id
                ).also { renamed ->
                    record.item = record.item.copy(
                        fileName = renamed.name, destPath = renamed.path
                    )
                }
            } else {
                wanted
            }
        }
        if (record.cancelRequested || record.pauseRequested) {
            abort(record, generation, cancelled = record.cancelRequested)
            return
        }
        dest.parentFile?.mkdirs()
        if (!part.renameTo(dest)) {
            // Same-folder rename should work; copy as a fallback.
            try {
                FileInputStream(part).use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output, BUFFER_SIZE)
                    }
                }
                part.delete()
            } catch (e: Exception) {
                fail(record, generation, "Could not save the finished download")
                return
            }
        }
        if (record.cancelRequested) {
            // Cancel landed during the copy fallback: remove the
            // finished file so CANCELLED means no file, as promised.
            try { dest.delete() } catch (_: Exception) { }
            abort(record, generation, cancelled = true)
            return
        }
        record.headers = DownloadHeaders()
        val size = dest.length()
        // V1.5.27: MediaStore scan so downloads show in Recent/galleries.
        appContext?.let { ctx ->
            runCatching {
                android.media.MediaScannerConnection.scanFile(
                    ctx, arrayOf(dest.absolutePath), null, null)
            }
        }
        transition(record, generation) {
            it.copy(
                state = DownloadState.DONE,
                totalBytes = size,
                doneBytes = size,
                error = null,
                sha256 = sha
            )
        }
    }

    private fun sha256(file: File, record: Record): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                if (record.cancelRequested || record.pauseRequested) return null
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun abort(record: Record, generation: Int, cancelled: Boolean) {
        if (cancelled) {
            record.headers = DownloadHeaders()
            try { partFile(record.item).delete() } catch (_: Exception) { }
            transition(record, generation) {
                it.copy(
                    state = DownloadState.CANCELLED, doneBytes = 0L, error = null
                )
            }
        } else {
            transition(record, generation) {
                it.copy(state = DownloadState.PAUSED, doneBytes = partLength(it))
            }
        }
    }

    private fun fail(record: Record, generation: Int, message: String) {
        transition(record, generation) {
            it.copy(
                state = DownloadState.FAILED,
                error = message,
                doneBytes = partLength(it)
            )
        }
    }

    /** Apply an item update if this loop generation is still current. */
    private fun transition(
        record: Record, generation: Int, transform: (DownloadItem) -> DownloadItem
    ) {
        val applied = synchronized(lock) {
            if (record.generation != generation) {
                false
            } else {
                record.item = transform(record.item)
                true
            }
        }
        if (applied) changed()
    }

    // --- filenames / destinations -------------------------------------------

    private fun partFile(item: DownloadItem): File = File(item.destPath + ".part")

    private fun partLength(item: DownloadItem): Long {
        val part = partFile(item)
        return if (part.isFile) part.length() else 0L
    }

    private fun downloadsDir(context: Context): File {
        val public = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        )
        if (public != null) {
            public.mkdirs()
            if (public.isDirectory) return public
        }
        val fallback = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        fallback.mkdirs()
        return fallback
    }

    private fun downloadsDirFallback(): File =
        Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        ) ?: File("/sdcard/Download")

    /**
     * First free destination for [fileName] in [dir]: the name itself,
     * then `name (1).ext`, `name (2).ext`, … A name counts as taken
     * when the file exists, its .part exists, or another queue item
     * already claims it. Caller must hold [lock].
     */
    private fun uniqueDest(dir: File, fileName: String, excludeId: String?): File {
        val claimed = records.values
            .filter { it.item.id != excludeId }
            .map { it.item.destPath }
            .toSet()
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var candidate = File(dir, fileName)
        var counter = 1
        while (candidate.exists() ||
            File(candidate.path + ".part").exists() ||
            claimed.contains(candidate.path)
        ) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private fun maybeRenameFromHeaders(
        record: Record, generation: Int, connection: HttpURLConnection
    ) {
        val header = connection.getHeaderField("Content-Disposition")
        val effectiveHeader = when {
            header == null -> null
            header.contains("filename=") -> header
            header.contains("filename*=") -> {
                // RFC 5987: filename*=UTF-8''percent-encoded-name
                val raw = header.substringAfter("filename*=")
                    .substringBefore(';').trim().trim('"')
                val encoded = raw.substringAfter("''", raw)
                val decoded = try {
                    URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
                } catch (_: Exception) {
                    encoded
                }
                "filename=\"$decoded\""
            }
            else -> null
        }
        val candidate = DownloadNaming.ensureExtension(
            NetworkPaths.downloadFileName(connection.url.toString(), effectiveHeader),
            DownloadNaming.extFromMime(connection.contentType)
        )
        if (candidate == record.item.fileName) return
        // A redirect to a bare directory yields "download.bin"; never
        // replace a real name the user typed with that placeholder.
        if (candidate == "download.bin" &&
            record.item.fileName != "download.bin"
        ) return
        synchronized(lock) {
            if (record.generation != generation) return
            val dir = File(record.item.destPath).parentFile
                ?: downloadsDirFallback()
            val dest = uniqueDest(dir, candidate, excludeId = record.item.id)
            val oldPart = partFile(record.item)
            record.item = record.item.copy(
                fileName = dest.name, destPath = dest.path
            )
            // Only an empty .part can exist at this point.
            if (oldPart.isFile && oldPart.length() == 0L) {
                try { oldPart.delete() } catch (_: Exception) { }
            }
        }
        changed()
    }

    // --- URL / header helpers -------------------------------------------------

    private class StrippedUrl(val url: String, val authorization: String?)

    /**
     * Remove `user:password@` from a URL, returning the clean URL
     * plus a Basic Authorization header value for the live request.
     */
    private fun stripUserInfo(raw: String): StrippedUrl {
        val schemeEnd = raw.indexOf("://")
        if (schemeEnd < 0) return StrippedUrl(raw, null)
        val authorityStart = schemeEnd + 3
        var authorityEnd = raw.length
        for (i in authorityStart until raw.length) {
            if (raw[i] == '/' || raw[i] == '?' || raw[i] == '#') {
                authorityEnd = i
                break
            }
        }
        val authority = raw.substring(authorityStart, authorityEnd)
        val at = authority.lastIndexOf('@')
        if (at < 0) return StrippedUrl(raw, null)
        val userInfo = authority.substring(0, at)
        val clean = raw.substring(0, authorityStart) +
            authority.substring(at + 1) + raw.substring(authorityEnd)
        if (userInfo.isEmpty()) return StrippedUrl(clean, null)
        val user = urlDecode(userInfo.substringBefore(':'))
        val password = urlDecode(userInfo.substringAfter(':', ""))
        val token = Base64.encodeToString(
            "$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP
        )
        return StrippedUrl(clean, "Basic $token")
    }

    private fun urlDecode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        s
    }

    private fun validateUrl(url: String): String? {
        if (url.isBlank()) return "Enter a download address"
        val parsed = try {
            URL(url)
        } catch (_: Exception) {
            return "That does not look like a valid address"
        }
        if (parsed.protocol != "http" && parsed.protocol != "https") {
            return "Only http:// and https:// downloads are supported"
        }
        if (parsed.host.isNullOrBlank()) {
            return "That address has no host"
        }
        return null
    }

    /** "bytes start-end/total" -> (start, end, total?); null if unparsable. */
    private fun parseContentRange(header: String?): Triple<Long, Long, Long?>? {
        if (header == null) return null
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
            .find(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull()
        return Triple(start, end, total)
    }

    /** 416 Content-Range total; null if absent/unparsable. */
    private fun parseContentRangeTotal(header: String?): Long? {
        if (header == null) return null
        val match = Regex("""bytes\s+\*/(\d+)""").find(header.trim())
            ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun originReferer(url: String): String? = try {
        val u = URL(url); "${u.protocol}://${u.host}/"
    } catch (_: Exception) { null }

    private fun httpError(code: Int, record: Record? = null): String = when (code) {
        400 -> "Server refused the request (HTTP 400) — the link may have expired; paste/share the page link again for a fresh stream"
        401, 403 -> if (record != null && !record.headers.isEmpty())
            "CDN refused the download (HTTP $code) even with the page headers — the stream link may have expired; paste/share the page link again"
            else "The server refused access (HTTP $code)"
        404, 410 -> "File not found on the server (HTTP $code)"
        416 -> "Server rejected the resume point (HTTP 416)"
        in 500..599 -> "Server error (HTTP $code) — try again later"
        else -> "Download failed (HTTP $code)"
    }

    private fun humanError(e: Exception): String {
        val message = when (e) {
            is UnknownHostException ->
                "Host not found — check the address and your connection"
            is SocketTimeoutException ->
                "Connection timed out — resume to continue"
            is SSLException ->
                "Secure connection failed"
            else -> e.message?.takeIf { it.isNotBlank() }
                ?: "Download failed (${e.javaClass.simpleName})"
        }
        // Exception text can embed the request URL; strip any
        // userinfo before it reaches the UI or the persisted queue.
        return message
            .replace(Regex("""(https?://)[^/@\s]+@"""), "$1")
            .take(160)
    }
}
