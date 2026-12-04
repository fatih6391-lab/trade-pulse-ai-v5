package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "SecureTokenStorage"

/**
 * In-memory holder for decrypted backend JWT access and refresh tokens.
 * Overrides [toString] so tokens are never accidentally printed into logs or crash dumps.
 */
data class StoredAuthTokens(
    val accessToken: String = "",
    val refreshToken: String = ""
) {
    val isEmpty: Boolean
        get() = accessToken.isBlank() && refreshToken.isBlank()

    override fun toString(): String =
        "StoredAuthTokens(hasAccess=${accessToken.isNotBlank()}, hasRefresh=${refreshToken.isNotBlank()})"
}

/**
 * Cryptographic primitive contract for encrypting/decrypting authentication tokens at rest.
 */
interface TokenCipher {
    @Throws(GeneralSecurityException::class)
    fun encrypt(plaintext: String): String

    @Throws(GeneralSecurityException::class)
    fun decrypt(payload: String): String

    fun resetKey()
}

/**
 * Hardware-backed Android Keystore AES-256-GCM cipher.
 *
 * - Generates a non-exportable 256-bit AES key inside `AndroidKeyStore`.
 * - Uses randomized 96-bit IVs and 128-bit GCM authentication tags per encryption.
 * - Never falls back to plaintext persistence if Keystore encryption fails.
 */
class AndroidKeyStoreTokenCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : TokenCipher {

    private fun openKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = openKeyStore()
        val existing = try {
            keyStore.getKey(keyAlias, null) as? SecretKey
        } catch (e: UnrecoverableKeyException) {
            deleteKeyQuietly(keyStore)
            null
        } catch (e: GeneralSecurityException) {
            deleteKeyQuietly(keyStore)
            null
        }
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = openKeyStore()
        if (!keyStore.containsAlias(keyAlias)) return null
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    override fun encrypt(plaintext: String): String {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$PAYLOAD_VERSION:$ivB64:$ctB64"
    }

    override fun decrypt(payload: String): String {
        val parts = payload.split(':')
        if (parts.size != 3 || parts[0] != PAYLOAD_VERSION) {
            throw GeneralSecurityException("Unsupported encrypted token format")
        }
        val secretKey = getExistingSecretKey()
            ?: throw UnrecoverableKeyException("Keystore key missing for alias")
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[2], Base64.NO_WRAP)
        if (iv.size != GCM_IV_BYTES || ciphertext.isEmpty()) {
            throw GeneralSecurityException("Malformed encrypted token payload")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    override fun resetKey() {
        runCatching {
            val keyStore = openKeyStore()
            deleteKeyQuietly(keyStore)
        }
    }

    private fun deleteKeyQuietly(keyStore: KeyStore) {
        runCatching {
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        }
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "trade_pulse_jwt_token_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PAYLOAD_VERSION = "v1"
        private const val AES_KEY_BITS = 256
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Android Keystore-backed encrypted token vault storing per-user JWT access and refresh tokens
 * separately from ordinary DataStore preferences.
 *
 * Security invariants:
 * - Access and refresh tokens are encrypted with AES-256-GCM before hitting disk.
 * - Tokens are NEVER written to logs or DataStore preferences.
 * - Logout wipes both encrypted preference entries and in-memory state immediately.
 * - Invalidated Keystore keys or tampered ciphertexts are caught safely: corrupted entries are
 *   cleared, the key alias is reset, and empty tokens are returned without crashing the app.
 */
class SecureTokenStorage(
    private val prefs: SharedPreferences,
    private val cipher: TokenCipher = AndroidKeyStoreTokenCipher()
) {
    private val lock = Any()
    private val _tokensFlow = MutableStateFlow(readTokensInternal())
    val tokensFlow: StateFlow<StoredAuthTokens> = _tokensFlow.asStateFlow()

    fun readTokens(): StoredAuthTokens = synchronized(lock) {
        val loaded = readTokensInternal()
        _tokensFlow.value = loaded
        loaded
    }

    fun saveTokens(accessToken: String, refreshToken: String): Boolean = synchronized(lock) {
        val cleanAccess = accessToken.trim()
        val cleanRefresh = refreshToken.trim()
        if (cleanAccess.isEmpty() && cleanRefresh.isEmpty()) {
            clearTokensInternal()
            return true
        }
        return try {
            writeEncryptedPair(cleanAccess, cleanRefresh)
            _tokensFlow.value = StoredAuthTokens(cleanAccess, cleanRefresh)
            true
        } catch (e: KeyPermanentlyInvalidatedException) {
            handleKeyInvalidationAndRetrySave(cleanAccess, cleanRefresh)
        } catch (e: UnrecoverableKeyException) {
            handleKeyInvalidationAndRetrySave(cleanAccess, cleanRefresh)
        } catch (e: InvalidKeyException) {
            handleKeyInvalidationAndRetrySave(cleanAccess, cleanRefresh)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Keystore encryption failed (${e.javaClass.simpleName}); refusing plaintext fallback.")
            clearTokensInternal()
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Token encryption input error; clearing stored credentials.")
            clearTokensInternal()
            false
        }
    }

    fun clearTokens() = synchronized(lock) {
        clearTokensInternal()
    }

    private fun handleKeyInvalidationAndRetrySave(cleanAccess: String, cleanRefresh: String): Boolean {
        Log.w(TAG, "Keystore key invalidated during token save; regenerating key and retrying.")
        clearStoredCiphertextOnly()
        cipher.resetKey()
        return try {
            writeEncryptedPair(cleanAccess, cleanRefresh)
            _tokensFlow.value = StoredAuthTokens(cleanAccess, cleanRefresh)
            true
        } catch (retryError: Exception) {
            Log.w(TAG, "Keystore retry save failed (${retryError.javaClass.simpleName}); cleared stored credentials.")
            clearTokensInternal()
            false
        }
    }

    private fun writeEncryptedPair(cleanAccess: String, cleanRefresh: String) {
        val editor = prefs.edit()
        if (cleanAccess.isNotEmpty()) {
            editor.putString(KEY_ENC_ACCESS_TOKEN, cipher.encrypt(cleanAccess))
        } else {
            editor.remove(KEY_ENC_ACCESS_TOKEN)
        }
        if (cleanRefresh.isNotEmpty()) {
            editor.putString(KEY_ENC_REFRESH_TOKEN, cipher.encrypt(cleanRefresh))
        } else {
            editor.remove(KEY_ENC_REFRESH_TOKEN)
        }
        editor.commit()
    }

    private fun readTokensInternal(): StoredAuthTokens {
        val encAccess = prefs.getString(KEY_ENC_ACCESS_TOKEN, null)
        val encRefresh = prefs.getString(KEY_ENC_REFRESH_TOKEN, null)
        if (encAccess.isNullOrBlank() && encRefresh.isNullOrBlank()) {
            return StoredAuthTokens()
        }
        return try {
            val access = if (!encAccess.isNullOrBlank()) cipher.decrypt(encAccess) else ""
            val refresh = if (!encRefresh.isNullOrBlank()) cipher.decrypt(encRefresh) else ""
            StoredAuthTokens(accessToken = access, refreshToken = refresh)
        } catch (e: KeyPermanentlyInvalidatedException) {
            recoverFromInvalidatedKey("KeyPermanentlyInvalidatedException")
        } catch (e: UnrecoverableKeyException) {
            recoverFromInvalidatedKey("UnrecoverableKeyException")
        } catch (e: AEADBadTagException) {
            recoverFromInvalidatedKey("AEADBadTagException")
        } catch (e: GeneralSecurityException) {
            recoverFromInvalidatedKey(e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            recoverFromInvalidatedKey(e.javaClass.simpleName)
        }
    }

    private fun recoverFromInvalidatedKey(reason: String): StoredAuthTokens {
        Log.w(TAG, "Stored token decryption failed ($reason); wiping encrypted credentials and resetting Keystore key.")
        clearStoredCiphertextOnly()
        cipher.resetKey()
        val empty = StoredAuthTokens()
        _tokensFlow.value = empty
        return empty
    }

    private fun clearStoredCiphertextOnly() {
        prefs.edit()
            .remove(KEY_ENC_ACCESS_TOKEN)
            .remove(KEY_ENC_REFRESH_TOKEN)
            .commit()
    }

    private fun clearTokensInternal() {
        clearStoredCiphertextOnly()
        _tokensFlow.value = StoredAuthTokens()
    }

    companion object {
        const val PREFS_NAME = "trade_pulse_secure_tokens_v1"
        const val KEY_ENC_ACCESS_TOKEN = "enc_user_access_token"
        const val KEY_ENC_REFRESH_TOKEN = "enc_user_refresh_token"

        @Volatile
        private var instance: SecureTokenStorage? = null

        fun getInstance(context: Context): SecureTokenStorage {
            return instance ?: synchronized(this) {
                instance ?: SecureTokenStorage(
                    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                    cipher = AndroidKeyStoreTokenCipher()
                ).also { instance = it }
            }
        }
    }
}
