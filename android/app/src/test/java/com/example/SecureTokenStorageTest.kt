package com.example

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PreferencesRepository
import com.example.data.local.SecureTokenStorage
import com.example.data.local.StoredAuthTokens
import com.example.data.local.TokenCipher
import com.example.data.remote.UserAuthSession
import com.example.domain.model.ExchangeId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * JVM/Robolectric test cipher using the exact same AES-256-GCM (96-bit random IV, 128-bit tag)
 * cryptographic format as [com.example.data.local.AndroidKeyStoreTokenCipher], plus injectable
 * key-invalidation simulation so Keystore failure paths are deterministically verified.
 */
private class AesGcmJvmTestCipher : TokenCipher {
    private var secretKey: SecretKey = generateAes256Key()
    var resetCount = 0
    var simulateInvalidatedOnDecrypt = false
    var simulateInvalidatedOnceOnEncrypt = false

    private fun generateAes256Key(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    override fun encrypt(plaintext: String): String {
        if (simulateInvalidatedOnceOnEncrypt) {
            simulateInvalidatedOnceOnEncrypt = false
            throw KeyPermanentlyInvalidatedException("Simulated biometric/lockscreen key invalidation")
        }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return "v1:${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(ct, Base64.NO_WRAP)}"
    }

    override fun decrypt(payload: String): String {
        if (simulateInvalidatedOnDecrypt) {
            throw KeyPermanentlyInvalidatedException("Simulated invalidated Keystore key")
        }
        val parts = payload.split(':')
        if (parts.size != 3 || parts[0] != "v1") throw GeneralSecurityException("Bad format")
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val ct = Base64.decode(parts[2], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }

    override fun resetKey() {
        resetCount++
        simulateInvalidatedOnDecrypt = false
        secretKey = generateAes256Key()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecureTokenStorageTest {

    @Test
    fun `access and refresh tokens are AES-GCM encrypted at rest and never stored in plaintext`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_secure_tokens_enc", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val cipher = AesGcmJvmTestCipher()
        val storage = SecureTokenStorage(prefs, cipher)

        val rawAccess = "eyJhbGciOiJIUzI1NiJ9.super-secret-access-token.sig"
        val rawRefresh = "opaque-refresh-token-abcdef0123456789"
        assertTrue(storage.saveTokens(rawAccess, rawRefresh))

        // Verify disk contains v1 AES-GCM ciphertext, NOT plaintext tokens
        val storedAccessBlob = prefs.getString(SecureTokenStorage.KEY_ENC_ACCESS_TOKEN, null)!!
        val storedRefreshBlob = prefs.getString(SecureTokenStorage.KEY_ENC_REFRESH_TOKEN, null)!!
        assertTrue(storedAccessBlob.startsWith("v1:"))
        assertTrue(storedRefreshBlob.startsWith("v1:"))
        assertFalse(storedAccessBlob.contains(rawAccess))
        assertFalse(storedRefreshBlob.contains(rawRefresh))
        assertNotEquals(rawAccess, storedAccessBlob)
        assertNotEquals(rawRefresh, storedRefreshBlob)

        // Verify decryption round-trip matches exactly
        val loaded = storage.readTokens()
        assertEquals(rawAccess, loaded.accessToken)
        assertEquals(rawRefresh, loaded.refreshToken)

        // Verify toString() redacts tokens completely
        assertFalse(loaded.toString().contains(rawAccess))
        assertFalse(loaded.toString().contains(rawRefresh))

        val session = UserAuthSession("u1", "a@b.com", "A", "USER", rawAccess, rawRefresh, 900)
        assertFalse(session.toString().contains(rawAccess))
        assertFalse(session.toString().contains(rawRefresh))
    }

    @Test
    fun `clearTokens wipes encrypted credentials completely on logout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_secure_tokens_logout", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val storage = SecureTokenStorage(prefs, AesGcmJvmTestCipher())
        storage.saveTokens("jwt-access-123", "refresh-456")
        assertFalse(storage.readTokens().isEmpty)

        storage.clearTokens()
        assertNull(prefs.getString(SecureTokenStorage.KEY_ENC_ACCESS_TOKEN, null))
        assertNull(prefs.getString(SecureTokenStorage.KEY_ENC_REFRESH_TOKEN, null))
        assertEquals(StoredAuthTokens(), storage.readTokens())
        assertEquals(StoredAuthTokens(), storage.tokensFlow.value)
    }

    @Test
    fun `invalidated Keystore key and tampered ciphertext recover safely without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_secure_tokens_invalid", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val cipher = AesGcmJvmTestCipher()
        val storage = SecureTokenStorage(prefs, cipher)

        // 1. Key invalidated during read -> safely wipes ciphertext, resets key, returns empty
        storage.saveTokens("old-access", "old-refresh")
        cipher.simulateInvalidatedOnDecrypt = true
        val recovered = storage.readTokens()
        assertTrue(recovered.isEmpty)
        assertEquals(1, cipher.resetCount)
        assertNull(prefs.getString(SecureTokenStorage.KEY_ENC_ACCESS_TOKEN, null))
        assertNull(prefs.getString(SecureTokenStorage.KEY_ENC_REFRESH_TOKEN, null))

        // 2. Key invalidated once during save -> regenerates key and succeeds on retry
        cipher.simulateInvalidatedOnceOnEncrypt = true
        assertTrue(storage.saveTokens("fresh-access", "fresh-refresh"))
        assertEquals(2, cipher.resetCount)
        assertEquals("fresh-access", storage.readTokens().accessToken)
        assertEquals("fresh-refresh", storage.readTokens().refreshToken)

        // 3. Tampered GCM ciphertext triggers AEADBadTagException -> safely cleared without crash
        prefs.edit().putString(
            SecureTokenStorage.KEY_ENC_ACCESS_TOKEN,
            "v1:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBBBBBBBBB"
        ).commit()
        val afterTamper = storage.readTokens()
        assertTrue(afterTamper.isEmpty)
        assertEquals(3, cipher.resetCount)
        assertNull(prefs.getString(SecureTokenStorage.KEY_ENC_ACCESS_TOKEN, null))
    }

    @Test
    fun `PreferencesRepository stores tokens only in SecureTokenStorage and preserves user settings on logout`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val securePrefs = context.getSharedPreferences("test_repo_secure_tokens", Context.MODE_PRIVATE)
        securePrefs.edit().clear().commit()

        val storage = SecureTokenStorage(securePrefs, AesGcmJvmTestCipher())
        val repo = PreferencesRepository(context, storage)

        val secretAccess = "jwt-repo-secret-access-token"
        val secretRefresh = "jwt-repo-secret-refresh-token"

        repo.updateSettings {
            it.copy(
                backendBaseUrl = "https://api.tradepulse.example",
                minSignalScore = 88,
                enabledExchanges = setOf(ExchangeId.OKX, ExchangeId.BINANCE),
                userEmail = "trader@example.com",
                userDisplayName = "Quant Trader",
                userRole = "USER",
                userAccessToken = secretAccess,
                userRefreshToken = secretRefresh
            )
        }

        val saved = repo.settingsFlow.first()
        assertEquals(secretAccess, saved.userAccessToken)
        assertEquals(secretRefresh, saved.userRefreshToken)
        assertEquals(88, saved.minSignalScore)
        assertEquals("https://api.tradepulse.example", saved.backendBaseUrl)
        assertFalse(saved.toString().contains(secretAccess))
        assertFalse(saved.toString().contains(secretRefresh))

        // Logout clears encrypted tokens & identity while preserving user settings & backend URL
        repo.clearAuthSession()
        val afterLogout = repo.settingsFlow.first()
        assertEquals("", afterLogout.userAccessToken)
        assertEquals("", afterLogout.userRefreshToken)
        assertEquals("", afterLogout.userEmail)
        assertEquals("", afterLogout.userRole)
        assertNull(securePrefs.getString(SecureTokenStorage.KEY_ENC_ACCESS_TOKEN, null))
        assertNull(securePrefs.getString(SecureTokenStorage.KEY_ENC_REFRESH_TOKEN, null))
        assertEquals(88, afterLogout.minSignalScore)
        assertEquals("https://api.tradepulse.example", afterLogout.backendBaseUrl)
        assertEquals(setOf(ExchangeId.OKX, ExchangeId.BINANCE), afterLogout.enabledExchanges)
    }
}
