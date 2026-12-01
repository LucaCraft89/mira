// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lucacraft89.mira.core.data.internal.AndroidKeyProvider
import io.github.lucacraft89.mira.core.data.internal.HybridRecordCipher
import io.github.lucacraft89.mira.core.data.internal.KeystoreRsaSource
import io.github.lucacraft89.mira.core.data.internal.RsaKeyWrapper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

/**
 * Real Android Keystore, without user authentication (an instrumented test cannot answer a
 * BiometricPrompt). Verifies the provider/parameter plumbing: OAEP SHA-256 / MGF1-SHA1 interop between a
 * plain public key and a Keystore private key, the hybrid record cipher, and the AES wrapper.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreCryptoInstrumentedTest {
    private val alias = "mira.test.rsa.noauth"

    @After fun cleanup() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.let {
            if (it.containsAlias(alias)) it.deleteEntry(alias)
        }
        AndroidKeyProvider(InstrumentationRegistry.getInstrumentation().targetContext).deletePlainKey()
    }

    @Test fun rsaOaepInteropWithKeystorePrivateKey() {
        val src = KeystoreRsaSource(alias, validitySeconds = 0, authRequired = false)
        val w = RsaKeyWrapper(src)
        val key = ByteArray(32) { it.toByte() }
        val wrapped = w.wrap(key)
        assertArrayEquals(key, w.unwrap(wrapped, w.beginUnwrap(wrapped)))
    }

    @Test fun hybridRecordsRoundTripThroughKeystore() {
        val c = HybridRecordCipher(KeystoreRsaSource(alias, validitySeconds = 0, authRequired = false))
        val big = ByteArray(5000) { (it * 7).toByte() }
        assertArrayEquals(big, c.decrypt(c.encrypt(big)))
    }

    @Test fun plainAesWrapperRoundTrip() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val w = AndroidKeyProvider(ctx).plainWrapper()
        val key = ByteArray(32) { (it * 3).toByte() }
        val wrapped = w.wrap(key)
        assertTrue(wrapped.size > 32)
        assertArrayEquals(key, w.unwrap(wrapped, null))
    }
}
