package com.hizvoice.filemanger.system

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.hizvoice.filemanger.MainActivity
import com.hizvoice.filemanger.R
import java.io.File

/**
 * Home-screen shortcuts (V1.4.3, Task C): pin a file, folder or
 * bookmark to the launcher via ShortcutManager.requestPinShortcut
 * (API 26+; minSdk is 30). The shortcut intent reopens Files at
 * the path — MainActivity parses [EXTRA_OPEN_PATH] on create and
 * onNewIntent and hands it to FilesApp (folder -> browse it,
 * file -> open its location highlighted).
 *
 * Returns a user-facing message; launchers that do not support
 * pinning get an honest "not supported" instead of silence.
 */
object HomeShortcuts {

    const val ACTION_OPEN_PATH = "com.hizvoice.filemanger.test.OPEN_PATH"
    const val EXTRA_OPEN_PATH = "open_path"

    fun requestPin(context: Context, file: File): String {
        val manager = context.getSystemService(ShortcutManager::class.java)
            ?: return "Home-screen shortcuts are not available on this device."
        if (!manager.isRequestPinShortcutSupported) {
            return "Your launcher does not support adding home-screen shortcuts."
        }
        val label = file.name.ifBlank { file.absolutePath }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_PATH
            putExtra(EXTRA_OPEN_PATH, file.absolutePath)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val shortcut = ShortcutInfo.Builder(
            context,
            // Stable per path: re-pinning updates the same shortcut.
            "path:" + file.absolutePath.hashCode().toString(16)
        )
            .setShortLabel(label.take(25))
            .setLongLabel(label)
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        return try {
            if (manager.requestPinShortcut(shortcut, null)) {
                "Shortcut requested — confirm on your home screen to add \"$label\"."
            } else {
                "Launcher refused the shortcut for \"$label\"."
            }
        } catch (e: Exception) {
            "Could not add shortcut: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Path carried by a shortcut intent, or null for normal launches. */
    fun pathFromIntent(intent: Intent?): String? =
        intent?.takeIf { it.action == ACTION_OPEN_PATH }
            ?.getStringExtra(EXTRA_OPEN_PATH)
            ?.takeIf { it.isNotBlank() }
}
