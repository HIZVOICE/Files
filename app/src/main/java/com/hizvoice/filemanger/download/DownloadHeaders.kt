package com.hizvoice.filemanger.download

import java.net.HttpURLConnection

/**
 * V1.5.29 per-stream HTTP headers captured by the extractor and
 * carried to the actual download (phone bug: TikTok page extracted
 * fine, then the CDN refused the download with HTTP 403 because
 * the download went out bare — different User-Agent, no Referer,
 * no cookies from the page/redirects).
 *
 * Pure logic (no Android types) so unit tests pin it: header-name
 * normalisation, dropping hop-by-hop / managed headers, cookie-jar
 * merge from Set-Cookie, and serialisation for the persisted
 * download queue (pause/resume/retry after a restart must send
 * the same headers; they live only in the app-private queue file
 * and are dropped with the queue item).
 */
data class DownloadHeaders(val headers: Map<String, String> = emptyMap()) {

    fun isEmpty(): Boolean = headers.isEmpty()
    fun get(name: String): String? = headers[canonical(name)]

    /** Copy with [name] set (or removed when [value] is blank). */
    fun with(name: String, value: String?): DownloadHeaders {
        val key = canonical(name)
        if (key.isEmpty() || key in BLOCKED) return this
        val clean = sanitize(value)
        val next = LinkedHashMap(headers)
        if (clean.isEmpty()) next.remove(key) else next[key] = clean
        return DownloadHeaders(next)
    }

    /** Overlay [other] on top of this (other wins per header). */
    fun mergedWith(other: DownloadHeaders): DownloadHeaders {
        if (other.isEmpty()) return this
        val next = LinkedHashMap(headers)
        next.putAll(other.headers)
        return DownloadHeaders(next)
    }

    /** Merge Set-Cookie response headers into the Cookie header. */
    fun withSetCookies(setCookies: List<String>): DownloadHeaders {
        if (setCookies.isEmpty()) return this
        val jar = parseCookieHeader(get("Cookie"))
        for (raw in setCookies) {
            val pair = parseSetCookie(raw) ?: continue
            if (pair.second.isEmpty()) jar.remove(pair.first)
            else jar[pair.first] = pair.second
        }
        return with("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    fun applyTo(connection: HttpURLConnection) {
        for ((name, value) in headers) connection.setRequestProperty(name, value)
    }

    /** Flat map for JSON queue persistence (already sanitised). */
    fun toMap(): Map<String, String> = headers

    companion object {
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        /** Managed by the download loop / hop-by-hop: never carried. */
        private val BLOCKED = setOf(
            "Host", "Content-Length", "Content-Type", "Range",
            "Connection", "Accept-Encoding", "Transfer-Encoding",
            "Authorization", "Proxy-Authorization"
        )

        fun canonical(name: String): String =
            name.trim().lowercase().split('-').joinToString("-") { part ->
                part.replaceFirstChar { it.uppercaseChar() }
            }.let { if (it == "User-agent") "User-Agent" else it }

        fun sanitize(value: String?): String =
            (value ?: "").replace('\r', ' ').replace('\n', ' ').trim().take(4096)

        fun of(vararg pairs: Pair<String, String?>): DownloadHeaders {
            var out = DownloadHeaders()
            for ((name, value) in pairs) out = out.with(name, value)
            return out
        }

        fun fromMap(map: Map<String, String>): DownloadHeaders {
            var out = DownloadHeaders()
            for ((name, value) in map) out = out.with(name, value)
            return out
        }

        /** Browser-like defaults for a bare direct link. */
        fun directDefaults(referer: String? = null): DownloadHeaders = of(
            "User-Agent" to MOBILE_UA,
            "Accept" to "*/*",
            "Accept-Language" to "en-US,en;q=0.9",
            "Referer" to referer
        )

        /** "a=1; b=2" -> ordered map (values may contain '='). */
        fun parseCookieHeader(header: String?): LinkedHashMap<String, String> {
            val jar = LinkedHashMap<String, String>()
            if (header.isNullOrBlank()) return jar
            for (part in header.split(';')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                val name = part.substring(0, eq).trim()
                val value = part.substring(eq + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) jar[name] = value
            }
            return jar
        }

        /**
         * One Set-Cookie value -> (name, value). Attributes
         * (Path/Domain/Expires/Max-Age/HttpOnly/…) are dropped;
         * Max-Age=0 or an empty value means "delete this cookie",
         * returned as an empty value for the jar merge to remove.
         */
        fun parseSetCookie(raw: String): Pair<String, String>? {
            val segments = raw.split(';')
            val first = segments.firstOrNull()?.trim() ?: return null
            val eq = first.indexOf('=')
            if (eq <= 0) return null
            val name = first.substring(0, eq).trim()
            if (name.isEmpty()) return null
            var value = first.substring(eq + 1).trim()
            for (attr in segments.drop(1)) {
                val a = attr.trim()
                if (a.startsWith("max-age=", ignoreCase = true)) {
                    val secs = a.substringAfter('=').trim().toLongOrNull()
                    if (secs != null && secs <= 0L) value = ""
                }
            }
            return name to sanitize(value)
        }
    }
}
