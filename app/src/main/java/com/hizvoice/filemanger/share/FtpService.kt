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

/**
 * FTP foreground service (V1.0).
 *
 * Keeps the read-only FTP server alive while Files is backgrounded,
 * with a persistent notification showing the address and a Stop
 * action. The server itself is still FtpServer (unchanged); this
 * service only owns its lifetime. Started/stopped from the FTP
 * screen; Android 14+ dataSync foreground-service type.
 */
class FtpService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                FtpServer.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // V1.2.0: folder picker — serve the chosen folder,
                // defaulting to internal storage root.
                val rootPath = intent?.getStringExtra(EXTRA_ROOT)
                val root = rootPath?.let { java.io.File(it) }
                    ?.takeIf { it.isDirectory }
                    ?: FileRepository.internalStorageRoot()
                val ip = FtpServer.start(root)
                val address = ip?.let { "ftp://$it:${FtpServer.PORT}" }
                startForegroundCompat(buildNotification(address))
                if (ip == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_STICKY
            }
        }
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
                NotificationChannel(CHANNEL_ID, "FTP share", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, FtpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Files FTP is running")
            .setContentText(address ?: "Starting…")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ftp_share"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.hizvoice.filemanger.test.FTP_STOP"

        const val EXTRA_ROOT = "ftp_root_path"

        fun start(context: Context) = start(context, null)

        fun start(context: Context, rootPath: String?) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FtpService::class.java)
                    .putExtra(EXTRA_ROOT, rootPath)
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, FtpService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
