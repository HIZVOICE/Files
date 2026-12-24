package com.hizvoice.filemanger.tasks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.hizvoice.filemanger.MainActivity
import com.hizvoice.filemanger.system.ForegroundAnchor

/**
 * Background-task foreground service (V1.2.0).
 *
 * Keeps [BackgroundTasks] work (extract / compress / checksum /
 * split-merge / payload / copy-move / scans) alive while Files is
 * backgrounded, with one aggregate progress notification — same
 * pattern and Android 14+ dataSync type as DownloadService /
 * FtpService / HttpShareService. Each task additionally has its
 * own progress/completion notification (see TaskNotifications);
 * this service notification is the foreground-service anchor and
 * carries Cancel all.
 *
 * Started by BackgroundTasks.start via [ensureRunning]; stops
 * itself as soon as no task is running, driven by the
 * BackgroundTasks state listener. START_NOT_STICKY: tasks are
 * in-process work, so after a process kill there is nothing honest
 * to resume — the user restarts the operation.
 */
class TaskService : Service() {

    private val listener: () -> Unit = { refresh() }

    @Volatile
    private var lastNotifyMs = 0L

    @Volatile
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // V1.5.29 FIRST, before anything: Android 17 killed the
        // app (ForegroundServiceDidNotStartInTime) when this
        // waited for onStartCommand behind a busy main thread.
        ForegroundAnchor.startNow(
            this, NOTIFICATION_ID,
            TaskNotifications.PROGRESS_CHANNEL, "Background tasks", "Files"
        )
        foreground = true
        BackgroundTasks.stateListener = listener
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first, whatever the action: ensureRunning and
        // the notification Cancel action both arrive via
        // startForegroundService/PendingIntent.getForegroundService, which
        // obliges a prompt startForeground even if we then stop.
        ForegroundAnchor.startNow(
            this, NOTIFICATION_ID,
            TaskNotifications.PROGRESS_CHANNEL, "Background tasks", "Files"
        )
        foreground = true
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                if (id >= 0) BackgroundTasks.cancel(id)
            }
            ACTION_CANCEL_ALL -> BackgroundTasks.running()
                .forEach { BackgroundTasks.cancel(it.id) }
        }
        refresh(force = true)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (BackgroundTasks.stateListener === listener) {
            BackgroundTasks.stateListener = null
        }
        foreground = false
        super.onDestroy()
    }

    /**
     * Refresh the aggregate notification, or stop when no task is
     * running. Called from task threads via the state listener;
     * NotificationManager.notify and stopSelf are thread-safe.
     */
    private fun refresh(force: Boolean = false) {
        if (!BackgroundTasks.hasRunning()) {
            if (foreground) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                foreground = false
            }
            stopSelf()
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyMs < 500) return
        lastNotifyMs = now
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification())
    }

    /** Android 15+ dataSync time budget exhausted: stop cleanly
     *  instead of being killed (tasks report via notifications). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    TaskNotifications.PROGRESS_CHANNEL, "Background tasks",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val running = BackgroundTasks.running()
        val title = when {
            running.size == 1 && running[0].discreet -> "Files"
            running.size == 1 -> running[0].title
            running.isEmpty() -> "Files"
            else -> "${running.size} operations running"
        }
        val totalKnown = running.isNotEmpty() &&
            running.all { it.totalBytes > 0 }
        val doneBytes = running.sumOf { it.doneBytes }
        val totalBytes = if (totalKnown) running.sumOf { it.totalBytes } else -1L
        val percent = if (totalBytes > 0) {
            ((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val detail = when {
            running.size == 1 && running[0].discreet ->
                "Working in the background"
            running.size == 1 && running[0].detail.isNotBlank() ->
                running[0].detail
            running.size > 1 -> running.joinToString(", ") {
                if (it.discreet) "Files" else it.title
            }
            else -> "Working in the background"
        }

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelAllIntent = PendingIntent.getForegroundService(
            this, 1,
            Intent(this, TaskService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(
            this, TaskNotifications.PROGRESS_CHANNEL
        )
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setProgress(100, percent, totalBytes <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel all", cancelAllIntent
            )
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 4299
        const val ACTION_CANCEL = "com.hizvoice.filemanger.TASK_CANCEL"
        const val ACTION_CANCEL_ALL =
            "com.hizvoice.filemanger.TASKS_CANCEL_ALL"
        const val EXTRA_TASK_ID = "task_id"

        /**
         * Start the service if it is not already running (a repeat
         * start just refreshes the notification). Returns false if
         * Android refused the foreground-service start (e.g. called
         * from the background) — the task still runs in-process.
         */
        fun ensureRunning(context: Context): Boolean =
            ForegroundAnchor.startSafely(
                context, Intent(context, TaskService::class.java)
            )
    }
}
