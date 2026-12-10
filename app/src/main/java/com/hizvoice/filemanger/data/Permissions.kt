package com.hizvoice.filemanger.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

/**
 * Android 11+ permissions, asked in context only.
 * - All Files Access (MANAGE_EXTERNAL_STORAGE): needed for Browse on Android 11+.
 *   On Android 13+ media permissions cover Images/Video/Audio without it, but
 *   a file manager needs the full grant to list / copy everywhere.
 * - Notifications: only for background copy progress and media playback (V1).
 * - Install unknown apps: only when the user taps Install on an APK/XAPK (TODO V1).
 */
object Permissions {

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

    /** Opens the system All Files Access settings page for this app. */
    fun allFilesAccessIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
    }
}
