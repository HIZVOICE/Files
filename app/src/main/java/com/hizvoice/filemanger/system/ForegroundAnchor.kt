package com.hizvoice.filemanger.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * V1.5.29 foreground-service anchor (Lisa, Android 17 crash:
 * ForegroundServiceDidNotStartInTimeException in TaskService).
 *
 * Rule for every dataSync service (tasks/torrent, downloads,
 * FTP, Wi-Fi share): startForeground is the FIRST thing in
 * onCreate — before queue IO, socket binds, state reads or
 * listener registration — with a minimal notification on a
 * channel created immediately before it. onStartCommand
 * re-asserts it first thing too (every action, including
 * Stop/Pause/Cancel arriving via getForegroundService), then
 * the full progress notification replaces the placeholder.
 * Android gives a started FGS only a few seconds; any work
 * queued ahead of startForeground on a busy main thread
 * (Android 17 enforces this hard) kills the whole app.
 */
object ForegroundAnchor {

    /** Channel + minimal notification + startForeground, nothing else. */
    fun startNow(
        service: Service, notificationId: Int,
        channelId: String, channelName: String, title: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(
                    NotificationChannel(
                        channelId, channelName,
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
        }
        val notification: Notification =
            NotificationCompat.Builder(service, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.startForeground(
                notificationId, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            service.startForeground(notificationId, notification)
        }
    }

    /**
     * startForegroundService that never crashes the caller:
     * Android 12+ throws ForegroundServiceStartNotAllowedException
     * when started from the background without an exemption.
     * False = refused; in-process work may continue, the caller
     * must not claim background protection it does not have.
     */
    fun startSafely(context: Context, intent: Intent): Boolean = try {
        ContextCompat.startForegroundService(context, intent)
        true
    } catch (_: IllegalStateException) {
        // Includes ForegroundServiceStartNotAllowedException
        // (API 31+, an IllegalStateException subclass).
        false
    } catch (_: SecurityException) {
        false
    }

    /** Stop a service without the background-start crash. */
    fun stopSafely(context: Context, intent: Intent) {
        // Deliver the stop action if the service is running;
        // startService from the background throws, in which case
        // stopService still tears a running instance down.
        try {
            context.startService(intent)
        } catch (_: IllegalStateException) {
            runCatching {
                context.stopService(Intent().setComponent(intent.component))
            }
        } catch (_: SecurityException) {
            runCatching {
                context.stopService(Intent().setComponent(intent.component))
            }
        }
    }
}
