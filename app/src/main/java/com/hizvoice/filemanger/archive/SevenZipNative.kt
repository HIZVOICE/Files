package com.hizvoice.filemanger.archive

import java.io.File

/**
 * Real 7-Zip engine: official ip7z/7zip Alone2 `7zz` built arm64
 * in CI (scripts/build-7zz.sh, pinned tag), shipped as lib7zz.so
 * (exec from nativeLibraryDir, same trick as libadb.so) plus
 * lib7zcon.so SFX module. Licence: GNU LGPL v2.1+ with unRAR
 * restriction — credit in Settings About + release notes.
 * Gives header/filename encryption, solid blocks, ISO/WIM/CAB/DMG
 * read/extract, SFX creation — everything commons-compress lacks.
 */
object SevenZipNative {
    @Volatile var nativeDir: String? = null

    fun binary(): File? = nativeDir?.let { File(it, "lib7zz.so") }
        ?.takeIf { it.exists() }
    fun sfxModule(): File? = nativeDir?.let { File(it, "lib7zcon.so") }
        ?.takeIf { it.exists() }
    fun available(): Boolean = binary() != null

    data class RunResult(val exitCode: Int, val output: String)

    fun run(
        args: List<String>,
        isCancelled: () -> Boolean = { false },
        onLine: (String) -> Unit = {}
    ): RunResult {
        val bin = binary() ?: throw IllegalStateException("7zz engine not bundled")
        val proc = ProcessBuilder(listOf(bin.absolutePath) + args)
            .redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread {
            proc.inputStream.bufferedReader().forEachLine { line ->
                synchronized(out) { out.append(line).append('\n') }
                onLine(line)
            }
        }.apply { isDaemon = true; start() }
        while (proc.isAlive) {
            if (isCancelled()) { proc.destroyForcibly(); break }
            Thread.sleep(100)
        }
        val code = proc.waitFor()
        reader.join(2000)
        return RunResult(code, synchronized(out) { out.toString() })
    }

    private fun pwArg(password: CharArray?): List<String> =
        password?.takeIf { it.isNotEmpty() }
            ?.let { listOf("-p" + String(it)) } ?: emptyList()

    /** Parse `7zz l -slt` technical listing. */
    fun parseList(output: String): List<ArchiveEntryInfo> {
        val entries = mutableListOf<ArchiveEntryInfo>()
        var path: String? = null; var size = 0L; var folder = false
        var modified = 0L; var inEntries = false
        fun flush() {
            val p = path ?: return
            entries += ArchiveEntryInfo(p.replace('\\', '/'), folder,
                if (folder) 0L else size, modified)
            path = null; size = 0; folder = false; modified = 0
        }
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line == "----------") { inEntries = true; continue }
            if (!inEntries) continue
            when {
                line.startsWith("Path = ") -> { flush(); path = line.removePrefix("Path = ") }
                line.startsWith("Size = ") -> size = line.removePrefix("Size = ").toLongOrNull() ?: 0
                line.startsWith("Folder = ") -> folder = line.endsWith("+")
                line.startsWith("Attributes = ") ->
                    if (line.contains('D')) folder = true
                line.startsWith("Modified = ") -> modified = runCatching {
                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .parse(line.removePrefix("Modified = ").take(19))?.time ?: 0L
                }.getOrDefault(0L)
            }
        }
        flush()
        return entries.filter { it.path.isNotBlank() }
    }

    fun list(file: File, password: CharArray? = null): List<ArchiveEntryInfo> {
        val r = run(listOf("l", "-slt", "-y") + pwArg(password) + file.absolutePath)
        if (r.exitCode != 0) throw IllegalStateException(
            "7zz list failed (${r.exitCode}): " +
                r.output.lineSequence().lastOrNull { it.isNotBlank() })
        return parseList(r.output)
    }

    fun extract(
        file: File, destDir: File, password: CharArray? = null,
        selected: Set<String>? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): ExtractResult {
        destDir.mkdirs()
        val before = destDir.walkTopDown().filter { it.isFile }
            .sumOf { it.length() }
        val args = mutableListOf("x", "-y", "-aoa", "-o" + destDir.absolutePath)
        args += pwArg(password)
        args += file.absolutePath
        selected?.forEach { args += it.trimEnd('/') }
        val r = run(args, isCancelled) { line ->
            val pct = Regex("""(\d+)%""").find(line)?.groupValues?.get(1)?.toLongOrNull()
            if (pct != null) onProgress(file.name, pct, 100)
        }
        if (isCancelled()) return ExtractResult(0, 0, 0, true)
        if (r.exitCode != 0) throw IllegalStateException(
            "7zz extract failed (${r.exitCode}): " +
                r.output.lineSequence().lastOrNull { it.isNotBlank() })
        val files = destDir.walkTopDown().filter { it.isFile }.toList()
        val bytes = files.sumOf { it.length() } - before
        return ExtractResult(files.size, bytes.coerceAtLeast(0), 0, false)
    }

    fun test(file: File, password: CharArray? = null,
             isCancelled: () -> Boolean = { false }): Pair<Int, Long> {
        val entries = runCatching { list(file, password) }.getOrDefault(emptyList())
        val r = run(listOf("t", "-y") + pwArg(password) + file.absolutePath, isCancelled)
        if (r.exitCode != 0) throw IllegalStateException(
            "7zz test failed (${r.exitCode}): " +
                r.output.lineSequence().lastOrNull { it.isNotBlank() })
        return entries.count { !it.isDirectory } to entries.sumOf { it.size }
    }
}
