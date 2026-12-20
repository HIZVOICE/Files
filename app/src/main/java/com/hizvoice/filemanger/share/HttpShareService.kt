package com.hizvoice.filemanger.share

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
import androidx.core.content.ContextCompat
import com.hizvoice.filemanger.MainActivity
import com.hizvoice.filemanger.data.FileRepository
import java.io.File

/**
 * HTTP Wi-Fi share foreground service (V1.2.0).
 *
 * Keeps HttpShareServer alive while Files is backgrounded, with a
 * persistent notification showing the browser address and a Stop
 * action — same pattern as FtpService. The server itself is
 * HttpShareServer; this service only owns its lifetime.
 * Android 14+ dataSync foreground-service type.
 *
 * The PIN travels only in the start intent (in-process, never
 * logged, never shown in the notification). The service is
 * START_NOT_STICKY on purpose: after a process kill the share must
 * not silently come back without its PIN — Hizvoice restarts it.
 */
class HttpShareService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                HttpShareServer.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // Foreground first (startForegroundService deadline),
                // then bind the server and refresh the address.
                startForegroundCompat(buildNotification(null))
                val rootPath = intent?.getStringExtra(EXTRA_ROOT)
                val root = if (rootPath.isNullOrBlank()) {
                    FileRepository.internalStorageRoot()
                } else {
                    File(rootPath)
                }
                val pin = intent?.getStringExtra(EXTRA_PIN)
                val address = HttpShareServer.start(root, pin)
                if (address == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val manager = getSystemService(NotificationManager::class.java)
                    manager?.notify(NOTIFICATION_ID, buildNotification(address))
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        // Service lifetime owns the server: no orphan share.
        HttpShareServer.stop()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(address: String?): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Wi-Fi share", NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, HttpShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val detail = when {
            address == null -> "Starting…"
            HttpShareServer.pinProtected ->
                "$address • ${HttpShareServer.rootName} • PIN protected"
            else -> "$address • ${HttpShareServer.rootName}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Files Wi-Fi share is running")
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "http_share"
        private const val NOTIFICATION_ID = 4202
        private const val EXTRA_ROOT = "root_path"
        private const val EXTRA_PIN = "pin"
        const val ACTION_STOP = "com.hizvoice.filemanger.test.HTTP_SHARE_STOP"

        /**
         * Start sharing [rootPath] (blank = internal storage root),
         * gated by [pin] when non-blank. Read the live address back
         * from HttpShareServer.address() once running.
         */
        fun start(context: Context, rootPath: String, pin: String?) {
            val intent = Intent(context, HttpShareService::class.java)
                .putExtra(EXTRA_ROOT, rootPath)
            if (!pin.isNullOrBlank()) intent.putExtra(EXTRA_PIN, pin)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, HttpShareService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
