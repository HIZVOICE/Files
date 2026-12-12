package com.hizvoice.filemanger.network

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * V1.2.0 saved network connections with credentials encrypted at rest.
 *
 * AES-256-GCM with a key generated inside the Android Keystore
 * (never leaves the device, not exportable). The whole connection
 * list is one encrypted blob in SharedPreferences; passwords and
 * key paths exist in plaintext only in memory while connecting.
 * Nothing here is ever logged.
 *
 * Also stores SFTP host-key fingerprints (TOFU) — those are public
 * values, kept in a separate plain preference.
 */
object ConnectionStore : HostKeyStore {

    private const val PREFS = "network_connections"
    private const val KEY_BLOB = "connections_enc_v1"
    private const val KEY_FINGERPRINTS = "sftp_fingerprints"
    private const val KEY_ALIAS = "files_network_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String? = try {
        val (ivB64, ctB64) = blob.split(":", limit = 2)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, secretKey(),
            GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
        )
        String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    fun list(context: Context): List<SavedConnection> {
        val blob = prefs(context).getString(KEY_BLOB, null) ?: return emptyList()
        val json = decrypt(blob) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SavedConnection(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    protocol = runCatching {
                        RemoteProtocol.valueOf(o.optString("protocol"))
                    }.getOrDefault(RemoteProtocol.SMB),
                    host = o.optString("host"),
                    port = o.optInt("port", 0),
                    username = o.optString("username"),
                    password = o.optString("password"),
                    shareOrPath = o.optString("shareOrPath"),
                    guest = o.optBoolean("guest", false),
                    keyPath = o.optString("keyPath"),
                    lastUsed = o.optLong("lastUsed", 0L)
                )
            }.sortedByDescending { it.lastUsed }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, connections: List<SavedConnection>) {
        val arr = JSONArray()
        for (c in connections) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("protocol", c.protocol.name)
                    .put("host", c.host)
                    .put("port", c.port)
                    .put("username", c.username)
                    .put("password", c.password)
                    .put("shareOrPath", c.shareOrPath)
                    .put("guest", c.guest)
                    .put("keyPath", c.keyPath)
                    .put("lastUsed", c.lastUsed)
            )
        }
        prefs(context).edit().putString(KEY_BLOB, encrypt(arr.toString())).apply()
    }

    fun upsert(context: Context, conn: SavedConnection) {
        val current = list(context).filter { it.id != conn.id }
        save(context, current + conn)
    }

    fun delete(context: Context, id: String) {
        save(context, list(context).filter { it.id != id })
    }

    fun touch(context: Context, id: String) {
        val current = list(context)
        val target = current.firstOrNull { it.id == id } ?: return
        save(
            context,
            current.filter { it.id != id } +
                target.copy(lastUsed = System.currentTimeMillis())
        )
    }

    // --- SFTP host-key fingerprints (TOFU; public values) ---

    // The store needs a Context; the UI sets it before connecting.
    @Volatile
    var appContext: Context? = null

    override fun fingerprintFor(host: String, port: Int): String? {
        val ctx = appContext ?: return null
        val raw = prefs(ctx).getString(KEY_FINGERPRINTS, null) ?: return null
        return try {
            JSONObject(raw).optString("$host:$port").ifBlank { null }
        } catch (e: Exception) {
            null
        }
    }

    override fun saveFingerprint(host: String, port: Int, fingerprint: String) {
        val ctx = appContext ?: return
        val raw = prefs(ctx).getString(KEY_FINGERPRINTS, null)
        val obj = try {
            if (raw == null) JSONObject() else JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
        obj.put("$host:$port", fingerprint)
        prefs(ctx).edit().putString(KEY_FINGERPRINTS, obj.toString()).apply()
    }
}
