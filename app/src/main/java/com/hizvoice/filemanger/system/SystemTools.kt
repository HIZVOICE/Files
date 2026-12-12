package com.hizvoice.filemanger.system

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.graphics.drawable.Drawable
import com.hizvoice.filemanger.root.RootShell
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/**
 * V1.1.0 System stage backend: APK viewer data, app manager,
 * SQLite viewer, storage analyzer, symlink tools. Platform APIs
 * only (PackageManager / SQLiteDatabase / java.nio) — no new
 * dependency, no reflection, so R8 needs no extra keeps.
 */

// ---- APK viewer -----------------------------------------------------

data class ApkDetails(
    val file: File,
    val isBundle: Boolean,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val activities: List<String>,
    val services: List<String>,
    val receivers: List<String>,
    val providers: List<String>,
    val certSha256: List<String>,
    val splitNames: List<String>,
    val icon: Drawable?,
    val error: String? = null
)

/** "AB:CD:…" fingerprint text from raw cert bytes. Pure, tested. */
fun certFingerprint(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(":") { "%02X".format(it) }

/** APK entry names inside an XAPK/APKS bundle. Pure zip read, tested. */
fun bundleSplitNames(bundle: File): List<String> = try {
    ZipFile(bundle).use { zip ->
        zip.entries().toList()
            .filter { it.name.lowercase(Locale.ROOT).endsWith(".apk") }
            .map { it.name.substringAfterLast('/') }
            .sorted()
    }
} catch (_: Exception) {
    emptyList()
}

private fun detailsFromPackageInfo(
    context: Context,
    file: File,
    isBundle: Boolean,
    info: PackageInfo?,
    splits: List<String>
): ApkDetails {
    if (info == null) {
        return ApkDetails(
            file, isBundle, file.name, "—", "—", 0, 0, 0,
            emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), splits, null,
            error = "Could not parse this package. It may be corrupt or not an APK."
        )
    }
    val appInfo = info.applicationInfo
    val pm = context.packageManager
    val certs = try {
        info.signingInfo?.apkContentsSigners?.map { certFingerprint(it.toByteArray()) }
            ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }
    return ApkDetails(
        file = file,
        isBundle = isBundle,
        appName = appInfo?.loadLabel(pm)?.toString() ?: file.name,
        packageName = info.packageName ?: "—",
        versionName = info.versionName ?: "—",
        versionCode = info.longVersionCode,
        minSdk = appInfo?.minSdkVersion ?: 0,
        targetSdk = appInfo?.targetSdkVersion ?: 0,
        permissions = info.requestedPermissions?.toList()?.sorted() ?: emptyList(),
        activities = info.activities?.map { it.name }?.sorted() ?: emptyList(),
        services = info.services?.map { it.name }?.sorted() ?: emptyList(),
        receivers = info.receivers?.map { it.name }?.sorted() ?: emptyList(),
        providers = info.providers?.map { it.name }?.sorted() ?: emptyList(),
        certSha256 = certs,
        splitNames = splits,
        icon = try { appInfo?.loadIcon(pm) } catch (_: Exception) { null }
    )
}

@Suppress("DEPRECATION")
fun loadApkDetails(context: Context, file: File): ApkDetails {
    val ext = file.extension.lowercase(Locale.ROOT)
    val flags = PackageManager.GET_PERMISSIONS or
        PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_PROVIDERS or
        PackageManager.GET_SIGNING_CERTIFICATES
    if (ext == "apk") {
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
        // Archive ApplicationInfo needs source paths for label/icon.
        info?.applicationInfo?.let {
            it.sourceDir = file.absolutePath
            it.publicSourceDir = file.absolutePath
        }
        return detailsFromPackageInfo(context, file, false, info, emptyList())
    }
    // Bundle (xapk/apks/apkm): parse base.apk from a cache extract.
    val splits = bundleSplitNames(file)
    val baseName = splits.firstOrNull { it == "base.apk" } ?: splits.firstOrNull()
    if (baseName == null) {
        return detailsFromPackageInfo(context, file, true, null, splits)
    }
    val cache = File(context.cacheDir, "apk-view-${file.name.hashCode()}.apk")
    try {
        ZipFile(file).use { zip ->
            val entry = zip.entries().toList()
                .first { it.name.substringAfterLast('/') == baseName }
            zip.getInputStream(entry).use { input ->
                cache.outputStream().use { input.copyTo(it) }
            }
        }
        val info = context.packageManager.getPackageArchiveInfo(cache.absolutePath, flags)
        info?.applicationInfo?.let {
            it.sourceDir = cache.absolutePath
            it.publicSourceDir = cache.absolutePath
        }
        return detailsFromPackageInfo(context, file, true, info, splits)
    } catch (_: Exception) {
        return detailsFromPackageInfo(context, file, true, null, splits)
    }
}

// ---- App manager ----------------------------------------------------

data class InstalledApp(
    val name: String,
    val packageName: String,
    val versionName: String,
    val isSystem: Boolean,
    val enabled: Boolean,
    val apkBytes: Long,
    val sourceDir: String,
    val splitDirs: List<String>,
    val icon: Drawable?
)

fun loadInstalledApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    @Suppress("DEPRECATION")
    val packages = pm.getInstalledPackages(0)
    return packages.mapNotNull { info ->
        val appInfo = info.applicationInfo ?: return@mapNotNull null
        val splits = appInfo.splitSourceDirs?.toList() ?: emptyList()
        val bytes = (listOfNotNull(appInfo.sourceDir) + splits)
            .sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
        InstalledApp(
            name = appInfo.loadLabel(pm).toString(),
            packageName = info.packageName,
            versionName = info.versionName ?: "—",
            isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            enabled = appInfo.enabled,
            apkBytes = bytes,
            sourceDir = appInfo.sourceDir ?: "",
            splitDirs = splits,
            icon = try { appInfo.loadIcon(pm) } catch (_: Exception) { null }
        )
    }.sortedBy { it.name.lowercase(Locale.ROOT) }
}

/** Package names are interpolated into root commands; validate. Pure. */
fun isSafePackageName(pkg: String): Boolean =
    Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$").matches(pkg)

/** Copies base + splits to [destDir]/<package>/. Returns file count. */
fun backupAppApks(app: InstalledApp, destDir: File): Int {
    val out = File(destDir, app.packageName)
    out.mkdirs()
    var count = 0
    val sources = listOf(app.sourceDir) + app.splitDirs
    for (src in sources) {
        if (src.isBlank()) continue
        val from = File(src)
        if (!from.exists()) continue
        val name = if (src == app.sourceDir) "base.apk" else from.name
        from.inputStream().use { input ->
            File(out, name).outputStream().use { input.copyTo(it) }
        }
        count++
    }
    return count
}

fun rootAppAction(action: String, pkg: String): String {
    if (!isSafePackageName(pkg)) return "Refused: unsafe package name"
    val cmd = when (action) {
        "disable" -> "pm disable $pkg"
        "enable" -> "pm enable $pkg"
        "clear-data" -> "pm clear $pkg"
        "clear-cache" -> "rm -rf /data/data/$pkg/cache/* /data/data/$pkg/code_cache/*"
        else -> return "Unknown action"
    }
    val result = RootShell.exec(cmd, timeoutMs = 30_000)
    return if (result.ok) "Done: $action $pkg"
    else "Failed (${result.exitCode}): ${result.output.trim().take(300)}"
}

// ---- SQLite viewer --------------------------------------------------

/** True for statements that modify the database. Pure, tested. */
fun isWriteQuery(sql: String): Boolean {
    val first = sql.trim().trimStart('(')
        .substringBefore(' ').substringBefore('\n')
        .uppercase(Locale.ROOT)
    return first in setOf(
        "INSERT", "UPDATE", "DELETE", "DROP", "CREATE", "ALTER",
        "REPLACE", "VACUUM", "REINDEX", "TRUNCATE"
    )
}

/**
 * Opens [file] as SQLite. Unreadable/root paths are copied to cache
 * first (root copy when [rootEnabled]); the copy is what gets read,
 * and writes go to the copy unless it is the original file — the UI
 * states which. Returns (database, openedFile, isCopy).
 */
fun openDatabase(
    context: Context,
    file: File,
    rootEnabled: Boolean,
    readOnly: Boolean
): Triple<SQLiteDatabase, File, Boolean> {
    var target = file
    var isCopy = false
    if (!file.canRead()) {
        val copy = File(context.cacheDir, "db-${file.name.hashCode()}-${file.name}")
        if (rootEnabled) {
            val r = RootShell.exec(
                "cp ${RootShell.quote(file.absolutePath)} ${RootShell.quote(copy.absolutePath)}" +
                    " && chmod 644 ${RootShell.quote(copy.absolutePath)}",
                timeoutMs = 30_000
            )
            if (!r.ok) throw IllegalStateException("Root copy failed: ${r.output.trim().take(200)}")
        } else {
            file.inputStream().use { i -> copy.outputStream().use { i.copyTo(it) } }
        }
        target = copy
        isCopy = true
    }
    val flags = if (readOnly) SQLiteDatabase.OPEN_READONLY
    else SQLiteDatabase.OPEN_READWRITE
    return Triple(SQLiteDatabase.openDatabase(target.absolutePath, null, flags), target, isCopy)
}

fun databaseTables(db: SQLiteDatabase): List<String> {
    val names = mutableListOf<String>()
    db.rawQuery(
        "SELECT name FROM sqlite_master WHERE type IN ('table','view')" +
            " AND name NOT LIKE 'sqlite_%' ORDER BY name",
        null
    ).use { c -> while (c.moveToNext()) names.add(c.getString(0)) }
    return names
}

fun tableSchema(db: SQLiteDatabase, table: String): String {
    db.rawQuery(
        "SELECT sql FROM sqlite_master WHERE name = ?",
        arrayOf(table)
    ).use { c -> if (c.moveToFirst()) return c.getString(0) ?: "" }
    return ""
}

data class QueryResult(val columns: List<String>, val rows: List<List<String>>)

fun runSelect(db: SQLiteDatabase, sql: String, limit: Int = 200, offset: Int = 0): QueryResult {
    val paged = if (sql.trim().uppercase(Locale.ROOT).contains(" LIMIT ")) sql
    else "$sql LIMIT $limit OFFSET $offset"
    db.rawQuery(paged, null).use { c ->
        val cols = c.columnNames.toList()
        val rows = mutableListOf<List<String>>()
        while (c.moveToNext()) {
            rows.add(cols.indices.map { i ->
                if (c.isNull(i)) "NULL" else c.getString(i)?.take(500) ?: ""
            })
        }
        return QueryResult(cols, rows)
    }
}

// ---- Storage analyzer -----------------------------------------------

data class SizedItem(val file: File, val bytes: Long, val isDirectory: Boolean)

data class StorageReport(
    val totalBytes: Long,
    val largestFolders: List<SizedItem>,
    val largestFiles: List<SizedItem>,
    val byCategory: List<Pair<String, Long>>
)

fun categoryOf(name: String): String =
    when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp" -> "Images"
        "mp4", "mkv", "avi", "mov", "webm" -> "Videos"
        "mp3", "flac", "ogg", "wav", "m4a", "opus" -> "Audio"
        "zip", "rar", "7z", "tar", "gz", "xz", "bz2", "xapk", "apks" -> "Archives"
        "apk" -> "APKs"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md" -> "Documents"
        else -> "Other"
    }

/** Top-N by size, descending. Pure, tested. */
fun topSized(items: List<SizedItem>, n: Int): List<SizedItem> =
    items.sortedByDescending { it.bytes }.take(n)

fun scanStorage(root: File, showHidden: Boolean = false): StorageReport {
    val folderSizes = mutableMapOf<File, Long>()
    val files = mutableListOf<SizedItem>()
    val categories = mutableMapOf<String, Long>()
    var total = 0L
    var visited = 0
    val cap = 120_000
    fun walk(dir: File, depth: Int) {
        if (visited > cap || depth > 8) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (visited++ > cap) return
            if (!showHidden && child.name.startsWith(".")) continue
            if (child.isDirectory) {
                walk(child, depth + 1)
            } else {
                val len = child.length()
                total += len
                files.add(SizedItem(child, len, false))
                val cat = categoryOf(child.name)
                categories[cat] = (categories[cat] ?: 0L) + len
                var parent = child.parentFile
                var hops = 0
                while (parent != null && hops < 3 &&
                    parent.absolutePath.startsWith(root.absolutePath)
                ) {
                    folderSizes[parent] = (folderSizes[parent] ?: 0L) + len
                    if (parent.absolutePath == root.absolutePath) break
                    parent = parent.parentFile
                    hops++
                }
            }
        }
    }
    walk(root, 0)
    return StorageReport(
        totalBytes = total,
        largestFolders = topSized(
            folderSizes.entries
                .filter { it.key.absolutePath != root.absolutePath }
                .map { SizedItem(it.key, it.value, true) },
            30
        ),
        largestFiles = topSized(files, 30),
        byCategory = categories.entries
            .map { it.key to it.value }
            .sortedByDescending { it.second }
    )
}

// ---- Symlinks --------------------------------------------------------

data class SymlinkInfo(
    val isSymlink: Boolean,
    val target: String?,
    val broken: Boolean
)

/** Pure-ish link inspection (java.nio, no root needed to read). */
fun symlinkInfo(file: File): SymlinkInfo {
    val path = file.toPath()
    val isLink = try {
        Files.isSymbolicLink(path)
    } catch (_: Exception) {
        false
    }
    if (!isLink) return SymlinkInfo(false, null, false)
    val target = try {
        Files.readSymbolicLink(path).toString()
    } catch (_: Exception) {
        null
    }
    return SymlinkInfo(true, target, !file.exists())
}

/** Resolves a possibly-relative link target. Pure, tested. */
fun resolveLinkTarget(link: File, target: String): File {
    val t = File(target)
    return if (t.isAbsolute) t
    else File(link.parentFile ?: File("/"), target)
}

fun createSymlink(target: File, linkPath: File, rootEnabled: Boolean): String {
    if (linkPath.exists() || symlinkInfo(linkPath).isSymlink) {
        return "Already exists: ${linkPath.name}"
    }
    return try {
        Files.createSymbolicLink(linkPath.toPath(), target.toPath())
        "Link created: ${linkPath.name} → ${target.absolutePath}"
    } catch (e: Exception) {
        if (!rootEnabled) {
            "Failed (${e.message}). Enable root mode for protected folders."
        } else {
            val r = RootShell.exec(
                "ln -s ${RootShell.quote(target.absolutePath)}" +
                    " ${RootShell.quote(linkPath.absolutePath)}"
            )
            if (r.ok) "Link created (root): ${linkPath.name} → ${target.absolutePath}"
            else "Failed (${r.exitCode}): ${r.output.trim().take(200)}"
        }
    }
}
