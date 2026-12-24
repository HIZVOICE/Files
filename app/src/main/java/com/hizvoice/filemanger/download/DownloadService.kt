package com.hizvoice.filemanger.download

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
import com.hizvoice.filemanger.network.NetworkPaths
import com.hizvoice.filemanger.system.ForegroundAnchor

/**
 * Download foreground service (V1.2.0).
 *
 * Keeps FilesDownloads alive while Files is backgrounded, with one
 * aggregate progress notification and Pause all / Cancel actions —
 * same pattern as FtpService / HttpShareService, Android 14+
 * dataSync type. Started by FilesDownloads.enqueue/resume via
 * [ensureRunning]; stops itself as soon as nothing is queued or
 * running (finished, paused, failed or cancelled), driven by the
 * FilesDownloads state listener.
 *
 * START_NOT_STICKY: the queue itself persists in FilesDownloads, so
 * after a process kill downloads come back PAUSED for Hizvoice to
 * resume, rather than restarting on their own.
 */
class DownloadService : Service() {

    private val listener: () -> Unit = { refresh() }

    @Volatile
    private var lastNotifyMs = 0L

    @Volatile
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // V1.5.29 FIRST: queue IO (init) used to run before
        // startForeground — same Android 17 crash class.
        ForegroundAnchor.startNow(
            this, NOTIFICATION_ID, CHANNEL_ID, "Downloads", "Downloads"
        )
        foreground = true
        FilesDownloads.init(this)
        FilesDownloads.stateListener = listener
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first, whatever the action: ensureRunning uses
        // startForegroundService, which obliges a prompt
        // startForeground even if we then stop immediately.
        ForegroundAnchor.startNow(
            this, NOTIFICATION_ID, CHANNEL_ID, "Downloads", "Downloads"
        )
        foreground = true
        when (intent?.action) {
            ACTION_PAUSE_ALL -> FilesDownloads.pauseAll()
            ACTION_CANCEL_ALL -> FilesDownloads.cancelAll()
        }
        refresh(force = true)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (FilesDownloads.stateListener === listener) {
            FilesDownloads.stateListener = null
        }
        foreground = false
        super.onDestroy()
    }

    /**
     * Refresh the notification, or stop when no download is active.
     * Called from download threads via the state listener;
     * NotificationManager.notify and stopSelf are thread-safe.
     */
    private fun refresh(force: Boolean = false) {
        if (!FilesDownloads.hasActive()) {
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

    override fun onTimeout(startId: Int, fgsType: Int) {
        // dataSync budget exhausted: pause honestly, stop cleanly.
        FilesDownloads.pauseAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val active = FilesDownloads.items().filter {
            it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING
        }
        val running = active.count { it.state == DownloadState.RUNNING }
        val queued = active.size - running
        val doneBytes = active.sumOf { it.doneBytes }
        val totalKnown = active.isNotEmpty() && active.all { it.totalBytes >= 0 }
        val totalBytes = if (totalKnown) active.sumOf { it.totalBytes } else -1L
        val percent = if (totalBytes > 0) {
            ((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }

        val title = when {
            active.size == 1 -> "Downloading ${active[0].fileName}"
            active.isEmpty() -> "Downloads"
            else -> "Downloading ${active.size} files"
        }
        val detail = StringBuilder()
        if (totalBytes > 0) {
            detail.append(percent).append("% • ")
                .append(NetworkPaths.humanBytes(doneBytes)).append(" of ")
                .append(NetworkPaths.humanBytes(totalBytes))
        } else if (active.isNotEmpty()) {
            detail.append(NetworkPaths.humanBytes(doneBytes)).append(" downloaded")
        }
        if (queued > 0 && running > 0) {
            if (detail.isNotEmpty()) detail.append(" • ")
            detail.append(queued).append(" queued")
        }

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = PendingIntent.getForegroundService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getForegroundService(
            this, 2,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail.toString())
            .setProgress(100, percent, totalBytes <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Pause all", pauseIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "files_downloads"
        private const val NOTIFICATION_ID = 4203
        const val ACTION_PAUSE_ALL =
            "com.hizvoice.filemanger.DOWNLOADS_PAUSE_ALL"
        const val ACTION_CANCEL_ALL =
            "com.hizvoice.filemanger.DOWNLOADS_CANCEL_ALL"

        /**
         * Start the service if it is not already running (a repeat
         * start just refreshes the notification). Returns false if
         * Android refused the foreground-service start (e.g. called
         * from the background) — downloads still proceed in-process.
         */
        fun ensureRunning(context: Context): Boolean =
            ForegroundAnchor.startSafely(
                context, Intent(context, DownloadService::class.java)
            )
    }
}
