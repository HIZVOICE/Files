package com.hizvoice.filemanger.ui.share

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.chooser.ChooserAction
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * Direct share (V1.4.1, phone feedback): Share opens the SYSTEM
 * chooser immediately — no intermediate in-app sheet. "Copy path"
 * rides inside the chooser as a custom action on Android 14+
 * (EXTRA_CHOOSER_CUSTOM_ACTIONS); on older versions Copy path stays
 * in the ⋮ chip sheet. Quick Share appears automatically in the
 * system sheet when the phone supports it.
 */
fun shareFilesDirect(context: Context, files: List<File>, onInfo: (String) -> Unit) {
    val shareable = files.filter { it.isFile }
    if (shareable.isEmpty()) {
        onInfo("Nothing shareable selected — select files to share.")
        return
    }
    val uris = ArrayList<Uri>()
    try {
        shareable.forEach { file ->
            uris += FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
    } catch (e: IllegalArgumentException) {
        onInfo("Could not share: ${e.message}")
        return
    }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeOf(shareable.first())
            putExtra(Intent.EXTRA_STREAM, uris.first())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val chooser = Intent.createChooser(intent, "Share via")
    if (Build.VERSION.SDK_INT >= 34) {
        val paths = shareable.joinToString("\n") { it.absolutePath }
        val pending = PendingIntent.getBroadcast(
            context,
            paths.hashCode(),
            Intent(context, CopyPathReceiver::class.java)
                .putExtra(CopyPathReceiver.EXTRA_PATHS, paths),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val action = ChooserAction.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_share),
            "Copy path",
            pending
        ).build()
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(action))
    }
    context.startActivity(chooser)
}

/** Copies the shared file path(s) from the chooser custom action. */
class CopyPathReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val paths = intent.getStringExtra(EXTRA_PATHS) ?: return
        copyPathToClipboard(context, paths)
    }

    companion object {
        const val EXTRA_PATHS = "com.hizvoice.filemanger.test.extra.PATHS"
    }
}

fun copyPathToClipboard(context: Context, paths: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("path", paths))
    Toast.makeText(context, "Path copied", Toast.LENGTH_SHORT).show()
}

private fun mimeTypeOf(file: File): String {
    val ext = file.extension.lowercase(Locale.ROOT)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
}
