package com.hizvoice.filemanger.heavy

import java.io.File

/**
 * V1.5.46 .sh flashing runner: read a ROM flash-all.sh,
 * preview its commands with destructive/flashing lines
 * highlighted, then (only on explicit confirm) run it with
 * /system/bin/sh like Linux — bundled fastboot/adb + Kitchen
 * tools in PATH, working directory = the script's folder so
 * relative image paths resolve, live log, stop on first
 * error (set -e), user can stop it.
 *
 * Pure logic here (parse/classify/PATH/wrapper) so unit
 * tests cover it; the sheet UI lives in
 * ui/heavy/ScriptRunSheet.kt.
 */
object ScriptRunner {

    fun isScript(file: File): Boolean =
        file.isFile && file.extension.equals("sh", ignoreCase = true)

    enum class LineKind { NORMAL, COMMENT, FLASHING, DESTRUCTIVE }

    data class ScriptLine(
        val number: Int,
        val text: String,
        val kind: LineKind
    ) {
        val dangerous: Boolean
            get() = kind == LineKind.FLASHING ||
                kind == LineKind.DESTRUCTIVE
    }

    data class Preview(
        val lines: List<ScriptLine>,
        val flashingCount: Int,
        val destructiveCount: Int
    ) {
        val lineCount: Int get() = lines.size
        val hasDanger: Boolean
            get() = flashingCount > 0 || destructiveCount > 0
    }

    // fastboot verbs that write/erase the target device.
    private val fastbootWrite = Regex(
        """(?i)\bfastboot(\.exe)?\b[^#\n]*\b(flash|flashall|erase|format|oem\s+unlock|flashing\s+unlock|update|wipe-super)\b"""
    )
    private val destructive = Regex(
        """(?i)(^|[;&|]\s*|\bsudo\s+|\bsu\s+-c\s+["']?)(rm\s+-[a-z]*[rf]|dd\s+[^#\n]*\bof=|mkfs(\.\w+)?\s|wipefs\b|shred\b|blkdiscard\b|sgdisk\s+[^#\n]*(-Z|--zap|-o|--clear)|parted\s+[^#\n]*\bmklabel\b)"""
    )
    private val adbWrite = Regex(
        """(?i)\badb(\.exe)?\b[^#\n]*\b(sideload|push|install|uninstall|reboot\s+(bootloader|fastboot|recovery|sideload))\b"""
    )

    fun classify(raw: String): LineKind {
        val line = raw.trim()
        if (line.isEmpty()) return LineKind.NORMAL
        if (line.startsWith("#")) return LineKind.COMMENT
        // Strip a leading ./ or path prefix noise is unnecessary:
        // the regexes anchor on the tool name itself.
        if (fastbootWrite.containsMatchIn(line) ||
            adbWrite.containsMatchIn(line)
        ) return LineKind.FLASHING
        if (destructive.containsMatchIn(line)) {
            return LineKind.DESTRUCTIVE
        }
        return LineKind.NORMAL
    }

    fun preview(text: String): Preview {
        val lines = text.lines().mapIndexed { i, raw ->
            ScriptLine(i + 1, raw, classify(raw))
        }
        return Preview(
            lines = lines,
            flashingCount = lines.count {
                it.kind == LineKind.FLASHING
            },
            destructiveCount = lines.count {
                it.kind == LineKind.DESTRUCTIVE
            }
        )
    }

    /** Tools symlinked into filesDir/bin for script PATH. */
    val PATH_TOOLS: Map<String, String> = linkedMapOf(
        "fastboot" to "libfastboot.so",
        "adb" to "libadb.so"
    ) + KitchenNative.TOOLS

    /**
     * PATH value for the script process: our bin dir first
     * (fastboot/adb/Kitchen symlinks), then Android system
     * dirs so toybox/core commands resolve.
     */
    fun buildPath(binDir: File, existing: String? = null): String {
        val parts = mutableListOf(binDir.absolutePath)
        existing?.split(':')?.filter { it.isNotBlank() }
            ?.forEach { if (it !in parts) parts += it }
        listOf("/system/bin", "/system/xbin", "/vendor/bin")
            .forEach { if (it !in parts) parts += it }
        return parts.joinToString(":")
    }

    fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    /**
     * Wrapper fed to /system/bin/sh -c. set -e = stop on
     * first failing command (a script that handles its own
     * errors with || / if still works, per POSIX set -e
     * rules). exec replaces the wrapper so Stop kills the
     * script process itself, and the exit code is the
     * script's own.
     */
    fun wrapperCommand(script: File): String =
        "set -e; exec /system/bin/sh " +
            shellQuote(script.absolutePath)

    fun workDirFor(script: File): File =
        script.absoluteFile.parentFile ?: File("/sdcard/Download")

    /** Parse `fastboot devices` output into serials. */
    fun parseFastbootDevices(output: String): List<String> =
        output.lines().map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2 &&
                    parts[1].equals("fastboot", ignoreCase = true)
                ) parts[0] else null
            }

    /** Parse `adb devices` output into serials in device state. */
    fun parseAdbDevices(output: String): List<String> =
        output.lines().map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2 && parts[1] == "device") {
                    parts[0]
                } else null
            }
}
