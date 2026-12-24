package com.hizvoice.filemanger.media

import android.content.Context
import android.net.wifi.WifiManager
import java.io.File
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/** Real DLNA/UPnP Cast (V1.5.31): SSDP discover AVTransport
 * renderers (smart TVs), serve current file over local HTTP
 * with Range, SOAP SetAVTransportURI + Play/Pause/Stop.
 * Not Google Cast/Chromecast (that needs Play Services SDK);
 * honest label in UI. Vault files never cast. */
data class CastDevice(val name: String, val controlUrl: String, val location: String)

object DlnaCast {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var served: File? = null
    @Volatile var active: CastDevice? = null
        private set

    fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    } catch (_: Exception) { null }

    fun discover(context: Context, timeoutMs: Int = 3500): List<CastDevice> {
        val found = LinkedHashMap<String, CastDevice>()
        var lock: WifiManager.MulticastLock? = null
        try {
            val wifi = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as? WifiManager
            lock = wifi?.createMulticastLock("files-cast")?.apply {
                setReferenceCounted(false); acquire()
            }
            val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n")
                .toByteArray()
            MulticastSocket().use { sock ->
                sock.soTimeout = 700
                val addr = InetAddress.getByName("239.255.255.250")
                repeat(2) { sock.send(DatagramPacket(msg, msg.size, addr, 1900)) }
                val end = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(8192)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        sock.receive(p)
                        val text = String(p.data, 0, p.length)
                        val loc = Regex("(?im)^LOCATION:\\s*(\\S+)")
                            .find(text)?.groupValues?.get(1) ?: continue
                        if (loc in found) continue
                        describe(loc)?.let { found[loc] = it }
                    } catch (_: Exception) { /* timeout tick */ }
                }
            }
        } catch (_: Exception) {
        } finally {
            try { lock?.release() } catch (_: Exception) {}
        }
        return found.values.toList()
    }

    private fun describe(location: String): CastDevice? = try {
        val xml = (URL(location).openConnection() as HttpURLConnection).run {
            connectTimeout = 2500; readTimeout = 2500
            inputStream.bufferedReader().readText()
        }
        val name = Regex("<friendlyName>([^<]+)</friendlyName>")
            .find(xml)?.groupValues?.get(1)?.trim() ?: "TV"
        // Find AVTransport service block controlURL.
        val block = Regex(
            "<service>.*?<serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>.*?</service>",
            RegexOption.DOT_MATCHES_ALL
        ).find(xml)?.value ?: return null
        val control = Regex("<controlURL>([^<]+)</controlURL>")
            .find(block)?.groupValues?.get(1)?.trim() ?: return null
        val base = Regex("<URLBase>([^<]+)</URLBase>")
            .find(xml)?.groupValues?.get(1)?.trim()
        val url = when {
            control.startsWith("http") -> control
            base != null -> base.trimEnd('/') + "/" + control.trimStart('/')
            else -> {
                val u = URL(location)
                "${u.protocol}://${u.host}:${u.port}/" + control.trimStart('/')
            }
        }
        CastDevice(name, url, location)
    } catch (_: Exception) { null }

    private fun mime(file: File): String = when (file.extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"; "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"; "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"
        "m4a", "aac" -> "audio/mp4"; "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    /** Start HTTP server for [file]; returns stream URL or null. */
    fun serve(file: File): String? {
        stopServer()
        val ip = localIp() ?: return null
        return try {
            val srv = ServerSocket(0)
            server = srv; served = file
            thread(isDaemon = true, name = "files-cast-http") {
                while (!srv.isClosed) {
                    try {
                        val client = srv.accept()
                        thread(isDaemon = true) { handle(client, file) }
                    } catch (_: Exception) { break }
                }
            }
            "http://$ip:${srv.localPort}/" +
                URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        } catch (_: Exception) { null }
    }

    private fun handle(client: Socket, file: File) {
        try {
            client.soTimeout = 15000
            val reader = client.getInputStream().bufferedReader()
            val request = reader.readLine() ?: return
            var range: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", true)) {
                    range = line.substringAfter(':').trim()
                }
            }
            val out = client.getOutputStream()
            val total = file.length()
            var start = 0L; var end = total - 1
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                start = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                end = parts.getOrNull(1)?.toLongOrNull() ?: (total - 1)
                end = minOf(end, total - 1)
            }
            val len = (end - start + 1).coerceAtLeast(0)
            val head = request.startsWith("HEAD")
            val header = buildString {
                append(if (range != null) "HTTP/1.1 206 Partial Content\r\n"
                       else "HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${mime(file)}\r\n")
                append("Content-Length: $len\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (range != null) append("Content-Range: bytes $start-$end/$total\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray()); out.flush()
            if (!head && len > 0) {
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(start)
                    val buf = ByteArray(64 * 1024)
                    var left = len
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
            }
            out.flush()
        } catch (_: Exception) {
        } finally { try { client.close() } catch (_: Exception) {} }
    }

    private fun soap(device: CastDevice, action: String, body: String): Boolean = try {
        val payload = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:$action xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
            body + "</u:$action></s:Body></s:Envelope>").toByteArray()
        val conn = URL(device.controlUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 4000; conn.readTimeout = 6000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        conn.setRequestProperty("SOAPAction",
            "\"urn:schemas-upnp-org:service:AVTransport:1#$action\"")
        conn.outputStream.use { it.write(payload) }
        conn.responseCode in 200..299
    } catch (_: Exception) { false }

    fun castTo(device: CastDevice, file: File): Boolean {
        val url = serve(file) ?: return false
        val didl = esc(
            "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${esc(file.name)}</dc:title>" +
            "<upnp:class>object.item.videoItem</upnp:class>" +
            "<res protocolInfo=\"http-get:*:${mime(file)}:*\">${esc(url)}</res>" +
            "</item></DIDL-Lite>"
        )
        val set = soap(device, "SetAVTransportURI",
            "<InstanceID>0</InstanceID><CurrentURI>${esc(url)}</CurrentURI>" +
            "<CurrentURIMetaData>$didl</CurrentURIMetaData>")
        if (!set) { stopServer(); return false }
        val play = soap(device, "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>")
        if (play) active = device else stopServer()
        return play
    }

    fun pause(): Boolean = active?.let {
        soap(it, "Pause", "<InstanceID>0</InstanceID>")
    } ?: false

    fun resume(): Boolean = active?.let {
        soap(it, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    } ?: false

    fun stop() {
        active?.let { soap(it, "Stop", "<InstanceID>0</InstanceID>") }
        active = null; stopServer()
    }

    private fun stopServer() {
        try { server?.close() } catch (_: Exception) {}
        server = null; served = null
    }
}
