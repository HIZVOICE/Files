package com.hizvoice.filemanger.root

import com.hizvoice.filemanger.data.FileEntry
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale

/** Result of one root-shell command: exit code + combined output. */
data class RootResult(val exitCode: Int, val output: String) {
    val ok: Boolean get() = exitCode == 0
}

/** Mode/owner facts for Properties on root paths. */
data class RootStatInfo(val mode: String, val owner: String, val group: String)

/**
 * Root shell (V1.0.3) — a small persistent `su` process, no extra
 * dependency. Root is OFF by default (Settings toggle) and nothing
 * here runs unless the user enabled root mode and the `su` grant
 * check passed (FinaSU/Magisk prompt). Commands are single-quoted
 * via [quote] so paths with spaces or quotes cannot break out.
 *
 * Protocol: each exec writes the script, then an
 * `echo __FILES_DONE__$?` line; output is read until that marker
 * line arrives, which also carries the exit code. Reads poll with a
 * deadline so a hung prompt can never wedge the app — on timeout
 * the shell is destroyed and the next exec starts a fresh one.
 */
object RootShell {

    private val lock = Any()
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    @Volatile
    private var verified: Boolean = false

    /** True once a `su` check returned uid=0 in this process. */
    fun isVerified(): Boolean = verified

    /** Single-quote a path for safe use inside a shell command. */
    fun quote(path: String): String = "'" + path.replace("'", "'\\''") + "'"

    private fun destroyLocked() {
        try { writer?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { process?.destroy() } catch (_: Exception) {}
        process = null
        writer = null
        reader = null
    }

    /** Drops the shell and the verified flag (root toggled off). */
    fun reset() {
        synchronized(lock) { destroyLocked() }
        verified = false
    }

    private fun ensureProcessLocked(): Boolean {
        val current = process
        if (current != null && current.isAlive && writer != null && reader != null) return true
        destroyLocked()
        return try {
            val started = ProcessBuilder("su")
                .redirectErrorStream(true)
                .start()
            process = started
            writer = BufferedWriter(OutputStreamWriter(started.outputStream))
            reader = BufferedReader(InputStreamReader(started.inputStream))
            true
        } catch (_: Exception) {
            // No su binary (unrooted phone) or exec refused.
            destroyLocked()
            false
        }
    }

    /**
     * Runs [script] in the root shell. Never call on the main
     * thread. [timeoutMs] bounds the wait (the first call may sit
     * on the root manager's grant prompt).
     */
    fun exec(script: String, timeoutMs: Long = 15_000): RootResult = synchronized(lock) {
        if (!ensureProcessLocked()) return RootResult(-2, "su unavailable")
        val w = writer!!
        val r = reader!!
        try {
            w.write(script)
            w.write("\necho __FILES_DONE__\$?\n")
            w.flush()
        } catch (_: Exception) {
            destroyLocked()
            return RootResult(-2, "su write failed")
        }
        val output = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (System.currentTimeMillis() < deadline) {
                if (r.ready()) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("__FILES_DONE__")) {
                        val code = line.removePrefix("__FILES_DONE__").trim().toIntOrNull() ?: -1
                        return RootResult(code, output.toString())
                    }
                    output.append(line).append('\n')
                } else {
                    val p = process
                    if (p == null || !p.isAlive) break
                    Thread.sleep(10)
                }
            }
        } catch (_: Exception) {
            destroyLocked()
            return RootResult(-2, "su read failed")
        }
        // Timed out or the shell died mid-command: drop it so the
        // next exec starts clean instead of reading stale output.
        destroyLocked()
        RootResult(-1, "su timed out")
    }

    /**
     * Root grant check: runs `id` and requires uid=0. The first
     * call triggers the root manager's prompt (FinaSU), hence the
     * generous timeout.
     */
    fun checkRoot(): Boolean {
        val result = exec("id", timeoutMs = 30_000)
        verified = result.ok && result.output.contains("uid=0")
        return verified
    }

    /**
     * Lists [dirPath] with root. One shell loop emits
     * type/size/mtime/name per line (tab-separated, name last so
     * spaces survive). Returns null when the directory cannot be
     * entered. Hidden filtering is the caller's job.
     */
    fun listDir(dirPath: String): List<FileEntry>? {
        val script = """
            if cd -- ${quote(dirPath)} 2>/dev/null; then
            for n in * .[!.]* ..?*; do
            [ -e "${'$'}n" ] || [ -L "${'$'}n" ] || continue
            if [ -d "${'$'}n" ]; then t=d; elif [ -f "${'$'}n" ]; then t=f; elif [ -L "${'$'}n" ]; then t=l; else t=o; fi
            s=${'$'}(stat -c %s -- "${'$'}n" 2>/dev/null); [ -n "${'$'}s" ] || s=0
            m=${'$'}(stat -c %Y -- "${'$'}n" 2>/dev/null); [ -n "${'$'}m" ] || m=0
            printf '%s\t%s\t%s\t%s\n' "${'$'}t" "${'$'}s" "${'$'}m" "${'$'}n"
            done
            else
            echo __FILES_NODIR__
            fi
        """.trimIndent()
        val result = exec(script, timeoutMs = 20_000)
        if (!result.ok || result.output.contains("__FILES_NODIR__")) return null
        val entries = mutableListOf<FileEntry>()
        result.output.lineSequence().forEach { line ->
            val parts = line.split('\t', limit = 4)
            if (parts.size < 4) return@forEach
            val name = parts[3]
            if (name.isEmpty()) return@forEach
            val isDir = parts[0] == "d"
            entries += FileEntry(
                file = File(dirPath, name),
                name = name,
                isDirectory = isDir,
                sizeBytes = if (isDir) 0L else (parts[1].toLongOrNull() ?: 0L),
                lastModified = (parts[2].toLongOrNull() ?: 0L) * 1000L,
                extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            )
        }
        return entries
    }

    /** "d" directory, "f" exists (non-dir), "n" missing. */
    fun probe(path: String): String {
        val result = exec(
            "if [ -d ${quote(path)} ]; then echo d; elif [ -e ${quote(path)} ] || [ -L ${quote(path)} ]; then echo f; else echo n; fi"
        )
        return result.output.trim().lines().lastOrNull()?.trim() ?: "n"
    }

    fun exists(path: String): Boolean = probe(path) != "n"

    fun isDirectory(path: String): Boolean = probe(path) == "d"

    /** Total bytes under [path] (du for dirs, stat for files). */
    fun totalSize(path: String): Long {
        val result = exec(
            "if [ -d ${quote(path)} ]; then du -sk -- ${quote(path)} 2>/dev/null | cut -f1; else stat -c %s -- ${quote(path)} 2>/dev/null; fi",
            timeoutMs = 30_000
        )
        val value = result.output.trim().lines().lastOrNull()?.trim()?.toLongOrNull() ?: return 0L
        return if (isDirectory(path)) value * 1024L else value
    }

    /** Mode/owner/group for Properties, or null when stat fails. */
    fun statInfo(path: String): RootStatInfo? {
        val result = exec("stat -c '%a %U %G' -- ${quote(path)} 2>/dev/null")
        val tokens = result.output.trim().lines().lastOrNull()?.trim()?.split(Regex("\\s+"))
            ?: return null
        if (tokens.size < 3) return null
        return RootStatInfo(tokens[0], tokens[1], tokens[2])
    }

    fun mkdirs(path: String): Boolean = exec("mkdir -p -- ${quote(path)}").ok

    /**
     * Makes a root-written copy readable by the app and other apps:
     * 644 for files, 755 for dirs (recursive), plus a best-effort
     * chown to media_rw (harmless when the FUSE layer refuses).
     */
    fun fixPerms(path: String, isDir: Boolean): Boolean {
        val script = if (isDir) {
            "chown -R media_rw:media_rw ${quote(path)} 2>/dev/null; " +
                "find ${quote(path)} -type d -exec chmod 755 {} + 2>/dev/null; " +
                "find ${quote(path)} -type f -exec chmod 644 {} + 2>/dev/null; " +
                "chmod 755 ${quote(path)}"
        } else {
            "chown media_rw:media_rw ${quote(path)} 2>/dev/null; chmod 644 ${quote(path)}"
        }
        return exec(script, timeoutMs = 30_000).ok
    }

    /** Copies one file with root; [fixDestPerms] for user-storage destinations. */
    fun copyFile(src: String, dest: String, fixDestPerms: Boolean): Boolean {
        val result = exec("cp -p -- ${quote(src)} ${quote(dest)}", timeoutMs = 60_000)
        if (!result.ok) return false
        if (fixDestPerms) fixPerms(dest, isDir = false)
        return true
    }

    /** Moves (renames) with root; toybox mv handles cross-filesystem copies. */
    fun move(src: String, dest: String, fixDestPerms: Boolean): Boolean {
        val result = exec("mv -- ${quote(src)} ${quote(dest)}", timeoutMs = 60_000)
        if (!result.ok) return false
        if (fixDestPerms) fixPerms(dest, isDir = isDirectory(dest))
        return true
    }

    /** Permanent recursive delete. Refuses "/" and empty paths. */
    fun remove(path: String): Boolean {
        if (path.isBlank() || path == "/") return false
        return exec("rm -rf -- ${quote(path)}", timeoutMs = 60_000).ok
    }
}
