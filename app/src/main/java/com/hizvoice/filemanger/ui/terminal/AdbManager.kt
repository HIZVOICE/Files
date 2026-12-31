package com.hizvoice.filemanger.ui.terminal

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.io.File

/**
 * V1.5.22 bundled adb (arm64 libadb.so, platform-tools 34,
 * termux-adb-fastboot / Apache-2.0) + remembered wireless pairing.
 * Pairing keys live in filesDir/adb-home/.android (HOME for adb),
 * so they survive reboot and app update. After reboot the user
 * only turns Wireless debugging ON; mDNS discovery finds the
 * _adb-tls-connect._tcp port and we reconnect, no code again.
 */
object AdbManager {
    fun homeDir(context: Context): File =
        File(context.filesDir, "adb-home").apply { mkdirs() }

    fun adbPath(context: Context): String =
        File(context.applicationInfo.nativeLibraryDir, "libadb.so").absolutePath

    /**
     * filesDir/bin symlinks so plain `adb`, `fastboot` and the
     * Kitchen tools work in PATH (terminal + V1.5.46 .sh
     * flashing runner).
     */
    fun binDir(context: Context): File {
        val dir = File(context.filesDir, "bin").apply { mkdirs() }
        val nativeDir = context.applicationInfo.nativeLibraryDir
        for ((name, lib) in
            com.hizvoice.filemanger.heavy.ScriptRunner.PATH_TOOLS) {
            val target = File(nativeDir, lib)
            if (!target.exists()) continue
            val link = File(dir, name)
            try {
                val existing = try {
                    android.system.Os.readlink(link.absolutePath)
                } catch (_: Exception) { null }
                if (existing != target.absolutePath) {
                    link.delete()
                    android.system.Os.symlink(
                        target.absolutePath, link.absolutePath
                    )
                }
            } catch (_: Exception) { }
        }
        return dir
    }

    fun env(context: Context): Map<String, String> = mapOf(
        "HOME" to homeDir(context).absolutePath,
        "ADB_VENDOR_KEYS" to File(homeDir(context), ".android").absolutePath
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("files_adb", Context.MODE_PRIVATE)

    fun isPaired(context: Context): Boolean =
        prefs(context).getBoolean("paired", false) &&
            File(homeDir(context), ".android/adbkey").exists()

    fun run(context: Context, vararg args: String, stdin: String? = null, timeoutSec: Long = 20): String {
        return try {
            val pb = ProcessBuilder(listOf(adbPath(context)) + args)
                .redirectErrorStream(true)
            pb.environment().putAll(env(context))
            val proc = pb.start()
            if (stdin != null) {
                proc.outputStream.write(stdin.toByteArray())
                proc.outputStream.flush()
            }
            val out = StringBuilder()
            val reader = Thread {
                try {
                    proc.inputStream.bufferedReader().forEachLine {
                        synchronized(out) { out.append(it).append('\n') }
                    }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }
            val done = proc.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) proc.destroyForcibly()
            reader.join(500)
            out.toString().trim()
        } catch (e: Exception) {
            "adb error: ${e.message}"
        }
    }

    fun pair(context: Context, hostPort: String, code: String): String {
        val out = run(context, "pair", hostPort.trim(), code.trim())
        if (out.contains("Successfully paired", ignoreCase = true)) {
            prefs(context).edit().putBoolean("paired", true).apply()
        }
        return out.ifBlank { "pair: no output" }
    }

    fun connect(context: Context, hostPort: String): String =
        run(context, "connect", hostPort.trim())

    fun devices(context: Context): String = run(context, "devices", timeoutSec = 10)

    fun isConnected(context: Context): Boolean =
        devices(context).lines().any {
            it.contains("\tdevice") || it.endsWith(" device")
        }

    /** Last mDNS-discovered pairing port (shade code entry). */
    fun pairingPort(context: Context): Int? =
        prefs(context).getInt("pairing_port", 0).takeIf { it in 1..65535 }

    fun setPairingPort(context: Context, port: Int) {
        prefs(context).edit().putInt("pairing_port", port).apply()
    }

    /**
     * V1.5.30: discover the pairing port via mDNS
     * (_adb-tls-pairing._tcp, advertised only while the
     * "Pair device with pairing code" dialog is open), so the
     * shade notification only needs the 6-digit code. Callback
     * on main with the port, or null on timeout/failure.
     */
    fun discoverPairingPort(context: Context, onResult: (Int?) -> Unit) {
        val app = context.applicationContext
        val nsd = app.getSystemService(NsdManager::class.java)
        if (nsd == null) { onResult(null); return }
        var done = false
        lateinit var listener: NsdManager.DiscoveryListener
        fun finish(port: Int?) {
            if (done) return; done = true
            try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
            if (port != null) setPairingPort(app, port)
            android.os.Handler(android.os.Looper.getMainLooper()).post { onResult(port) }
        }
        listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) = finish(null)
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(s: NsdServiceInfo) = finish(s.port)
                })
            }
        }
        try {
            nsd.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) { finish(null); return }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
            { finish(null) }, 12000
        )
    }

    fun forget(context: Context) {
        run(context, "kill-server", timeoutSec = 5)
        File(homeDir(context), ".android").deleteRecursively()
        prefs(context).edit().clear().apply()
    }

    /**
     * Discover wireless-debugging connect port via mDNS, then
     * adb connect to 127.0.0.1:port (self) — callback on main
     * with result text. Also tries discovered host address.
     */
    fun discoverAndConnect(context: Context, onResult: (String) -> Unit) {
        val app = context.applicationContext
        val nsd = app.getSystemService(NsdManager::class.java)
        if (nsd == null) { onResult("mDNS unavailable"); return }
        var done = false
        fun finish(msg: String) {
            if (done) return; done = true
            android.os.Handler(android.os.Looper.getMainLooper()).post { onResult(msg) }
        }
        lateinit var listener: NsdManager.DiscoveryListener
        listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) =
                finish("mDNS start failed ($e) — turn Wireless debugging ON")
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        val port = s.port
                        Thread {
                            var out = connect(app, "127.0.0.1:$port")
                            if (!isConnected(app)) {
                                val host = s.host?.hostAddress
                                if (host != null) out += "\n" + connect(app, "$host:$port")
                            }
                            try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
                            finish(
                                if (isConnected(app)) "adb connected (127.0.0.1:$port)"
                                else "adb connect: $out"
                            )
                        }.start()
                    }
                })
            }
        }
        try {
            nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            finish("mDNS error: ${e.message}"); return
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!done) {
                try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
                finish("adb: no wireless debugging found — turn it ON in Developer options (Wi-Fi needed), pairing is remembered")
            }
        }, 12000)
    }
}
