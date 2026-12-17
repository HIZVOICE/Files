package com.hizvoice.filemanger.install

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** Install progress/result events for the split-install screen. */
sealed interface InstallEvent {
    data object Idle : InstallEvent
    data class Working(val message: String) : InstallEvent
    data class Success(val message: String) : InstallEvent
    data class Failure(val message: String) : InstallEvent
}

object InstallEvents {
    private val _events = MutableStateFlow<InstallEvent>(InstallEvent.Idle)
    val events: StateFlow<InstallEvent> = _events
    fun post(event: InstallEvent) { _events.value = event }
    fun reset() { _events.value = InstallEvent.Idle }
}

/**
 * Receives PackageInstaller session results. Registered in the
 * manifest (exported=false); the PendingIntent we hand the installer
 * targets this receiver explicitly.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                    InstallEvents.post(InstallEvent.Working("Waiting for your confirmation in the system installer…"))
                }
            }
            PackageInstaller.STATUS_SUCCESS ->
                InstallEvents.post(InstallEvent.Success("Installed successfully."))
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                InstallEvents.post(InstallEvent.Failure("Install cancelled."))
            else ->
                InstallEvents.post(InstallEvent.Failure("Install failed: $message"))
        }
    }
}

/**
 * Split-APK install (V1.0) for .xapk / .apks / .apkm bundles.
 *
 * Unpacks the bundle to cache, feeds every .apk into one
 * PackageInstaller session (base + splits install atomically), and
 * copies .obb expansion files to Android/obb/<package>/ when the
 * bundle carries them. Package name comes from the bundle's
 * manifest.json (xapk) or the OBB filename pattern.
 */
object SplitInstaller {

    const val ACTION_INSTALL_RESULT = "com.hizvoice.filemanger.test.INSTALL_RESULT"

    private fun packageNameFromManifest(json: String): String? =
        Regex(""""package_name"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1)

    private fun packageNameFromObb(name: String): String? {
        // main.123.com.example.app.obb / patch.123.com.example.app.obb
        val parts = name.removeSuffix(".obb").split('.')
        return if (parts.size >= 3) parts.drop(2).joinToString(".") else null
    }

    /**
     * Runs the install. Blocking IO — call from Dispatchers.IO.
     * Progress lands in [InstallEvents].
     */
    fun install(context: Context, bundle: File) {
        InstallEvents.post(InstallEvent.Working("Reading ${bundle.name}…"))
        val workDir = File(context.cacheDir, "split-install-${System.currentTimeMillis()}")
        workDir.mkdirs()
        try {
            val apks = mutableListOf<File>()
            val obbs = mutableListOf<File>()
            var manifestJson: String? = null

            ZipInputStream(bundle.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val entryName = entry.name.substringAfterLast('/')
                    val lower = entryName.lowercase()
                    when {
                        entry.isDirectory -> { }
                        lower == "manifest.json" -> {
                            manifestJson = zip.readBytes().toString(Charsets.UTF_8)
                        }
                        lower.endsWith(".apk") -> {
                            val out = File(workDir, entryName)
                            FileOutputStream(out).use { zip.copyTo(it) }
                            apks += out
                        }
                        lower.endsWith(".obb") -> {
                            val out = File(workDir, entryName)
                            FileOutputStream(out).use { zip.copyTo(it) }
                            obbs += out
                        }
                        else -> { /* icons, notes etc. are not needed */ }
                    }
                    entry = zip.nextEntry
                }
            }

            if (apks.isEmpty()) {
                InstallEvents.post(InstallEvent.Failure("No APK files found inside ${bundle.name}."))
                return
            }

            val packageName = manifestJson?.let { packageNameFromManifest(it) }
                ?: obbs.firstOrNull()?.let { packageNameFromObb(it.name) }

            // OBB expansion files go to Android/obb/<package>/.
            if (obbs.isNotEmpty()) {
                if (packageName == null) {
                    InstallEvents.post(InstallEvent.Failure("Bundle has OBB files but no package name could be found."))
                    return
                }
                InstallEvents.post(InstallEvent.Working("Copying expansion files…"))
                val obbDir = File(
                    Environment.getExternalStorageDirectory(),
                    "Android/obb/$packageName"
                )
                obbDir.mkdirs()
                obbs.forEach { obb -> obb.copyTo(File(obbDir, obb.name), overwrite = true) }
            }

            InstallEvents.post(InstallEvent.Working("Installing ${apks.size} APK part(s)…"))
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            )
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apks.forEach { apk ->
                    session.openWrite(apk.name, 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                }
                val intent = Intent(context, InstallResultReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                }
                val pending = PendingIntent.getBroadcast(
                    context, sessionId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(pending.intentSender)
            }
            InstallEvents.post(InstallEvent.Working("Waiting for the system installer…"))
        } catch (e: Exception) {
            InstallEvents.post(InstallEvent.Failure("Install failed: ${e.message ?: "unknown error"}"))
        } finally {
            workDir.deleteRecursively()
        }
    }
}
