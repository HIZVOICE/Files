package com.hizvoice.filemanger.ui.terminal

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream

/** JNI PTY (cpp/pty.c). Keep class name for R8 (proguard rule). */
object PtyNative {
    init { System.loadLibrary("filespty") }
    external fun createPty(cmd: Array<String>, env: Array<String>, cwd: String): IntArray?
    external fun setWinsize(fd: Int, rows: Int, cols: Int)
    external fun killPid(pid: Int, sig: Int)
    external fun writeFd(fd: Int, data: ByteArray): Int
}

class PtySession(
    startDir: File,
    env: Map<String, String>,
    shell: String = "/system/bin/sh"
) {
    private val result = PtyNative.createPty(
        arrayOf(shell, "-i"),
        env.map { "${it.key}=${it.value}" }.toTypedArray(),
        if (startDir.isDirectory) startDir.absolutePath else "/"
    ) ?: throw IllegalStateException("PTY create failed")
    val pid: Int = result[1]
    private val pfd = ParcelFileDescriptor.adoptFd(result[0])
    val input = ParcelFileDescriptor.AutoCloseInputStream(pfd)

    fun write(bytes: ByteArray) {
        try { PtyNative.writeFd(result[0], bytes) } catch (_: Exception) {}
    }
    fun write(text: String) = write(text.toByteArray(Charsets.UTF_8))
    fun resize(rows: Int, cols: Int) =
        PtyNative.setWinsize(result[0], rows.coerceAtLeast(5), cols.coerceAtLeast(20))
    fun close() {
        PtyNative.killPid(pid, 15)
        try { input.close() } catch (_: Exception) {}
    }
}
