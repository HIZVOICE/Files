package com.hizvoice.filemanger.crash

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Last-resort crash logger (V1.4.0).
 *
 * The V1.3.0 media-category crash (Audio / Videos / Images -> app
 * exits to home) left no evidence on the phone: no logcat access,
 * no stack trace, nothing to send. This handler writes the crash
 * to Download/Files-crash-<yyyyMMdd-HHmmss>.txt — a place the user
 * can actually find and share — then delegates to the previous
 * handler so the process still dies exactly as it would have.
 * It never swallows a crash and never tries to keep the app alive
 * in a corrupted state; it only makes the next crash diagnosable.
 *
 * Everything here is best-effort: a failure inside the handler
 * (full disk, revoked storage access, a second crash while
 * handling the first) must not mask the original crash, so every
 * step is guarded and the delegate call is in a finally block.
 */
object CrashLogger {

    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        try {
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    // A crash inside crash handling must not recurse.
                    if (handling.compareAndSet(false, true)) {
                        val saved = writeCrashLog(appContext, thread, throwable)
                        if (saved) notifyUser(appContext)
                    }
                } catch (_: Throwable) {
                    // Best-effort only; the delegate below still runs.
                } finally {
                    if (previous != null) {
                        previous.uncaughtException(thread, throwable)
                    } else {
                        // No previous handler (should not happen on
                        // Android): preserve crash semantics instead
                        // of leaving a zombie process.
                        Process.killProcess(Process.myPid())
                        exitProcess(10)
                    }
                }
            }
        } catch (_: Throwable) {
            // Installing the logger must never break app startup.
            installed.set(false)
        }
    }

    private fun writeCrashLog(
        context: Context,
        thread: Thread,
        throwable: Throwable
    ): Boolean {
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val fileName = "Files-crash-$stamp.txt"
        val body = buildString {
            appendLine("Files crash log")
            appendLine(
                "Time: " +
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)
            )
            appendLine("App version: ${appVersion(context)}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine(
                "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            )
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine()
            val writer = StringWriter()
            throwable.printStackTrace(PrintWriter(writer))
            append(writer.toString())
        }
        // Public Download first: visible in any file manager and
        // shareable without root. Files holds All Files Access, so
        // the direct path write works; if it does not (access
        // revoked, volume gone), fall back to the app-specific
        // external dir, then internal storage — a log somewhere
        // beats no log at all.
        val candidates = listOfNotNull(
            try {
                Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                )
            } catch (_: Throwable) {
                null
            },
            try {
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            } catch (_: Throwable) {
                null
            },
            try {
                context.filesDir
            } catch (_: Throwable) {
                null
            }
        )
        for (dir in candidates) {
            try {
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName).writeText(body)
                return true
            } catch (_: Throwable) {
                // Try the next candidate.
            }
        }
        return false
    }

    private fun appVersion(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    } catch (_: Throwable) {
        "unknown"
    }

    private fun notifyUser(context: Context) {
        val message = "Files crashed — log saved to Download"
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Already on the main thread: a posted runnable would
            // never run, because the delegate kills the process as
            // soon as this handler returns. Show it directly; the
            // toast itself is system-managed once shown, so it
            // survives the process death.
            try {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
                // The log file is the evidence; the toast is a hint.
            }
            return
        }
        // Crash on a background thread: post to the main looper and
        // briefly wait for it to run, otherwise the delegate kills
        // the process before the toast is ever shown. The wait is
        // bounded so a wedged main thread cannot hang the crash.
        val shown = CountDownLatch(1)
        try {
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                    // Hint only; see above.
                } finally {
                    shown.countDown()
                }
            }
            shown.await(700, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            // Hint only; see above.
        }
    }
}
