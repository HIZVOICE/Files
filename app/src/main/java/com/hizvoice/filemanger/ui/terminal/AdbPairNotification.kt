package com.hizvoice.filemanger.ui.terminal

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput

/**
 * V1.5.30 Shevery-style adb pairing: a persistent notification
 * with a RemoteInput code entry, so the 6-digit pairing code can
 * be typed from the notification shade while the Wireless
 * debugging pairing dialog is open — no app switching, no split
 * screen. The pairing port is found by mDNS
 * (_adb-tls-pairing._tcp, see AdbManager.discoverPairingPort);
 * typing "port code" (both numbers) also works as a fallback.
 * The in-app port+code fields in Settings -> Terminal / ADB stay
 * as the fallback when notifications are denied.
 */
object AdbPairNotification {
    const val CHANNEL_ID = "adb_pairing"
    const val NOTIFICATION_ID = 1530
    const val ACTION_SUBMIT = "com.hizvoice.filemanger.ADB_PAIR_SUBMIT"
    const val ACTION_CANCEL = "com.hizvoice.filemanger.ADB_PAIR_CANCEL"
    const val KEY_CODE = "adb_pair_code"

    /** Parse shade input: "123456" (code, known port) or
     *  "37123 123456" (port + code). Returns port to code, port
     *  null when only the code was typed; null when invalid. */
    fun parseInput(raw: String?): Pair<Int?, String>? {
        val groups = Regex("\\d+").findAll(raw ?: "").map { it.value }.toList()
        return when {
            groups.size == 1 && groups[0].length == 6 -> null to groups[0]
            groups.size == 2 && groups[1].length == 6 &&
                groups[0].toIntOrNull() in 1..65535 ->
                groups[0].toInt() to groups[1]
            else -> null
        }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Terminal adb pairing",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Enter the wireless debugging pairing code from the shade"
            }
        )
    }

    private fun pendingIntent(context: Context, action: String, request: Int): PendingIntent {
        val intent = Intent(context, AdbPairReceiver::class.java).setAction(action)
        // RemoteInput replies need a mutable PendingIntent on
        // Android 12+; FLAG_MUTABLE is available from API 31,
        // minSdk is 30 so guard it.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, request, intent, flags)
    }

    /** Show (or refresh) the persistent code-entry notification. */
    fun show(context: Context, status: String? = null) {
        ensureChannel(context)
        val port = AdbManager.pairingPort(context)
        val text = status ?: if (port != null)
            "Open Wireless debugging -> Pair device with pairing code, " +
                "then type the 6-digit code here. Pairing port $port found."
        else
            "Open Wireless debugging -> Pair device with pairing code, " +
                "then type the 6-digit code here (or \"port code\")."
        val remoteInput = RemoteInput.Builder(KEY_CODE)
            .setLabel(if (port != null) "6-digit pairing code" else "Code, or port + code")
            .build()
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_dialog_info, "Enter pairing code",
            pendingIntent(context, ACTION_SUBMIT, 1)
        ).addRemoteInput(remoteInput).build()
        val cancelAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel, "Cancel",
            pendingIntent(context, ACTION_CANCEL, 2)
        ).build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Terminal — pair adb")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(replyAction)
            .addAction(cancelAction)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Notifications denied: Settings fields are the fallback.
        }
    }

    /** Final state: success/failure, dismissible, no code entry. */
    fun showResult(context: Context, success: Boolean, message: String) {
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(
                if (success) android.R.drawable.stat_sys_upload_done
                else android.R.drawable.stat_notify_error
            )
            .setContentTitle(if (success) "Terminal — adb paired" else "Terminal — adb pairing failed")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) { }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}

/** Handles shade code submit + cancel. Manifest-registered,
 *  not exported: only our own PendingIntents reach it. */
class AdbPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AdbPairNotification.ACTION_CANCEL -> AdbPairNotification.cancel(context)
            AdbPairNotification.ACTION_SUBMIT -> {
                val raw = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(AdbPairNotification.KEY_CODE)?.toString()
                val parsed = AdbPairNotification.parseInput(raw)
                if (parsed == null) {
                    AdbPairNotification.show(
                        context,
                        "That was not a 6-digit code. Open the pairing dialog " +
                            "and type its code here (or \"port code\")."
                    )
                    return
                }
                val (typedPort, code) = parsed
                val port = typedPort ?: AdbManager.pairingPort(context)
                if (port == null) {
                    // No mDNS port yet: keep the code, discover,
                    // then pair. If discovery fails, ask for both.
                    AdbPairNotification.show(context, "Finding the pairing port…")
                    AdbManager.discoverPairingPort(context) { found ->
                        if (found == null) {
                            AdbPairNotification.show(
                                context,
                                "Pairing port not found — type \"port code\" " +
                                    "using the port in the pairing dialog."
                            )
                        } else {
                            pairNow(context, found, code)
                        }
                    }
                    return
                }
                pairNow(context, port, code)
            }
        }
    }

    private fun pairNow(context: Context, port: Int, code: String) {
        AdbPairNotification.show(context, "Pairing with 127.0.0.1:$port…")
        Thread {
            val out = AdbManager.pair(context, "127.0.0.1:$port", code)
            if (AdbManager.isPaired(context)) {
                AdbPairNotification.showResult(
                    context, true,
                    "Paired and remembered. Connecting…"
                )
                AdbManager.discoverAndConnect(context) { msg ->
                    AdbPairNotification.showResult(context, true, msg)
                }
            } else {
                // Wrong/expired code or stale port: keep the entry
                // alive so the user can retry from the shade.
                AdbPairNotification.show(
                    context,
                    "Pairing failed: ${out.take(160)}. Check the code in " +
                        "the pairing dialog and type it again."
                )
            }
        }.start()
    }
}
