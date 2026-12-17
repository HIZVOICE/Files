package com.hizvoice.filemanger.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * V1.5.13 in-app update checker (Hizvoice: Files went public, so
 * updates come from GitHub Releases — no account, no token, no
 * analytics). Manual only: one check per tap on Settings → About →
 * "Check for updates", never a background retry loop. The latest
 * public release is read unauthenticated from the GitHub API; the
 * APK asset downloads in-app with progress and installs through the
 * normal Android tap-to-install flow (no silent install).
 */
object UpdateChecker {

    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/HIZVOICE/Files/releases/latest"

    data class ReleaseInfo(
        val tag: String,
        val version: String,
        val name: String,
        val notes: String,
        val apkName: String,
        val apkUrl: String,
        val apkSize: Long,
        val htmlUrl: String
    )

    sealed interface Result {
        data class UpToDate(val latestVersion: String) : Result
        data class Available(val info: ReleaseInfo) : Result
        data class Error(val message: String) : Result
    }

    /** Numeric dotted-version compare: "1.5.13" > "1.5.9", "v1.6" > "1.5.13". */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> =
            v.trim().removePrefix("v").removePrefix("V")
                .split(".")
                .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    fun installedVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
    } catch (_: Throwable) {
        "0"
    }

    suspend fun check(context: Context): Result = withContext(Dispatchers.IO) {
        val current = installedVersion(context)
        try {
            val connection = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Files/$current (Android)")
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                return@withContext Result.Error(
                    when (code) {
                        HttpURLConnection.HTTP_NOT_FOUND ->
                            "No public release found yet."
                        HttpURLConnection.HTTP_FORBIDDEN, 429 ->
                            "GitHub rate limit reached — try again later."
                        else -> "Update check failed (HTTP $code)."
                    }
                )
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            val version = tag.removePrefix("v").removePrefix("V")
            if (version.isBlank()) {
                return@withContext Result.Error("Latest release has no version tag.")
            }
            if (compareVersions(version, current) <= 0) {
                return@withContext Result.UpToDate(version)
            }
            val assets = json.optJSONArray("assets")
            var apkName = ""
            var apkUrl = ""
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (!name.lowercase().endsWith(".apk")) continue
                    // Prefer the predictable Files-V<version>.apk asset.
                    if (apkUrl.isBlank() || name.startsWith("Files-V")) {
                        apkName = name
                        apkUrl = asset.optString("browser_download_url")
                        apkSize = asset.optLong("size", 0L)
                    }
                    if (name.startsWith("Files-V")) break
                }
            }
            if (apkUrl.isBlank()) {
                return@withContext Result.Error(
                    "Files $version is out, but its release has no APK to download."
                )
            }
            Result.Available(
                ReleaseInfo(
                    tag = tag,
                    version = version,
                    name = json.optString("name").ifBlank { "Files $version" },
                    notes = json.optString("body").trim(),
                    apkName = apkName,
                    apkUrl = apkUrl,
                    apkSize = apkSize,
                    htmlUrl = json.optString("html_url")
                )
            )
        } catch (_: IOException) {
            Result.Error("No connection — check your data/Wi-Fi and try again.")
        } catch (_: Throwable) {
            Result.Error("Update check failed — try again later.")
        }
    }

    /**
     * Downloads the release APK into cache/updates with progress
     * (downloaded bytes, total bytes or -1). Verifies the size when
     * GitHub provided one; a partial file is deleted on failure.
     */
    suspend fun download(
        context: Context,
        info: ReleaseInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, info.apkName.ifBlank { "Files-V${info.version}.apk" })
        val partial = File(dir, target.name + ".part")
        try {
            val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Files/${installedVersion(context)} (Android)")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                val code = connection.responseCode
                connection.disconnect()
                throw IOException("Download failed (HTTP $code).")
            }
            val total = when {
                info.apkSize > 0 -> info.apkSize
                connection.contentLengthLong > 0 -> connection.contentLengthLong
                else -> -1L
            }
            var downloaded = 0L
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            connection.disconnect()
            if (info.apkSize > 0 && partial.length() != info.apkSize) {
                throw IOException(
                    "Download incomplete (${partial.length()} of ${info.apkSize} bytes)."
                )
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            target
        } catch (e: Throwable) {
            partial.delete()
            throw if (e is IOException) e else IOException("Download failed — try again.")
        }
    }
}
