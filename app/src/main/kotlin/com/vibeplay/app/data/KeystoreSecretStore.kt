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
    val keyAlias: String,
    val keyVersionPrefKey: String,
) {
    GEMINI(
        ivPrefKey = "gemini_iv",
        ctPrefKey = "gemini_ct",
        optInPrefKey = "gemini_opt_in",
        keyAlias = "vibeplay_secret_gemini_v2",
        keyVersionPrefKey = "gemini_key_ver",
    ),
    DISCOGS(
        ivPrefKey = "discogs_iv",
        ctPrefKey = "discogs_ct",
        optInPrefKey = "discogs_opt_in",
        keyAlias = "vibeplay_secret_discogs_v2",
        keyVersionPrefKey = "discogs_key_ver",
    ),
    MUSICBRAINZ(
        ivPrefKey = "musicbrainz_iv",
        ctPrefKey = "musicbrainz_ct",
        optInPrefKey = "musicbrainz_opt_in",
        keyAlias = "vibeplay_secret_musicbrainz_v2",
        keyVersionPrefKey = "musicbrainz_key_ver",
    ),
    ACOUSTID(
        ivPrefKey = "acoustid_iv",
        ctPrefKey = "acoustid_ct",
        optInPrefKey = "acoustid_opt_in",
        keyAlias = "vibeplay_secret_acoustid_v2",
        keyVersionPrefKey = "acoustid_key_ver",
    ),
}

/**
 * Hardware-backed Android Keystore secret storage using AES-256-GCM with per-provider
 * key aliases (plus backwards-compatible read fallback for the legacy v1 alias).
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
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey(provider.keyAlias))
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(provider.ivPrefKey, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(provider.ctPrefKey, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .putInt(provider.keyVersionPrefKey, KEY_VERSION_PER_PROVIDER)
                .apply()
            true
        }.getOrDefault(false)
    }

    fun getKey(provider: ApiKeyProvider): String? {
        val ivB64 = prefs.getString(provider.ivPrefKey, null) ?: return null
        val ctB64 = prefs.getString(provider.ctPrefKey, null) ?: return null
        val iv = runCatching { Base64.decode(ivB64, Base64.NO_WRAP) }.getOrNull() ?: return null
        val ct = runCatching { Base64.decode(ctB64, Base64.NO_WRAP) }.getOrNull() ?: return null

        val keyVersion = prefs.getInt(provider.keyVersionPrefKey, KEY_VERSION_LEGACY_V1)
        if (keyVersion >= KEY_VERSION_PER_PROVIDER) {
            decryptWithAlias(provider.keyAlias, iv, ct)?.let { return it }
            // Fallback in case metadata version drifted from legacy ciphertext
            return decryptWithAlias(LEGACY_KEY_ALIAS_V1, iv, ct)
        }

        // Legacy v1 entry: read using legacy alias and transparently migrate to isolated v2 alias
        val legacyPlaintext = decryptWithAlias(LEGACY_KEY_ALIAS_V1, iv, ct)
            ?: decryptWithAlias(provider.keyAlias, iv, ct)
        if (legacyPlaintext != null) {
            saveKey(provider, legacyPlaintext)
        }
        return legacyPlaintext
    }

    fun hasKey(provider: ApiKeyProvider): Boolean =
        prefs.contains(provider.ivPrefKey) && prefs.contains(provider.ctPrefKey)

    fun clearKey(provider: ApiKeyProvider) {
        prefs.edit()
            .remove(provider.ivPrefKey)
            .remove(provider.ctPrefKey)
            .remove(provider.keyVersionPrefKey)
            .apply()
        deleteKeystoreAlias(provider.keyAlias)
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
            editor.remove(provider.keyVersionPrefKey)
            editor.putBoolean(provider.optInPrefKey, false)
            deleteKeystoreAlias(provider.keyAlias)
        }
        editor.apply()
        deleteKeystoreAlias(LEGACY_KEY_ALIAS_V1)
    }

    // Backwards-compatible Gemini convenience accessors
    fun saveGeminiApiKey(apiKey: String): Boolean = saveKey(ApiKeyProvider.GEMINI, apiKey)
    fun getGeminiApiKey(): String? = getKey(ApiKeyProvider.GEMINI)
    fun hasGeminiApiKey(): Boolean = hasKey(ApiKeyProvider.GEMINI)
    fun clearGeminiApiKey() = clearKey(ApiKeyProvider.GEMINI)
    fun isGeminiOptInEnabled(): Boolean = isOptInEnabled(ApiKeyProvider.GEMINI)
    fun setGeminiOptInEnabled(enabled: Boolean) = setOptInEnabled(ApiKeyProvider.GEMINI, enabled)

    private fun decryptWithAlias(alias: String, iv: ByteArray, ciphertext: ByteArray): String? =
        runCatching {
            val key = getExistingSecretKey(alias) ?: return@runCatching null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()

    private fun getExistingSecretKey(alias: String): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        keyStore.getKey(alias, null) as? SecretKey
    }.getOrNull()

    private fun deleteKeystoreAlias(alias: String) {
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias)
            }
        }
    }

    private fun getOrCreateSecretKey(alias: String): SecretKey {
        getExistingSecretKey(alias)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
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
        private const val LEGACY_KEY_ALIAS_V1 = "vibeplay_gemini_api_key_v1"
        private const val KEY_VERSION_LEGACY_V1 = 1
        private const val KEY_VERSION_PER_PROVIDER = 2
        private const val PREFS_NAME = "vibeplay_secure_secrets"
    }
}
