package com.hizvoice.filemanger.data

import com.hizvoice.filemanger.heavy.VaultCancelledException
import com.hizvoice.filemanger.heavy.VaultCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class V1522Test {
    @Test
    fun vaultCancelMidEncryptThrows() {
        val plain = ByteArray(3 * 1024 * 1024) { 7 }
        var calls = 0
        try {
            VaultCrypto.encryptStream(
                "1234".toCharArray(), ByteArrayInputStream(plain),
                ByteArrayOutputStream(),
                isCancelled = { ++calls > 3 }
            )
            fail("expected cancel")
        } catch (e: VaultCancelledException) {
            assertTrue(true)
        }
    }

    @Test
    fun vaultVerifyReusesDerivedKey() {
        val plain = ByteArray(2 * 1024 * 1024 + 5) { (it % 253).toByte() }
        val out = ByteArrayOutputStream()
        var progress = 0L
        val enc = VaultCrypto.encryptStream(
            "1234".toCharArray(), ByteArrayInputStream(plain), out
        ) { progress = it }
        assertTrue(progress == plain.size.toLong())
        val back = ByteArrayOutputStream()
        // Wrong password but prederived key: proves key reuse path
        // (verify pass in Vault.add uses encrypt-side key).
        VaultCrypto.decryptStream(
            "wrong".toCharArray(), ByteArrayInputStream(out.toByteArray()), back,
            prederived = enc.salt to enc.derivedKey
        )
        assertArrayEquals(plain, back.toByteArray())
    }

    @Test
    fun vaultCancelMidDecryptThrows() {
        val plain = ByteArray(3 * 1024 * 1024) { 9 }
        val out = ByteArrayOutputStream()
        VaultCrypto.encryptStream("1234".toCharArray(), ByteArrayInputStream(plain), out)
        var calls = 0
        try {
            VaultCrypto.decryptStream(
                "1234".toCharArray(), ByteArrayInputStream(out.toByteArray()),
                ByteArrayOutputStream(),
                isCancelled = { ++calls > 2 }
            )
            fail("expected cancel")
        } catch (e: VaultCancelledException) {
            assertTrue(true)
        }
    }
}
