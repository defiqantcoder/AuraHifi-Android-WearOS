package com.vibeplay.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Supported optional external API providers whose credentials are encrypted in
 * hardware-backed Android Keystore (AES-256-GCM).
 */
enum class ApiKeyProvider(
    val ivPrefKey: String,
    val ctPrefKey: String,
    val optInPrefKey: String,
) {
    GEMINI(
        ivPrefKey = "gemini_iv",
        ctPrefKey = "gemini_ct",
        optInPrefKey = "gemini_opt_in",
    ),
    DISCOGS(
        ivPrefKey = "discogs_iv",
        ctPrefKey = "discogs_ct",
        optInPrefKey = "discogs_opt_in",
    ),
    MUSICBRAINZ(
        ivPrefKey = "musicbrainz_iv",
        ctPrefKey = "musicbrainz_ct",
        optInPrefKey = "musicbrainz_opt_in",
    ),
    ACOUSTID(
        ivPrefKey = "acoustid_iv",
        ctPrefKey = "acoustid_ct",
        optInPrefKey = "acoustid_opt_in",
    ),
}

/**
 * Hardware-backed Android Keystore secret storage using AES-256-GCM.
 *
 * Used strictly for optional user-supplied credentials (Gemini, Discogs,
 * MusicBrainz contact/User-Agent, AcoustID). Keys are never logged, never stored
 * in plaintext, and never backed up (`android:allowBackup="false"`).
 */
class KeystoreSecretStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveKey(provider: ApiKeyProvider, secret: String): Boolean {
        val trimmed = secret.trim()
        if (trimmed.isEmpty()) {
            clearKey(provider)
            return true
        }
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(provider.ivPrefKey, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(provider.ctPrefKey, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .apply()
            true
        }.getOrDefault(false)
    }

    fun getKey(provider: ApiKeyProvider): String? {
        val ivB64 = prefs.getString(provider.ivPrefKey, null) ?: return null
        val ctB64 = prefs.getString(provider.ctPrefKey, null) ?: return null
        return runCatching {
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ct = Base64.decode(ctB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun hasKey(provider: ApiKeyProvider): Boolean =
        prefs.contains(provider.ivPrefKey) && prefs.contains(provider.ctPrefKey)

    fun clearKey(provider: ApiKeyProvider) {
        prefs.edit()
            .remove(provider.ivPrefKey)
            .remove(provider.ctPrefKey)
            .apply()
    }

    fun isOptInEnabled(provider: ApiKeyProvider): Boolean =
        prefs.getBoolean(provider.optInPrefKey, false)

    fun setOptInEnabled(provider: ApiKeyProvider, enabled: Boolean) {
        prefs.edit().putBoolean(provider.optInPrefKey, enabled).apply()
    }

    fun hasAnyKey(): Boolean = ApiKeyProvider.entries.any { hasKey(it) }

    fun configuredProvidersCount(): Int = ApiKeyProvider.entries.count { hasKey(it) }

    fun clearAllKeys() {
        val editor = prefs.edit()
        ApiKeyProvider.entries.forEach { provider ->
            editor.remove(provider.ivPrefKey)
            editor.remove(provider.ctPrefKey)
            editor.putBoolean(provider.optInPrefKey, false)
        }
        editor.apply()
    }

    // Backwards-compatible Gemini convenience accessors
    fun saveGeminiApiKey(apiKey: String): Boolean = saveKey(ApiKeyProvider.GEMINI, apiKey)
    fun getGeminiApiKey(): String? = getKey(ApiKeyProvider.GEMINI)
    fun hasGeminiApiKey(): Boolean = hasKey(ApiKeyProvider.GEMINI)
    fun clearGeminiApiKey() = clearKey(ApiKeyProvider.GEMINI)
    fun isGeminiOptInEnabled(): Boolean = isOptInEnabled(ApiKeyProvider.GEMINI)
    fun setGeminiOptInEnabled(enabled: Boolean) = setOptInEnabled(ApiKeyProvider.GEMINI, enabled)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val KEY_ALIAS = "vibeplay_gemini_api_key_v1"
        private const val PREFS_NAME = "vibeplay_secure_secrets"
    }
}
