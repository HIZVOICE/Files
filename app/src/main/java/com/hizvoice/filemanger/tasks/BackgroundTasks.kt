package com.hizvoice.filemanger.tasks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import com.hizvoice.filemanger.MainActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Shared background-task runner (V1.2.0 Hide + notifications).
 *
 * Every long operation that used to live in a dialog's
 * rememberCoroutineScope (archive extract, compress, checksum,
 * split/merge, payload extract, copy/move paste, storage scan…)
 * now runs here instead:
 *
 * - The coroutine lives in this app-scoped [scope], NOT in any
 *   composition, so Hide / leaving the screen / switching tabs
 *   never cancels the work. [TaskService] (dataSync foreground
 *   service, same pattern as DownloadService) keeps the process
 *   alive while anything is running.
 * - Each task gets its own ongoing progress notification
 *   (determinate % when the total is known, indeterminate
 *   otherwise) with a Cancel action, replaced in place by a
 *   completion notification (done / failed / cancelled + result
 *   summary, tap opens Files).
 * - Tasks run in parallel with distinct ids/notifications.
 * - [tasks] is Compose snapshot state: dialogs observe their task
 *   by id and re-render progress; a screen reopened while its task
 *   still runs reattaches via [findRunning] instead of starting a
 *   duplicate. Terminal tasks stay in the map (pruned to the last
 *   [MAX_RETAINED]) so a visible dialog can read the result; when
 *   the user hid the dialog, the completion notification is the
 *   source of truth.
 *
 * Cancellation is cooperative: [cancel] flips the handle flag the
 * engines poll (ArchiveSupport/DevTools/PayloadExtractor
 * isCancelled) and cancels the coroutine (pasteFiles polls
 * ensureActive). Engines with no poll point (storage scan, batch
 * rename, APK backup) finish their current pass, then report
 * cancelled — the flag is checked before their result is used.
 *
 * If POST_NOTIFICATIONS is denied the work still runs and Hide
 * still works; Android simply drops the notifications (the
 * foreground service still runs). Callers request the permission
 * contextually via rememberNotificationGate before starting.
 */
enum class TaskStatus { RUNNING, SUCCEEDED, FAILED, CANCELLED }

data class BackgroundTaskState(
    val id: Long,
    /** Reattach key, e.g. "extract:/storage/…/a.zip". Null = one-off. */
    val key: String?,
    /** Operation + file name, e.g. "Extract all a.zip". */
    val title: String,
    val detail: String = "",
    val doneBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val status: TaskStatus = TaskStatus.RUNNING,
    /** Result summary on success, honest reason on failure/cancel. */
    val resultMessage: String? = null,
    /** V1.5.36 discreet (Vault): generic notification text,
     *  auto-dismiss on finish/cancel/fail — nothing lingering. */
    val discreet: Boolean = false,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null
) {
    val isRunning: Boolean get() = status == TaskStatus.RUNNING
    val percent: Int
        get() = if (totalBytes > 0) {
            ((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
}

/** Passed to the work lambda: progress reporting + cancel polling. */
class TaskHandle internal constructor(
    val id: Long,
    private val context: Context
) {
    private val cancelRequested = AtomicBoolean(false)
    private val notedCancelled = AtomicBoolean(false)
    private val notedFailed = AtomicBoolean(false)

    @Volatile
    private var lastProgressMs = 0L

    fun isCancelled(): Boolean = cancelRequested.get()

    internal fun requestCancel() {
        cancelRequested.set(true)
    }

    internal fun cancelWasRequested(): Boolean = cancelRequested.get()

    /**
     * The engine returned normally but reports it stopped early
     * (ArchiveSupport/DevTools cancelled result): the completion
     * notification then says cancelled, with the partial summary.
     */
    fun noteCancelled() {
        notedCancelled.set(true)
    }

    internal fun wasNotedCancelled(): Boolean = notedCancelled.get()

    /**
     * The work produced a summary but nothing actually succeeded
     * (e.g. every payload partition failed): report FAILED with
     * that summary instead of a misleading "done".
     */
    fun noteFailed() {
        notedFailed.set(true)
    }

    internal fun wasNotedFailed(): Boolean = notedFailed.get()

    fun throwIfCancelled() {
        if (isCancelled()) throw CancellationException("Cancelled")
    }

    /**
     * Report progress. Throttled to ~4/s so chunk-level engine
     * callbacks cannot flood the notification shade or recompose
     * dialogs hundreds of times a second; the final update
     * (done >= total) always goes through.
     */
    fun progress(detail: String, doneBytes: Long, totalBytes: Long) {
        val now = System.currentTimeMillis()
        val isFinal = totalBytes > 0 && doneBytes >= totalBytes
        if (!isFinal && now - lastProgressMs < 250) return
        lastProgressMs = now
        BackgroundTasks.updateProgress(context, id, detail, doneBytes, totalBytes)
    }
}

object BackgroundTasks {

    private const val MAX_RETAINED = 20

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextId = AtomicLong(1L)
    private val lock = Any()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val handles = ConcurrentHashMap<Long, TaskHandle>()

    /**
     * All known tasks by id (running + recent terminal). Compose
     * snapshot state — read it in composition to observe progress.
     * Mutations are serialized on [lock] for the service thread.
     */
    val tasks = mutableStateMapOf<Long, BackgroundTaskState>()

    /** TaskService refresh hook, same pattern as FilesDownloads. */
    @Volatile
    internal var stateListener: (() -> Unit)? = null

    /**
     * Start [work] in the background and return its task id.
     * [work] runs on Dispatchers.IO and returns the result summary
     * shown in the completion notification (and to a still-visible
     * dialog). Throwing reports FAILED with the exception message;
     * throwing after a cancel request reports CANCELLED.
     */
    fun start(
        context: Context,
        title: String,
        key: String? = null,
        discreet: Boolean = false,
        work: suspend (TaskHandle) -> String
    ): Long {
        val appContext = context.applicationContext
        val id = nextId.getAndIncrement()
        val handle = TaskHandle(id, appContext)
        val state = BackgroundTaskState(id = id, key = key, title = title, discreet = discreet)
        synchronized(lock) {
            tasks[id] = state
            pruneLocked()
        }
        handles[id] = handle
        // Foreground service first so the process is protected
        // before the work starts; if Android refuses the start
        // (background restriction) the work still runs in-process.
        TaskService.ensureRunning(appContext)
        TaskNotifications.showProgress(appContext, state)
        notifyListener()

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var status = TaskStatus.SUCCEEDED
            var message: String
            try {
                message = work(handle)
                status = when {
                    handle.cancelWasRequested() || handle.wasNotedCancelled() ->
                        TaskStatus.CANCELLED
                    handle.wasNotedFailed() -> TaskStatus.FAILED
                    else -> TaskStatus.SUCCEEDED
                }
            } catch (_: CancellationException) {
                status = TaskStatus.CANCELLED
                message = "Cancelled."
            } catch (e: Exception) {
                // Engines throw InterruptedException("cancelled")
                // when their isCancelled poll trips — that is a
                // cancel, not a failure.
                if (handle.cancelWasRequested()) {
                    status = TaskStatus.CANCELLED
                    message = "Cancelled."
                } else {
                    status = TaskStatus.FAILED
                    message = e.message?.takeIf { it.isNotBlank() }
                        ?: e.javaClass.simpleName
                }
            }
            val finished = synchronized(lock) {
                val current = tasks[id] ?: state
                val updated = current.copy(
                    status = status,
                    resultMessage = message,
                    detail = if (status == TaskStatus.SUCCEEDED) {
                        current.detail
                    } else {
                        ""
                    },
                    doneBytes = if (
                        status == TaskStatus.SUCCEEDED && current.totalBytes > 0
                    ) {
                        current.totalBytes
                    } else {
                        current.doneBytes
                    },
                    finishedAtMs = System.currentTimeMillis()
                )
                tasks[id] = updated
                updated
            }
            jobs.remove(id)
            handles.remove(id)
            // V1.5.36 discreet: auto-dismiss, no completion
            // notification left in the shade (any outcome).
            if (finished.discreet) {
                TaskNotifications.cancel(appContext, id)
            } else {
                TaskNotifications.showCompletion(appContext, finished)
            }
            notifyListener()
        }
        jobs[id] = job
        job.start()
        return id
    }

    /** Cooperative cancel: flag for engine polls + coroutine cancel. */
    fun cancel(id: Long) {
        handles[id]?.requestCancel()
        jobs[id]?.cancel()
    }

    fun state(id: Long?): BackgroundTaskState? =
        if (id == null) null else synchronized(lock) { tasks[id] }

    fun running(): List<BackgroundTaskState> = synchronized(lock) {
        tasks.values.filter { it.isRunning }.sortedBy { it.startedAtMs }
    }

    fun hasRunning(): Boolean = synchronized(lock) {
        tasks.values.any { it.isRunning }
    }

    /**
     * Latest still-running task whose key starts with [keyPrefix],
     * for a reopened screen to reattach to instead of duplicating
     * work. Prefix (not exact) so e.g. the compress dialog can find
     * "create:<destDir>:…" before the user retypes the name.
     */
    fun findRunning(keyPrefix: String): BackgroundTaskState? =
        synchronized(lock) {
            tasks.values
                .filter { it.isRunning && it.key?.startsWith(keyPrefix) == true }
                .maxByOrNull { it.startedAtMs }
        }

    /** Drop a terminal task (result acknowledged) + its notification. */
    fun dismiss(context: Context, id: Long) {
        val removed = synchronized(lock) {
            val current = tasks[id]
            if (current != null && !current.isRunning) {
                tasks.remove(id)
                current
            } else {
                null
            }
        }
        if (removed != null) {
            TaskNotifications.cancel(context.applicationContext, id)
        }
    }

    internal fun updateProgress(
        context: Context,
        id: Long,
        detail: String,
        doneBytes: Long,
        totalBytes: Long
    ) {
        val updated = synchronized(lock) {
            val current = tasks[id] ?: return
            if (!current.isRunning) return
            val next = current.copy(
                detail = detail,
                doneBytes = doneBytes,
                totalBytes = totalBytes
            )
            tasks[id] = next
            next
        }
        TaskNotifications.showProgress(context, updated)
        notifyListener()
    }

    private fun pruneLocked() {
        val terminal = tasks.values
            .filter { !it.isRunning }
            .sortedBy { it.finishedAtMs ?: it.startedAtMs }
        var excess = tasks.size - MAX_RETAINED
        for (old in terminal) {
            if (excess <= 0) break
            tasks.remove(old.id)
            excess--
        }
    }

    private fun notifyListener() {
        runCatching { stateListener?.invoke() }
    }
}

/**
 * Per-task notifications. Progress and completion share one
 * notification id per task, so completion replaces progress in
 * place. Progress uses a low-importance channel (no sound, like
 * Downloads); completion uses a default-importance channel so the
 * user actually notices a hidden operation finished.
 */
internal object TaskNotifications {

    const val PROGRESS_CHANNEL = "files_tasks"
    private const val DONE_CHANNEL = "files_tasks_done"

    /** Distinct from DownloadService 4203 / Ftp / HttpShare ids. */
    private fun notificationId(taskId: Long): Int = 10_000 + taskId.toInt()

    fun showProgress(context: Context, state: BackgroundTaskState) {
        val manager = manager(context) ?: return
        ensureChannels(manager)
        val percent = state.percent
        val text = buildString {
            // Discreet: no filename/detail reveal.
            if (!state.discreet && state.detail.isNotBlank()) append(state.detail)
            if (state.totalBytes > 0) {
                if (isNotEmpty()) append(" • ")
                append(percent).append('%')
            }
        }.ifBlank { "Working…" }
        val notification = NotificationCompat.Builder(context, PROGRESS_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (state.discreet) "Files" else state.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setProgress(100, percent, state.totalBytes <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context, state.id))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelIntent(context, state.id)
            )
            .build()
        runCatching { manager.notify(notificationId(state.id), notification) }
    }

    fun showCompletion(context: Context, state: BackgroundTaskState) {
        val manager = manager(context) ?: return
        ensureChannels(manager)
        val verb = when (state.status) {
            TaskStatus.SUCCEEDED -> "done"
            TaskStatus.FAILED -> "failed"
            TaskStatus.CANCELLED -> "cancelled"
            TaskStatus.RUNNING -> "working"
        }
        val message = state.resultMessage.orEmpty()
        val notification = NotificationCompat.Builder(context, DONE_CHANNEL)
            .setSmallIcon(
                if (state.status == TaskStatus.SUCCEEDED) {
                    android.R.drawable.stat_sys_download_done
                } else {
                    android.R.drawable.stat_notify_error
                }
            )
            .setContentTitle("${state.title} — $verb")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, state.id))
            .build()
        runCatching { manager.notify(notificationId(state.id), notification) }
    }

    fun cancel(context: Context, taskId: Long) {
        runCatching { manager(context)?.cancel(notificationId(taskId)) }
    }

    private fun manager(context: Context): NotificationManager? =
        context.getSystemService(NotificationManager::class.java)

    private fun ensureChannels(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        manager.createNotificationChannel(
            NotificationChannel(
                PROGRESS_CHANNEL, "Background tasks",
                NotificationManager.IMPORTANCE_LOW
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                DONE_CHANNEL, "Background tasks finished",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    private fun openAppIntent(context: Context, taskId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context, notificationId(taskId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelIntent(context: Context, taskId: Long): PendingIntent {
        val intent = Intent(context, TaskService::class.java).apply {
            action = TaskService.ACTION_CANCEL
            putExtra(TaskService.EXTRA_TASK_ID, taskId)
        }
        // getForegroundService (minSdk 30): a Cancel tap must be
        // able to reach TaskService even if it just stopped;
        // onStartCommand startForegrounds promptly as required.
        return PendingIntent.getForegroundService(
            context, notificationId(taskId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
