package com.hizvoice.filemanger.root

import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.tools.DevTools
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
data class RootStatInfo(val mode: String, val owner: String, val group: String, val context: String = "")

/** Outcome of the root grant check, with human-readable detail. */
data class RootCheck(val granted: Boolean, val detail: String)

/**
 * Root shell (V1.0.3, manager-agnostic since V1.0.5) — a small
 * persistent `su` process, no extra dependency. Root is OFF by
 * default (Settings toggle) and nothing here runs unless the user
 * enabled root mode and the grant check passed.
 *
 * Manager-agnostic by design (Hizvoice: "work on all root just by
 * checking root permission not manager"): no manager detection, no
 * manager-specific paths or wording — root is present iff a `su`
 * invocation actually executes and reports uid=0. That covers
 * Magisk, KernelSU, SukiSU Nova, FinaSU and APatch alike.
 *
 * Why candidates: KernelSU-family root (incl. SukiSU Nova) serves
 * /system/bin/su through a kernel execve hook rather than a real
 * file, so a bare PATH lookup for "su" can fail ("inaccessible or
 * not found") even for granted apps, while execve of the absolute
 * path works. FinaSU/Magisk install a real su binary. We therefore
 * try absolute paths first, then PATH, and remember what worked.
 * Commands are single-quoted via [quote] so paths with spaces or
 * quotes cannot break out.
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

    // V1.5.0 auto-remount guard: one all-partitions RW attempt
    // per root enable / process session. Claimed before any work
    // starts so concurrent triggers cannot double-fire, and only
    // cleared by reset() (root toggled off) when no attempt is in
    // flight — a failed attempt is never retried in a loop.
    private val autoRemountLock = Any()
    private var autoRemountAttempted: Boolean = false
    private var autoRemountInFlight: Boolean = false

    // The su invocation that actually produced uid=0 on this phone
    // (candidate path + mode), remembered for the persistent shell.
    @Volatile
    private var workingSu: List<String>? = null

    /** su candidates, absolute paths first (see class doc). */
    val SU_CANDIDATES: List<String> =
        listOf("/system/bin/su", "/system/xbin/su", "su")

    /** True when `id` output reports uid 0 (any root manager). */
    fun parseUidZero(output: String): Boolean =
        Regex("uid=0(\\(|\\s|$)").containsMatchIn(output)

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

    /**
     * Drops the shell and the verified flag (root toggled off).
     * Also re-arms the V1.5.0 auto-remount so the next root
     * enable attempts it once again — unless an attempt is still
     * in flight, in which case that attempt stands as the one
     * attempt and its completion keeps the guard claimed.
     */
    fun reset() {
        synchronized(lock) { destroyLocked() }
        verified = false
        synchronized(autoRemountLock) {
            if (!autoRemountInFlight) autoRemountAttempted = false
        }
    }

    private fun startShellLocked(command: List<String>): Boolean {
        destroyLocked()
        return try {
            val started = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            process = started
            writer = BufferedWriter(OutputStreamWriter(started.outputStream))
            reader = BufferedReader(InputStreamReader(started.inputStream))
            true
        } catch (_: Exception) {
            destroyLocked()
            false
        }
    }

    private fun ensureProcessLocked(): Boolean {
        val current = process
        if (current != null && current.isAlive && writer != null && reader != null) return true
        // Prefer the invocation proven by the grant check; otherwise
        // probe candidates (interactive su, then su -c sh — some
        // managers' su only behaves with an explicit command).
        val attempts = mutableListOf<List<String>>()
        workingSu?.let { attempts.add(it) }
        for (candidate in SU_CANDIDATES) {
            attempts.add(listOf(candidate))
            attempts.add(listOf(candidate, "-c", "sh"))
        }
        for (command in attempts.distinct()) {
            if (!startShellLocked(command)) continue
            // Probe: the shell must answer the marker protocol.
            val probe = execLocked("id", timeoutMs = 10_000)
            if (probe.ok && parseUidZero(probe.output)) {
                workingSu = command
                verified = true
                return true
            }
            destroyLocked()
        }
        return false
    }

    /**
     * Runs [script] in the root shell. Never call on the main
     * thread. [timeoutMs] bounds the wait (the first call may sit
     * on the root manager's grant prompt).
     */
    fun exec(script: String, timeoutMs: Long = 15_000): RootResult = synchronized(lock) {
        if (!ensureProcessLocked()) {
            return RootResult(-2, "su unavailable (no candidate produced uid=0)")
        }
        execLocked(script, timeoutMs)
    }

    /** Marker-protocol exec on the already-started shell. Caller holds [lock]. */
    private fun execLocked(script: String, timeoutMs: Long): RootResult {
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
        return RootResult(-1, "su timed out")
    }

    fun checkRoot(): Boolean = checkRootDetailed().granted

    /**
     * Manager-agnostic grant check: root exists iff some `su`
     * invocation executes `id` and reports uid=0. Tries one-shot
     * `su -c id` per candidate (absolute paths first), then the
     * persistent-shell probe. The first attempt may sit on the
     * root manager's grant prompt, hence the generous timeout.
     * Detail carries the real failure (candidate, exit, output
     * snippet) so Settings can show it instead of guessing.
     */
    fun checkRootDetailed(): RootCheck {
        val failures = mutableListOf<String>()
        for ((index, candidate) in SU_CANDIDATES.withIndex()) {
            val timeout = if (index == 0) 30_000L else 10_000L
            val result = runOneShot(listOf(candidate, "-c", "id"), timeout)
            if (result.ok && parseUidZero(result.output)) {
                // Prove the persistent shell form too, so root mode
                // does not enable only to fail on first use.
                synchronized(lock) {
                    workingSu = listOf(candidate)
                    destroyLocked()
                }
                val shellOk = synchronized(lock) { ensureProcessLocked() }
                verified = shellOk
                return if (shellOk) {
                    RootCheck(true, "uid=0 via $candidate")
                } else {
                    RootCheck(
                        false,
                        "su -c id gave uid=0 via $candidate but the " +
                            "interactive root shell did not answer"
                    )
                }
            }
            failures.add(
                "$candidate: exit ${result.exitCode}" +
                    result.output.trim().take(120)
                        .takeIf { it.isNotEmpty() }
                        ?.let { " — $it" }.orEmpty()
            )
        }
        verified = false
        return RootCheck(false, failures.joinToString("; "))
    }

    /** One-shot command with timeout; output merged stdout+stderr. */
    private fun runOneShot(command: List<String>, timeoutMs: Long): RootResult {
        val started = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return RootResult(-2, e.message ?: "exec refused")
        }
        val output = StringBuilder()
        val readerThread = Thread {
            try {
                started.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(output) { output.append(line).append('\n') }
                }
            } catch (_: Exception) {
                // Stream closed on destroy; output so far stands.
            }
        }
        readerThread.isDaemon = true
        readerThread.start()
        val finished = try {
            started.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }
        if (!finished) {
            started.destroyForcibly()
            return RootResult(-1, "timed out after ${timeoutMs / 1000}s")
        }
        readerThread.join(1_000)
        return RootResult(started.exitValue(), synchronized(output) { output.toString() })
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

    /** Mode/owner/group/SELinux context for Properties (V1.0.8). */
    fun statInfo(path: String): RootStatInfo? {
        val result = exec(
            "stat -c '%a %U %G' -- ${quote(path)} 2>/dev/null; " +
                "ls -Zd -- ${quote(path)} 2>/dev/null | cut -d' ' -f1"
        )
        val lines = result.output.trim().lines().map { it.trim() }
            .filter { it.isNotEmpty() }
        val tokens = lines.firstOrNull()?.split(Regex("\\s+")) ?: return null
        if (tokens.size < 3) return null
        return RootStatInfo(
            tokens[0], tokens[1], tokens[2],
            context = lines.getOrNull(1) ?: ""
        )
    }

    /** V1.0.8 permission editor: chmod/chown/chcon with result text. */
    fun applyPermissions(
        path: String,
        mode: String?,
        ownerGroup: String?,
        context: String?
    ): RootResult {
        val commands = mutableListOf<String>()
        if (!mode.isNullOrBlank()) {
            require(mode.matches(Regex("[0-7]{3,4}"))) { "Bad mode" }
            commands.add("chmod $mode -- ${quote(path)}")
        }
        if (!ownerGroup.isNullOrBlank()) {
            require(ownerGroup.matches(Regex("[A-Za-z0-9_.-]+(:[A-Za-z0-9_.-]+)?"))) {
                "Bad owner"
            }
            commands.add("chown $ownerGroup -- ${quote(path)}")
        }
        if (!context.isNullOrBlank()) {
            require(context.matches(Regex("[A-Za-z0-9_:.,-]+"))) { "Bad context" }
            commands.add("chcon ${quote(context)} -- ${quote(path)}")
        }
        if (commands.isEmpty()) return RootResult(0, "Nothing to change")
        return exec(commands.joinToString(" && ") + " 2>&1", timeoutMs = 30_000)
    }

    /** Raw /proc/mounts via root (V1.0.8 remount RW). */
    fun mountsContent(): String =
        exec("cat /proc/mounts 2>/dev/null").output

    /**
     * Remount [mountPoint] rw/ro. Returns the shell result; EROFS
     * and shared-block failures surface in the output text so the
     * UI can report them honestly.
     */
    fun remount(mountPoint: String, readWrite: Boolean): RootResult {
        val mode = if (readWrite) "rw" else "ro"
        return exec(
            "mount -o remount,$mode ${quote(mountPoint)} 2>&1",
            timeoutMs = 30_000
        )
    }

    /**
     * V1.5.0: root mode ON means all partitions RW — no remount
     * dialog. Attempts one RW remount of every mounted, still-RO
     * partition in [DevTools.REMOUNT_PARTITIONS], at most once
     * per root enable / process session (see the guard above;
     * [reset] on root-off re-arms it). Never retries: a refusal
     * is reported, not looped on. Never call on the main thread.
     *
     * Returns a single summary message when anything refused
     * (EROFS / shared-block partitions, or the root shell itself
     * being unavailable), and null when there is nothing to tell
     * the user — everything remounted or was already RW, or this
     * enable/session already had its one attempt.
     */
    fun remountAllRwOnce(): String? {
        synchronized(autoRemountLock) {
            if (autoRemountAttempted || autoRemountInFlight) return null
            autoRemountAttempted = true
            autoRemountInFlight = true
        }
        try {
            val mounts = DevTools.parseMounts(mountsContent())
            if (mounts.isEmpty()) {
                return "Couldn't remount partitions RW: root shell " +
                    "unavailable or /proc/mounts unreadable."
            }
            val attempted = mutableListOf<String>()
            val refused = mutableListOf<String>()
            for (partition in DevTools.REMOUNT_PARTITIONS) {
                // Not mounted on this device: nothing to remount,
                // and not a refusal worth reporting.
                val info = mounts[partition] ?: continue
                if (!info.readOnly) continue
                attempted += partition
                val result = remount(partition, readWrite = true)
                if (!result.ok) {
                    refused += "$partition (${info.fsType})"
                }
            }
            if (attempted.isNotEmpty()) {
                // Verify against the live mount table: a mount
                // command can report success while the partition
                // stays RO, and that still counts as a refusal.
                val after = DevTools.parseMounts(mountsContent())
                for (partition in attempted) {
                    val label = "$partition " +
                        "(${mounts[partition]?.fsType ?: "unknown"})"
                    if (after[partition]?.readOnly == true &&
                        label !in refused
                    ) {
                        refused += label
                    }
                }
            }
            if (refused.isEmpty()) return null
            return "Couldn't remount RW: " +
                refused.joinToString(", ") +
                ". EROFS/shared-block partitions refuse and " +
                "stay read-only."
        } finally {
            synchronized(autoRemountLock) {
                autoRemountInFlight = false
                // The attempt stands even if reset() ran while it
                // was in flight (root off/on mid-attempt must not
                // earn a second attempt).
                autoRemountAttempted = true
            }
        }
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
