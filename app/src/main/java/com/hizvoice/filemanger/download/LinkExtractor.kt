package com.hizvoice.filemanger.download

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One downloadable stream found on a page link. */
data class ExtractOption(val label: String, val url: String, val ext: String, val audioOnly: Boolean = false,
    /** V1.5.29: headers captured with this stream (cookies/Referer/UA) — the download must send them or CDNs 403. */
    val headers: DownloadHeaders = DownloadHeaders(),
    /** V1.5.39: adaptive pair — [url] is video-only, this is the
     *  matching audio stream; FilesDownloads downloads both and
     *  muxes them into one file with sound. */
    val companionUrl: String? = null,
    val height: Int = 0)
data class ExtractResult(val title: String, val options: List<ExtractOption>)

/**
 * V1.5.27 page-link extractor (yt-dlp style, own code, no extra
 * dependency: NewPipeExtractor is GPL-3.0 and would relicense the
 * whole app; youtubedl-android bundles Python+ffmpeg, far too big).
 * YouTube via InnerTube player API; TikTok/Facebook/Instagram/X and
 * generic pages via og:/twitter: meta + embedded JSON stream URLs.
 * Public posts only: login walls, private posts and DRM fail with a
 * plain message. Direct file links never come here.
 */
object LinkExtractor {
    private val pageHosts = listOf(
        "youtube.com", "youtu.be", "tiktok.com", "facebook.com", "fb.watch",
        "instagram.com", "twitter.com", "x.com", "vimeo.com", "dailymotion.com",
        "soundcloud.com", "twitch.tv", "reddit.com", "bilibili.com"
    )
    fun isPageLink(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return false
        if (pageHosts.any { host == it || host.endsWith(".$it") }) return true
        val path = url.substringBefore('?').lowercase()
        val fileExt = listOf(".mp4",".mkv",".webm",".mp3",".m4a",".apk",".zip",".pdf",".jpg",".png",".gif",".mov",".avi",".flac",".ogg",".wav",".7z",".rar",".tar",".gz",".iso",".img")
        return false && !fileExt.any { path.endsWith(it) }
    }
    /** First http(s) URL inside shared/pasted text, trailing
     *  sentence punctuation stripped (share sheets wrap links in
     *  prose; a trailing ")" or "." made TikTok answer HTTP 400). */
    fun firstUrl(text: String): String? {
        val m = Regex("""https?://[^\s<>"]+""").find(text) ?: return null
        var u = m.value
        while (u.isNotEmpty() && u.last() in ".,;:!?'\")]}") u = u.dropLast(1)
        return u.ifBlank { null }
    }
    fun extract(url: String): ExtractResult {
        val host = URL(url).host.lowercase()
        return if (host.contains("youtube") || host.contains("youtu.be")) youtube(url) else generic(url)
    }
    // V1.5.40: GVS PO-token enforcement caps the ANDROID / IOS /
    // ANDROID_VR stream URLs at the first 1 MiB (proven on-device
    // 2026-12-25: range 0-1048575 answers 206, any range starting
    // at/after 1048576 and plain full GETs answer 403 — downloads
    // died at ~24%). IOS_PRODUCER URLs serve the full file (also
    // proven: complete audio + 720p video via ranged chunks), so
    // it leads the chain. VISIONOS and TVHTML5 are yt-dlp's
    // no-PO-token defaults (bot-checked from some networks, hence
    // fallbacks, not leaders); current ANDROID/IOS stay last as
    // 1 MiB-capped last resorts. ANDROID_VR is dropped: all its
    // formats 403 under PO-token enforcement. A client that
    // errors, is bot-checked, or returns no usable streams falls
    // through to the next; the final error is plain words, never
    // a bare URL.
    private class YtClient(val name: String, val version: String, val ua: String,
        val clientNameId: String, val extra: Map<String, Any> = emptyMap())
    private val ytClients = listOf(
        YtClient("IOS_PRODUCER", "0.147.945",
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            "92",
            mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82")),
        YtClient("VISIONOS", "1.02",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            "101",
            mapOf("deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1",
                "osName" to "visionOS", "osVersion" to "26.5.23O471")),
        YtClient("TVHTML5", "5.20260707",
            "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
            "7",
            mapOf("deviceMake" to "Samsung", "deviceModel" to "UKS9800",
                "osName" to "Tizen", "osVersion" to "2.4.0")),
        YtClient("ANDROID", "21.26.364",
            "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            "3",
            mapOf("androidSdkVersion" to 30)),
        YtClient("IOS", "21.26.4",
            "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
            "5",
            mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone OS", "osVersion" to "18.3.2.22D82"))
    )

    private fun youtube(url: String): ExtractResult {
        val id = Regex("""(?:v=|youtu\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{6,})""").find(url)?.groupValues?.get(1)
            ?: throw IllegalStateException("Could not find the video id in that YouTube link")
        var lastError: String? = null
        for (client in ytClients) {
            try {
                return youtubeWithClient(id, client)
            } catch (e: IllegalStateException) {
                lastError = e.message
            } catch (e: Exception) {
                lastError = "Could not reach YouTube (${e.javaClass.simpleName}) — check your connection and try again"
            }
        }
        throw IllegalStateException(lastError
            ?: "YouTube returned no downloadable streams for that video")
    }

    private fun youtubeWithClient(id: String, client: YtClient): ExtractResult {
        val clientJson = JSONObject().put("clientName", client.name)
            .put("clientVersion", client.version).put("hl", "en").put("gl", "US")
        client.extra.forEach { (k, v) -> clientJson.put(k, v) }
        val body = JSONObject().put("videoId", id).put("context",
            JSONObject().put("client", clientJson))
        val conn = (URL("https://www.youtube.com/youtubei/v1/player").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", client.ua)
            setRequestProperty("X-YouTube-Client-Name", client.clientNameId)
            setRequestProperty("X-YouTube-Client-Version", client.version)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val ytHeaders = DownloadHeaders.of(
            "User-Agent" to client.ua,
            "Referer" to "https://www.youtube.com/watch?v=$id",
            "Accept" to "*/*", "Accept-Language" to "en-US,en;q=0.9"
        ).withSetCookies(conn.headerFields["Set-Cookie"] ?: emptyList())
        if (code != 200) {
            runCatching { conn.errorStream?.bufferedReader()?.readText() }
            conn.disconnect()
            throw IllegalStateException(when (code) {
                400 -> "YouTube refused the request (HTTP 400) — the app client may be outdated; try again later"
                401, 403 -> "YouTube refused access (HTTP $code) — sign-in/bot check on this network; try another network"
                404, 410 -> "That YouTube video was not found (HTTP $code) — it may be deleted or private"
                429 -> "YouTube is rate-limiting (HTTP 429) — wait a bit and try again"
                in 500..599 -> "YouTube server error (HTTP $code) — try again later"
                else -> "YouTube refused the request (HTTP $code)"
            })
        }
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        conn.disconnect()
        val status = json.optJSONObject("playabilityStatus")
        val statusName = status?.optString("status") ?: ""
        if (statusName.isNotBlank() && statusName != "OK") {
            val reason = status?.optString("reason")?.ifBlank { null }
            throw IllegalStateException(when {
                statusName == "LOGIN_REQUIRED" || reason?.contains("Sign in", true) == true ->
                    "YouTube asked for sign-in / bot check on this network — try again later or on another network"
                reason?.contains("age", true) == true ->
                    "That YouTube video is age-restricted and needs sign-in"
                statusName == "UNPLAYABLE" || statusName == "ERROR" ->
                    reason ?: "That YouTube video is unavailable (private, deleted, or region-locked)"
                else -> reason ?: "YouTube returned no streams ($statusName)"
            })
        }
        val title = json.optJSONObject("videoDetails")?.optString("title")?.ifBlank { null } ?: "YouTube video"
        val sd = json.optJSONObject("streamingData")
            ?: throw IllegalStateException("YouTube returned no streams (login/age/DRM protected?)")
        val opts = parseYouTubeOptions(sd, ytHeaders)
        if (opts.isEmpty()) throw IllegalStateException(
            "No downloadable streams found — that video may be protected")
        return ExtractResult(title, opts)
    }

    /**
     * V1.5.39 stream pairing. Current clients return adaptive-only
     * formats (video-only + audio-only, no muxed `formats`), so a
     * version bump alone would leave only "Audio only". Pair each
     * AVC (mp4) video height with the best M4A audio as a companion
     * stream for on-device muxing; muxed formats win their label;
     * unpaired video is offered only honestly labelled no-sound.
     */
    internal fun parseYouTubeOptions(sd: JSONObject, headers: DownloadHeaders): List<ExtractOption> {
        val byLabel = LinkedHashMap<String, ExtractOption>()
        val muxed = sd.optJSONArray("formats")
        if (muxed != null) for (i in 0 until muxed.length()) {
            val f = muxed.getJSONObject(i); val u = unescape(f.optString("url")); if (u.isBlank()) continue
            val mime = f.optString("mimeType"); val ext = DownloadNaming.extFromMime(mime) ?: "mp4"
            val h = f.optInt("height")
            val label = "Normal \u2022 ${f.optString("qualityLabel").ifBlank { h.toString() + "p" }}"
            byLabel.putIfAbsent(label, ExtractOption(label, u, ext, headers = headers, height = h))
        }
        val adaptive = sd.optJSONArray("adaptiveFormats")
        var bestAudio: ExtractOption? = null; var bestAudioBitrate = -1
        var bestAudioIsM4a = false
        val avcByHeight = LinkedHashMap<Int, Pair<String, Int>>() // height -> url to bitrate
        val anyVideoByHeight = LinkedHashMap<Int, Pair<String, Int>>()
        if (adaptive != null) for (i in 0 until adaptive.length()) {
            val f = adaptive.getJSONObject(i); val u = unescape(f.optString("url")); if (u.isBlank()) continue
            val mime = f.optString("mimeType")
            when {
                mime.startsWith("audio") -> {
                    val isM4a = mime.contains("mp4") || mime.contains("mp4a")
                    val br = f.optInt("bitrate")
                    if ((isM4a && !bestAudioIsM4a) || (isM4a == bestAudioIsM4a && br > bestAudioBitrate)) {
                        bestAudioBitrate = br; bestAudioIsM4a = isM4a
                        bestAudio = ExtractOption("Audio only", u,
                            DownloadNaming.extFromMime(mime) ?: "m4a", true, headers)
                    }
                }
                mime.startsWith("video") -> {
                    val h = f.optInt("height"); if (h <= 0) continue
                    val br = f.optInt("bitrate")
                    val map = if (mime.contains("mp4") && mime.contains("avc")) avcByHeight else anyVideoByHeight
                    val cur = map[h]
                    if (cur == null || br > cur.second) map[h] = u to br
                }
            }
        }
        val audio = bestAudio
        for ((h, pair) in avcByHeight) {
            val label = "Normal \u2022 ${h}p"
            if (audio != null && bestAudioIsM4a) {
                byLabel.putIfAbsent(label, ExtractOption(label, pair.first, "mp4",
                    headers = headers, companionUrl = audio.url, height = h))
            } else {
                val noSound = "Video only (no sound) \u2022 ${h}p"
                byLabel.putIfAbsent(noSound, ExtractOption(noSound, pair.first, "mp4",
                    headers = headers, height = h))
            }
        }
        if (byLabel.isEmpty()) for ((h, pair) in anyVideoByHeight) {
            val noSound = "Video only (no sound) \u2022 ${h}p"
            byLabel.putIfAbsent(noSound, ExtractOption(noSound, pair.first, "webm",
                headers = headers, height = h))
        }
        val videos = byLabel.values.sortedByDescending { it.height }.take(6)
        return videos + listOfNotNull(audio)
    }

    /**
     * V1.5.29 robust page fetch. Phone video: first TikTok link
     * died "Page refused access (HTTP 400)", second extracted then
     * the CDN 403'd the bare download. Fixes: several fetch
     * variants (mobile UA, desktop UA, mobile UA + site Referer),
     * cookies collected across every redirect hop (short links
     * vm./vt.tiktok.com, fb.watch) and sent on the next hop, and
     * the winning variant's UA + final-page Referer + cookie jar
     * attached to every stream option for the download to carry.
     * A variant that answers 400/403/429/5xx — or 200 with no
     * streams — falls through to the next; the last honest error
     * is reported, never a bare code with no context.
     */
    private fun generic(url: String): ExtractResult {
        val host = runCatching { URL(url).host.lowercase() }.getOrDefault("")
        val siteReferer = when {
            host.contains("tiktok") -> "https://www.tiktok.com/"
            host.contains("facebook") || host.contains("fb.watch") -> "https://www.facebook.com/"
            host.contains("instagram") -> "https://www.instagram.com/"
            host.contains("twitter") || host == "x.com" || host.endsWith(".x.com") -> "https://x.com/"
            else -> null
        }
        val variants = listOf(
            DownloadHeaders.of(
                "User-Agent" to DownloadHeaders.MOBILE_UA,
                "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "Accept-Language" to "en-US,en;q=0.9", "Referer" to siteReferer),
            DownloadHeaders.of(
                "User-Agent" to DownloadHeaders.DESKTOP_UA,
                "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "Accept-Language" to "en-US,en;q=0.9", "Referer" to siteReferer),
            DownloadHeaders.of(
                "User-Agent" to DownloadHeaders.MOBILE_UA,
                "Accept" to "*/*", "Accept-Language" to "en-US,en;q=0.9")
        ).distinct()
        var lastError: String? = null
        for (variant in variants) {
            try {
                val page = fetchPage(url, variant)
                val result = parsePage(page.html, page.headers)
                if (result != null) return result
                lastError = "No video found on that page — it may need login, be private, or use DRM streaming"
            } catch (e: IllegalStateException) {
                lastError = e.message
            } catch (e: Exception) {
                lastError = "Could not reach that page (${e.javaClass.simpleName}) — check your connection and try again"
            }
        }
        throw IllegalStateException(lastError ?: "Could not extract that page link")
    }

    private class FetchedPage(val html: String, val headers: DownloadHeaders)

    /** Follow redirects manually, carrying cookies hop to hop. */
    private fun fetchPage(startUrl: String, variant: DownloadHeaders): FetchedPage {
        var current = startUrl
        var jar = variant
        repeat(10) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 20000; instanceFollowRedirects = false
                jar.applyTo(this)
            }
            val code = conn.responseCode
            jar = jar.withSetCookies(conn.headerFields["Set-Cookie"] ?: emptyList())
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location"); conn.disconnect()
                if (loc.isNullOrBlank())
                    throw IllegalStateException("Page redirect failed (HTTP $code) — try opening the link in a browser, then share it again")
                current = URL(URL(current), loc).toString()
                return@repeat
            }
            if (code != 200) {
                conn.disconnect()
                throw IllegalStateException(when (code) {
                    400 -> "Page refused the request (HTTP 400) — the link may be shortened/expired; open it in TikTok/browser, copy the full link and paste again"
                    401, 403 -> "Page refused access (HTTP $code) — login/private post, or the site is blocking this network"
                    404, 410 -> "Page not found (HTTP $code) — the post may have been deleted"
                    429 -> "Site is rate-limiting (HTTP 429) — wait a bit and try again"
                    in 500..599 -> "Site error (HTTP $code) — try again later"
                    else -> "Page refused access (HTTP $code) — login/private post?"
                })
            }
            val html = conn.inputStream.bufferedReader().use { it.readText().take(4_000_000) }
            conn.disconnect()
            // Stream headers: same UA + cookies that fetched the
            // page, Referer = final page URL, Accept for media.
            val streamHeaders = jar
                .with("Referer", current)
                .with("Accept", "*/*")
            return FetchedPage(html, streamHeaders)
        }
        throw IllegalStateException("Too many redirects opening that page link")
    }

    private fun parsePage(html: String, headers: DownloadHeaders): ExtractResult? {
        val title = meta(html, "og:title") ?: meta(html, "twitter:title")
            ?: Regex("""<title[^>]*>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)?.trim()
            ?: "Download"
        // V1.5.30 explicit options (Hizvoice): the picker says
        // exactly what each pill is - "No watermark" (clean
        // stream: TikTok playAddr / play_url), "Normal" (the
        // ordinary stream; downloadAddr labelled as carrying
        // the watermark), "Audio only". No vague "Video option".
        val found = LinkedHashMap<String, String>()
        fun add(url: String?, label: String) {
            val u = url?.trim() ?: return
            if (u.startsWith("http") && !u.contains(".m3u8") && u !in found) found[u] = label
        }
        listOf("playAddr" to "No watermark", "play_url" to "No watermark",
            "browser_native_hd_url" to "Normal \u2022 HD", "video_url" to "Normal",
            "contentUrl" to "Normal", "browser_native_sd_url" to "Normal \u2022 SD",
            "downloadAddr" to "Normal (with watermark)").forEach { (field, label) ->
            Regex("\"$field\"\\s*:\\s*\"([^\"]+)\"")
                .findAll(html).forEach { add(unescape(it.groupValues[1]), label) }
        }
        listOf("og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream")
            .forEach { prop -> add(meta(html, prop), "Normal") }
        listOf(html, unescape(html)).forEach { page ->
            Regex("""https?:\\?/\\?/[^"'\\ ]+\.(?:mp4|m3u8)(?:\?[^"'\\ ]*)?""").findAll(page).take(20)
                .forEach { add(unescape(it.value), "Normal") }
        }
        val seen = mutableMapOf<String, Int>()
        val opts = found.entries.take(6).map { (u, label) ->
            val n = (seen[label] ?: 0) + 1; seen[label] = n
            ExtractOption(if (n == 1) label else "$label $n", u, "mp4", headers = headers)
        }.toMutableList()
        meta(html, "og:audio")?.trim()?.takeIf { it.startsWith("http") }?.let { u ->
            val ext = u.substringBefore('?').substringAfterLast('.', "")
                .lowercase().takeIf { it in setOf("mp3", "m4a", "ogg", "opus", "flac", "wav") } ?: "mp3"
            opts += ExtractOption("Audio only", u, ext, true, headers)
        }
        if (opts.isEmpty()) return null
        return ExtractResult(unescape(title), opts)
    }
    private fun meta(html: String, prop: String): String? {
        val patterns = listOf(
            Regex("""<meta[^>]+(?:property|name)=["']${Regex.escape(prop)}["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(prop)}["']""", RegexOption.IGNORE_CASE))
        return patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }?.let { unescape(it) }
    }
    /** Decode JSON/HTML escapes. TikTok embeds https:\u002F\u002Fhost
     *  (sometimes \\u002F); without decoding, host parses as "u002f"
     *  and download fails DNS (phone bug V1.5.27, same as Grab V1). */
    fun unescape(s: String): String {
        var out = s
        repeat(2) {
            out = Regex("""\\+u([0-9a-fA-F]{4})""").replace(out) {
                it.groupValues[1].toInt(16).toChar().toString()
            }
        }
        return out.replace("\\/", "/").replace("\\\"", "\"")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("""&#(\d+);""")) { it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: it.value }
            .replace(Regex("""&#x([0-9a-fA-F]+);""")) { it.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: it.value }
    }
}

/** Filename + extension logic: MIME, magic bytes, sanitized title. */
object DownloadNaming {
    fun sanitizeTitle(title: String): String =
        title.replace(Regex("""[/\\:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("""\s+"""), " ").trim().take(80).ifBlank { "download" }
    fun fileName(title: String, ext: String): String = sanitizeTitle(title) + "." + ext.lowercase().trim('.')
    fun extFromMime(mime: String?): String? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase() ?: return null
        return mapOf("video/mp4" to "mp4", "video/webm" to "webm", "video/x-matroska" to "mkv",
            "video/quicktime" to "mov", "video/x-msvideo" to "avi", "audio/mpeg" to "mp3",
            "audio/mp4" to "m4a", "audio/webm" to "webm", "audio/ogg" to "ogg", "audio/flac" to "flac",
            "audio/wav" to "wav", "audio/x-wav" to "wav", "image/jpeg" to "jpg", "image/png" to "png",
            "image/gif" to "gif", "image/webp" to "webp", "application/pdf" to "pdf",
            "application/zip" to "zip", "application/vnd.android.package-archive" to "apk",
            "application/x-7z-compressed" to "7z", "application/x-rar-compressed" to "rar")[m]
    }
    /** Magic-byte sniff of the first bytes; null if unknown. */
    fun extFromMagic(b: ByteArray): String? {
        fun at(off: Int, s: String) = b.size >= off + s.length && String(b, off, s.length, Charsets.US_ASCII) == s
        fun hex(vararg v: Int) = b.size >= v.size && v.indices.all { (b[it].toInt() and 0xFF) == v[it] }
        return when {
            at(4, "ftyp") -> if (at(8, "M4A") || at(8, "M4B")) "m4a" else "mp4"
            hex(0x1A, 0x45, 0xDF, 0xA3) -> "webm"
            at(0, "ID3") || hex(0xFF, 0xFB) || hex(0xFF, 0xF3) -> "mp3"
            at(0, "OggS") -> "ogg"; at(0, "fLaC") -> "flac"
            at(0, "RIFF") && at(8, "WAVE") -> "wav"; at(0, "RIFF") && at(8, "AVI ") -> "avi"
            at(0, "RIFF") && at(8, "WEBP") -> "webp"
            hex(0xFF, 0xD8, 0xFF) -> "jpg"; hex(0x89, 0x50, 0x4E, 0x47) -> "png"
            at(0, "GIF8") -> "gif"; at(0, "%PDF") -> "pdf"
            hex(0x50, 0x4B, 0x03, 0x04) -> "zip"
            hex(0x37, 0x7A, 0xBC, 0xAF) -> "7z"; at(0, "Rar!") -> "rar"
            else -> null
        }
    }
    /** Add/replace extension when name has none or a generic one. */
    fun ensureExtension(name: String, ext: String?): String {
        if (ext.isNullOrBlank()) return name
        val dot = name.lastIndexOf('.')
        val cur = if (dot > 0) name.substring(dot + 1).lowercase() else ""
        if (cur == ext.lowercase()) return name
        if (cur.isEmpty() || cur in setOf("bin", "download", "tmp", "part")) {
            val base = if (dot > 0) name.substring(0, dot) else name
            return "$base.${ext.lowercase()}"
        }
        return name // real extension already, trust it
    }
}
