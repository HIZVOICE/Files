package com.hizvoice.filemanger.download

import android.content.Context
import android.media.MediaScannerConnection
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentInfo
import com.frostwire.jlibtorrent.swig.torrent_flags_t
import java.io.File

/**
 * V1.5.27 torrent/magnet engine (jlibtorrent / libtorrent native,
 * arm64 slice only). One session per download job; progress is
 * polled from the handle. Files land in Download and are
 * MediaStore-scanned so they show in Recent/galleries.
 */
object TorrentEngine {

    fun isMagnet(url: String): Boolean = url.trim().startsWith("magnet:?", true)

    fun magnetName(url: String): String {
        val dn = Regex("""[?&]dn=([^&]+)""").find(url)?.groupValues?.get(1)
        return dn?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: "Magnet download"
    }

    /** Blocking download; call on IO. Returns display name. */
    fun download(
        context: Context,
        magnetOrTorrentPath: String,
        destDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): String {
        destDir.mkdirs()
        val session = SessionManager()
        var name = if (isMagnet(magnetOrTorrentPath)) magnetName(magnetOrTorrentPath)
            else File(magnetOrTorrentPath).nameWithoutExtension
        try {
            session.start()
            if (isMagnet(magnetOrTorrentPath)) {
                session.download(magnetOrTorrentPath.trim(), destDir, torrent_flags_t())
            } else {
                val ti = TorrentInfo(File(magnetOrTorrentPath))
                name = ti.name() ?: name
                session.download(ti, destDir)
            }
            var lastDone = -1L
            var stalledChecks = 0
            while (true) {
                if (isCancelled()) throw InterruptedException("cancelled")
                Thread.sleep(2000)
                val handles = session.torrentHandles
                val handle = handles.firstOrNull() ?: continue
                val status = handle.status()
                val total = status.totalWanted()
                val done = status.totalWantedDone()
                val pct = (status.progress() * 100).toInt()
                onProgress("$name — $pct% • ${status.numPeers()} peers", done, total)
                if (status.isFinished() || (total > 0 && done >= total)) break
                // Metadata never arriving (dead magnet) must not hang forever.
                if (total == 0L) {
                    if (++stalledChecks > 90) throw IllegalStateException(
                        "No metadata/peers found for this torrent (3 min)")
                } else stalledChecks = 0
                lastDone = done
            }
            // Scan downloaded files into MediaStore -> Recent.
            val root = File(destDir, name)
            val paths = if (root.isDirectory)
                root.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList()
            else listOf(root.absolutePath)
            if (paths.isNotEmpty()) {
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
            }
            return name
        } finally {
            runCatching { session.stop() }
        }
    }
}
